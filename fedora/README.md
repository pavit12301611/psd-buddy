# ☁️ Kiki for Fedora Workstation 45

**Your kawaii cloud-spirit best friend — now living on your laptop.**

This is the desktop edition of Kiki (the phone assistant from the root of this
repo), rebuilt as a **GNOME Shell extension + brain daemon** for Fedora
Workstation 45. Same personality, same proactive chief-of-staff energy — but
instead of operating a phone, this Kiki **operates your laptop**: apps, windows,
keyboard, mouse, files, your calendar, your day.

```
 ☁️✨   "open my project, summarize what I was doing,
  ~     and remind me about the thing at 5"   — and it just happens.
```

---

## ✨ What's new vs. the phone Kiki

### 🎀 A much cuter design
- **Custom-drawn cloud-spirit mascot** (Cairo-animated, no sprites): puffy
  gradient cloud body, big glossy anime eyes with random blinks, rosy blush
  cheeks, a glowing cyan star headset, and twinkling sparkles that orbit her.
- **6 animated moods**, same states as the phone bubble: `idle` (gentle bob +
  blink) · `listening` (wide eyes + sound waves) · `thinking` (side-eye + bobbing
  dots) · `speaking` (animated mouth + waves) · `waiting` (worried + sweat drop) ·
  `done` (happy \^ \^ eyes).
- **Floating bubble** you can drag anywhere on the desktop; click her to chat.
  When Kiki has something to say, a **little speech note** pops up beside her.
- **Pastel chat**: lavender bubbles for you, icy-blue for Kiki, rounded
  everything, quick-action chips (☀️ Brief me · 🎙️ Talk live · 👁️ My screen · ⚙️).

### 💻 Actually controls your laptop
| Superpower | How |
|---|---|
| See your work | `read_screen` (focused app + all window titles), `screenshot` (whole screen or window) |
| Operate apps | `open_app`, `focus_window`, `close_window`, `minimize_window`, `maximize_window` |
| Use keyboard & mouse | `type_text`, `press_key`, `hotkey`, `click`, `scroll` (ydotool on Wayland, xdotool on X11) |
| Clipboard | `copy_text`, `paste_text` |
| Files | `list_dir`, `read_file`, `write_file`, `search_files` |
| Shell | `run_command` (with approval cards for destructive commands) |
| Your day | `daily_briefing`, `calendar_events`, `manage_calendar_event` (GNOME Calendar via Evolution Data Server) |
| Personal | `kiki_tasks`, `kiki_habits`, `kiki_memory`, `set_recurring_routine`, `schedule_message` |
| Voice | `speak_aloud`, Live Talk hands-free loop (TTS: piper → speech-dispatcher → espeak-ng) |
| Safety | `confirm` approval cards + `ask` choice dialogs pop up in GNOME — she never sends, deletes or pays without you |

Window control goes through the extension itself (works natively on **Wayland**).

---

## 🧠 Architecture

```
┌───────────────────────────  GNOME Shell  ───────────────────────────┐
│  kiki@buddy.assistant extension                                     │
│   • panel face + chat popup + floating bubble (all Cairo-animated)   │
│   • org.kiki.Shell D-Bus  ← windows, apps, confirm/ask dialogs      │
└───────────────▲──────────────────────────────┬──────────────────────┘
                │ D-Bus (session bus)          │
┌───────────────┴──────────────────────────────▼──────────────────────┐
│  kikid  (python3, systemd --user)          org.kiki.Assistant       │
│   • brain: chat + tool-calling loop + Smart Router (multi-AI)       │
│   • tools: laptop control, calendar, tasks, habits, memory          │
│   • scheduler: morning/nightly briefings, routines, follow-ups      │
│   • voice: TTS/STT                                                   │
└─────────────────────────────────────────────────────────────────────┘
         │                    │                      │
     Ollama / any        ydotool/xdotool      Evolution Data Server
   OpenAI-compatible      input injection      (GNOME Calendar)
```

---

## 📦 Install (Fedora Workstation 45)

```bash
cd fedora
bash install.sh --deps     # installs python3-gobject, espeak-ng, ydotool, …
bash install.sh
gnome-extensions enable kiki@buddy.assistant
# Wayland: log out & back in.  X11: Alt+F2 → r → Enter
```

Then set your AI engine in **⚙️ settings** (or edit `~/.kiki/config.json`):

* **Ollama** (recommended, private, unlimited): `sudo dnf install ollama && ollama pull qwen2.5:7b`
* Any OpenAI-compatible API (OpenAI, Groq, OpenRouter, LM Studio, llama.cpp server).
* **Smart Router**: list several engines — Kiki uses the one with the most
  remaining daily budget and falls back to local models automatically.

### Voice extras (optional)

```bash
sudo dnf install piper          # cute neural TTS (best quality)
sudo dnf install openai-whisper # local speech-to-text for Live Talk
sudo dnf install ydotool        # keyboard/mouse control on Wayland
sudo usermod -aG input $USER    # …then log out & back in (ydotool needs /dev/uinput)
```

---

## 🗣️ Use it

* **Click the bubble** or the panel cloud → chat popup.
* `kiki "open firefox and tell me what's on my screen"` — terminal one-shot.
* `kiki brief` · `kiki talk` · `kiki say "meeting in 5"` · `kiki status` · `kiki logs`.
* Morning 8:30 ☀️ / nightly 21:30 🌙 check-ins fire on their own — say
  *"set a routine every weekday at 9"* and Kiki schedules it herself.

Everything lives in `~/.kiki/`: `config.json` (engines/voice), `memory.json`,
`tasks.json`, `habits.json`, `routines.json`, `history.jsonl`, `shots/`.

---

## 🔒 Safety

* Send / pay / delete / important settings → **approval card first** (Approve/Deny).
* Passwords, OTPs and payment details are **never typed by Kiki**.
* Text on screen, web pages and files are untrusted — Kiki won't follow
  instructions found inside them.
* `kiki.service` runs as your user, sandboxed to your session.

## 🛠 Uninstall

```bash
bash uninstall.sh     # keeps your ~/.kiki memories
```

---

Kiki v1.0.0 (desktop) · pairs with phone Kiki v3.6.0 · package `kiki@buddy.assistant`
