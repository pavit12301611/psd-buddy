"""Kiki's tools — the laptop-control + personal-assistant toolset exposed to
the brain as OpenAI-style function calls. Mirrors the phone's MCP tools."""
import json
import os
import re
import shlex
import subprocess
from datetime import date, datetime, timedelta
from pathlib import Path

from . import cal, shell, speech, store

WORKSPACE = Path(os.environ.get("KIKI_WORKSPACE", Path.home() / "Kiki"))


class UI:
    """How Kiki talks to the user outside chat. Wired up by bus.py (extension)
    or the CLI fallback."""
    notify = staticmethod(lambda title, body: None)
    confirm = staticmethod(lambda message: True)      # -> bool
    ask = staticmethod(lambda question, options: options[0] if options else "")
    push = staticmethod(lambda role, text: None)
    set_state = staticmethod(lambda state: None)
    route_bg = staticmethod(lambda pid, app="": None)


# ------------------------------------------------- background-workspace context
# While True, window-spawning launches are routed to the inactive "Kiki BG"
# workspace (workflow steps, auto-triggers) — the user's screen stays untouched.
_BG = {"on": False}


def bg_begin() -> None:
    _BG["on"] = True


def bg_end() -> None:
    _BG["on"] = False


def _route_bg(pid=0, app=""):
    try:
        from . import config
        if _BG["on"] and config.load().get("background_mode", True):
            UI.route_bg(pid or 0, app or "")
    except Exception:
        pass


# ---------------------------------------------------- cancel & stop (mobile parity)
# Any request can be stopped mid-flight (⏹ button, `kiki stop`, "ruk jao"):
# running processes die at once and the brain loop unwinds politely.
_CANCELLED = {"on": False}
_ACTIVE_PROCS: list = []


def _kill(proc) -> None:
    import signal
    import time as _time
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(os.getpgid(proc.pid), sig)
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass
        for _ in range(8):
            if proc.poll() is not None:
                return
            _time.sleep(0.05)


def request_cancel() -> None:
    """Stop everything that is running right now."""
    _CANCELLED["on"] = True
    for proc in list(_ACTIVE_PROCS):
        _kill(proc)


def clear_cancel() -> None:
    _CANCELLED["on"] = False


def cancelled() -> bool:
    return _CANCELLED["on"]


def _run_tracked(cmd, timeout: int, cwd: str, shell: bool = False):
    """A cancellable subprocess (own process group — stop kills the tree)."""
    try:
        os.makedirs(cwd, exist_ok=True)
    except OSError:
        cwd = None
    proc = subprocess.Popen(cmd, shell=shell, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, text=True,
                            cwd=cwd, start_new_session=True)
    _ACTIVE_PROCS.append(proc)
    _route_bg(proc.pid)
    try:
        out, err = proc.communicate(timeout=timeout)
        return proc.returncode, out, err
    except subprocess.TimeoutExpired:
        _kill(proc)
        raise
    finally:
        if proc in _ACTIVE_PROCS:
            _ACTIVE_PROCS.remove(proc)


# ---------------------------------------------------------- step log (StepLog parity)
def describe_tool(name: str, args: dict) -> str:
    """One human line per action — what the phone's StepLog shows mid-run."""
    a = args or {}
    try:
        if name == "open_app": return f"opening {a.get('app', 'the app')}"
        if name == "open_url": return f"opening {a.get('url', 'a website')}"
        if name == "run_command": return f"running: {str(a.get('command', ''))[:70]}"
        if name == "opencode_run": return f"asking OpenCode: {str(a.get('prompt', ''))[:70]}"
        if name == "read_screen": return "looking at your screen"
        if name == "screenshot": return "taking a screenshot"
        if name == "windows": return "listing open windows"
        if name == "focus_window": return f"focusing window {a.get('window_id', '')}"
        if name == "close_window": return f"closing window {a.get('window_id', '')}"
        if name == "minimize_window": return f"minimizing window {a.get('window_id', '')}"
        if name == "maximize_window": return f"maximizing window {a.get('window_id', '')}"
        if name == "type_text": return f"typing: {str(a.get('text', ''))[:40]}"
        if name == "press_key": return f"pressing {a.get('key', 'a key')}"
        if name == "hotkey": return f"pressing {'+'.join(a.get('keys') or [])}"
        if name == "click": return f"clicking {a.get('button', 'left')}"
        if name == "scroll": return f"scrolling {a.get('direction', 'down')}"
        if name == "use_command": return f"quick command: {a.get('command', '')}"
        if name == "create_tool": return f"saving my own tool '{a.get('name', '')}'"
        if name == "daily_briefing": return "checking your day"
        if name == "calendar_events": return "checking your calendar"
        if name == "kiki_tasks": return "managing your tasks"
        if name == "speak_aloud": return "speaking out loud"
        if name == "notify": return f"notifying: {a.get('title', '')}"
        if name == "list_dir": return f"listing {a.get('path', '~')}"
        if name == "read_file": return f"reading {a.get('path', '')}"
        if name == "write_file": return f"writing {a.get('path', '')}"
    except Exception:
        pass
    return name


# ------------------------------------------------------------------ schema
SPECS = [
    ("ask_models", "Poll EVERY connected model (local + cloud) with the same question and show each answer side by side — the whole fleet answers.",
     {"type": "object", "properties": {
         "question": {"type": "string", "description": "The question to ask all models"}},
      "required": ["question"]}),
    ("click_button", "Click a real button/element by its text in the focused window — e.g. click_button 'Save'. More reliable than raw coordinates; pair with screen_state to verify.",
     {"type": "object", "properties": {
         "label": {"type": "string", "description": "The button/element text to find and click"},
         "app": {"type": "string", "description": "Optional app/window name to look in"}},
      "required": ["label"]}),
    ("screen_state", "See everything at once: open windows + the focused window's numbered controls. This is the SEE step of the see→act→verify loop.",
     {"type": "object", "properties": {
         "app": {"type": "string", "description": "Optional app/window name to inspect"}},
      "required": []}),
    ("create_workflow", "Save a task series under a keyword (the phone's Routines): sending just the keyword runs every step in order. Use save_keyword instead — same thing, clearer name.",
     {"type": "object", "properties": {
         "keyword": {"type": "string", "description": "Trigger word, e.g. 'morning'"},
         "steps": {"type": "array", "items": {"type": "string"},
                   "description": "Ordered steps, each a short instruction"}},
      "required": ["keyword", "steps"]}),
    ("save_keyword", "Save an OFFLINE keyword macro: when the user types just this keyword, its steps run instantly with NO AI and NO cloud — it works even when every engine is down. Use this whenever the user wants a saved shortcut/routine ('save this as X', 'make a keyword for this'). Steps: prefer OFFLINE forms so they always work: 'open <app>', 'run <shell command>', 'open <url>', 'open <folder/file path>', 'say <text>'. Plain steps are allowed too but may need AI.",
     {"type": "object", "properties": {
         "keyword": {"type": "string", "description": "Trigger word the user will type, e.g. 'morning' or 'kaam shuru'"},
         "steps": {"type": "array", "items": {"type": "string"},
                   "description": "Ordered steps: 'open firefox', 'run notify-send hi', 'open https://…', 'open ~/Documents', 'say done'"},
         "description": {"type": "string", "description": "what this keyword does (one line)"}},
      "required": ["keyword", "steps"]}),
    ("list_keywords", "List saved offline keyword macros (and their steps).",
     {"type": "object", "properties": {}, "required": []}),
    ("delete_keyword", "Delete a saved keyword macro by its keyword.",
     {"type": "object", "properties": {
         "keyword": {"type": "string"}}, "required": ["keyword"]}),
    ("list_workflows", "List saved task series (workflows).",
     {"type": "object", "properties": {}, "required": []}),
    ("delete_workflow", "Delete a workflow by its keyword.",
     {"type": "object", "properties": {
         "keyword": {"type": "string"}}, "required": ["keyword"]}),
    ("add_guideline", "Add a standing guideline — a rule Kiki follows in every task.",
     {"type": "object", "properties": {
         "text": {"type": "string"}}, "required": ["text"]}),
    ("list_guidelines", "List the standing guidelines Kiki follows.",
     {"type": "object", "properties": {}, "required": []}),
    ("delete_guideline", "Remove a guideline by its id (e.g. g03).",
     {"type": "object", "properties": {
         "id": {"type": "string"}}, "required": ["id"]}),
    ("usage_stats", "Show Kiki usage for recent days: messages and tool-call counts (the phone's Usage gauge).",
     {"type": "object", "properties": {
         "days": {"type": "integer", "description": "How many recent days (default 7)"}},
      "required": []}),
    ("list_tips", "Review every tip the user saved (the phone's Tips jar).",
     {"type": "object", "properties": {}, "required": []}),
    ("create_trigger", "Set an automation: when <when> happens, do <action> (the phone's Triggers). when is 'app:firefox' (when the app opens), 'time:18:30' (daily) or 'file:/path' (when the file changes).",
     {"type": "object", "properties": {
         "when": {"type": "string", "description": "app:<name> | time:HH:MM | file:<path>"},
         "action": {"type": "string", "description": "What Kiki should do when it fires"}},
      "required": ["when", "action"]}),
    ("list_triggers", "List all automations (triggers).",
     {"type": "object", "properties": {}, "required": []}),
    ("delete_trigger", "Delete a trigger by its id.",
     {"type": "object", "properties": {
         "id": {"type": "string", "description": "Trigger id, e.g. 't001'"}},
      "required": ["id"]}),
    ("backup_memory", "Back up everything Kiki knows (memory, tasks, habits, routines, tips, triggers) into a JSON file (the phone's Backup).",
     {"type": "object", "properties": {}, "required": []}),
    ("search_history", "Search the chat history for a phrase (the phone's Search).",
     {"type": "object", "properties": {
         "query": {"type": "string", "description": "Phrase to find"}},
      "required": ["query"]}),
    ("read_screen", "See what's on the laptop right now: the focused app/window and all open windows with titles. Call this first when the user's request refers to what's on screen or their current work.",
     {"type": "object", "properties": {}, "required": []}),
    ("screenshot", "Capture a picture of the desktop (or the focused window). Use for anything visual the window titles can't tell you.",
     {"type": "object", "properties": {
         "window": {"type": "boolean", "description": "Capture only the focused window"}},
      "required": []}),
    ("windows", "List all open windows with ids, apps and titles.",
     {"type": "object", "properties": {}, "required": []}),
    ("focus_window", "Raise and focus a window by its id from windows/read_screen.",
     {"type": "object", "properties": {
         "window_id": {"type": "string", "description": "Window id, e.g. '42'"}},
      "required": ["window_id"]}),
    ("close_window", "Close a window by its id. Confirm with the user first if it may hold unsaved work.",
     {"type": "object", "properties": {
         "window_id": {"type": "string"}},
      "required": ["window_id"]}),
    ("minimize_window", "Minimize a window by its id.",
     {"type": "object", "properties": {"window_id": {"type": "string"}}, "required": ["window_id"]}),
    ("maximize_window", "Maximize a window by its id.",
     {"type": "object", "properties": {"window_id": {"type": "string"}}, "required": ["window_id"]}),
    ("open_app", "Launch any installed app by fuzzy name ('firefox', 'spotify', 'files', 'vs code'). This is how you open programs — NEVER search the filesystem for apps or tell the user an app is missing before trying this.",
     {"type": "object", "properties": {
         "app": {"type": "string", "description": "App name or id"}},
      "required": ["app"]}),
    ("list_apps", "List launchable applications installed on this laptop (names and ids).",
     {"type": "object", "properties": {}, "required": []}),
    ("ui_tree", "See the interactive controls inside a window — buttons, links and text fields with [n] numbers. Use after open_url/open_app to find what to click (e.g. a site's search box, a video link).",
     {"type": "object", "properties": {
         "app": {"type": "string", "description": "optional app/window name; default is the focused window"}},
      "required": []}),
    ("ui_click", "Click/activate a control from ui_tree by its [n] number (buttons, links, tabs, list items).",
     {"type": "object", "properties": {
         "node": {"type": "string", "description": "the [n] number shown by ui_tree"}},
      "required": ["node"]}),
    ("ui_type", "Type into a text field from ui_tree (pass its [n] number) or the focused field. Replaces the field's current content.",
     {"type": "object", "properties": {
         "text": {"type": "string"},
         "node": {"type": "string", "description": "optional [n] number from ui_tree"}},
      "required": ["text"]}),
    ("type_text", "Type text with the keyboard into the focused window/field. Focus the window first with focus_window.",
     {"type": "object", "properties": {
         "text": {"type": "string"}},
      "required": ["text"]}),
    ("press_key", "Press one key: enter, tab, esc, backspace, space, up, down, f1..f12 etc.",
     {"type": "object", "properties": {
         "key": {"type": "string"}},
      "required": ["key"]}),
    ("hotkey", "Press a key combination like ctrl+s or super+a. Give each part separately.",
     {"type": "object", "properties": {
         "keys": {"type": "array", "items": {"type": "string"},
                  "description": "e.g. ['ctrl','s']"}},
      "required": ["keys"]}),
    ("click", "Click the mouse: left/right/middle button, optionally at coordinates.",
     {"type": "object", "properties": {
         "button": {"type": "string", "enum": ["left", "right", "middle"]},
         "x": {"type": "integer"}, "y": {"type": "integer"}},
      "required": []}),
    ("scroll", "Scroll the page/list up, down, left or right.",
     {"type": "object", "properties": {
         "direction": {"type": "string", "enum": ["up", "down", "left", "right"]}},
      "required": ["direction"]}),
    ("copy_text", "Put text on the clipboard so the user can paste it anywhere.",
     {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]}),
    ("paste_text", "Read what is currently on the clipboard.",
     {"type": "object", "properties": {}, "required": []}),
    ("open_url", "Open a link in the default browser.",
     {"type": "object", "properties": {"url": {"type": "string"}}, "required": ["url"]}),
    ("run_command", "Run a shell command on the laptop and return its output. Use for real work the other tools can't do; confirm destructive commands first.",
     {"type": "object", "properties": {
         "command": {"type": "string"},
         "timeout": {"type": "integer", "description": "Seconds, default 60"}},
      "required": ["command"]}),
    ("list_dir", "List files in a folder (default: home).",
     {"type": "object", "properties": {
         "path": {"type": "string", "description": "Folder path, ~ works"}},
      "required": []}),
    ("read_file", "Read a text file from the laptop.",
     {"type": "object", "properties": {
         "path": {"type": "string"},
         "max_lines": {"type": "integer"}},
      "required": ["path"]}),
    ("write_file", "Write (create or overwrite) a text file. Confirm with the user before overwriting existing files.",
     {"type": "object", "properties": {
         "path": {"type": "string"}, "content": {"type": "string"}},
      "required": ["path", "content"]}),
    ("search_files", "Search file names under a folder (case-insensitive substring match).",
     {"type": "object", "properties": {
         "query": {"type": "string"}, "path": {"type": "string"}},
      "required": ["query"]}),
    ("opencode_run", "Delegate a bigger coding/agent task to OpenCode (the same engine the phone Kiki uses) running inside ~/Kiki: it plans, writes code and runs commands there. Use for real coding projects or multi-step technical work.",
     {"type": "object", "properties": {
         "prompt": {"type": "string", "description": "The full task for OpenCode"},
         "timeout": {"type": "integer", "description": "Seconds, default 600"}},
      "required": ["prompt"]}),
    ("use_command", "Run one of Kiki's built-in instant commands by phrase — deterministic, zero tokens, works every time. Phrases: 'open <app/website>', 'open downloads', 'screenshot', 'read screen', 'brief', 'remind me in 10 minutes to X', 'speak <text>', 'close/minimize window', 'lock screen', 'time', 'date', 'volume up/down/mute', 'brightness up/down', 'play/pause/next/previous', 'dark mode on/off', 'battery', 'system status', 'calc 5*2', 'copy <text>', 'paste', 'wifi on/off', 'bluetooth on/off', 'search X', 'github status/repos/prs/issues/notifications', 'focus mode on/off', 'note X', 'notes', 'timer N minutes', 'tips', 'usage', 'triggers', 'backup', 'guidelines', 'workflows', 'keywords', 'workspace N', 'workspace off/on/auto', 'why did you do that', 'stop', 'help'. PREFER this over long tool chains when one fits — faster and saves tokens.",
     {"type": "object", "properties": {
         "command": {"type": "string", "description": "the command phrase, e.g. 'open firefox'"}},
      "required": ["command"]}),
    ("create_tool", "Create (or update) your own permanent tool — a saved command macro. Once created it joins your tool list forever and you can call it like any built-in tool. Use whenever you'd otherwise repeat the same steps. Command runs in ~/Kiki; {placeholders} are filled from args.",
     {"type": "object", "properties": {
         "name": {"type": "string", "description": "lowercase letters, digits, underscores"},
         "description": {"type": "string", "description": "when to use this tool"},
         "command": {"type": "string", "description": "shell command with {arg} placeholders"},
         "args": {"type": "array", "items": {"type": "string"}, "description": "argument names"}},
      "required": ["name", "description", "command"]}),
    ("daily_briefing", "Instant 'my day' briefing: upcoming calendar events, conflicts, open tasks, habit streaks, scheduled routines and what's open on screen.",
     {"type": "object", "properties": {}, "required": []}),
    ("calendar_events", "List calendar events in a time window (default today & tomorrow).",
     {"type": "object", "properties": {
         "days": {"type": "integer", "description": "How many days ahead, default 2"}},
      "required": []}),
    ("manage_calendar_event", "Create or delete a calendar event (checks conflicts first).",
     {"type": "object", "properties": {
         "action": {"type": "string", "enum": ["create", "delete"]},
         "title": {"type": "string"},
         "start": {"type": "string", "description": "ISO datetime 'YYYY-MM-DD HH:MM'"},
         "end": {"type": "string", "description": "ISO datetime"},
         "location": {"type": "string"},
         "event_id": {"type": "string", "description": "For delete"}},
      "required": ["action"]}),
    ("kiki_tasks", "Manage personal tasks: add, list, complete, reopen, delete.",
     {"type": "object", "properties": {
         "action": {"type": "string", "enum": ["add", "list", "complete", "reopen", "delete"]},
         "text": {"type": "string"},
         "priority": {"type": "string", "enum": ["low", "normal", "high"]},
         "due": {"type": "string", "description": "e.g. '2026-12-12' or 'friday'"},
         "id": {"type": "string", "description": "For complete/reopen/delete"}},
      "required": ["action"]}),
    ("kiki_habits", "Track daily habits & streaks: list, add, checkin.",
     {"type": "object", "properties": {
         "action": {"type": "string", "enum": ["list", "add", "checkin"]},
         "name": {"type": "string"}},
      "required": ["action"]}),
    ("kiki_memory", "Remember or forget facts about the user: category (profile/people/work/preferences/goals), key, value.",
     {"type": "object", "properties": {
         "action": {"type": "string", "enum": ["remember", "forget", "list"]},
         "category": {"type": "string"}, "key": {"type": "string"}, "value": {"type": "string"}},
      "required": ["action"]}),
    ("set_recurring_routine", "Set a recurring check-in: label, time HH:MM, days (daily/weekdays/mon,wed,...), and what Kiki should do when it fires.",
     {"type": "object", "properties": {
         "label": {"type": "string"}, "time": {"type": "string"},
         "days": {"type": "string"}, "prompt": {"type": "string"},
         "enabled": {"type": "boolean"}},
      "required": ["label", "time", "days", "prompt"]}),
    ("schedule_message", "Schedule a one-off follow-up message for later (ISO datetime 'YYYY-MM-DD HH:MM').",
     {"type": "object", "properties": {
         "when": {"type": "string"}, "text": {"type": "string"}},
      "required": ["when", "text"]}),
    ("web_search", "Search the web (free, no key) and get top results with titles, URLs and snippets. Use for anything real-time or factual: news, weather, prices, docs, sports, who/what/when/where — or when the user says 'search for X'.",
     {"type": "object", "properties": {"query": {"type": "string"}}, "required": ["query"]}),
    ("github_status", "GitHub dashboard in one shot: who am I, unread notifications, PR review requests. Use when the user starts work, asks 'kya chal raha hai GitHub pe', or wants a dev digest.",
     {"type": "object", "properties": {}}),
    ("github_repos", "List the user's GitHub repos (name, stars, language, last push).",
     {"type": "object", "properties": {}}),
    ("github_notifications", "Show the user's unread GitHub notifications.",
     {"type": "object", "properties": {}}),
    ("github_prs", "List the user's open GitHub pull requests + review requests.",
     {"type": "object", "properties": {}}),
    ("github_issues", "List GitHub issues assigned to the user (open).",
     {"type": "object", "properties": {}}),
    ("github_create_repo", "Create a new GitHub repository (use `confirm` first — it creates something real).",
     {"type": "object", "properties": {
         "name": {"type": "string"}, "private": {"type": "string", "description": "true or false"},
         "description": {"type": "string"}}, "required": ["name"]}),
    ("github_push", "Ship a local folder to GitHub: git init + commit + create repo + push (use `confirm` first).",
     {"type": "object", "properties": {
         "path": {"type": "string", "description": "folder path, e.g. ~/Projects/site"},
         "repo_name": {"type": "string"}, "private": {"type": "string"}}, "required": ["path", "repo_name"]}),
    ("speak_aloud", "Speak a short line to the user out loud (no emojis).",
     {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]}),
    ("notify", "Show a desktop notification: short status update during multi-step work.",
     {"type": "object", "properties": {
         "title": {"type": "string"}, "body": {"type": "string"}},
      "required": ["title", "body"]}),
    ("confirm", "Ask the user to approve a specific action BEFORE doing it (sending, deleting, paying, important settings). Only proceed after APPROVED.",
     {"type": "object", "properties": {
         "message": {"type": "string", "description": "Exact wording of what you will do"}},
      "required": ["message"]}),
    ("ask", "Ask the user a multiple-choice question (2-4 crisp options).",
     {"type": "object", "properties": {
         "question": {"type": "string"},
         "options": {"type": "array", "items": {"type": "string"}}},
      "required": ["question", "options"]}),
    ("save_tip", "Save a short factual tip about an app or website quirk to Kiki's tip jar (never personal data).",
     {"type": "object", "properties": {
         "topic": {"type": "string"}, "tip": {"type": "string"}},
      "required": ["topic", "tip"]}),
]


def tool_schemas() -> list:
    schemas = [{"type": "function",
                "function": {"name": name, "description": desc, "parameters": params}}
               for name, desc, params in SPECS]
    known = {s["function"]["name"] for s in schemas}
    for item in _load_custom():
        if item.get("name") in known:
            continue
        props = {a: {"type": "string"} for a in item.get("args", [])}
        schemas.append({"type": "function", "function": {
            "name": item["name"],
            "description": (item.get("description") or "") + " (your own saved tool)",
            "parameters": {"type": "object", "properties": props,
                           "required": list(props)}}})
    return schemas


# ------------------------------------------------- custom tools (create_tool)
# The model's own saved tools — persisted so it can use them constantly.
_CUSTOM_PATH = os.path.join(
    os.environ.get("KIKI_HOME", os.path.expanduser("~/.kiki")), "custom_tools.json")


def _load_custom() -> list:
    try:
        with open(_CUSTOM_PATH, encoding="utf-8") as fh:
            data = json.load(fh)
        return [d for d in data if d.get("name") and d.get("command")]
    except Exception:
        return []


def _save_custom(items: list) -> None:
    os.makedirs(os.path.dirname(_CUSTOM_PATH), exist_ok=True)
    with open(_CUSTOM_PATH, "w", encoding="utf-8") as fh:
        json.dump(items, fh, indent=2)


# ------------------------------------------------------------------ dispatch
def dispatch(name: str, args: dict | None = None) -> str:
    args = args or {}
    if _CANCELLED["on"]:
        return "STOPPED: the user cancelled everything — stop working and end politely."
    handler = globals().get("tool_" + name)
    import time as _t
    t0 = _t.time()
    try:
        store.usage_add("tool", name)
        out = str(handler(**args)) if handler else str(_run_custom(name, args or {}))
        store.action_log_add(name, args, out, _t.time() - t0)   # P1-3: why did you do that?
        return out
    except TypeError as err:
        out = f"FAILED: bad arguments for {name}: {err}"
    except Exception as err:
        out = f"FAILED: {err}"
    store.action_log_add(name, args, out, _t.time() - t0)
    return out


def _run_custom(name: str, args: dict) -> str:
    for item in _load_custom():
        if item["name"] != name:
            continue
        command = item["command"]
        for key, value in args.items():
            command = command.replace("{" + str(key) + "}", str(value))
        if re.search(r"\{[a-z0-9_]+\}", command):
            return f"FAILED: {name} needs more arguments — fill all {{placeholders}}"
        return tool_run_command(command)      # same safety + confirm rules
    return f"FAILED: unknown tool {name}"


# ------------------------------------------------------------------ laptop
def tool_read_screen() -> str:
    return shell.read_screen_text()


def tool_screenshot(window: bool = False) -> str:
    path = shell.screenshot(window=window)
    return (f"Screenshot saved to {path}. Use read_file? No — describe it to the user via "
            f"the attached path; the user can open it too.") if not path.startswith("FAILED") else path


def tool_windows() -> str:
    wins = shell.windows()
    if not wins and not shell.shell_available():
        return ("FAILED: GNOME Shell extension unreachable (org.kiki.Shell) — the window "
                "list would be incomplete (Wayland windows invisible). Fix: gnome-extensions "
                "enable kiki@buddy.assistant, then restart the session (logout/login).")
    return json.dumps(wins, indent=2)


def tool_focus_window(window_id: str) -> str:
    ok = shell.focus_window(window_id)
    if not ok:
        return (f"FAILED: could not focus window {window_id} "
                "(unknown id — call windows first for the current ids)")
    fg = shell.foreground()                       # verify, don't assume (audit P0-2)
    if fg and str(fg.get("id")) == str(window_id):
        return f"VERIFIED focused: {fg.get('title') or fg.get('app') or window_id}"
    return (f"focus_window({window_id}) returned ok but the focused window is "
            f"'{(fg or {}).get('title') or (fg or {}).get('app') or '?'}' — "
            "focus may have raced with the app; retry once if it matters")


def tool_close_window(window_id: str) -> str:
    return f"Closed window {window_id}." if shell.close_window(window_id) else \
        f"FAILED: could not close window {window_id}"


def tool_minimize_window(window_id: str) -> str:
    return f"Minimized window {window_id}." if shell.minimize_window(window_id) else \
        f"FAILED: could not minimize window {window_id}"


def tool_maximize_window(window_id: str) -> str:
    return f"Maximized window {window_id}." if shell.maximize_window(window_id) else \
        f"FAILED: could not maximize window {window_id}"


def tool_open_app(app: str) -> str:
    apps = shell.list_apps()
    match = next((a for a in apps if a.lower() == app.lower()
                  or app.lower() in a.lower()), app)
    ok = shell.open_app(match)
    if not ok:
        return f"FAILED: could not open {app}"
    _route_bg(0, match)          # BG workspace for workflow/trigger launches
    # "launched" means VERIFIED (audit P0-4): poll for its window up to 8s
    import time as _t
    needle = match.lower().removesuffix(".desktop").split("/")[-1][:12]
    for _ in range(16):
        _t.sleep(0.5)
        try:
            for w in shell.windows():
                label = f"{w.get('app', '')} {w.get('title', '')}".lower()
                if needle and needle in label:
                    return f"VERIFIED: {match} launched — window '{w.get('title') or w.get('app')}' is up."
        except Exception:
            break
    return (f"Launched {match} — attempted, window not yet seen in 8s "
            "(app may still be starting, or runs without a window)")


def tool_list_apps() -> str:
    apps = shell.list_apps()
    return "\n".join(apps) if apps else "(no apps found)"


def tool_type_text(text: str) -> str:
    return shell.type_text(text)


def tool_press_key(key: str) -> str:
    return shell.press_key(key)


def tool_hotkey(keys: list) -> str:
    return shell.hotkey(*keys)


def tool_click(button: str = "left", x: int | None = None, y: int | None = None) -> str:
    return shell.click(button, x, y)


def tool_scroll(direction: str) -> str:
    return shell.scroll(direction)


def tool_copy_text(text: str) -> str:
    return shell.copy_text(text)


def tool_paste_text() -> str:
    return shell.paste_text() or "(clipboard empty)"


def tool_open_url(url: str) -> str:
    return f"Opened {url} in the browser." if shell.open_url(url) else f"FAILED: could not open {url}"


def tool_ui_tree(app: str = "") -> str:
    return shell.ui_tree(app)


def tool_ui_click(node: str) -> str:
    return shell.ui_click(node)


def tool_ui_type(text: str, node: str = "") -> str:
    return shell.ui_type(text, node)


def tool_run_command(command: str, timeout: int = 60) -> str:
    dangerous = any(tok in command for tok in ("rm ", "mkfs", "dd ", "> /dev/", "shutdown",
                                               "reboot", "kill ", "pkill", "chmod -R", ":(){"))
    if dangerous and not UI.confirm(f"Run this shell command?\n\n{command}"):
        return "User did NOT approve this command. Do not run it."
    UI.set_state("working")
    try:
        code, out_s, err_s = _run_tracked(command, timeout, str(WORKSPACE), shell=True)
        if _CANCELLED["on"]:
            return "STOPPED: the user cancelled this command."
        out = (out_s or "")[-6000:]
        err = (err_s or "")[-2000:]
        return f"exit code {code}\n{out}" + (f"\nstderr:\n{err}" if err else "")
    except subprocess.TimeoutExpired:
        return f"FAILED: command timed out after {timeout}s"


def tool_opencode_run(prompt: str, timeout: int = 600) -> str:
    """Run one OpenCode agent job in ~/Kiki — the phone's buddy-run, mirrored."""
    script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "opencode-run.sh")
    UI.set_state("working")
    try:
        code, out_s, err_s = _run_tracked(["bash", script, "run", prompt],
                                          timeout, str(WORKSPACE))
        if code == 3:
            return ("FAILED: OpenCode is not installed — re-run fedora/install.sh "
                    "(it auto-installs OpenCode) or get it from https://opencode.ai")
        if _CANCELLED["on"]:
            return "STOPPED: the user cancelled the OpenCode job."
        out = (out_s or "").strip()
        return out[-8000:] if out else ((err_s or "").strip()[-2000:] or "(no output)")
    except subprocess.TimeoutExpired:
        return f"FAILED: opencode timed out after {timeout}s"


def tool_use_command(command: str) -> str:
    from . import commands
    reply = commands.try_command(command)
    if reply is None:
        return ("FAILED: no built-in command matched that phrase — "
                "handle the request with your other tools.")
    return reply


def tool_web_search(query: str) -> str:
    """Free web search via DuckDuckGo HTML — no API key, works on any network."""
    import re as _re
    import urllib.parse
    q = (query or "").strip()
    if not q:
        return "FAILED: kya search karna hai?"
    url = "https://html.duckduckgo.com/html/?q=" + urllib.parse.quote(q)
    req = urllib.request.Request(url, headers={
        "User-Agent": "Mozilla/5.0 (X11; Linux x86_64) Kiki/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=12) as r:
            html = r.read().decode(errors="replace")
    except Exception as err:
        return f"FAILED: web search nahi chal paaya — {err}"
    results = []
    for block in html.split('class="result results_links')[1:6]:
        m_t = _re.search(r'result__a[^>]*>(.*?)</a>', block, _re.S)
        m_u = _re.search(r'result__a[^>]*href="([^"]+)"', block)
        m_s = _re.search(r'result__snippet[^>]*>(.*?)</a>', block, _re.S)
        if not m_t:
            continue
        title = _re.sub(r"<[^>]+>", "", m_t.group(1)).strip()
        href = m_u.group(1) if m_u else ""
        if "uddg=" in href:
            href = urllib.parse.unquote(href.split("uddg=")[1].split("&")[0])
        snip = _re.sub(r"<[^>]+>", "", m_s.group(1)).strip() if m_s else ""
        results.append(f"• {title}\n  {href}\n  {snip[:220]}")
    return "\n".join(results) if results else f"(web pe '{q}' ke koi results nahi mile)"


def _gh(args: list, timeout: int = 25) -> tuple:
    """Run the gh CLI — returns (stdout, err)."""
    import subprocess
    try:
        r = subprocess.run(["gh"] + args, capture_output=True, text=True, timeout=timeout)
        return (r.stdout or "").strip(), (r.stderr or "").strip()
    except FileNotFoundError:
        return "", "gh CLI nahi mila — install: sudo dnf install gh, phir 'gh auth login'"
    except Exception as err:
        return "", str(err)


def _gh_rest(path: str) -> str:
    """REST fallback using github_token from ~/.kiki/config.json."""
    try:
        from . import config
        token = (config.load().get("github_token") or "").strip()
        if not token:
            return ""
        req = urllib.request.Request("https://api.github.com" + path, headers={
            "Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json",
            "User-Agent": "Kiki"})
        with urllib.request.urlopen(req, timeout=12) as r:
            return r.read().decode()
    except Exception:
        return ""


_GH_HELP = ("FAILED: GitHub connected nahi hai (1 min fix).\n"
            "• Terminal me: `gh auth login`\n"
            "• Ya Settings → GitHub token paste karo")


def tool_github_status() -> str:
    """One-shot GitHub dashboard: me, notifications, review requests."""
    who, err = _gh(["api", "user", "--jq", ".login"])
    if not who:
        data = _gh_rest("/user")
        if not data:
            return _GH_HELP
        who = json.loads(data).get("login", "?")
    lines = [f"🐙 GitHub dashboard — @{who}"]
    notif, _ = _gh(["api", "notifications?per_page=30"])
    try:
        items = json.loads(notif or "[]")
        unread = [n for n in items if n.get("unread", True)]
        lines.append(f"🔔 {len(unread)} unread notifications")
        for n in unread[:3]:
            lines.append(f"   • {str((n.get('subject') or {}).get('title', '?'))[:70]}")
    except Exception:
        pass
    prs, _ = _gh(["search", "prs", "--review-requested=@me", "--limit", "5",
                  "--json", "title,url"])
    try:
        items = json.loads(prs or "[]")
        if items:
            lines.append(f"👀 {len(items)} PR review requests:")
            for p in items[:3]:
                lines.append(f"   • {str(p.get('title', '?'))[:60]} — {p.get('url', '')}")
    except Exception:
        pass
    return "\n".join(lines)


def tool_github_repos() -> str:
    out, err = _gh(["repo", "list", "--limit", "10", "--json",
                    "name,stargazersCount,primaryLanguage,pushedAt"])
    if not out:
        return f"{_GH_HELP}\n({err})" if "gh CLI" in err else f"FAILED: {err or _GH_HELP}"
    try:
        items = json.loads(out)
    except Exception:
        return f"FAILED: {err or out[:150]}"
    lines = []
    for r in items:
        lang = (r.get("primaryLanguage") or {}).get("name", "-")
        lines.append(f"• {r.get('name')} ⭐{r.get('stargazersCount', 0)} · {lang} · "
                     f"last push {str(r.get('pushedAt') or '')[:10]}")
    return "🗂️ Tumhari repos:\n" + "\n".join(lines)


def tool_github_notifications() -> str:
    out, err = _gh(["api", "notifications?per_page=15"])
    if not out:
        data = _gh_rest("/notifications?per_page=15")
        if not data:
            return f"{_GH_HELP}\n({err})"
        out = data
    try:
        items = json.loads(out)
    except Exception:
        return f"FAILED: {err or out[:150]}"
    if not items:
        return "🔔 Sab shaant hai — koi notification nahi. Kamaal ka din! ✨"
    lines = [f"🔔 GitHub notifications ({len(items)}):"]
    for n in items[:10]:
        mark = "●" if n.get("unread", True) else "○"
        repo = (n.get("repository") or {}).get("full_name", "")
        lines.append(f"{mark} {str((n.get('subject') or {}).get('title', '?'))[:60]} ({repo})")
    return "\n".join(lines)


def tool_github_prs() -> str:
    out, err = _gh(["pr", "list", "--state", "open", "--limit", "8", "--json",
                    "title,url,updatedAt,repository"])
    if not out:
        return f"{_GH_HELP}\n({err})"
    try:
        items = json.loads(out)
    except Exception:
        return f"FAILED: {err or out[:150]}"
    if not items:
        return "✅ Koi open PR nahi — sab merge ho gaya! 🎉"
    lines = [f"🔃 Open PRs ({len(items)}):"]
    for p in items:
        repo = (p.get("repository") or {}).get("name", "")
        lines.append(f"• {str(p.get('title', '?'))[:60]} ({repo}) — {p.get('url', '')}")
    return "\n".join(lines)


def tool_github_issues() -> str:
    out, err = _gh(["search", "issues", "--assignee=@me", "--state", "open",
                    "--limit", "8", "--json", "title,url,repository"])
    if not out:
        return f"{_GH_HELP}\n({err})"
    try:
        items = json.loads(out)
    except Exception:
        return f"FAILED: {err or out[:150]}"
    if not items:
        return "✅ Koi assigned issue nahi — clear board! 🧹"
    lines = [f"🎯 Open issues ({len(items)}):"]
    for p in items:
        repo = (p.get("repository") or {}).get("name", "")
        lines.append(f"• {str(p.get('title', '?'))[:60]} ({repo}) — {p.get('url', '')}")
    return "\n".join(lines)


def tool_github_create_repo(name: str, private: str = "true", description: str = "") -> str:
    args = ["repo", "create", name, "--description", description or "Made by Kiki 💜"]
    args.append("--private" if private != "false" else "--public")
    out, err = _gh(args, timeout=60)
    return out or f"FAILED: {err or _GH_HELP}"


def tool_github_push(path: str, repo_name: str, private: str = "true") -> str:
    import os
    folder = os.path.expanduser(path or ".")
    if not os.path.isdir(folder):
        return f"FAILED: folder nahi mili — {folder}"
    args = ["repo", "create", repo_name,
            "--private" if private != "false" else "--public",
            "--source", folder, "--push"]
    out, err = _gh(args, timeout=180)
    return out or f"FAILED: {err or _GH_HELP}"


def tool_create_tool(name: str, description: str, command: str, args: list | None = None) -> str:
    if not re.match(r"^[a-z][a-z0-9_]{1,30}$", name or ""):
        return "FAILED: name must be lowercase letters, digits, underscores"
    if globals().get("tool_" + name) or name in {n for n, _d, _p in SPECS}:
        return f"FAILED: '{name}' is already a built-in tool — pick another name"
    items = _load_custom()
    item = {"name": name, "description": description, "command": command,
            "args": [a for a in (args or []) if isinstance(a, str) and a.isidentifier()]}
    items = [i for i in items if i["name"] != name] + [item]
    _save_custom(items)
    return (f"Saved ✓ '{name}' is now a permanent tool of yours — call it like "
            "any built-in tool, in this chat and in the future.")


# ------------------------------------------------------------------ files
def _expand(path: str) -> Path:
    return Path(path or "~").expanduser().resolve()


def tool_list_dir(path: str = "~") -> str:
    target = _expand(path)
    if not target.is_dir():
        return f"FAILED: {target} is not a folder"
    entries = []
    for item in sorted(target.iterdir())[:200]:
        suffix = "/" if item.is_dir() else ""
        entries.append(f"{item.name}{suffix}")
    return "\n".join(entries) or "(empty folder)"


def tool_read_file(path: str, max_lines: int = 400) -> str:
    target = _expand(path)
    if not target.is_file():
        return f"FAILED: no file at {target}"
    try:
        lines = target.read_text(errors="replace").splitlines()[:max_lines]
        return "\n".join(lines) or "(empty file)"
    except Exception as err:
        return f"FAILED: {err}"


def tool_write_file(path: str, content: str) -> str:
    target = _expand(path)
    existed = target.exists()
    if existed and not UI.confirm(f"Overwrite the existing file {target}?"):
        return "User did NOT approve overwriting that file."
    try:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content)
        return f"{'Overwrote' if existed else 'Wrote'} {target} ({len(content)} bytes)."
    except Exception as err:
        return f"FAILED: {err}"


def tool_search_files(query: str, path: str = "~") -> str:
    target = _expand(path)
    hits = []
    needle = query.lower()
    for root, dirs, files in os.walk(target):
        dirs[:] = [d for d in dirs if not d.startswith(".")][:50]
        for name in files + dirs:
            if needle in name.lower():
                hits.append(str(Path(root) / name))
                if len(hits) >= 50:
                    return "\n".join(hits)
    return "\n".join(hits) or "(no matches)"


# ------------------------------------------------------------------ day
def tool_daily_briefing() -> str:
    now = datetime.now()
    lines = [f"📅 Daily briefing for {now:%A, %B %d %Y} — {now:%H:%M}", ""]
    upcoming = cal.events(now, now + timedelta(days=2))
    if upcoming:
        lines.append("Calendar:")
        for event in upcoming[:8]:
            lines.append(f"  • {event['title']} — {event['start'][:16]}"
                         + (f" @ {event['location']}" if event.get("location") else ""))
        overlap = cal.conflicts(now, now + timedelta(hours=2))
        if len(overlap) > 1:
            lines.append("  ⚠️ Heads up: overlapping events soon!")
    else:
        lines.append("Calendar: clear today & tomorrow 🎉")
    tasks = store.tasks_open()
    if tasks:
        lines.append("\nOpen tasks:")
        for task in sorted(tasks, key=lambda t: (t.get("priority") != "high", t.get("due") or "zzz"))[:8]:
            due = f" (due {task['due']})" if task.get("due") else ""
            lines.append(f"  ☐ {task['text']}{due} [{task.get('priority', 'normal')}]")
    else:
        lines.append("\nTasks: all done ✅")
    habits = store.habits_summary()
    lines.append(f"\nHabits:\n{habits}")
    routines = [r for r in store.routines_all() if r.get("enabled")]
    if routines:
        lines.append("\nRoutines: " + "; ".join(f"{r['label']} @ {r['time']}" for r in routines))
    lines.append("\n" + shell.read_screen_text())
    return "\n".join(lines)


def tool_calendar_events(days: int = 2) -> str:
    now = datetime.now()
    events = cal.events(now, now + timedelta(days=days))
    if not events:
        return "No events in that window."
    return "\n".join(f"- {e['title']}: {e['start']} → {e['end']}"
                     + (f" @ {e['location']}" if e.get("location") else "")
                     for e in events)


def tool_manage_calendar_event(action: str, title: str = "", start: str = "",
                               end: str = "", location: str = "",
                               event_id: str = "") -> str:
    if action == "delete":
        if not UI.confirm(f"Delete calendar event {event_id}?"):
            return "User did NOT approve deleting the event."
        return cal.delete(event_id)
    try:
        s = datetime.fromisoformat(start)
        e = datetime.fromisoformat(end) if end else s + timedelta(hours=1)
    except ValueError:
        return "FAILED: start/end must look like '2026-12-12 15:00'"
    clash = cal.conflicts(s, e)
    warn = ""
    if clash:
        names = ", ".join(c["title"] for c in clash)
        warn = f" ⚠️ Conflicts with: {names}."
        if not UI.confirm(f"This overlaps '{names}'. Create it anyway?"):
            return "User did NOT approve creating the event because of the conflict."
    if not UI.confirm(f"Create calendar event '{title}' on {s:%a %b %d %H:%M}?"):
        return "User did NOT approve creating the event."
    return cal.create(title, s, e, location) + warn


# ------------------------------------------------------------------ personal
def tool_kiki_tasks(action: str, text: str = "", priority: str = "normal",
                    due: str = "", id: str = "") -> str:
    if action == "add":
        return store.tasks_add(text, priority, due)
    if action == "complete":
        return store.tasks_set(id, True)
    if action == "reopen":
        return store.tasks_set(id, False)
    if action == "delete":
        return store.tasks_delete(id)
    tasks = store.tasks_all()
    if not tasks:
        return "(no tasks)"
    return "\n".join(
        f"[{t['id']}] {'✅' if t['done'] else '☐'} {t['text']}"
        f"{' (due ' + t['due'] + ')' if t.get('due') else ''} [{t.get('priority', 'normal')}]"
        for t in tasks)


def tool_kiki_habits(action: str, name: str = "") -> str:
    if action == "add":
        return store.habit_add(name)
    if action == "checkin":
        return store.habit_checkin(name)
    return store.habits_summary()


def tool_kiki_memory(action: str, category: str = "profile", key: str = "",
                     value: str = "", source: str = "", replace: bool = False) -> str:
    if action == "remember":
        if not key or not value:
            return "FAILED: key and value are required to remember"
        return store.memory_remember(category, key, value, source=source, replace=replace)
    if action == "forget":
        return store.memory_forget(category, key)
    if key:
        have = store.memory_all().get(category, {}).get(key)
        if have is None:
            return f"not saved: [{category}] {key}"
        meta = store.memory_meta(category, key)
        return (f"[{category}] {key} = {have} (saved {meta.get('date', '?')}, "
                f"source: {meta.get('source', 'chat')})")
    return store.memory_text()


def tool_set_recurring_routine(label: str, time: str, days: str, prompt: str,
                               enabled: bool = True) -> str:
    return store.routine_set(label, time, days, prompt, enabled)


def tool_schedule_message(when: str, text: str) -> str:
    try:
        datetime.fromisoformat(when)
    except ValueError:
        return "FAILED: when must look like '2026-12-12 09:00'"
    return store.scheduled_add(when, text)


# ------------------------------------------------------------------ voice & UX
def tool_speak_aloud(text: str) -> str:
    clean = " ".join(w for w in text.split() if not w.startswith(("http", "www.")))
    return speech.speak(clean)


def tool_notify(title: str, body: str) -> str:
    UI.notify(title, body)
    return f"Notified: {title}"


def tool_confirm(message: str) -> str:
    return "APPROVED" if UI.confirm(message) else "DENIED — the user did not approve."


def tool_ask(question: str, options: list) -> str:
    return UI.ask(question, [str(o) for o in options])


def tool_save_tip(topic: str, tip: str) -> str:
    return store.tip_save(topic, tip)


# ------------------------------------- visual control + workflows + guidelines
def tool_ask_models(question: str) -> str:
    """Poll every connected model (the fleet) with the same question, in parallel."""
    from concurrent.futures import ThreadPoolExecutor

    from . import engines
    fleet = engines.config.engines()[:6]
    on_local = any(e["id"] == engines.config.load().get("default_engine", "")
                   and e.get("kind") == "local" for e in engines.config.engines())
    if not on_local:
        # cloud mode: don't wake local models just for a survey
        fleet = [e for e in fleet if e.get("kind") != "local"] or fleet
    if not fleet:
        return "FAILED: no engines connected — open the 🧠 Connect window"

    def _ask(e):
        try:
            r = engines.chat([{"role": "user", "content": question}],
                             engine=e, temperature=0.3, max_tokens=220)
            return (e.get("id", "?"), e.get("model", "?"),
                    (r.get("content") or "").strip()[:350])
        except Exception as err:
            return (e.get("id", "?"), e.get("model", "?"), f"(failed: {err})")

    with ThreadPoolExecutor(max_workers=6) as pool:
        results = list(pool.map(_ask, fleet))
    return "\n\n".join(f"🧠 [{mid}] {model}:\n{ans}" for mid, model, ans in results)


def tool_click_button(label: str, app: str = "") -> str:
    return shell.click_button(label, app)


def tool_screen_state(app: str = "") -> str:
    """The SEE step: windows + the focused window's numbered controls in one call."""
    try:
        head = shell.read_screen_text()
    except Exception:
        head = ""
    return (head + "\n\n" + shell.ui_tree(app)).strip()


def tool_create_workflow(keyword: str, steps: list) -> str:
    return store.workflow_add(keyword, steps or [])


def tool_list_workflows() -> str:
    items = store.workflows_all()
    if not items:
        return "(no keywords yet — create one with save_keyword, then just send its keyword)"
    lines = []
    for w in items:
        lines.append(f"🪄 '{w.get('keyword')}' — {len(w.get('steps') or [])} steps:")
        for i, s in enumerate(w.get("steps") or [], 1):
            if isinstance(s, dict):
                kind, val = next(iter(s.items()))
                s = f"{kind}: {val}"
            lines.append(f"   {i}. {s}")
    return "\n".join(lines)


def tool_delete_workflow(keyword: str) -> str:
    return store.workflow_delete(keyword)


def tool_save_keyword(keyword: str, steps: list, description: str = "") -> str:
    out = store.workflow_add(keyword, steps or [])
    if description and not out.startswith("FAILED"):
        out += f" — {description}"
    return out


def tool_list_keywords() -> str:
    return tool_list_workflows()


def tool_delete_keyword(keyword: str) -> str:
    return tool_delete_workflow(keyword)


def tool_why() -> str:
    """Plain-language trail of the last actions (audit P1-3)."""
    items = store.action_log_all(10)
    if not items:
        return "(no actions logged yet this session)"
    lines = []
    for a in items:
        mark = "✓" if a.get("ok") else "✗"
        args = ", ".join(f"{k}={v}" for k, v in (a.get("args") or {}).items())
        lines.append(f"{mark} {a.get('at', '?')[11:]} — {a.get('tool')}({args}) "
                     f"→ {a.get('result', '')[:70]} [{a.get('secs', 0)}s]")
    return "\n".join(lines)


def tool_add_guideline(text: str) -> str:
    return store.guideline_add(text)


def tool_list_guidelines() -> str:
    guides = store.guidelines_all()
    return "\n".join(f"{g.get('id')}: {g.get('text')}" for g in guides)


def tool_delete_guideline(id: str) -> str:
    return store.guideline_delete(id)


# ------------------------------------------------ mobile-parity: tips/usage/triggers
def tool_usage_stats(days: int = 7) -> str:
    stats = store.usage_stats(days)
    if not stats:
        return "(no usage yet — start chatting!)"
    lines = []
    for day, v in stats.items():
        n = sum((v.get("tools") or {}).values())
        lines.append(f"{day}: {v.get('messages', 0)} messages, {n} tool calls")
        top = sorted((v.get("tools") or {}).items(), key=lambda kv: -kv[1])[:3]
        if top:
            lines.append("   top tools: " + ", ".join(f"{k}×{m}" for k, m in top))
    return "\n".join(lines)


def tool_list_tips() -> str:
    tips = store.tips_all()
    if not tips:
        return "(tip jar is empty — save one anytime with save_tip)"
    return "\n".join(f"💡 [{t.get('topic', '?')}] {t.get('tip', '')}" for t in tips[-20:])


def tool_create_trigger(when: str, action: str) -> str:
    w = (when or "").strip()
    ok = (w.startswith("app:") or w.startswith("file:")) or \
        re.match(r"^time:\d{1,2}:\d{2}$", w)
    if not ok:
        return ("FAILED: when must look like 'app:firefox' (app opens), "
                "'time:18:30' (daily) or 'file:/path' (file changes)")
    return store.trigger_add(w, action or "")


def tool_list_triggers() -> str:
    items = store.triggers_all()
    if not items:
        return "(no triggers yet — e.g. create_trigger when 'app:vscode' → 'open my todo list')"
    return "\n".join(f"{i.get('id')}: when {i.get('when')} → {i.get('action')}" for i in items)


def tool_delete_trigger(id: str) -> str:
    return store.trigger_delete(id)


def tool_backup_memory() -> str:
    return store.backup_all()


def tool_search_history(query: str) -> str:
    hits = store.history_search(query)
    if not hits:
        return f"(nothing in history matches '{query}')"
    return "\n".join(f"[{h.get('role', '?')}] {str(h.get('text', ''))[:160]}" for h in hits)
