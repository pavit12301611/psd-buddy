#!/usr/bin/env bash
# Remove Kiki from this laptop (keeps ~/.kiki memories & config).
set -euo pipefail
EXT_UUID="kiki@buddy.assistant"

systemctl --user disable --now kiki.service 2>/dev/null || true
rm -f "$HOME/.config/systemd/user/kiki.service"
systemctl --user daemon-reload 2>/dev/null || true

gnome-extensions disable "$EXT_UUID" 2>/dev/null || true
rm -rf "$HOME/.local/share/gnome-shell/extensions/$EXT_UUID"
rm -rf "$HOME/.local/share/kiki"
rm -f "$HOME/.local/bin/kiki"

echo "☁️  Kiki removed. Your memories stay safe in ~/.kiki — install again anytime."
echo "    (delete ~/.kiki too if you want a full reset)"
