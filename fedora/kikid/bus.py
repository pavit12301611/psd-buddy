"""Session D-Bus service: org.kiki.Assistant

The GNOME Shell extension (org.kiki.Shell) is the pretty face; this service is
the brain it talks to. Methods are handled on worker threads so long
LLM/tool turns never block the GLib main loop."""
import json
import subprocess
import threading
from datetime import datetime, timedelta

from . import brain, briefing, config, store, tools

NAME = "org.kiki.Assistant"
PATH = "/org/kiki/Assistant"
IFACE = "org.kiki.Assistant"

XML = """
<node>
  <interface name="org.kiki.Assistant">
    <method name="Ping"><arg type="s" name="reply" direction="out"/></method>
    <method name="SendMessage">
      <arg type="s" name="text" direction="in"/><arg type="s" name="reply" direction="out"/>
    </method>
    <method name="GetHistory"><arg type="s" name="json" direction="out"/></method>
    <method name="GetState"><arg type="s" name="state" direction="out"/></method>
    <method name="Brief"><arg type="s" name="reply" direction="out"/></method>
    <method name="Talk"/>
    <method name="NewChat">
      <arg type="b" name="forget" direction="in"/><arg type="s" name="reply" direction="out"/>
    </method>
    <method name="Stop"/>
    <method name="BackgroundStatus"><arg type="s" name="json" direction="out"/></method>
    <method name="ToggleLocal"><arg type="s" name="mode" direction="in"/><arg type="s" name="state" direction="out"/></method>
    <method name="GetConfig"><arg type="s" name="json" direction="out"/></method>
    <method name="SetConfig"><arg type="s" name="json" direction="in"/></method>
    <signal name="Message"><arg type="s" name="role"/><arg type="s" name="text"/></signal>
    <signal name="State"><arg type="s" name="state"/></signal>
  </interface>
</node>
"""

_state = "idle"
_connection = None


def publish(loop) -> None:
    """Own the bus name and export the object on the session bus."""
    global _connection
    import gi
    from gi.repository import Gio, GLib

    owner = Gio.bus_own_name(
        Gio.BusType.SESSION, NAME, Gio.BusNameOwnerFlags.NONE,
        _on_bus_acquired, None, None)
    _wire_ui()
    return owner


def _on_bus_acquired(connection, name):
    global _connection
    _connection = connection
    from gi.repository import Gio, GLib

    info = Gio.DBusNodeInfo.new_for_xml(XML)
    connection.register_object(
        PATH, info.interfaces[0], _on_method_call, None, None)


def _on_method_call(connection, sender, object_path, interface_name,
                    method_name, parameters, invocation):
    from gi.repository import GLib

    def finish(fn):
        def worker():
            try:
                result = fn()
                if result is None:
                    invocation.return_value(None)
                else:
                    from gi.repository import GLib as G
                    invocation.return_value(G.Variant.new_tuple(
                        G.Variant("s", str(result))))
            except Exception as err:
                from gi.repository import GLib as G
                invocation.return_dbus_error("org.kiki.Error", str(err))
        threading.Thread(target=worker, daemon=True).start()

    args = parameters.unpack() if parameters else ()
    if method_name == "Ping":
        invocation.return_value(_v("kiki-assistant"))
    elif method_name == "SendMessage":
        text = args[0]
        finish(lambda: _send(text))
    elif method_name == "GetHistory":
        invocation.return_value(_v(json.dumps(store.history_tail(60), ensure_ascii=False)))
    elif method_name == "GetState":
        invocation.return_value(_v(_state))
    elif method_name == "Brief":
        finish(lambda: brain.system_run(
            "Run daily_briefing and give the user a friendly, spoken-style summary "
            "of their day right now.", speak=True))
    elif method_name == "Talk":
        threading.Thread(target=brain.live_talk, daemon=True).start()
        invocation.return_value(None)
    elif method_name == "NewChat":
        forget = bool(args[0]) if args else False

        def _new_chat():
            brain.reset()
            if forget:
                store.memory_clear()
                return "Fresh chat started — and I cleared my long-term memory too. Nice to meet you again! ☁️"
            return "Fresh chat started — this conversation's memory is wiped, but I still know you 💙"

        finish(_new_chat)
    elif method_name == "Stop":
        tools.request_cancel()
        set_state("idle")
        invocation.return_value(None)
    elif method_name == "BackgroundStatus":
        def _bg_status():
            cfg = config.load()
            return json.dumps({
                "state": _state,
                "background_mode": bool(cfg.get("background_mode", True)),
                "steps": store.step_tail(8),
            }, ensure_ascii=False)
        finish(_bg_status)
    elif method_name == "ToggleLocal":
        def _toggle_local():
            from . import config
            mode = (args[0] if args else "toggle").lower()
            if mode == "status":
                return config.local_mode()
            on = config.local_mode() != "local" if mode == "toggle" \
                else mode in ("on", "local", "true", "1")
            return config.set_local_mode(on)
        finish(_toggle_local)
    elif method_name == "GetConfig":
        invocation.return_value(_v(json.dumps(config.load(), ensure_ascii=False)))
    elif method_name == "SetConfig":
        cfg = config.load()
        from .config import _deep_merge
        _deep_merge(cfg, json.loads(args[0]))
        config.save(cfg)
        invocation.return_value(None)
    else:
        invocation.return_dbus_error("org.kiki.Error", f"unknown method {method_name}")


def _v(text: str):
    from gi.repository import GLib
    return GLib.Variant.new_tuple(GLib.Variant("s", text))


def _send(text: str) -> str:
    push("user", text)
    reply = brain.chat(text)
    push("kiki", reply)
    return reply


# ---------------------------------------------------------------- UI wiring
def _wire_ui() -> None:
    tools.UI.notify = _notify
    tools.UI.confirm = _confirm
    tools.UI.ask = _ask
    tools.UI.push = push
    tools.UI.push = push
    tools.UI.set_state = set_state
    tools.UI.route_bg = _route_bg
    global _WATCH_STARTED
    if not _WATCH_STARTED:
        _WATCH_STARTED = True
        threading.Thread(target=_watch_triggers, daemon=True).start()
        threading.Thread(target=_buddy_checkins, daemon=True).start()
        from . import config as _cfg
        _cfg.migrate()                          # fix stale heavy models in config
        if not any(e["id"] == _cfg.load().get("default_engine", "")
                   and e.get("kind") == "local" for e in _cfg.engines()):
            threading.Thread(target=_cfg._unload_local_model,
                             daemon=True).start()   # cloud mode: free leftover RAM now


def _shell_call(method: str, *args, timeout: int = 15):
    cmd = ["gdbus", "call", "--session", "--dest", "org.kiki.Shell",
           "--object-path", "/org/kiki/Shell", "--method", "org.kiki.Shell." + method,
           *[str(a) for a in args]]
    try:
        out = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        return (out.stdout or "").strip()
    except Exception:
        return ""


def _notify(title: str, body: str) -> None:
    if not _shell_call("Notify", json.dumps(title), json.dumps(body)):
        subprocess.run(["notify-send", "--app-name=Kiki", "--icon=face-smile-big",
                        title, body], check=False)


def _confirm(message: str) -> bool:
    out = _shell_call("Confirm", json.dumps("approve"), json.dumps(message), timeout=300)
    return "true" in out.lower()


def _ask(question: str, options: list) -> str:
    out = _shell_call("Ask", json.dumps("ask"), json.dumps(question),
                      json.dumps(options), timeout=300).strip()
    if out.startswith("(") and out.endswith(")"):
        out = out[1:-1].strip()
    if len(out) >= 2 and out[0] == out[-1] and out[0] in "\"'":
        out = out[1:-1]
    return out or (options[0] if options else "")


_WATCH_STARTED = False


def _buddy_checkins() -> None:
    """Desktop-buddy nudges — rare (default 45 min), contextual, friendly."""
    import time as _time
    from datetime import datetime as _dt

    from . import config as _cfg
    from . import shell as _shell

    last = _time.monotonic()
    while True:
        _time.sleep(300)
        try:
            cfg = _cfg.load()
            if not cfg.get("buddy_checkins", True):
                last = _time.monotonic()
                continue
            interval = float(cfg.get("buddy_interval_min", 45)) * 60
            if _time.monotonic() - last < interval:
                continue
            hour = _dt.now().hour
            fg = None
            try:
                fg = _shell.foreground()
            except Exception:
                pass
            if fg is None and not (8 <= hour <= 23):
                continue                      # machine idle / night — stay quiet
            last = _time.monotonic()
            if hour < 12:
                line = "☀️ Good morning! Plan bana lu din ka? Ek line bolo — poora schedule bana dungi."
            elif hour < 17:
                line = "👀 Kaafi der se kaam kar rahe ho — 2 min ka break? Paani pi lo 💧"
            elif hour < 21:
                line = "🌆 Shaam ho gayi — aaj ka brief le lo? Jo complete hua wo bhi bata dungi."
            else:
                line = "🌙 Der ho gayi — wrap-up kar lu? Kal ka plan bhi bana sakti hoon."
            push("kiki", line)
        except Exception:
            pass


def _watch_triggers() -> None:
    """Background automations (the phone's Triggers): app:/time:/file: watchers."""
    import os
    import time as _time
    from datetime import datetime as _dt

    from . import brain, store

    fired: dict = {}
    file_mtimes: dict = {}
    while True:
        try:
            now = _dt.now()
            today = now.strftime("%Y-%m-%d")
            titles = []
            try:
                for w in json.loads(_shell_call("GetWindows") or "[]"):
                    titles.append(f"{w.get('title', '')} {w.get('app', '')}".lower())
            except Exception:
                titles = []
            for t in store.triggers_all():
                if not t.get("enabled", True):
                    continue
                tid = t.get("id", "?")
                when = str(t.get("when", ""))
                action = str(t.get("action", ""))
                fire = False
                if when.startswith("time:"):
                    key = f"{tid}:{today}"
                    if now.strftime("%H:%M") == when[5:].strip() and key not in fired:
                        fired[key] = True
                        fire = True
                elif when.startswith("app:"):
                    app = when[4:].strip().lower()
                    key = f"{tid}:app"
                    here = bool(app) and any(app in title for title in titles)
                    if here and key not in fired:
                        fired[key] = True
                        fire = True
                    elif not here:
                        fired.pop(key, None)
                elif when.startswith("file:"):
                    p = os.path.expanduser(when[5:].strip())
                    try:
                        mt = os.path.getmtime(p)
                    except OSError:
                        mt = None
                    old = file_mtimes.get(tid)
                    if mt is not None and old is not None and mt != old:
                        fire = True
                    file_mtimes[tid] = mt
                if fire:
                    store.step_append(f"trigger {tid} ({when})", action[:80])
                    push("step", f"⚡ trigger {tid} fired — {action[:60]}")

                    def _run_trigger(action=action, when=when):
                        tools.bg_begin()
                        try:
                            brain.system_run(f"[automatic trigger {when}] {action}")
                        finally:
                            tools.bg_end()

                    threading.Thread(target=_run_trigger, daemon=True).start()
        except Exception:
            pass
        _time.sleep(20)


def _route_bg(pid=0, app=""):
    """Tell the shell to send new windows of this launch to the BG workspace."""
    try:
        _shell_call("RoutePid", json.dumps(str(pid)))
        if app:
            _shell_call("RouteApp", json.dumps(str(app)))
    except Exception:
        pass


def push(role: str, text: str) -> None:
    _shell_call("PushMessage", json.dumps(role), json.dumps(text))
    if _connection is not None:
        try:
            from gi.repository import GLib
            _connection.emit_signal(
                None, PATH, IFACE, "Message",
                GLib.Variant.new_tuple(GLib.Variant("s", role), GLib.Variant("s", text)))
        except Exception:
            pass


def set_state(state: str) -> None:
    global _state
    _state = state
    _shell_call("SetState", json.dumps(state))
    if _connection is not None:
        try:
            from gi.repository import GLib
            _connection.emit_signal(
                None, PATH, IFACE, "State",
                GLib.Variant.new_tuple(GLib.Variant("s", state)))
        except Exception:
            pass
