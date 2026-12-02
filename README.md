<p align="center">
  <img src="docs/elu-logo.png" width="144" alt="Elu mascot logo" />
</p>

<h1 align="center">Elu v3.0.0</h1>

<p align="center">
  <b>Your cute, icy-blue AI phone companion & Linux coding agent for Android — powered by OpenCode Turbo.</b><br/>
  Package: <code>app.elu.assistant</code> · Version: <code>3.0.0</code> (<code>400</code>) · Signed APK: <a href="elu-v3.0.0.apk"><code>elu-v3.0.0.apk</code></a>
</p>

---

## Highlights in Elu v3.0.0

### 1. Cute Blueish **Elu** Identity & Mascot
- **Rebranded to Elu (`app.elu.assistant`)**: Installs cleanly side-by-side with older Buddy installs (`app.buddy.assistant`) with its own FileProvider (`app.elu.assistant.files`), notification channels, Downloads folder (`Downloads/Elu`), and localized strings across all 19 languages.
- **Kawaii Blue Mascot Artwork**: Custom rounded speech-spirit mascot with fluffy ears, starry sapphire eyes, rosy-sky cheeks, and glowing 4-point star (`docs/elu-logo.png` + adaptive vector launcher icon `ic_launcher_foreground.xml` / `ic_launcher_background.xml`).
- **6 Expressive Floating Bubble States**:
  - `bubble_face.xml` — Cheerful starry sapphire eyes + `:3` smile
  - `bubble_face_thinking.xml` — Curious upward gaze with twinkling thought stars
  - `bubble_face_speaking.xml` — Happy talking oval mouth with cheerful open eyes
  - `bubble_face_listening.xml` — Attentive wide eyes with cyan soundwave arcs during voice dictation
  - `bubble_face_waiting.xml` — Gentle raised-brow waiting look when an approval card needs your tap
  - `bubble_face_done.xml` — Joyful `^ ^` curved eyes when a task finishes

### 2. Airy **Sky Ice** & **Deep Ocean** Redesign (App + Floating Bubble)
- **Sky Ice & Deep Ocean Themes**: Crisp electric-blue default accent (`#3B82F6`) paired with **Sky Ice** (`#F4F8FF` surface, `#FFFFFF` cards) in light mode and **Deep Ocean** (`#0B1120` surface, `#152038` cards) in dark mode, plus classic **Paper** and pure **OLED** surface options.
- **Always-Visible Floating Bubble (No Edge-Peek)**: Elu stays 100% visible on screen without tucking or hiding half off-screen, surrounded by a smooth multi-tone cyan/sky/sapphire orbital halo (`RingView`) while working.
- **Redesigned Floating Bubble Panel**:
  - **1-Tap Quick Screen Actions Bar**: Tap **✨ Summarize**, **🔍 Explain**, **💬 Draft reply**, or **🌐 Translate** to act on whatever is currently on your phone screen in one tap.
  - **Inline Brain · Model · Effort Chip**: Switch models and reasoning effort right from the bubble header without opening the full app.
- **Upgraded Home & Chat Experience**:
  - **Elu · turbo Header** + instant **All / OpenCode / Pinned / Working** filter pills alongside full-text chat search (long-press any chat to **Pin** it to the top).
  - **Welcome Hero & Starter Cards**: Empty home and new-chat screens greet you with Elu and 4 one-tap starter prompts (**✨ Summarize my screen**, **💬 Draft a smart reply**, **⚡ Automate a phone task**, **💻 Build in Linux**).

### 3. OpenCode First — Every Locked Feature Unlocked
OpenCode (`opencode`) is now the **#1 default recommended agent** across onboarding, new chats, floating bubble, and small background jobs, with full feature parity across features previously locked to Codex or Claude Code:
- **Effort / Variant Selector**: Full `low` / `medium` / `high` / `max` reasoning effort pills mapped to OpenCode `--variant`.
- **Live Context `%` Meter & `/compact`**: Real-time token usage (`input + output + reasoning + cache.read` vs model context window) streamed from OpenCode `step_finish` events, plus full `/compact` conversation summarization & session rotation.
- **Smart Safety Reviewer**: OpenCode can now serve as the on-phone AI safety reviewer (`Settings → Safety`) for risky taps and actions.
- **Sessions History, Full Transcripts & Resume**: `Monitor → Sessions` discovers OpenCode sessions (`~/.local/share/opencode/storage/session/global/ses_*.json` and SQLite storage), renders full transcripts via `opencode export`, supports **Continue in a new chat** (`adopt` with `ses_...` IDs), and supports **Load earlier messages** for truncated histories.
- **OpenCode Web Studio (`Settings → Remote Control`)**: Toggle **OpenCode Web Studio** (`opencode web --hostname 0.0.0.0 --port 4096`) on or off to use OpenCode from any browser on your Wi-Fi or Tailscale network.
- **In-App 1-Tap API Key Setup**: Configure **OpenRouter**, **Google Gemini**, **Anthropic**, **OpenAI**, **DeepSeek**, **Groq**, or **xAI** keys directly inside the OpenCode setup screen — automatically synced to both `/root/.local/share/opencode/auth.json` (`0600`) and `/root/.buddy/opencode-keys.env` (`0600`) for OpenCode 1.x & 2.x compatibility.

### 4. OpenCode **Full Turbo** Engine
- **Persistent Warm Daemon (`OpenCodeDaemon` + `linux/opencode-warm`)**: Keeps `opencode serve --hostname 127.0.0.1 --port 4097` pre-warmed inside Alpine Linux with MCP phone tools already initialized, and dynamically binds each active chat turn via `POST /warm-bind` so `opencode run --attach http://127.0.0.1:4097` starts responding immediately without cold Node/Bun + MCP startup lag.
- **Turn-1 Instant Screen Pre-Read**: Automatically attaches a scrubbed accessibility snapshot of the foreground app (`[Current phone screen — pre-read to save a tool round-trip]`) on the first bubble turn (skipping password fields, lockscreens, and blocked apps) to eliminate an entire `read_screen` tool round-trip.
- **Cached Model Discovery & Concise Tool Prompt**: Caches `opencode models` for 10 minutes instead of blocking every `ping`, trims redundant prompt overhead when MCP schemas are already attached, and automatically retries transient Turn-1 free-tier rate limits (`429` / `ProviderModelNotFoundError`).

---

## Building from Source

```bash
# Run the Linux helper & OpenCode integration test suite (50 fixtures and runs)
bash linux/test/run.sh

# Build & sign the release APK (outputs build/elu-release.apk)
./build.sh
```
