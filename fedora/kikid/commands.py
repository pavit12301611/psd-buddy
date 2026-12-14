"""Built-in commands — deterministic first, AI only when nothing matches.

Like psd-observer: common requests (open apps, websites, screenshots, briefs,
reminders) run instantly — free, zero tokens, no model round-trip. The AI
model is triggered only when no command matches. Models can also jump through
these fast paths with the `use_command` tool, and can save their own reusable
tools with `create_tool` (see tools.py)."""
import re
from datetime import datetime, timedelta

from . import shell, tools

# compound sentences ("open X and search Y") belong to the AI — a single
# command must never swallow half a task
_COMPOUND = re.compile(r"\band\b|\bthen\b|\balso\b|;|\n", re.IGNORECASE)

_MAX_LEN = 120


def _open_app(m):
    target = m.group(1).strip()
    if "." in target and " " not in target:          # a domain, not an app
        return None
    result = tools.dispatch("open_app", {"app": target})
    if result.startswith("FAILED"):
        return f"Hmm, '{target}' nahi mila 🤔 koi aur naam se try karun?"
    return f"Khol diya! 🚀 {result}"


def _open_url(m):
    url = m.group(1).strip()
    result = tools.dispatch("open_url", {"url": url})
    return f"Browser me khol diya 🌐 {url}" if not result.startswith("FAILED") else result


def _screenshot(_m):
    return tools.dispatch("screenshot", {})


def _read_screen(_m):
    return tools.dispatch("read_screen", {})


def _brief(_m):
    return tools.dispatch("daily_briefing", {})


def _remind(m):
    amount = int(m.group(1))
    unit = m.group(2).lower()
    what = m.group(3).strip()
    delta = timedelta(hours=amount) if unit.startswith(("hour", "hr")) \
        else timedelta(minutes=amount)
    when = (datetime.now() + delta).strftime("%Y-%m-%d %H:%M")
    result = tools.dispatch("schedule_message", {"when": when, "text": what})
    return f"Done ⏰ {amount} {unit} me yaad dila dunga: {what}"


def _speak(m):
    return tools.dispatch("speak_aloud", {"text": m.group(1).strip()})


def _close_window(_m):
    win = shell.foreground()
    if not win:
        return "Koi focused window nahi mili 🤷"
    tools.dispatch("close_window", {"window_id": win["id"]})
    return f"Band kar diya ✓ ({win.get('title') or 'window'})"


def _minimize_window(_m):
    win = shell.foreground()
    if not win:
        return "Koi focused window nahi mili 🤷"
    tools.dispatch("minimize_window", {"window_id": win["id"]})
    return f"Minimize kar diya ✓ ({win.get('title') or 'window'})"


def _lock(_m):
    result = tools.dispatch("run_command", {
        "command": "loginctl lock-session 2>/dev/null || gnome-screensaver-command -l 2>/dev/null || true"})
    return "Screen lock kar diya 🔒" if not result.startswith("FAILED") else result


def _time(_m):
    return f"Abhi {datetime.now().strftime('%I:%M %p')} ho rahe hain ⏰"


def _date(_m):
    return f"Aaj {datetime.now().strftime('%A, %d %B %Y')} hai 📅"


def _stop(_m):
    tools.request_cancel()
    return "Stopped ⏹ — sab kuch rok diya. Bolo aage kya karna hai!"


def _tips(_m):
    return tools.tool_list_tips()


def _usage(_m):
    return tools.tool_usage_stats(7)


def _triggers(_m):
    return tools.tool_list_triggers()


def _backup(_m):
    return tools.tool_backup_memory()


def _guidelines(_m):
    return tools.tool_list_guidelines()


def _workflows(_m):
    return tools.tool_list_workflows()


def _help(_m):
    return (
        "Main cheezein jo main kar sakti hoon ☁️\n"
        "• Apps: open firefox · close window · type/click commands\n"
        "• Screen: screenshot · read screen · click_button 'Save'\n"
        "• Day: brief · remind me in 10 minutes X · time · date\n"
        "• Memory: learn <fact> · whoami · tips · backup\n"
        "• Automation: workflows (task series) · triggers (when X do Y)\n"
        "• Power: local models (free AI) · stop (ruk jao) · usage · guidelines\n"
        "• Sab commands: `kiki commands` · health: `kiki doctor`")


def _learn(m):
    from . import store
    fact = (m.group(1) or "").strip()
    if not fact:
        return "Kya yaad rakhun? jaise: learn meri favourite colour blue hai"
    from datetime import datetime
    store.memory_remember("notes", f"note{datetime.now():%H%M%S}", fact)
    return f"Yaad rakh liya ✓ — \"{fact}\""


def _whoami(_m):
    from . import store
    store.seed_about()
    prof = store.memory_all().get("profile") or {}
    if not prof:
        return "(abhi kuch nahi jaanti — kaho 'learn ...' toh yaad rakh lungi)"
    return ("Tumhare baare me jo jaanti hoon 💜\n"
            + "\n".join(f"• {k}: {v}" for k, v in prof.items()))


def _switch_engine(m):
    from . import config
    a1 = (m.group(1) or "").lower()   # local | cloud
    a2 = (m.group(2) or "").lower()   # on | off | toggle
    if a2 == "toggle":
        on = config.local_mode() != "local"
    elif a2 in ("on", "off"):
        on = a2 == "on"
    else:
        on = a1 == "local"
    state = config.set_local_mode(on)
    return ("🦙 LOCAL mode ON — ab se free + private + offline AI!"
            if state == "local" else
            "☁️ CLOUD mode ON — ab se free cloud models se chalungi.")


def _ask_all(m):
    return tools.tool_ask_models((m.group(1) or "").strip())


def _update(_m):
    import os
    import shutil
    import subprocess
    kiki = shutil.which("kiki") or os.path.expanduser("~/.local/bin/kiki")
    log = os.path.expanduser("~/.kiki/update.log")
    os.makedirs(os.path.dirname(log), exist_ok=True)
    subprocess.Popen(["bash", "-lc", f"'{kiki}' update > '{log}' 2>&1"],
                     start_new_session=True)
    return ("⬆️ Kiki update shuru kar diya! ~1 min me latest version install + "
            "extension reload ho jayegi. Log: ~/.kiki/update.log")


def _local(_m):
    import os
    import shutil
    import subprocess
    kiki = shutil.which("kiki") or os.path.expanduser("~/.local/bin/kiki")
    log = os.path.expanduser("~/.kiki/local-setup.log")
    os.makedirs(os.path.dirname(log), exist_ok=True)
    subprocess.Popen(["bash", "-lc", f"'{kiki}' local setup > '{log}' 2>&1"],
                     start_new_session=True)
    return ("🦙 Local models setup shuru kar diya! (free + private + offline)\n"
            "Ollama + ek chhota model download hoga — ~2-3 min.\n"
            "Progress: `kiki local status` · Log: ~/.kiki/local-setup.log\n"
            "Ho jaane par main automatically local models se chalne lagungi.")


# (regex, handler, human label — the label doubles as documentation)
COMMANDS = [
    (re.compile(r"^(?:stop|ruk jao|cancel it|bas karo|roko|ruko)\s*[!.?]*$", re.I),
     _stop, "stop"),
    (re.compile(r"^(?:show )?(?:my )?(?:saved )?(?:tips|tip jar)\s*[!.?]*$", re.I),
     _tips, "tips"),
    (re.compile(r"^(?:show )?(?:my )?(?:usage|uses)\s*[!.?]*$", re.I),
     _usage, "usage"),
    (re.compile(r"^(?:show )?(?:my )?triggers\s*[!.?]*$", re.I),
     _triggers, "triggers"),
    (re.compile(r"^(?:make a )?backup(?: (?:my )?(?:data|memory))?\s*[!.?]*$", re.I),
     _backup, "backup"),
    (re.compile(r"^(?:show )?(?:my |the )?guidelines\s*[!.?]*$", re.I),
     _guidelines, "guidelines"),
    (re.compile(r"^(?:show )?(?:my )?(?:workflows|task series)\s*[!.?]*$", re.I),
     _workflows, "workflows"),
    (re.compile(r"^(?:help|kya (?:kar sakti|kar sakta) hai|what can you do)\s*[!.?]*$", re.I),
     _help, "help"),
    (re.compile(r"^(?:learn(?: this)?|yaad rakhlo?)\s*[:\-]?\s*(.+)$", re.I),
     _learn, "learn <fact>"),
    (re.compile(r"^(?:who am i|whoami|mere baare me (?:kya )?jaanti hai)\s*[!.?]*$", re.I),
     _whoami, "whoami"),
    (re.compile(r"^(?:(?:use |enable |setup )?local models?|local setup|use local)\s*[!.?]*$", re.I),
     _local, "local models"),
    (re.compile(r"^(?:(?:switch to |use )?(local|cloud)(?: mode| models?)?|local (on|off|toggle))\s*[!.?]*$", re.I),
     _switch_engine, "local on/off/toggle"),
    (re.compile(r"^(?:please\s+)?(?:update(?: kiki| yourself| your ?self)?|update karo|kiki update)\s*[!.?]*$", re.I),
     _update, "update"),
    (re.compile(r"^ask (?:all|every model|all models|models)\s*(?:[:\-] )?\s*(.+)$", re.I),
     _ask_all, "ask all <question>"),
    (re.compile(r"^(?:please\s+)?(?:can you\s+)?(?:open|launch|start)\s+(?:the\s+)?(?:app\s+)?(.+)$", re.I),
     _open_app, "open <app>"),
    (re.compile(r"^(?:open|kholo?|go to|visit)\s+(?:https?://)?([a-z0-9.-]+\.[a-z]{2,}(?:/\S*)?)\s*$", re.I),
     _open_url, "open <website>"),
    (re.compile(r"^(?:please\s+)?(?:take a )?(?:screenshot|screen shot|screen capture|screen shot lo)\s*[!.?]*$", re.I),
     _screenshot, "screenshot"),
    (re.compile(r"^(?:please\s+)?(?:what'?s on (?:my|the) screen|screen pe kya (?:hai|ho raha)|read (?:the )?screen|dekho screen)\b", re.I),
     _read_screen, "read screen"),
    (re.compile(r"^(?:please\s+)?(?:brief me|my day|daily brief(?:ing)?|aaj ka din|din kaisa hai?)\s*[!.?]*$", re.I),
     _brief, "brief"),
    (re.compile(r"^\s*remind me (?:in\s+)?(\d+)\s*(minutes?|mins?|hours?|hrs?)\s*(?:to|for|:)?\s*(.+)$", re.I),
     _remind, "remind me in 10 minutes to X"),
    (re.compile(r"^(?:speak|say|bolo|bol ke sunao)\s+(.+)$", re.I),
     _speak, "speak <text>"),
    (re.compile(r"^(?:close|band karo)\s+(?:this\s+|the\s+|current\s+)?window\s*[!.?]*$", re.I),
     _close_window, "close window"),
    (re.compile(r"^(?:minimize|minimise)\s+(?:this\s+|the\s+|current\s+)?window\s*[!.?]*$", re.I),
     _minimize_window, "minimize window"),
    (re.compile(r"^(?:please\s+)?(?:lock (?:the )?(?:screen|pc|laptop)|screen lock(?: karo)?)\s*[!.?]*$", re.I),
     _lock, "lock screen"),
    (re.compile(r"^(?:please\s+)?(?:what(?:'?s| is)? (?:the )?time(?: is it)?|what time is it|time\??|time kya (?:hai|ho raha hai)|samay kya hai|kitne baje (?:hain|ho rahe hain))\s*[!.?]*$", re.I),
     _time, "time"),
    (re.compile(r"^(?:please\s+)?(?:what(?:'?s| is)? (?:the |today'?s )?date(?: is it)?|what date is it|date kya hai|aaj (?:ki )?(?:date|tareekh))\s*[!.?]*$", re.I),
     _date, "date"),
]


def command_labels() -> list:
    return [label for _p, _h, label in COMMANDS]


_WF_DEPTH = 0


def _try_workflow(t: str):
    """Keyword-triggered task series (the phone's Routines): the user saves a
    list of steps under a keyword and sending just that keyword runs them all —
    in the background workspace, step by step, free when steps are commands."""
    global _WF_DEPTH
    from . import store
    wf = store.workflow_match(t)
    if wf is None or _WF_DEPTH >= 1:
        return None
    from . import brain
    steps = wf.get("steps") or []
    replies = []
    _WF_DEPTH += 1
    tools.bg_begin()
    try:
        for i, step in enumerate(steps, 1):
            tools.UI.push("step", f"🪄 {wf.get('keyword')} — step {i}/{len(steps)}: {step[:60]}")
            sub = _run_one(step)                     # fast, free path first
            if sub is None:
                sub = brain.chat(step)               # full engine + tools
            replies.append(f"Step {i}: {sub}")
            store.step_append(f"workflow {wf.get('keyword')} {i}/{len(steps)}",
                              (sub or "")[:120])
    finally:
        tools.bg_end()
        _WF_DEPTH -= 1
    done = f"🪄 Workflow '{wf.get('keyword')}' done — {len(steps)} steps!"
    return done + "\n" + "\n".join(replies)


def _run_one(t: str):
    t = (t or "").strip().rstrip("!.?").strip()
    if not t or len(t) > _MAX_LEN:
        return None
    for pattern, handler, _label in COMMANDS:
        m = pattern.match(t)
        if not m:
            continue
        reply = handler(m)
        if reply is not None:
            return reply
    return None


def try_command(text: str):
    """Run a built-in command if one matches — returns the reply, else None.

    Compound asks ("open X and screenshot") chain instantly when EVERY part
    is a built-in command. A bare workflow keyword runs its saved series.
    Anything else needs real thinking, so the AI model takes over."""
    t = (text or "").strip()
    if not t or len(t) > _MAX_LEN:
        return None
    if _COMPOUND.search(t):
        parts = [p for p in (p.strip() for p in _COMPOUND.split(t)) if p]
        if len(parts) < 2:
            return None
        replies = []
        for part in parts:
            reply = _run_one(part)
            if reply is None:
                return None          # one part needs the AI → whole thing goes to AI
            replies.append(reply)
        return "\n".join(replies)
    reply = _run_one(t)
    return reply if reply is not None else _try_workflow(t)
