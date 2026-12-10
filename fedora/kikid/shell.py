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
    data = shell_call("GetWindows")
    if isinstance(data, str):
        try:
            return json.loads(data)
        except Exception:
            pass
    if shutil.which("wmctrl"):  # X11 fallback
        try:
            out = subprocess.run(["wmctrl", "-l", "-x"], capture_output=True,
                                 text=True, timeout=5).stdout
            result = []
            for line in out.splitlines():
                parts = line.split(None, 4)
                if len(parts) == 5:
                    result.append({"id": parts[0], "desktop": parts[1],
                                   "app": parts[2], "title": parts[4], "focused": False})
            return result
        except Exception:
            pass
    return []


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


def open_app(app_id: str) -> bool:
    ok = shell_call("OpenApp", app_id)
    if ok is not None:
        return bool(ok)
    if shutil.which("gtk-launch"):
        return subprocess.run(["gtk-launch", app_id], timeout=5).returncode == 0
    return False


def open_url(url: str) -> bool:
    if not url.startswith(("http://", "https://", "file://")):
        url = "https://" + url
    return subprocess.run(["xdg-open", url], timeout=5,
                          start_new_session=True).returncode == 0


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
