"""LLM engines — one OpenAI-compatible client (works with Ollama, LM Studio,
OpenAI, Groq, OpenRouter, llama.cpp server…) plus a small Smart Router that
picks the healthiest engine by usage, like the phone app does."""
import json
import time
import urllib.error
import urllib.request

from . import config


class EngineError(Exception):
    pass


class EngineLimit(EngineError):
    """Engine hit its configured daily budget — router should switch."""


_USAGE: dict = {}  # engine_id -> {"day": "YYYY-MM-DD", "calls": int}


def _budget_left(engine: dict) -> float:
    limit = int(engine.get("daily_limit") or 0)
    if limit <= 0:
        return float("inf")  # local/unlimited
    day = time.strftime("%Y-%m-%d")
    usage = _USAGE.get(engine["id"])
    if not usage or usage["day"] != day:
        return limit
    return max(0, limit - usage["calls"])


def _mark_used(engine: dict) -> None:
    day = time.strftime("%Y-%m-%d")
    usage = _USAGE.get(engine["id"])
    if not usage or usage["day"] != day:
        usage = {"day": day, "calls": 0}
        _USAGE[engine["id"]] = usage
    usage["calls"] += 1


def _ensure_opencode(base: str) -> str:
    """Auto-warm the OpenCode agent server (like the phone's opencode-warm).
    Returns '' when healthy or started, else a short diagnosis of what failed."""
    if ":4097" not in base:
        return ""
    import socket
    import subprocess
    from pathlib import Path

    def _up() -> bool:
        try:
            with socket.create_connection(("127.0.0.1", 4097), 0.3):
                return True
        except OSError:
            return False

    if _up():
        return ""
    script = Path(__file__).resolve().parent / "opencode-run.sh"
    log_path = Path.home() / ".kiki" / "opencode-serve.log"
    try:
        log_path.parent.mkdir(parents=True, exist_ok=True)
        log = open(log_path, "ab")
    except OSError:
        log = subprocess.DEVNULL
    try:
        proc = subprocess.Popen(["bash", str(script), "serve"],
                                stdout=log, stderr=subprocess.STDOUT,
                                start_new_session=True)
    except OSError as err:
        return f"could not start the OpenCode server: {err}"
    # first startup can be slow (model catalog download) — up to 45s, but bail
    # early when the process dies so the real error reaches the user
    for _ in range(90):
        if _up():
            return ""
        if proc.poll() is not None:
            break
        time.sleep(0.5)
    tail = ""
    try:
        tail = log_path.read_text(errors="replace")[-400:].strip()
    except OSError:
        pass
    if proc.poll() is not None:
        return (f"the OpenCode server exited (code {proc.returncode})"
                + (f" — {tail}" if tail else ""))
    return ("the OpenCode server did not come up on port 4097"
            + (f" — {tail}" if tail else ""))


_FAST_IDS = ("groq", "cerebras", "ollama", "lmstudio", "jan", "llamacpp", "gemini")
_FAIL_UNTIL: dict = {}          # circuit breaker: dead engines sit out 2 min
_FAIL_COOLDOWN = 120


def _cloud_without_key(e: dict) -> bool:
    base = e.get("base_url") or ""
    local = e.get("kind") == "local" or any(h in base for h in ("127.0.0.1", "localhost"))
    return not local and not (e.get("api_key") or "").strip()


def pick_engine(preferred: str = "", purpose: str = "") -> dict:
    """Smart Router across the whole fleet. purpose 'quick' prefers instant
    local/fast providers; 'deep' prefers the smartest cloud brains; default =
    the user's engine, then budget APIs, then unlimited local."""
    import time
    engines = config.engines()
    preferred = preferred or config.load().get("default_engine", "")
    on_local = any(e["id"] == preferred and e.get("kind") == "local" for e in engines)
    if preferred and _FAIL_UNTIL.get(preferred, 0) <= time.time():
        for engine in engines:
            if (engine["id"] == preferred and engine.get("enabled", True)
                    and _budget_left(engine) > 0):
                return engine
    with_budget = [e for e in engines if e.get("kind") != "local"
                   and e.get("enabled", True)
                   and _budget_left(e) > 0 and not _cloud_without_key(e)]
    local = [e for e in engines if e.get("kind") == "local" and e.get("enabled", True)]
    fast = lambda e: 0 if any(f in e.get("id", "") for f in _FAST_IDS) else 1
    if purpose == "quick":
        # cloud mode = cloud first (fast, zero RAM); local first only in local mode
        if on_local:
            ordered = sorted(local, key=fast) + sorted(with_budget, key=fast)
        else:
            ordered = sorted(with_budget, key=fast) + sorted(local, key=fast)
    else:
        ordered = with_budget + local
    return ordered[0] if ordered else engines[0]


def chat(messages: list, tools: list | None = None, engine: dict | None = None,
         temperature: float = 0.7, max_tokens: int = 1024, purpose: str = "") -> dict:
    """One /chat/completions call. Returns the assistant message dict."""
    import time
    engines = config.engines()
    on_local = any(e["id"] == config.load().get("default_engine", "")
                   and e.get("kind") == "local" for e in engines)
    tried = []
    order = [engine] if engine else []
    if not order:
        first = pick_engine(purpose=purpose)
        clouds = [e for e in engines if e.get("kind") != "local" and e.get("enabled", True)]
        locals_ = [e for e in engines if e.get("kind") == "local" and e.get("enabled", True)]
        rest = (locals_ + clouds) if (on_local or not clouds) else (clouds + locals_)
        order = ([first] if first else []) + [e for e in rest if not first or e["id"] != first["id"]]
    last_err = None
    for candidate in order:
        if candidate is None or candidate["id"] in tried:
            continue
        tried.append(candidate["id"])
        if not candidate.get("enabled", True):
            last_err = EngineError(f"{candidate['id']} is switched off in Settings")
            continue
        if _FAIL_UNTIL.get(candidate["id"], 0) > time.time():
            last_err = EngineError(f"{candidate['id']} failed recently — skipping it for now")
            continue
        if _budget_left(candidate) <= 0:
            last_err = EngineLimit(f"{candidate['id']} is out of budget for today")
            continue
        if _cloud_without_key(candidate):
            last_err = EngineError(
                f"{candidate['id']} has no API key yet — add one in the 🧠 Connect window")
            continue
        try:
            reply = _chat_once(candidate, messages, tools, temperature, max_tokens)
            _mark_used(candidate)
            _FAIL_UNTIL.pop(candidate["id"], None)
            reply["_engine"] = candidate["id"]
            if not on_local and not engine:
                import threading
                threading.Thread(target=config._unload_local_model,
                                 daemon=True).start()   # never hold local models in cloud mode
            return reply
        except EngineLimit as err:
            _FAIL_UNTIL[candidate["id"]] = time.time() + _FAIL_COOLDOWN   # rate-limited = skip it too
            last_err = err
        except EngineError as err:
            _FAIL_UNTIL[candidate["id"]] = time.time() + _FAIL_COOLDOWN
            last_err = err
        except Exception as err:                       # never let one weird engine kill failover
            _FAIL_UNTIL[candidate["id"]] = time.time() + _FAIL_COOLDOWN
            last_err = EngineError(f"{candidate['id']}: {err}")
    raise EngineError(str(last_err) or "no engines configured")


def _chat_via_opencode_cli(engine: dict, messages: list, tools: list | None) -> dict:
    """Chat through the OpenCode CLI — the phone's proven engine path.

    Kiki's tools travel as a simple fenced-block protocol: the model answers
    with ```kiki-tool {"name": ..., "arguments": {...}}``` blocks, we turn them
    into OpenAI-style tool_calls and let the brain's loop run them."""
    import re
    import subprocess
    import uuid
    from pathlib import Path

    _ensure_opencode("http://127.0.0.1:4097")   # warm server (fast attach future)
    script = Path(__file__).resolve().parent / "opencode-run.sh"

    # ---- flatten the messages into one transcript prompt
    system = ""
    convo: list = []
    pending_names: dict = {}
    for m in messages:
        role = m.get("role")
        if role == "system":
            system = m.get("content") or ""
        elif role == "user":
            convo.append(f"[user]\n{(m.get('content') or '')[:4000]}")
        elif role == "assistant":
            content = (m.get("content") or "")[:4000]
            names = [c.get("function", {}).get("name", "")
                     for c in m.get("tool_calls") or []]
            names = [n for n in names if n]
            if names:
                content += "\n[[called tools: " + ", ".join(names) + "]]"
            if content.strip():
                convo.append(f"[assistant]\n{content}")
            for c in m.get("tool_calls") or []:
                pending_names[c.get("id", "")] = c.get("function", {}).get("name", "")
        elif role == "tool":
            nm = pending_names.get(m.get("tool_call_id", ""), "tool")
            convo.append(f"[tool {nm}]\n{(m.get('content') or '')[:2000]}")
    convo = convo[-30:]

    tools_blob = ""
    if tools:
        brief = [{"name": t["function"]["name"],
                  "description": (t["function"].get("description") or "")[:220],
                  "parameters": t["function"].get("parameters") or {}}
                 for t in tools]
        tools_blob = (
            "\n\nTOOLS YOU CAN CALL:\n" + json.dumps(brief)[:14000] +
            '\n\nTo call a tool, output a fenced block exactly like:\n'
            '```kiki-tool\n{"name": "tool_name", "arguments": {"arg": "value"}}\n```\n'
            "You can emit several blocks in one reply. Put user-facing text outside "
            "the blocks. Only call tools from this list; for everything else just answer."
        )

    prompt_text = (system[:6000] + tools_blob + "\n\n---\nCONVERSATION:\n"
                   + "\n\n".join(convo) + "\n\n[assistant]\n")

    try:
        result = subprocess.run(["bash", str(script), "run", prompt_text],
                                capture_output=True, text=True, timeout=180)
    except subprocess.TimeoutExpired:
        raise EngineError(f"{engine['id']}: opencode took too long (180s) — "
                          "its free model is probably busy; try again in a minute")
    if result.returncode == 3:
        raise EngineError(f"{engine['id']}: OpenCode is not installed — "
                          "re-run fedora/install.sh (it auto-installs it)")
    out = (result.stdout or "").strip()
    if not out:
        tail = (result.stderr or "").strip()[-300:]
        raise EngineError(f"{engine['id']}: opencode produced no output"
                          + (f" — {tail}" if tail else ""))

    # ---- parse the tool-block protocol
    tool_calls = []
    for block in re.findall(r"```kiki-tool\s*(\{.*?\})\s*```", out, re.DOTALL):
        try:
            obj = json.loads(block)
        except Exception:
            continue
        name = obj.get("name") or ""
        if not name:
            continue
        tool_calls.append({
            "id": f"call_{uuid.uuid4().hex[:10]}",
            "type": "function",
            "function": {"name": name,
                         "arguments": json.dumps(obj.get("arguments") or {})},
        })
    text = re.sub(r"```kiki-tool\s*\{.*?\}\s*```", "", out, flags=re.DOTALL).strip()
    message = {"content": text}
    if tool_calls:
        message["tool_calls"] = tool_calls
    return message


def _chat_once(engine: dict, messages: list, tools: list | None,
               temperature: float, max_tokens: int) -> dict:
    base = engine["base_url"].rstrip("/")
    if ":4097" in base:
        # The local OpenCode engine goes through its CLI (opencode run) — the
        # phone's proven path. Its HTTP server speaks /api/..., not OpenAI's
        # /v1/chat/completions (that's where the HTTP 405 came from).
        return _chat_via_opencode_cli(engine, messages, tools)
    body = {
        "model": engine.get("model") or "",
        "messages": messages,
        "temperature": temperature,
        "max_tokens": max_tokens,
        "stream": False,
    }
    if tools:
        body["tools"] = tools
        body["tool_choice"] = "auto"
    headers = {"Content-Type": "application/json"}
    if engine.get("api_key"):
        headers["Authorization"] = f"Bearer {engine['api_key']}"
    request = urllib.request.Request(
        base + "/chat/completions",
        data=json.dumps(body).encode(),
        headers=headers,
        method="POST",
    )
    try:
        timeout = 120 if engine.get("kind") == "local" else 45   # failover must feel instant
        with urllib.request.urlopen(request, timeout=timeout) as response:
            data = json.loads(response.read())
    except urllib.error.HTTPError as err:
        detail = err.read().decode(errors="replace")[:400]
        if err.code in (401, 403):
            raise EngineError(f"{engine['id']}: auth failed — {detail}")
        if err.code == 429:
            raise EngineLimit(f"{engine['id']}: rate limited — {detail}")
        raise EngineError(f"{engine['id']}: HTTP {err.code} — {detail}")
    except Exception as err:
        raise EngineError(f"{engine['id']}: {err}")
    if isinstance(data, dict) and data.get("error"):
        err = data["error"]
        msg = err.get("message", str(err)) if isinstance(err, dict) else str(err)
        raise EngineError(f"{engine['id']}: provider error — {str(msg)[:200]}")
    try:
        message = data["choices"][0]["message"]
    except (KeyError, IndexError):
        raise EngineError(f"{engine['id']}: odd response — {str(data)[:200]}")
    if not str(message.get("content") or "").strip() and not message.get("tool_calls"):
        raise EngineError(f"{engine['id']}: empty reply — trying next engine")
    return message


def transcribe(audio_path: str, engine: dict | None = None) -> str:
    """Optional speech-to-text via an OpenAI-compatible /audio/transcriptions."""
    engine = engine or pick_engine()
    base = engine["base_url"].rstrip("/")
    boundary = "----kiki-boundary"
    with open(audio_path, "rb") as f:
        audio = f.read()
    parts = []
    for name, value in (("model", "whisper-1"), ("language", "")):
        if value:
            parts.append(f"--{boundary}\r\nContent-Disposition: form-data; "
                         f"name=\"{name}\"\r\n\r\n{value}\r\n")
    parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; "
                 f"filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
    payload = ("".join(parts)).encode() + audio + f"\r\n--{boundary}--\r\n".encode()
    headers = {"Content-Type": f"multipart/form-data; boundary={boundary}"}
    if engine.get("api_key"):
        headers["Authorization"] = f"Bearer {engine['api_key']}"
    request = urllib.request.Request(
        base + "/audio/transcriptions", data=payload, headers=headers, method="POST")
    with urllib.request.urlopen(request, timeout=120) as response:
        return json.loads(response.read()).get("text", "")
