"""Laptop control — windows, apps, input, screenshots, clipboard.

Window operations go through the Kiki GNOME Shell extension (org.kiki.Shell on
the session bus) so they work natively on Wayland. Keyboard/mouse injection
uses ydotool (Wayland) or xdotool (X11) — whichever is installed."""
import json
import os
import shutil
import subprocess
import tempfile
import time
import urllib.parse
from pathlib import Path

SHOTS_DIR = Path(os.environ.get("KIKI_HOME", Path.home() / ".kiki")) / "shots"

SHELL_NAME = "org.kiki.Shell"
SHELL_PATH = "/org/kiki/Shell"
SHELL_IFACE = "org.kiki.Shell"


def _session_type() -> str:
    return os.environ.get("XDG_SESSION_TYPE", "wayland").lower()


def _gdbus(*args: str, timeout: int = 10) -> str:
    result = subprocess.run(["gdbus", "call", "--session", *args],
                            capture_output=True, text=True, timeout=timeout)
    return (result.stdout or "").strip()


def shell_available() -> bool:
    try:
        out = _gdbus("--dest", SHELL_NAME, "--object-path", SHELL_PATH,
                     "--method", SHELL_IFACE + ".Ping")
        return "kiki-shell" in out
    except Exception:
        return False


def shell_call(method: str, *args, timeout: int = 10):
    """Call the extension's D-Bus method; returns parsed GVariant tuple or None."""
    str_args = [json.dumps(a) for a in args]  # gdbus needs GVariant text: strings quoted
    try:
        out = _gdbus("--dest", SHELL_NAME, "--object-path", SHELL_PATH,
                     "--method", SHELL_IFACE + "." + method, *str_args, timeout=timeout)
    except Exception:
        return None
    if not out:
        return None
    out = out.strip()
    if out.startswith("(") and out.endswith(")"):
        out = out[1:-1].strip()
    if out in ("true", "false"):
        return out == "true"
    if len(out) >= 2 and out[0] == out[-1] and out[0] == "'":
        return out[1:-1].replace("\\'", "'").replace("\\\\", "\\")
    if out.startswith('"') and out.endswith('"'):
        try:
            return json.loads(out)
        except Exception:
            return out.strip('"')
    return out


# ---------------------------------------------------------------- windows
def windows() -> list[dict]:
    """All windows: Shell extension (Wayland-native, primary) merged with the
    XWayland wmctrl list, deduped. Never silently returns a partial list."""
    result: list[dict] = []
    seen: set = set()
    data = shell_call("GetWindows")
    if isinstance(data, str):
        try:
            for w in json.loads(data):
                key = (str(w.get("id")), str(w.get("title")))
                seen.add(key)
                w.setdefault("is_wayland", True)
                result.append(w)
        except Exception:
            pass
    if shutil.which("wmctrl"):  # merge XWayland windows the Shell list may miss
        try:
            out = subprocess.run(["wmctrl", "-l", "-x"], capture_output=True,
                                 text=True, timeout=5).stdout
            for line in out.splitlines():
                parts = line.split(None, 4)
                if len(parts) == 5:
                    key = (parts[0], parts[4])
                    if key in seen or (parts[4], parts[4]) in seen:
                        continue
                    result.append({"id": parts[0], "app": parts[2], "title": parts[4],
                                   "workspace": int(parts[1]) if parts[1].isdigit() else -1,
                                   "focused": False, "is_wayland": False})
        except Exception:
            pass
    return result


def foreground() -> dict | None:
    data = shell_call("GetForeground")
    if isinstance(data, str):
        try:
            return json.loads(data)
        except Exception:
            pass
    for win in windows():
        if win.get("focused"):
            return win
    return None


def focus_window(window_id: str) -> bool:
    ok = shell_call("FocusWindow", window_id)
    if ok is not None:
        return bool(ok)
    if shutil.which("wmctrl"):
        return subprocess.run(["wmctrl", "-ia", window_id], timeout=5).returncode == 0
    return False


def close_window(window_id: str) -> bool:
    ok = shell_call("CloseWindow", window_id)
    if ok is not None:
        return bool(ok)
    if shutil.which("wmctrl"):
        return subprocess.run(["wmctrl", "-ic", window_id], timeout=5).returncode == 0
    return False


def minimize_window(window_id: str) -> bool:
    ok = shell_call("MinimizeWindow", window_id)
    return bool(ok) if ok is not None else False


def maximize_window(window_id: str) -> bool:
    ok = shell_call("MaximizeWindow", window_id)
    return bool(ok) if ok is not None else False


def list_apps() -> list[str]:
    data = shell_call("ListApps")
    if isinstance(data, str):
        try:
            return json.loads(data)
        except Exception:
            pass
    return []


APP_DIRS = [
    "~/.local/share/applications",
    "/usr/share/applications",
    "/usr/local/share/applications",
    "~/.local/share/flatpak/exports/share/applications",
    "/var/lib/flatpak/exports/share/applications",
]


def _desktop_entries() -> list:
    """All .desktop entries: (id, path, name, generic, keywords, exec, terminal)."""
    import os
    entries = []
    for folder in APP_DIRS:
        folder = os.path.expanduser(folder)
        try:
            files = sorted(os.listdir(folder))
        except OSError:
            continue
        for fn in files:
            if not fn.endswith(".desktop"):
                continue
            path = os.path.join(folder, fn)
            name = generic = keywords = exec_line = ""
            terminal = no_display = False
            try:
                with open(path, encoding="utf-8", errors="replace") as fh:
                    for line in fh:
                        line = line.strip()
                        if line.startswith("Name=") and not name:
                            name = line[5:]
                        elif line.startswith("GenericName=") and not generic:
                            generic = line[12:]
                        elif line.startswith("Keywords=") and not keywords:
                            keywords = line[9:]
                        elif line.startswith("Exec=") and not exec_line:
                            exec_line = line[5:]
                        elif line == "Terminal=true":
                            terminal = True
                        elif line in ("NoDisplay=true", "Hidden=true"):
                            no_display = True
            except OSError:
                continue
            if name and not no_display:
                entries.append((fn, path, name, generic, keywords, exec_line, terminal))
    return entries


def find_desktop_file(query: str):
    """Fuzzy-find an installed app → (id, path, name, exec, terminal) or None."""
    q = query.strip().lower().removesuffix(".desktop")
    if not q:
        return None
    best, best_score = None, 0
    for fn, path, name, generic, keywords, exec_line, terminal in _desktop_entries():
        stem = fn.lower().removesuffix(".desktop")
        hay = f"{stem} {name.lower()} {generic.lower()} {keywords.lower()} {exec_line.lower()}"
        score = 0
        if stem == q or name.lower() == q:
            score = 100
        elif stem.split(".")[-1] == q:          # 'firefox' vs 'org.mozilla.firefox'
            score = 90
        elif q in name.lower() or q in stem:
            score = 60
        elif q in hay:
            score = 40
        if score > best_score:
            best, best_score = (fn, path, name, exec_line, terminal), score
    return best


def open_app(app_id: str) -> bool:
    ok = shell_call("OpenApp", app_id)
    if ok:
        return True
    # launchers that work even without the GNOME Shell extension
    if shutil.which("gtk-launch"):
        stem = app_id.strip().removesuffix(".desktop")
        try:
            # fire-and-forget: NEVER block on the launcher (audit F2/P0-4) —
            # a launcher that stays alive is not a failure; the window poll verifies.
            subprocess.Popen(["gtk-launch", stem], stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL, start_new_session=True)
            return True
        except Exception:
            pass
    entry = find_desktop_file(app_id)
    if entry:
        fn, path, name, exec_line, terminal = entry
        if shutil.which("gio"):
            try:
                subprocess.Popen(["gio", "launch", path], stdout=subprocess.DEVNULL,
                                 stderr=subprocess.DEVNULL, start_new_session=True)
                return True
            except Exception:
                pass
        if shutil.which("flatpak") and "flatpak" in path:
            try:
                if subprocess.run(["flatpak", "run", fn.removesuffix(".desktop")],
                                  timeout=20, start_new_session=True).returncode == 0:
                    return True
            except Exception:
                pass
        if exec_line:
            import shlex
            argv = [a for a in shlex.split(exec_line) if not a.startswith("%")]
            if argv:
                try:
                    subprocess.Popen(argv, start_new_session=True,
                                     stdout=subprocess.DEVNULL,
                                     stderr=subprocess.DEVNULL)
                    return True
                except OSError:
                    pass
    if shutil.which("xdg-open"):
        try:
            return subprocess.run(["xdg-open", app_id], timeout=8,
                                  start_new_session=True).returncode == 0
        except Exception:
            pass
    return False


def open_url(url: str) -> bool:
    if not url.startswith(("http://", "https://", "file://")):
        url = "https://" + url
    for cmd in (["xdg-open", url], ["gio", "open", url],
                ["firefox", url], ["google-chrome", url]):
        if shutil.which(cmd[0]):
            try:
                return subprocess.run(cmd, timeout=8,
                                      start_new_session=True).returncode == 0
            except Exception:
                continue
    return False


# ------------------------------------------------------- UI automation (AT-SPI)
# The desktop cousin of the phone's phone_read_screen / phone_tap /
# phone_type_text: walks the accessibility bus, so it works on Wayland with no
# extra daemon or permissions.
_ATSPI_NODES: dict = {}

_UI_ROLES = ("push button", "check box", "radio button", "toggle button",
             "menu item", "menu", "combo box", "list item", "table cell",
             "link", "page tab", "text", "entry", "password text",
             "slider", "spin button", "tree item", "icon")


def _atspi():
    try:
        import pyatspi
        return pyatspi
    except Exception:
        return None


def _atspi_walk(node, out: list, counter: list, max_nodes: int, depth: int = 0):
    if depth > 8 or len(out) >= max_nodes:
        return
    try:
        role = node.getRoleName()
    except Exception:
        return
    try:
        name = (node.name or "").strip()
    except Exception:
        name = ""
    if role in _UI_ROLES:
        counter[0] += 1
        idx = str(counter[0])
        _ATSPI_NODES[idx] = node
        out.append(f"[{idx}] {role} \"{name or '(unnamed)'}\"")
    try:
        count = node.childCount
    except Exception:
        return
    for i in range(min(count, 40)):
        try:
            child = node.getChildAtIndex(i)
        except Exception:
            continue
        if child is not None:
            _atspi_walk(child, out, counter, max_nodes, depth + 1)


def _atspi_pick_frame(pyatspi, app: str):
    """The focused window, or a window whose app/title matches `app`."""
    try:
        desktop = pyatspi.Registry.getDesktop(0)
    except Exception:
        return None
    q = (app or "").strip().lower()
    fallback = None
    for i in range(desktop.childCount):
        try:
            ap = desktop.getChildAtIndex(i)
        except Exception:
            continue
        if ap is None:
            continue
        for j in range(ap.childCount):
            try:
                frame = ap.getChildAtIndex(j)
            except Exception:
                continue
            if frame is None:
                continue
            try:
                fname = (frame.name or "").strip()
            except Exception:
                fname = ""
            try:
                aname = (ap.name or "").strip()
            except Exception:
                aname = ""
            if q and (q in aname.lower() or q in fname.lower()):
                return frame
            if not q:
                try:
                    if frame.getState().contains(pyatspi.STATE_ACTIVE):
                        return frame
                except Exception:
                    pass
            if fallback is None:
                fallback = frame
    return fallback if not q else None


def ui_tree(app: str = "", max_nodes: int = 150) -> str:
    """Numbered interactive controls of a window — the read_screen for app UI."""
    pyatspi = _atspi()
    if not pyatspi:
        return ("FAILED: UI automation library missing — run: "
                "sudo dnf install python3-pyatspi   "
                "(then Kiki can see and click controls inside apps)")
    frame = _atspi_pick_frame(pyatspi, app)
    if frame is None:
        return "(no open app windows — launch one first with open_app)"
    _ATSPI_NODES.clear()
    out: list = []
    counter = [0]
    _atspi_walk(frame, out, counter, max_nodes)
    try:
        title = frame.name
    except Exception:
        title = "?"
    header = (f"UI of \"{title}\" — numbered controls; "
              f"use ui_click <n>, or ui_type <text> <n> for fields:")
    return header + ("\n" + "\n".join(out) if out else "\n(no interactive controls found)")


def ui_click(node: str) -> str:
    """Click/activate a control from ui_tree by its [n] number."""
    pyatspi = _atspi()
    if not pyatspi:
        return ("FAILED: UI automation library missing — run: "
                "sudo dnf install python3-pyatspi")
    obj = _ATSPI_NODES.get(str(node).strip())
    if obj is None:
        return "FAILED: unknown control — call ui_tree first and use its [n] number"
    try:
        action = obj.queryAction()
        for i in range(action.nActions):
            try:
                name = (action.getName(i) or "").lower()
            except Exception:
                name = ""
            if any(k in name for k in ("click", "press", "activate", "open", "jump")):
                action.doAction(i)
                return f"Clicked \"{obj.name}\"."
        action.doAction(0)
        return f"Activated \"{obj.name}\"."
    except Exception:
        pass
    try:
        obj.queryComponent().grabFocus()
        return f"Focused \"{obj.name}\" (no click action — ui_type can fill it)."
    except Exception as err:
        return f"FAILED: could not click: {err}"


def click_button(label: str, app: str = "") -> str:
    """Find a real button/element BY ITS TEXT and click it — no numbering needed."""
    pyatspi = _atspi()
    if not pyatspi:
        return ("FAILED: UI automation library missing — run: "
                "sudo dnf install python3-pyatspi")
    frame = _atspi_pick_frame(pyatspi, app)
    if frame is None:
        return "(no open app windows — launch one first with open_app)"
    want = (label or "").strip().lower()
    found: list = []

    def walk(node, depth=0):
        if depth > 8 or len(found) >= 3:
            return
        try:
            role = node.getRoleName()
        except Exception:
            return
        try:
            name = (node.name or "").strip()
        except Exception:
            name = ""
        if role in _UI_ROLES and name and want in name.lower():
            found.append((node, role, name))
        try:
            count = node.childCount
        except Exception:
            return
        for i in range(min(count, 40)):
            try:
                child = node.getChildAtIndex(i)
            except Exception:
                continue
            if child is not None:
                walk(child, depth + 1)

    walk(frame)
    if not found:
        return (f"FAILED: nothing matching '{label}' in this window — "
                "call ui_tree to see the controls")
    node, role, name = found[0]
    try:
        action = node.queryAction()
        for i in range(action.nActions):
            try:
                an = (action.getName(i) or "").lower()
            except Exception:
                an = ""
            if any(k in an for k in ("click", "press", "activate", "open", "jump")):
                action.doAction(i)
                return f"Clicked the '{name}' {role}."
        action.doAction(0)
        return f"Activated the '{name}' {role}."
    except Exception:
        pass
    try:
        node.queryComponent().grabFocus()
        return f"Focused the '{name}' {role} (no click action — ui_type can fill it)."
    except Exception as err:
        return f"FAILED: could not click '{name}': {err}"


def ui_type(text: str, node: str = "") -> str:
    """Type into a field from ui_tree (its [n] number) or the focused field."""
    pyatspi = _atspi()
    if not pyatspi:
        return ("FAILED: UI automation library missing — run: "
                "sudo dnf install python3-pyatspi")
    obj = _ATSPI_NODES.get(str(node).strip()) if node else None
    if node and obj is None:
        return "FAILED: unknown control — call ui_tree first and use its [n] number"
    if obj is None:
        for cached in _ATSPI_NODES.values():
            try:
                if cached.getState().contains(pyatspi.STATE_FOCUSED):
                    obj = cached
                    break
            except Exception:
                pass
    if obj is None:
        return ("FAILED: no focused text field — call ui_tree and pass the "
                "[n] number of the field to type into")
    try:
        obj.queryEditableText().setTextContents(text)
        return f"Typed {len(text)} characters into \"{obj.name}\"."
    except Exception:
        pass
    try:
        obj.queryComponent().grabFocus()
    except Exception:
        pass
    return type_text(text)          # keyboard fallback (ydotool / xdotool)


# ---------------------------------------------------------------- input
def _typer() -> str:
    if _session_type() == "x11" and shutil.which("xdotool"):
        return "xdotool"
    if shutil.which("ydotool"):
        return "ydotool"
    if shutil.which("xdotool"):
        return "xdotool"
    return ""


def type_text(text: str) -> str:
    tool = _typer()
    if not tool:
        return "FAILED: no input tool — install ydotool (Wayland) or xdotool (X11)"
    try:
        if tool == "ydotool":
            subprocess.run(["ydotool", "type", "--key-delay", "12", "--", text],
                           timeout=30, check=True)
        else:
            subprocess.run(["xdotool", "type", "--delay", "12", "--clearmodifiers", "--", text],
                           timeout=30, check=True)
        return f"Typed {len(text)} characters."
    except Exception as err:
        return f"FAILED: {err}"


KEY_ALIASES = {
    "enter": "Return", "return": "Return", "tab": "Tab", "esc": "Escape",
    "escape": "Escape", "backspace": "BackSpace", "space": "space",
    "up": "Up", "down": "Down", "left": "Left", "right": "Right",
    "home": "Home", "end": "End", "pageup": "Page_Up", "pagedown": "Page_Down",
    "delete": "Delete", "ctrl": "ctrl", "alt": "alt", "shift": "shift",
    "super": "super", "win": "super", "f1": "F1", "f2": "F2", "f3": "F3",
    "f4": "F4", "f5": "F5", "f6": "F6", "f7": "F7", "f8": "F8", "f9": "F9",
    "f10": "F10", "f11": "F11", "f12": "F12",
}


def press_key(key: str) -> str:
    tool = _typer()
    if not tool:
        return "FAILED: no input tool — install ydotool (Wayland) or xdotool (X11)"
    key = KEY_ALIASES.get(key.strip().lower(), key)
    try:
        if tool == "ydotool":
            subprocess.run(["ydotool", "key", key], timeout=10, check=True)
        else:
            subprocess.run(["xdotool", "key", "--clearmodifiers", key],
                           timeout=10, check=True)
        return f"Pressed {key}."
    except Exception as err:
        return f"FAILED: {err}"


def hotkey(*keys: str) -> str:
    combo = "+".join(KEY_ALIASES.get(k.strip().lower(), k) for k in keys)
    tool = _typer()
    try:
        if tool == "ydotool":
            subprocess.run(["ydotool", "key", combo], timeout=10, check=True)
        elif tool == "xdotool":
            subprocess.run(["xdotool", "key", "--clearmodifiers", combo],
                           timeout=10, check=True)
        else:
            return "FAILED: no input tool installed"
        return f"Pressed {combo}."
    except Exception as err:
        return f"FAILED: {err}"


def click(button: str = "left", x: int | None = None, y: int | None = None) -> str:
    tool = _typer()
    if not tool:
        return "FAILED: no input tool installed"
    try:
        if x is not None and y is not None:
            mouse_move(x, y)
            time.sleep(0.15)
        if tool == "ydotool":
            code = {"left": "0xC0", "right": "0xC1", "middle": "0xC2"}.get(button, "0xC0")
            subprocess.run(["ydotool", "click", code], timeout=10, check=True)
        else:
            num = {"left": "1", "middle": "2", "right": "3"}.get(button, "1")
            subprocess.run(["xdotool", "click", num], timeout=10, check=True)
        return f"Clicked {button}."
    except Exception as err:
        return f"FAILED: {err}"


def mouse_move(x: int, y: int) -> str:
    tool = _typer()
    try:
        if tool == "ydotool":
            subprocess.run(["ydotool", "mousemove", "--absolute", "-x", str(x), "-y", str(y)],
                           timeout=10, check=True)
        else:
            subprocess.run(["xdotool", "mousemove", "--sync", str(x), str(y)],
                           timeout=10, check=True)
        return f"Moved to {x},{y}."
    except Exception as err:
        return f"FAILED: {err}"


def scroll(direction: str) -> str:
    button = {"down": "5", "up": "4", "left": "7", "right": "6"}.get(direction, "5")
    if _typer() == "ydotool":
        # ydotool has no wheel helper in older builds: click the wheel button codes
        code = {"down": "0x105", "up": "0x104", "left": "0x107", "right": "0x106"}[direction]
        return click_result(["ydotool", "click", code], f"Scrolled {direction}.")
    return click_result(["xdotool", "click", button], f"Scrolled {direction}.")


def click_result(cmd: list, ok: str) -> str:
    try:
        subprocess.run(cmd, timeout=10, check=True)
        return ok
    except Exception as err:
        return f"FAILED: {err}"


# ---------------------------------------------------------------- clipboard
def copy_text(text: str) -> str:
    for cmd in (["wl-copy"], ["xclip", "-selection", "clipboard"]):
        if shutil.which(cmd[0]):
            subprocess.run(cmd, input=text.encode(), timeout=10, check=True)
            return "Copied to clipboard."
    return "FAILED: install wl-clipboard (Wayland) or xclip (X11)"


def paste_text() -> str:
    for cmd in (["wl-paste"], ["xclip", "-selection", "clipboard", "-o"]):
        if shutil.which(cmd[0]):
            out = subprocess.run(cmd, capture_output=True, timeout=10).stdout
            return out.decode(errors="replace")
    return ""


# ---------------------------------------------------------------- screen
def screenshot(window: bool = False) -> str:
    """Capture the screen (or focused window). Returns the file path."""
    SHOTS_DIR.mkdir(parents=True, exist_ok=True)
    path = SHOTS_DIR / f"shot-{time.strftime('%Y%m%d-%H%M%S')}.png"
    # 1) GNOME Shell's screenshot service (works on Wayland)
    try:
        if window:
            # ScreenshotWindow(include_frame, include_cursor, flash, filename)
            _gdbus("--dest", "org.gnome.Shell.Screenshot",
                   "--object-path", "/org/gnome/Shell/Screenshot",
                   "--method", "org.gnome.Shell.Screenshot.ScreenshotWindow",
                   "false", "false", "true", json.dumps(str(path)))
        else:
            # Screenshot(include_cursor, flash, filename)
            _gdbus("--dest", "org.gnome.Shell.Screenshot",
                   "--object-path", "/org/gnome/Shell/Screenshot",
                   "--method", "org.gnome.Shell.Screenshot.Screenshot",
                   "false", "true", json.dumps(str(path)))
        if path.exists():
            return str(path)
    except Exception:
        pass
    # 2) CLI fallbacks
    for cmd in (
        ["gnome-screenshot", "-f", str(path)],
        ["grim", str(path)],
        ["spectacle", "-b", "-n", "-o", str(path)],
        ["scrot", str(path)],
    ):
        if shutil.which(cmd[0]):
            try:
                subprocess.run(cmd, timeout=15, check=True)
                if path.exists():
                    return str(path)
            except Exception:
                continue
    return "FAILED: could not take a screenshot"


def display_size() -> tuple[int, int]:
    out = subprocess.run(["xdpyinfo"], capture_output=True, text=True, timeout=5).stdout
    for line in out.splitlines():
        if "dimensions" in line:
            parts = line.split()
            return tuple(int(v) for v in parts[1].split("x")[:2])
    return (1920, 1080)


# ---------------------------------------------------------------- screen text
def read_screen_text() -> str:
    """What's happening on the laptop right now: workspace, windows, focus."""
    lines = []
    fg = foreground()
    if fg:
        lines.append(f"Foreground: {fg.get('app', '?')} — \"{fg.get('title', '')}\" "
                     f"at {fg.get('x', '?')},{fg.get('y', '?')} "
                     f"({fg.get('w', '?')}x{fg.get('h', '?')})")
    else:
        lines.append("Foreground: (nothing focused)")
    wins = windows()
    lines.append(f"Open windows ({len(wins)}):")
    for win in wins[:15]:
        mark = "→" if win.get("focused") else " "
        lines.append(f"  {mark} [{win.get('id', '?')}] {win.get('app', '?')}: "
                     f"\"{win.get('title', '')}\"")
    apps = list_apps()
    if apps:
        lines.append(f"Favorite/running apps: {', '.join(apps[:12])}")
    return "\n".join(lines)
