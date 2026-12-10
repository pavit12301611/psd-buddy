#!/usr/bin/env bash
# Kiki for Fedora Workstation — installer.
#   bash install.sh        install everything (~/.local, no root needed except dnf deps)
#   bash install.sh --deps also install recommended packages with dnf (asks for sudo)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
EXT_UUID="kiki@buddy.assistant"
EXT_SRC="$HERE/extension/$EXT_UUID"
EXT_DIR="$HOME/.local/share/gnome-shell/extensions/$EXT_UUID"
KIKI_DIR="$HOME/.local/share/kiki"
BIN_DIR="$HOME/.local/bin"

echo "☁️  Installing Kiki — your laptop bestie…"
echo

# ---- optional system packages
if [[ "${1:-}" == "--deps" ]]; then
  echo "→ Installing recommended packages (needs sudo)…"
  sudo dnf install -y python3-gobject gtk4 libadwaita \
    espeak-ng speech-dispatcher wl-clipboard xdotool ydotool \
    alsa-utils pipewire-utils 2>/dev/null || true
  echo "  (optional: dnf install piper  &&  dnf install openai-whisper  for better voice)"
fi

# ---- sanity checks
if ! python3 -c 'import gi' 2>/dev/null; then
  echo "⚠️  python3-gobject is missing — Kiki's brain needs it:"
  echo "    sudo dnf install python3-gobject"
fi
if [[ "${XDG_CURRENT_DESKTOP:-}" != *GNOME* ]]; then
  echo "⚠️  This installer targets GNOME (Fedora Workstation). Detected: ${XDG_CURRENT_DESKTOP:-unknown}"
fi

# ---- daemon
echo "→ Brain daemon → $KIKI_DIR"
mkdir -p "$KIKI_DIR"
rm -rf "$KIKI_DIR/kikid" "$KIKI_DIR/kikid.py"   # idempotent re-runs
cp -r "$HERE/kikid" "$KIKI_DIR/kikid"
cat > "$KIKI_DIR/kikid.py" <<EOF
#!/usr/bin/env python3
import runpy, sys
sys.path.insert(0, "$KIKI_DIR")
runpy.run_module("kikid", run_name="__main__")
EOF
chmod +x "$KIKI_DIR/kikid.py"

# ---- CLI
echo "→ CLI → $BIN_DIR/kiki"
mkdir -p "$BIN_DIR"
install -m 755 "$HERE/bin/kiki" "$BIN_DIR/kiki"

# ---- systemd user service
echo "→ systemd user service"
mkdir -p "$HOME/.config/systemd/user"
sed "s|%h/.local/share/kiki/kikid.py|$KIKI_DIR/kikid.py|" \
  "$HERE/systemd/kiki.service" > "$HOME/.config/systemd/user/kiki.service"
systemctl --user daemon-reload || true
systemctl --user enable --now kiki.service 2>/dev/null || true

# ---- GNOME Shell extension
echo "→ GNOME Shell extension → $EXT_DIR"
mkdir -p "$EXT_DIR"
rm -rf "$EXT_DIR"   # idempotent re-runs
cp -r "$EXT_SRC" "$EXT_DIR"
if command -v glib-compile-schemas >/dev/null; then
  glib-compile-schemas "$EXT_DIR/schemas/"
else
  echo "⚠️  glib-compile-schemas missing (dnf install glib2-devel) — settings may not work"
fi

# sanity: metadata must parse and uuid must match the folder name
python3 - "$EXT_UUID" "$EXT_DIR/metadata.json" <<'PYEOF' || echo "⚠️  metadata.json looks invalid — the extension won't load"
import json, sys
meta = json.load(open(sys.argv[2]))
assert meta["uuid"] == sys.argv[1], f"uuid mismatch: {meta['uuid']} != {sys.argv[1]}"
PYEOF

# ---- enable for the session (GNOME reads this at login — no shell restart-scan needed)
echo "→ Enabling Kiki in your GNOME session"
python3 - "$EXT_UUID" <<'PYEOF'
import ast, subprocess, sys
uuid = sys.argv[1]

def run(*args):
    return subprocess.run(args, capture_output=True, text=True, check=False)

try:
    out = run("gsettings", "get", "org.gnome.shell", "enabled-extensions").stdout.strip()
    lst = ast.literal_eval(out) if out and not out.startswith("@as") else []
    if not isinstance(lst, list):
        lst = []
except Exception:
    lst = []
if uuid not in lst:
    lst.append(uuid)
try:
    run("gsettings", "set", "org.gnome.shell", "enabled-extensions", str(lst))
    run("gsettings", "set", "org.gnome.shell", "disable-user-extensions", "false")
    print(f"  enabled extensions: {', '.join(lst)}")
except Exception as err:
    print(f"  ⚠️  could not enable automatically ({err}) — run: gnome-extensions enable {uuid}")
PYEOF

# ---- OpenCode (the phone's default agent engine) — auto-installed, zero setup
if ! command -v opencode >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/opencode" ]; then
  echo "→ Installing OpenCode (Kiki's coding agent, like your phone)…"
  curl -fsSL https://opencode.ai/install 2>/dev/null | bash >/dev/null 2>&1 || true
  if [ ! -x "$HOME/.local/bin/opencode" ] && ! command -v opencode >/dev/null 2>&1; then
    if command -v npm >/dev/null 2>&1; then
      npm install -g @opencode/cli --prefix "$HOME/.local" 2>/dev/null \
        || npm install -g opencode-ai --prefix "$HOME/.local" 2>/dev/null || true
    fi
  fi
  if command -v opencode >/dev/null 2>&1 || [ -x "$HOME/.local/bin/opencode" ]; then
    echo "  OpenCode installed ✓  (Kiki can delegate coding work to it)"
  else
    echo "  ⚠️  OpenCode couldn't be auto-installed — grab it from https://opencode.ai"
  fi
fi

# Kiki workspace + keys file (the phone's opencode-keys.env equivalent)
mkdir -p "$HOME/Kiki" "$HOME/.kiki"
[ -f "$HOME/.kiki/opencode-keys.env" ] || \
  echo "# API keys Kiki mirrors into OpenCode (like the phone's opencode-keys.env)" > "$HOME/.kiki/opencode-keys.env"

# ---- desktop-control helpers (so Kiki can click & type inside apps, like the phone)
if command -v dnf >/dev/null 2>&1; then
  _pkgs=""
  python3 -c "import pyatspi" 2>/dev/null || _pkgs="$_pkgs python3-pyatspi"
  command -v xdg-open >/dev/null 2>&1 || _pkgs="$_pkgs xdg-utils"
  command -v ydotool >/dev/null 2>&1 || _pkgs="$_pkgs ydotool"
  if [ -n "$_pkgs" ]; then
    echo "→ Installing desktop-control helpers:$_pkgs"
    sudo dnf install -y $_pkgs >/dev/null 2>&1 \
      && echo "  Desktop control ready ✓  (Kiki can now click & type inside apps)" \
      || echo "  ⚠️  Couldn't install helpers — app clicking will be limited (run: sudo dnf install$_pkgs)"
  fi
fi

# ---- config seed
mkdir -p "$HOME/.kiki"
if [[ ! -f "$HOME/.kiki/config.json" ]]; then
  cat > "$HOME/.kiki/config.json" <<'EOF'
{
  "engines": [
    {
      "id": "ollama",
      "label": "Ollama (local)",
      "base_url": "http://127.0.0.1:11434/v1",
      "model": "qwen2.5:7b",
      "api_key": "",
      "kind": "local",
      "daily_limit": 0
    }
  ],
  "voice": { "enabled": true, "speak_replies": false, "tts": "auto", "piper_voice": "", "rate": 175 },
  "stt": { "enabled": true, "backend": "auto", "whisper_bin": "whisper", "language": "" },
  "briefings": { "morning": "08:30", "morning_enabled": true, "night": "21:30", "night_enabled": true }
}
EOF
  chmod 600 "$HOME/.kiki/config.json"
fi

echo
echo "✨ Almost done — one step left!"
echo "  GNOME discovers extensions when the shell starts, so now:"
echo "    Wayland:  log out and back in"
echo "    X11:      press Alt+F2, type 'r', Enter"
echo "  Kiki is already marked enabled — her face appears in the top panel ☁️"
echo "  (if not: gnome-extensions enable $EXT_UUID)"
echo
echo "  CLI:  kiki \"what's on my screen?\"   ·   kiki brief   ·   kiki talk"
echo "  Keys: kiki connect — one-tap API keys & models (like your phone)"
echo "  Chat: click Kiki in the top panel · ＋ starts a new chat with fresh memory"
echo "  Free AI with zero setup: run 'kiki login' once — OpenCode's free models"
echo "  work after that with no API key and no cost (daily limits apply)"
echo "  Voice:  sudo dnf install espeak-ng (basic) or piper (cute neural voice)"
