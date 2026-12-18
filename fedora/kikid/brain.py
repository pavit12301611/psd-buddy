"""The brain — one conversation turn with tool-calling, plus Live Talk."""
import json
import threading
from datetime import datetime

from . import commands, config, engines, prompt, speech, store, tools

MAX_TOOL_ROUNDS = 12
_history: list = []  # in-memory session messages (persisted as jsonl separately)
_lock = threading.RLock()


def reset() -> None:
    with _lock:
        _history.clear()


def chat(user_text: str, speak: bool = False) -> str:
    """One full turn: user text in, Kiki's reply out (with tool use in between)."""
    with _lock:
        speak = speak or bool(config.load().get("speak_replies", False))
        store.history_append("user", user_text)
        # Built-in commands first — instant, free, zero tokens (psd-observer
        # style). The AI model runs only when no command matches.
        quick = commands.try_command(user_text)
        if quick is not None:
            if not quick.startswith(("⚙️", "⚔️", "🦾")):
                persona = store.persona_get()
                if persona == "doom":
                    quick = f"⚔️ {quick} — Done, my liege."
                elif persona == "ironman":
                    quick = f"🦾 {quick} — Done, Boss."
            store.history_append("kiki", quick)
            _history.append({"role": "user", "content": user_text})
            _history.append({"role": "assistant", "content": quick})
            if speak and quick:
                tools.UI.set_state("speaking")
                speech.speak(_strip_emoji(quick))
                tools.UI.set_state("idle")
            return quick
        tools.UI.set_state("thinking")
        messages = [{"role": "system", "content": prompt.system_prompt()}]
        messages += _history[-20:]
        messages.append({"role": "user", "content": user_text})
        schemas = tools.tool_schemas()
        reply_text = ""
        tools.clear_cancel()
        for _round in range(MAX_TOOL_ROUNDS):
            if tools.cancelled():
                reply_text = "Stopped ⏹ — jo chal raha tha use rok diya. Bolo aage kya karna hai!"
                break
            try:
                low = user_text.lower()
                purpose = "deep" if (len(user_text) > 90 or any(
                    k in low for k in ("code", "build", "write", "plan", "debug",
                                       "fix", "design", "explain", "create",
                                       "automate", "analy", "review"))) else "quick"
                message = engines.chat(messages, tools=schemas, purpose=purpose)
            except engines.EngineError as err:
                tools.UI.set_state("idle")
                return (f"💔 AI engine nahi mil paayi: {err}\n\n"
                        "Jaldi fix (30 sec):\n"
                        "• Free models, zero keys: terminal me `kiki login` ek baar chalao\n"
                        "• Ya 🧠 Connect window me koi bhi key paste karo (Test & Save)\n"
                        "• OpenCode stuck? `systemctl --user restart kiki`")
            calls = message.get("tool_calls") or []
            if not calls:
                reply_text = (message.get("content") or "").strip()
                messages.append({"role": "assistant", "content": reply_text})
                break
            message.setdefault("content", "")
            messages.append(message)
            for call in calls:
                if tools.cancelled():
                    break
                fn = call.get("function", {})
                name = fn.get("name", "")
                try:
                    args = json.loads(fn.get("arguments") or "{}")
                except json.JSONDecodeError:
                    args = {}
                label = tools.describe_tool(name, args)
                tools.UI.push("step", f"⚙️ {label}…")
                tools.UI.set_state("working")
                result = tools.dispatch(name, args)
                if tools.cancelled():
                    messages.append({
                        "role": "tool",
                        "tool_call_id": call.get("id", name),
                        "content": "STOPPED by the user",
                    })
                    reply_text = "Stopped ⏹ — jo chal raha tha use rok diya. Bolo aage kya karna hai!"
                    break
                first = (result or "").strip().splitlines()[0][:90] if result else ""
                tools.UI.push("step", f"✓ {label} → {first}")
                store.step_append(label, first)
                messages.append({
                    "role": "tool",
                    "tool_call_id": call.get("id", name),
                    "content": result[:4000],
                })
            if tools.cancelled():
                break
        else:
            reply_text = "(Kiki got stuck mid-task — try asking again.)"
        _history.append({"role": "user", "content": user_text})
        _history.append({"role": "assistant", "content": reply_text})
        store.history_append("kiki", reply_text)
        tools.UI.set_state("speaking" if speak else "idle")
        if speak and reply_text:
            spoken = _strip_emoji(reply_text)
            speech.speak(spoken)
        tools.UI.set_state("idle")
        return reply_text


def system_run(prompt_text: str, speak: bool = False) -> str:
    """A background turn (routine, briefing, scheduled message)."""
    return chat(prompt_text, speak=speak)


def live_talk(max_turns: int = 8) -> None:
    """Hands-free loop: listen → think → speak, until the user says bye."""
    tools.UI.set_state("listening")
    speech.speak("Hey! Kiki here. I'm listening.")
    for _ in range(max_turns):
        tools.UI.set_state("listening")
        wav = speech.record_seconds(7)
        if not wav:
            speech.speak("I couldn't hear anything. Talk to you later!")
            break
        text = speech.transcribe_file(wav).strip()
        if not text:
            speech.speak("Hmm, I didn't catch that. Bye for now!")
            break
        tools.UI.push("user", text)
        lowered = text.lower()
        if any(word in lowered for word in ("bye kiki", "stop listening", "that's all", "goodbye")):
            speech.speak("Bye! Ping me anytime.")
            break
        reply = chat(text, speak=True)
        tools.UI.push("kiki", reply)
    tools.UI.set_state("idle")


def _strip_emoji(text: str) -> str:
    out = []
    for ch in text:
        if ord(ch) > 0x2100 and not ch.isalpha():  # skip emoji/pictographs
            continue
        out.append(ch)
    return "".join(out)
