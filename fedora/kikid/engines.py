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


def pick_engine(preferred: str = "") -> dict:
    """Smart Router: the user's default while it has budget, then any API
    engine with budget left, then unlimited local engines (always ready)."""
    engines = config.engines()
    preferred = preferred or config.load().get("default_engine", "")
    if preferred:
        for engine in engines:
            if engine["id"] == preferred and _budget_left(engine) > 0:
                return engine
    with_budget = [e for e in engines if e.get("kind") != "local" and _budget_left(e) > 0]
    if with_budget:
        return with_budget[0]
    local = [e for e in engines if e.get("kind") == "local"]
    return local[0] if local else engines[0]


def chat(messages: list, tools: list | None = None, engine: dict | None = None,
         temperature: float = 0.7, max_tokens: int = 1024) -> dict:
    """One /chat/completions call. Returns the assistant message dict."""
    engines = config.engines()
    tried = []
    order = [engine] if engine else []
    if not order:
        order = [pick_engine()]
        order += [e for e in engines if e["id"] != order[0]["id"]]
    last_err = None
    for candidate in order:
        if candidate is None or candidate["id"] in tried:
            continue
        tried.append(candidate["id"])
        if _budget_left(candidate) <= 0:
            last_err = EngineLimit(f"{candidate['id']} is out of budget for today")
            continue
        try:
            reply = _chat_once(candidate, messages, tools, temperature, max_tokens)
            _mark_used(candidate)
            reply["_engine"] = candidate["id"]
            return reply
        except EngineLimit as err:
            last_err = err
        except EngineError as err:
            last_err = err
    raise EngineError(str(last_err) or "no engines configured")


def _chat_once(engine: dict, messages: list, tools: list | None,
               temperature: float, max_tokens: int) -> dict:
    warm = _ensure_opencode(engine.get("base_url", ""))
    base = engine["base_url"].rstrip("/")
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
        with urllib.request.urlopen(request, timeout=180) as response:
            data = json.loads(response.read())
    except urllib.error.HTTPError as err:
        detail = err.read().decode(errors="replace")[:400]
        if err.code in (401, 403):
            raise EngineError(f"{engine['id']}: auth failed — {detail}")
        if err.code == 429:
            raise EngineLimit(f"{engine['id']}: rate limited — {detail}")
        raise EngineError(f"{engine['id']}: HTTP {err.code} — {detail}")
    except Exception as err:
        detail = f"{engine['id']}: {err}"
        if warm:
            detail += f" — {warm}"
        elif ":4097" in base:
            detail += (" — the OpenCode server refused the connection; "
                       "check ~/.kiki/opencode-serve.log or run 'kiki login'")
        raise EngineError(detail)
    try:
        message = data["choices"][0]["message"]
    except (KeyError, IndexError):
        raise EngineError(f"{engine['id']}: odd response — {str(data)[:200]}")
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
