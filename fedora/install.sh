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
cp -r "$EXT_SRC/." "$EXT_DIR/"
if command -v glib-compile-schemas >/dev/null; then
  glib-compile-schemas "$EXT_DIR/schemas/"
else
  echo "⚠️  glib-compile-schemas missing (dnf install glib2-devel) — settings may not work"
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
echo "✨ Almost done!"
echo "  1. Enable the extension:"
echo "       gnome-extensions enable $EXT_UUID"
echo "  2. Reload GNOME Shell:"
echo "       X11:    press Alt+F2, type 'r', Enter"
echo "       Wayland: log out and back in"
echo "  3. Talk to Kiki from the top panel or her floating bubble ☁️"
echo
echo "  CLI:  kiki \"what's on my screen?\"   ·   kiki brief   ·   kiki talk"
echo "  Set your AI engine in the extension settings (⚙️) — Ollama works out of the box."
echo "  Voice:  sudo dnf install espeak-ng (basic) or piper (cute neural voice)"
