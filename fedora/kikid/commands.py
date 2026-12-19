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
    if target.lower() in ("downloads", "documents", "pictures", "desktop",
                          "videos", "music", "home"):
        return None                                  # folders — _folder handles these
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
    now = datetime.now()
    when = (now + delta).strftime("%Y-%m-%d %H:%M")
    tz = now.astimezone().tzname() or "local"
    result = tools.dispatch("schedule_message", {"when": when, "text": what})
    if (result or "").startswith("FAILED"):
        return result
    # explicit zone + exact time (audit P0-6) — no vague "on the dot" promises
    return (f"⏰ Reminder stored & verified: '{what}' fires at {when} ({tz}). "
            "Delivery receipt (fired/delivered/failed) is kept in the activity log.")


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


# ---------------------------- instant laptop commands (free — any model can run these)
def _sh(cmd: str) -> str:
    import subprocess
    try:
        r = subprocess.run(cmd, shell=True, capture_output=True, text=True, timeout=6)
        return (r.stdout or "").strip()
    except Exception:
        return ""


def _volume(m):
    d = (m.group(1) if m.groups() else None) or "mute"
    d = d.lower()
    act = {"up": "5%+", "badhao": "5%+", "down": "5%-", "kam": "5%-",
           "kam karo": "5%-"}.get(d)
    if act:
        _sh(f"wpctl set-volume @DEFAULT_AUDIO_SINK@ {act} 2>/dev/null "
            f"|| amixer set Master {act} >/dev/null 2>&1")
        return "Volume badha diya 🔊" if "+" in act else "Volume kam kar diya 🔉"
    if d in ("full", "max"):
        _sh("wpctl set-volume @DEFAULT_AUDIO_SINK@ 1.0 2>/dev/null "
            "|| amixer set Master 100% >/dev/null 2>&1")
        return "Volume full 🔊"
    _sh("wpctl set-mute @DEFAULT_AUDIO_SINK@ toggle 2>/dev/null "
        "|| amixer set Master toggle >/dev/null 2>&1")
    return "Mute toggle kar diya 🔇"


def _brightness(m):
    d = (m.group(1) or "").lower()
    step = "+5%" if d in ("up", "badhao") else "5%-"
    _sh(f"brightnessctl set {step} 2>/dev/null")
    return "Brightness badha diya ☀️" if "+" in step else "Brightness kam kar diya 🌙"


def _media(m):
    v = (m.group(1) or "toggle").lower()
    cmd = {"play": "play", "resume": "play", "pause": "pause",
           "next": "next", "previous": "previous", "prev": "previous"
           }.get(v, "play-pause")
    _sh(f"playerctl {cmd} 2>/dev/null")
    return f"Media {v} ▶️"


def _dark(m):
    d = (m.group(1) or "toggle").lower()
    if d == "toggle":
        cur = _sh("gsettings get org.gnome.desktop.interface color-scheme")
        d = "off" if "dark" in cur else "on"
    if d == "on":
        _sh("gsettings set org.gnome.desktop.interface color-scheme prefer-dark")
        return "Dark mode ON 🌙"
    _sh("gsettings set org.gnome.desktop.interface color-scheme prefer-light")
    return "Light mode ON ☀️"


def _battery(_m):
    import glob
    for p in glob.glob("/sys/class/power_supply/BAT*/capacity"):
        try:
            with open(p) as fh:
                return f"🔋 Battery: {fh.read().strip()}%"
        except Exception:
            pass
    return "🔋 Battery nahi mili — mains power pe chal raha hai 🔌"


def _system(_m):
    import os
    load = " ".join(f"{x:.1f}" for x in os.getloadavg())
    mem = _sh("awk '/MemTotal|MemAvailable/{printf \"%s %d MB · \", $1, $2/1024}' /proc/meminfo")
    disk = _sh("df -h / | awk 'NR==2{print $3\"/\"$2\" (\"$5\" used)\"}'")
    return f"💻 CPU load: {load} · RAM: {mem}· Disk: {disk}"


def _calc(m):
    expr = (m.group(1) or "").strip().replace("^", "**").replace("x", "*") \
        .replace("×", "*").replace("÷", "/")
    if not re.fullmatch(r"[0-9+\-*/().% ]+", expr):
        return "FAILED: sirf numbers aur + - * / ( ) allowed"
    try:
        return f"🧮 {expr} = {eval(expr, {'__builtins__': {}}, {})}"
    except Exception:
        return "FAILED: expression samajh nahi aaya"


def _copy(m):
    import shlex
    text = (m.group(1) or "").strip()
    q = shlex.quote(text)
    _sh(f"printf %s {q} | wl-copy 2>/dev/null || printf %s {q} | xclip -selection clipboard 2>/dev/null")
    return f"📋 Copy kar diya: {text[:60]}"


def _paste(_m):
    out = _sh("wl-paste 2>/dev/null || xclip -selection clipboard -o 2>/dev/null")
    return f"📋 Clipboard: {out[:200]}" if out else "(clipboard khali hai)"


def _wifi(m):
    d = (m.group(1) or "").lower()
    on = d in ("on", "chalao")
    _sh(f"nmcli radio wifi {'on' if on else 'off'} 2>/dev/null")
    return f"📶 WiFi {'ON' if on else 'OFF'}"


def _bluetooth(m):
    d = (m.group(1) or "").lower()
    on = d in ("on", "chalao")
    _sh(f"bluetoothctl power {'on' if on else 'off'} 2>/dev/null")
    return f"🔵 Bluetooth {'ON' if on else 'OFF'}"


def _folder(m):
    name = (m.group(1) or "home").lower()
    path = {"downloads": "~/Downloads", "documents": "~/Documents",
            "pictures": "~/Pictures", "desktop": "~/Desktop", "videos": "~/Videos",
            "music": "~/Music", "home": "~"}.get(name, "~")
    _sh(f"xdg-open {path} >/dev/null 2>&1 &")
    return f"📁 Khol diya: {path}"


def _unload(_m):
    from . import config
    config._unload_local_model()
    return "🧹 Saare local models RAM se hata diye — ab Kiki halki chalegi."


def _search_web(m):
    q = (m.group(1) or "").strip()
    if q.lower() in ("history", "my files", "files", "ka files"):
        return None
    out = tools.dispatch("web_search", {"query": q})
    return f"🔍 Web search: {q}\n{out}"


def _github(m):
    kind = (m.group(1) or "status").lower()
    fn = {"status": "github_status", "repo": "github_repos", "repos": "github_repos",
          "pr": "github_prs", "prs": "github_prs", "issue": "github_issues",
          "issues": "github_issues", "notification": "github_notifications",
          "notifications": "github_notifications"}[kind]
    return tools.dispatch(fn, {})


def _focus(m):
    d = (m.group(1) or "toggle").lower()
    on = d in ("on", "chalao", "start")
    if d == "toggle":
        on = "false" in _sh("gsettings get org.gnome.desktop.notifications show-banners")
    _sh(f"gsettings set org.gnome.desktop.notifications show-banners "
        f"{'false' if on else 'true'} 2>/dev/null")
    return ("🧘 Focus mode ON — notifications chup, gehri mehnat ka time! 🤫"
            if on else "🔔 Notifications wapas ON — duniya se jud gaye!")


def _note(m):
    text = (m.group(1) or "").strip()
    from . import store
    store.notes_add(text)
    return f"📝 Note saved: {text[:80]}"


def _notes(_m):
    from . import store
    notes = store.notes_all()
    if not notes:
        return "(abhi koi notes nahi — 'note <text>' se add karo)"
    return "📝 Tumhari notes:\n" + "\n".join(f"• {str(n)[:110]}" for n in notes[-10:])


def _timer(m):
    import threading
    import time as _t
    n = int(m.group(1))
    unit = (m.group(2) or "minutes").lower()
    secs = n if unit.startswith(("second", "sec")) else (n * 3600 if unit.startswith("hour") else n * 60)
    if secs <= 0 or secs > 86400:
        return "FAILED: 1 second se 24 ghante ke beech timer lagao"
    label = f"{n} {unit}"

    def _ding():
        _t.sleep(secs)
        tools.UI.push("kiki", f"⏰ Timer done! {label} poore ho gaye — waapis aa jao!")

    threading.Thread(target=_ding, daemon=True).start()
    return f"⏰ Timer laga diya: {label} — time hote hi yaad dila dungi!"


def _doom(m):
    d = (m.group(1) if m.groups() else None) or "on"
    d = d.lower()
    from . import personas
    if d == "off":
        personas.activate("kiki")
        personas.set_theme("kiki")
        tools.UI.push("theme", "kiki")
        return "☁️ Doom ka uniform utaar diya — Kiki wapas, warm aur soft! 💜"
    if d == "soft":
        personas.activate("doom-soft")
        personas.set_theme("doom")
        tools.UI.push("theme", "doom")
        return ("⚔️ At Doom's command — quietly, my liege. "
                "*\"Latverian proverb: quiet iron still bends the world.\"*")
    personas.activate("doom")
    personas.set_theme("doom")
    tools.UI.push("theme", "doom")
    return ("⚔️ Kiki reports for duty — Doom's faithful assistant, my liege! "
            "*\"Latverian proverb: when Doom speaks, even the Wi-Fi obeys.\"*")


def _ironman(m):
    d = (m.group(1) if m.groups() else None) or "on"
    d = d.lower()
    from . import personas
    if d == "off":
        personas.activate("kiki")
        personas.set_theme("kiki")
        tools.UI.push("theme", "kiki")
        return "☁️ Stark mode off — Kiki wapas bestie mode! 💜"
    personas.activate("ironman")
    personas.set_theme("ironman")
    tools.UI.push("theme", "ironman")
    return ("🦾 Systems online, Boss! Kiki here — arc reactor stable, laptop's yours. "
            "Try not to miss the green one.")


def _revert(m):
    from . import personas
    personas.activate("kiki")
    personas.set_theme("kiki")
    tools.UI.push("theme", "kiki")
    return ("☁️ Bas, bahut drama! Kiki wapas — warm, soft, aur tumhari bestie. 💜 "
            "(Doom: 'doom mode on' · Stark: 'iron man mode on')")


def _theme(m):
    key = (m.group(1) or "kiki").lower().replace(" ", "")
    name = {"kiki": "kiki", "doom": "doom", "ironman": "ironman",
            "stark": "ironman", "jarvis": "ironman",
            "captain": "captain", "captainamerica": "captain", "cap": "captain",
            "thor": "thor",
            "spiderman": "spiderman", "spidey": "spiderman",
            "loki": "loki",
            "hulk": "hulk",
            "panther": "panther", "blackpanther": "panther", "wakanda": "panther",
            }.get(key, "kiki")
    from . import personas
    personas.set_theme(name)
    tools.UI.push("theme", name)
    label = {"kiki": "🩵 Kiki (soft cloud)", "doom": "🟢 DOOM (Latveria)",
             "ironman": "🔴 IRON MAN (Stark)", "captain": "🛡️ CAPTAIN AMERICA",
             "thor": "⚡ THOR", "spiderman": "🕸️ SPIDER-MAN", "loki": "🐍 LOKI",
             "hulk": "💚 HULK", "panther": "🐾 BLACK PANTHER"}[name]
    return (f"🎨 Theme changed: {label} — sirf design badla hai, "
            "Kiki ki nature wahi hai 😉")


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
    (re.compile(r"^(?:please\s+)?(?:volume|awaaz|sound)\s+(up|down|badhao|kam karo|kam|mute|unmute|full|max)\s*[!.?]*$", re.I),
     _volume, "volume"),
    (re.compile(r"^(?:please\s+)?(?:volume|awaaz)?\s*(?:mute|unmute)(?:\s+karo)?\s*[!.?]*$", re.I),
     _volume, "mute"),
    (re.compile(r"^(?:please\s+)?(?:brightness|roshni)\s+(up|down|badhao|kam karo|kam)\s*[!.?]*$", re.I),
     _brightness, "brightness"),
    (re.compile(r"^(?:please\s+)?(play|pause|resume|next|previous|prev)(?:\s+(?:song|music|media|gaana))?(?:\s+karo)?\s*[!.?]*$", re.I),
     _media, "media"),
    (re.compile(r"^(?:please\s+)?(?:dark|night|light)\s*mode\s*(on|off|toggle)?\s*[!.?]*$", re.I),
     _dark, "dark mode"),
    (re.compile(r"^(?:battery(?: status| charge)?|kitna charge hai|charge kitna hai)\s*[!.?]*$", re.I),
     _battery, "battery"),
    (re.compile(r"^(?:system status|laptop status|cpu ram|system kaisa hai)\s*[!.?]*$", re.I),
     _system, "system status"),
    (re.compile(r"^(?:calc(?:ulate)?|what is|kitna hota hai)\s*[:\-]?\s*([0-9+\-*/().^%x×÷ ]+?)\s*[?=!.]*$", re.I),
     _calc, "calc"),
    (re.compile(r"^copy\s+(.{1,200})$", re.I), _copy, "copy <text>"),
    (re.compile(r"^(?:paste|clipboard)\s*(?:karo|dikhao)?\s*[!.?]*$", re.I), _paste, "paste"),
    (re.compile(r"^(?:kaam|work)(?:\s+(?:karo|karna))?(?:\s+(?:sab|sara))?\s+(?:on\s+)?workspace\s*(\d+)(?:\s*(?:pe|par|me|on))?(?:\s+(?:karo|karna|please))*\s*[!.?]*$", re.I),
     lambda m: _workspace_set(m), "work on workspace N"),
    (re.compile(r"^(?:background\s+)?workspace\s*(\d+)(?:\s*(?:pe|par|me|on))?(?:\s+(?:karo|karna|please))*\s*[!.?]*$", re.I),
     lambda m: _workspace_set(m), "workspace N"),
    (re.compile(r"^(?:background\s+)?workspace\s+(auto|off|on)(?:\s+(?:karo|please))*\s*[!.?]*$", re.I),
     lambda m: _workspace(m), "workspace auto/off/on"),
    (re.compile(r"^(?:background\s+)?workspace\s*[!.?]*$", re.I),
     lambda m: _workspace(m), "workspace status"),
    (re.compile(r"^(?:my\s+)?keywords\s*[!.?]*$", re.I),
     lambda m: _keywords(m), "keywords"),
    (re.compile(r"^keyword\s+(?:delete|remove|rm)\s+(.+?)\s*[!.?]*$", re.I),
     lambda m: tools.tool_delete_workflow(m.group(1)), "keyword delete X"),
    (re.compile(r"^(?:why(?:\s+did\s+you\s+do\s+that(?:\s+to(?:\s+me)?)?)?|why)\s*[?.!]*$", re.I),
     lambda m: tools.tool_why(), "why did you do that"),
    (re.compile(r"^wifi\s+(on|off|band karo|chalao)\s*[!.?]*$", re.I), _wifi, "wifi on/off"),
    (re.compile(r"^bluetooth\s+(on|off|band karo|chalao)\s*[!.?]*$", re.I), _bluetooth, "bluetooth on/off"),
    (re.compile(r"^(?:open\s+)?(downloads|documents|pictures|desktop|videos|music|home)(?:\s+folder)?\s*[!.?]*$", re.I),
     _folder, "open folder"),
    (re.compile(r"^(?:please\s+)?(?:unload (?:models?|local models?)|free (?:the )?(?:ram|memory)|ram (?:free|kha rahi hai)|memory free)\s*[!.?]*$", re.I),
     _unload, "unload models"),
    (re.compile(r"^(?:please\s+)?(?:web\s+)?(?:search(?: the web)?|dhundo)\s+(?:for\s+)?(.{2,120})$", re.I),
     _search_web, "search <query>"),
    (re.compile(r"^(?:please\s+)?github\s+(status|repos?|prs?|issues?|notifications?)\s*[!.?]*$", re.I),
     _github, "github status/repos/prs/issues"),
    (re.compile(r"^(?:please\s+)?focus\s*mode\s*(on|off|toggle)?\s*[!.?]*$", re.I),
     _focus, "focus mode on/off"),
    (re.compile(r"^note\s+(.{1,300})$", re.I), _note, "note <text>"),
    (re.compile(r"^(?:my\s+)?notes?\s*[!.?]*$", re.I), _notes, "notes"),
    (re.compile(r"^(?:please\s+)?timer\s+(\d{1,5})\s*(seconds?|secs?|minutes?|mins?|hours?)?\s*[!.?]*$", re.I),
     _timer, "timer N minutes"),
    (re.compile(r"system override\s*[—\-]\s*persona:\s*doctor doom.*", re.I | re.S),
     _doom, "doom persona paste"),
    (re.compile(r"^(?:please\s+)?(?:hey\s+)?(?:kiki\s+)?(?:doom mode|doom persona|persona doom|switch to doom|activate doom)\s*(on|off|soft|full)?\s*[!.?]*$", re.I),
     _doom, "doom mode on/off"),
    (re.compile(r"^(?:please\s+)?(?:hey\s+)?(?:kiki\s+)?(?:(?:iron\s?man|ironman|jarvis|stark|friday)\s*mode|persona (?:iron\s?man|ironman|jarvis|stark)|switch to (?:iron\s?man|ironman|jarvis|stark))\s*(on|off)?\s*[!.?]*$", re.I),
     _ironman, "iron man mode on/off"),
    (re.compile(r"^(?:revert|back to kiki|enough doom|enough stark|enough iron ?man|wapas kiki|kiki wapas|doom mode off|iron ?man mode off)\s*[!.?]*$", re.I),
     _revert, "revert"),
    (re.compile(r"^(?:please\s+)?(?:change\s+|set\s+|switch\s+)?theme\s+(kiki|doom|iron\s?man|ironman|stark|jarvis)\s*[!.?]*$", re.I),
     _theme, "theme kiki/doom/iron man"),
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


def _run_step(step):
    """Execute one workflow step. Structured steps run 100% offline — no AI,
    no cloud, works even when every engine is down. Forms:
      {"app": "firefox"} {"url": "https://…"} {"path": "~/Documents"}
      {"cmd": "notify-send hi"} {"say": "text"}
      or a prefixed string: "open: X" / "run: Y" / "url: Z" / "path: P" / "say: S".
    Returns the result text, or None for a plain step (caller may use the AI)."""
    if isinstance(step, dict):
        if "app" in step:
            return _run_one(f"open {step['app']}") or f"Opened {step['app']}."
        if "url" in step:
            return _run_one(f"open {step['url']}") or f"Opened {step['url']}."
        if "path" in step:
            return _run_one(f"open {step['path']}") or f"Opened {step['path']}."
        if "cmd" in step:
            import subprocess as _sp
            try:
                r = _sp.run(str(step["cmd"]), shell=True, capture_output=True,
                            text=True, timeout=120)
                out = (r.stdout or r.stderr or "").strip()
                if r.returncode != 0:
                    return f"FAILED: exit {r.returncode} — {out[:120]}"
                return out or "done"
            except Exception as err:
                return f"FAILED: {err}"
        if "say" in step:
            return str(step["say"])
        return "FAILED: unknown step type (use app/url/path/cmd/say)"
    s = str(step).strip()
    low = s.lower()
    for pre, kind in (("open:", "app"), ("run:", "cmd"), ("url:", "url"),
                      ("path:", "path"), ("say:", "say"),
                      ("open ", "app"), ("run ", "cmd"), ("url ", "url"),
                      ("path ", "path"), ("say ", "say")):
        if low.startswith(pre):
            return _run_step({kind: s[len(pre):].strip()})
    return None            # plain step — caller tries the command table, then AI


def _workspace_set(m):
    n = int(m.group(1))
    from . import config
    cfg = config.load()
    cfg["bg_workspace"] = max(0, n - 1)      # user counts workspaces from 1
    config.save(cfg)
    cfg2 = config.load()
    cfg2["bg_workspace"] = max(0, n - 1)
    tools.UI.push("bgws", str(max(0, n - 1)))
    return (f"🌙 The place is set — mera background kaam ab workspace {n} pe hoga, "
            f"tumhare screen ke saamne nahi. (`workspace off` se band)")


def _workspace(m):
    d = (m.group(1) if m.groups() else None) or "status"
    d = d.lower()
    from . import config
    cfg = config.load()
    if d == "off":
        cfg["background_mode"] = False
        config.save(cfg)
        tools.UI.push("bgws", "-2")
        return "🌙 Background mode OFF — ab sab kuch tumhare current screen pe khulega."
    if d == "on" or d == "auto":
        cfg["background_mode"] = True
        if d == "auto":
            cfg["bg_workspace"] = -1
            tools.UI.push("bgws", "-1")
        config.save(cfg)
        return ("🌙 Background mode ON — mera kaam inactive workspace me hoga "
                + ("(auto place)." if d == "auto" else "."))
    n = cfg.get("bg_workspace", -1)
    place = f"workspace {n + 1}" if n >= 0 else "auto (alag inactive workspace)"
    on = cfg.get("background_mode", True)
    return f"🌙 Background mode: {'ON' if on else 'OFF'} — place: {place}."


def _keywords(_m):
    items = _run_one("workflows")
    return items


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
            tools.UI.push("step", f"🪄 {wf.get('keyword')} — step {i}/{len(steps)}: {str(step)[:60]}")
            sub = _run_step(step)              # structured step: 100% offline
            if sub is None:
                sub = _run_one(str(step))      # built-in command: instant & free
            if sub is None:
                from . import brain
                sub = brain.chat(str(step))    # AI fallback (plain steps only)
            ok = not str(sub).startswith(("FAILED", "STOPPED"))
            replies.append(f"{'✅' if ok else '❌'} Step {i}: {sub}")
            store.step_append(f"workflow {wf.get('keyword')} {i}/{len(steps)}",
                              (sub or "")[:120])
            if not ok:
                replies.append(f"🛑 stopped at step {i} — remaining steps skipped (audit: a failed step stops the run)")
                break
    finally:
        tools.bg_end()
        _WF_DEPTH -= 1
    store.workflow_tested(wf.get("keyword"))      # last_tested_at = now (audit P0-7)
    done = f"🪄 Workflow '{wf.get('keyword')}' finished — {len(replies)}/{len(steps)} steps."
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
    if re.search(r"system override\s*[—\-]\s*persona:\s*doctor doom", t, re.I):
        return _doom(re.match(r"system override", t, re.I))   # persona paste — always on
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
