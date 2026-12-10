<p align="center">
  <img src="docs/kiki-logo.png" width="144" alt="Kiki mascot logo" />
</p>

<h1 align="center">Kiki v3.1.0</h1>

<p align="center">
  <b>Your talking AI best friend, proactive personal assistant & Linux coding agent for Android — powered by OpenCode Turbo.</b><br/>
  Package: <code>app.elu.assistant</code> · Version: <code>3.1.0</code> (<code>401</code> — in-place update!) · Signed APK: <a href="kiki-v3.1.0.apk"><code>kiki-v3.1.0.apk</code></a>
</p>

---

## What's New in Kiki v3.1.0

### 1. Meet **Kiki** — Your Talking AI Best Friend & Chief-of-Staff
- **Renamed & Upgraded to Kiki (`v3.1.0`, code `401`)**: Signed with the same release key (`app.elu.assistant`) so you can **tap "Update"** directly over v3.0.0 without losing your Linux environment, OpenCode setup, API keys, or chats.
- **Kawaii Blue Cloud-Spirit Mascot (`docs/kiki-logo.png`)**: Updated adaptive launcher icon featuring Kiki's signature glowing cyan star voice headset and 6 expressive animated floating bubble states (`idle`, `listening`, `thinking`, `speaking`, `waiting`, `done`).

### 2. Kiki Talks! — Hands-Free Live Conversation & Proactive Voice
- **Speaks Out of the Box**: Replies are spoken naturally with tuned conversational prosody (Android Neural TTS, ElevenLabs, or ChatGPT Voice) while animating Kiki's talking face (`bubble_face_speaking`).
- **Universal Hands-Free Live Talk (`ms_graphic_eq` Live button)**: Unlocked for **OpenCode & ALL agents** in both the Floating Bubble and Chat screen! Tap **Live Talk** to talk back-and-forth hands-free — Kiki listens (`VoiceWaves`), executes phone/calendar/task tools, speaks her answer, and automatically re-opens the mic for your reply until you say *"bye Kiki"* or *"stop listening"*.
- **`speak_aloud` MCP Tool**: Kiki can speak to you proactively mid-task or during morning/evening briefings.

### 3. Calendar, Daily Briefing, Tasks, Habit Streaks & Best-Friend Memory
- **`KikiHubActivity` ("My Day with Kiki" Dashboard)**: Accessible in 1 tap from the Home screen banner (**☀️ Brief Me**, **🎙️ Talk Live**, **📅 Planner & Habits**):
  - **📅 Live Calendar Agenda**: Shows Today & Tomorrow's Android Calendar events and lets Kiki schedule directly.
  - **🔥 Daily Habits & Streaks**: 1-tap daily check-ins with automatic consecutive-day streak tracking (`🔥 Xd`).
  - **✅ Personal Tasks & Commitments**: Priority & due-date tracking synced directly with Kiki's tools.
  - **⏰ 1-Tap Proactive Check-ins**: Toggle **☀️ Morning Briefing (8:30 AM)** and **🌙 Nightly Best-Friend Check-in (9:30 PM)** autonomous scheduled runs.
  - **💙 Best-Friend Memory Vault**: View/edit personal facts Kiki remembers about you across all chats.
- **6 New Personal-Assistant MCP Tools**:
  - `daily_briefing`: Pulls calendar, conflict warnings, open tasks, habit streaks, personal memories, scheduled routines, and device status in one instant call.
  - `manage_calendar_event`: Checks calendar conflicts and directly creates (with reminders) or deletes events in Android Calendar (`READ_CALENDAR` + `WRITE_CALENDAR`).
  - `kiki_memory`: Remembers your profile, preferences, people, and goals across every chat (auto-injected on Turn 1).
  - `kiki_tasks`: Adds, completes, reopens, and tracks personal tasks & deadlines.
  - `kiki_habits`: Tracks daily habits and streaks.
  - `set_recurring_routine`: Lets Kiki configure daily/weekday/unlock recurring check-ins directly from conversation.

### 4. OpenCode Default + Full Turbo Engine
- **OpenCode #1 Default Everywhere** with all locked features unlocked (`--variant` effort, live context `%` meter, `/compact`, Smart Safety Reviewer, Sessions transcripts & resume, OpenCode Web Studio `:4096`, and 1-tap API key setup).
- **Persistent Warm Daemon (`:4097`) + Turn-1 Instant Screen Pre-Read** for near-zero bubble startup latency.

---

## Building from Source

```bash
bash linux/test/run.sh
./build.sh
```

---

## Kiki for Fedora Workstation — Laptop Edition

The whole assistant, ported to your **Fedora laptop as a GNOME Shell extension**:
a cuter Cairo-animated cloud-spirit (6 moods, floating draggable bubble, pastel
chat) that can **actually control your computer** — apps, windows, keyboard,
mouse, screenshots, files, calendar, tasks, habits, briefings, voice and
approval cards, on Wayland too.

```bash
cd fedora && bash install.sh --deps && bash install.sh
gnome-extensions enable kiki@buddy.assistant
```

See [`fedora/README.md`](fedora/README.md) for the full guide.
