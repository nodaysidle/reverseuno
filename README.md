<div align="center">

<img src="docs/logo.svg" width="76" alt="reverseuno logo" />

# reverseuno

**Push-to-talk dictation for [Omarchy](https://omarchy.org) and Hyprland.**<br/>
Hold a key, speak, release — the text lands in the window you were typing in.

<p>
  <img src="https://img.shields.io/badge/Omarchy-Hyprland-ffd60a?style=flat-square&labelColor=0b0b0c" alt="Omarchy / Hyprland" />
  <img src="https://img.shields.io/badge/C%2B%2B17-Qt%206%20Quick-0b0b0c?style=flat-square&labelColor=1f2328" alt="C++17 & Qt 6 Quick" />
  <img src="https://img.shields.io/badge/STT-Deepgram%20%7C%20Mistral-0b0b0c?style=flat-square&labelColor=1f2328" alt="Deepgram and Mistral STT" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0b0b0c?style=flat-square&labelColor=1f2328" alt="MIT License" /></a>
</p>

<p>
  <a href="#quick-start">Quick Start</a> &middot;
  <a href="#how-it-works">How It Works</a> &middot;
  <a href="#commands">Commands</a> &middot;
  <a href="#shortcuts">Shortcuts</a> &middot;
  <a href="#privacy">Privacy</a> &middot;
  <a href="#android">Android</a>
</p>

<br/>

<img src="docs/screenshot.png" width="780" alt="reverseuno window showing a dictated transcript and session history" />

*Native Qt 6 window following the active Omarchy theme and language live.*

</div>

---

- **Single native binary** — C++17 and Qt 6 Quick (`qmake6` + `make`), syncing live with your Omarchy theme and locale.
- **Dual STT providers** — live WebSocket streaming with automatic batch fallback on **Deepgram** (`nova-3`) or **Mistral** (`voxtral-mini-transcribe-realtime-3` / `voxtral-mini-transcribe-3`).
- **Floating Wayland HUD** — optional non-focus-stealing layer-shell pill (`layer-shell-qt`) with live waveform and status, plus a themed system tray icon.
- **RAM-only audio** — 16 kHz mono capture stays in memory and is never written to disk.

---

## Quick Start

### 1. Install

```sh
bin/install   # runs makepkg -fsi: installs /usr/bin/reverseuno, desktop entry, and icon
```

`bin/install` builds from the current working tree, uncommitted changes included.

<details>
<summary>Runtime dependencies &amp; building from source</summary>

**Runtime packages:**

```sh
qt6-base qt6-declarative qt6-multimedia qt6-svg qt6-wayland qt6-websockets \
layer-shell-qt ffmpeg wl-clipboard wtype hyprland
```

Any missing tool or package is reported in the Setup view.

**Build and test in place:**

```sh
bin/build && build/reverseuno
bin/test
```

</details>

### 2. First-run setup

Launch `reverseuno` — the built-in **Setup** checklist opens automatically when a key, microphone, or tool is missing:

1. **Speech-to-text API key** — pick **Deepgram** (default) or **Mistral** and paste your key in Setup or Settings (<kbd>S</kbd>). Saved to `~/.config/reverseuno/config.json` (mode `0600`) and never shown again.
2. **Tools check** — missing utilities are listed with their exact install command (for example, `omarchy pkg add wl-clipboard wtype`).
3. **Hotkeys & autostart** — click **Install hotkeys** and **Install autostart** to configure Hyprland safely in one click.

> [!TIP]
> Environment variables override saved keys: `DEEPGRAM_API_KEY` (Deepgram), `MISTRAL_API_KEY` (Mistral), and `OPENROUTER_API_KEY` (for the opt-in transcript cleanup pass).

### Default hotkeys

| Key | Action |
|---|---|
| <kbd>F8</kbd> *(hold)* | Press to start dictating, release to stop and insert |
| <kbd>SUPER</kbd> + <kbd>U</kbd> | Toggle dictation on/off |
| <kbd>F12</kbd> | Cancel active dictation |

- **Daemon & window:** `reverseuno daemon` starts hidden at login; `reverseuno open` (or the app launcher) shows the window. Closing the window hides it; <kbd>Q</kbd> quits.
- **Tray icon:** sits in the bar in your theme accent with a listening/error badge. Left-click toggles the window; right-click opens Start/Stop, Open, Setup, and Quit.

<details>
<summary>Manual Hyprland config &amp; safety guarantees</summary>

**Install hotkeys** writes a marked block into `~/.config/hypr/bindings.lua` (plus a floating centered `980x660` window rule), and **Install autostart** writes to `~/.config/hypr/autostart.lua`:

```lua
-- ~/.config/hypr/bindings.lua
o.bind_hold("F8", "reverseuno: start dictating", "/usr/bin/reverseuno start", "reverseuno: stop dictating", "/usr/bin/reverseuno stop")
o.bind("SUPER + U", "reverseuno: toggle dictation", "/usr/bin/reverseuno toggle")
o.bind("F12", "reverseuno: cancel dictation", "/usr/bin/reverseuno cancel")

-- ~/.config/hypr/autostart.lua
o.launch_on_start("/usr/bin/reverseuno daemon")
```

Both blocks live between `-- >>> reverseuno` and `-- <<< reverseuno` markers and are updated in place without touching the rest of the file. Before any edit, reverseuno backs up the file to `<file>.bak.<epoch>`, writes atomically, runs `hyprctl reload` and `hyprctl configerrors`, and rolls back automatically if Hyprland reports a new error. Running install twice is a no-op. Set `REVERSEUNO_HYPR_DIR` to target another folder.

</details>

---

## How It Works

```mermaid
flowchart LR
    A["Hold F8"] --> B["Capture 16 kHz (RAM)"]
    B --> C["Stream STT (Deepgram / Mistral)"]
    C -. "fallback" .-> D["Batch STT (same RAM clip)"]
    C --> E["Optional Cleanup (OpenRouter)"]
    D --> E
    E --> F["Restore Focus & Insert"]
```

- **Guards & limits:** taps under 250 ms and silent clips produce nothing; one session runs at a time and stops automatically after 5 minutes.
- **Vocabulary & cleanup:** add comma-separated vocabulary words in Settings (sent as Deepgram keyterms when a language is set), or opt into **Fix misheard words** (uses OpenRouter `anthropic/claude-haiku-5.5` on transcript text only).
- **Insert modes:** choose `paste` (default), `type` (`wtype`), or `copy` (clipboard only) in Settings.

<details>
<summary>Paste, clipboard &amp; fallback details</summary>

1. Releasing the key closes the WebSocket stream and waits up to 2.5 s for the final text. If the stream fails or returns nothing, the in-memory clip is sent in a single batch request instead.
2. In `paste` mode, reverseuno writes the text via `wl-copy`, returns focus to the window you started in if focus moved, and sends <kbd>Ctrl</kbd>+<kbd>V</kbd> (or <kbd>Shift</kbd>+<kbd>Insert</kbd> in terminals and code editors).
3. Your previous clipboard is restored afterward, only if the clipboard still holds what reverseuno wrote. If focus return or paste fails, the text stays on the clipboard and the window explains why.

</details>

---

## Commands

| Command | Description |
|---|---|
| `reverseuno` / `reverseuno open` | Show the window, or raise the running instance |
| `reverseuno daemon` | Start hidden in the background (for `exec-once` / autostart) |
| `reverseuno start` / `stop` / `toggle` | Control the running instance (exits `1` if none is running) |
| `reverseuno cancel` | Abort the active recording or transcription |
| `reverseuno quit` | Quit the running instance |
| `reverseuno transcribe FILE [--json]` | Transcribe any `ffmpeg`-readable audio file via the active provider |
| `reverseuno skill install [--dir DIR]` | Install the agent skill (default `~/.claude/skills/reverseuno/SKILL.md`) |
| `reverseuno --version` / `help` | Print version or CLI usage |

<details>
<summary>D-Bus interface &amp; JSON output</summary>

- **Session bus:** `io.github.nodaysidle.Reverseuno` exposing `Start`, `Stop`, `Toggle`, `Cancel`, `Show`, and `Quit`.
- **Headless commands:** every subcommand except `open` and `daemon` runs without a display.
- **File transcription:** `reverseuno transcribe` always uses the single-request batch path. With `--json`, it prints `{"text","durationMs","language"}` to stdout and exits `0` on success or `1` with errors on stderr.

</details>

---

## Shortcuts

| Key | Action |
|---|---|
| <kbd>Space</kbd> | Start or stop dictating |
| <kbd>Ctrl</kbd>+<kbd>C</kbd> or <kbd>Enter</kbd> | Copy the last transcript |
| <kbd>S</kbd> or <kbd>Ctrl</kbd>+<kbd>,</kbd> | Open Settings (provider, API key, language, insert mode, mic, HUD pill, vocabulary, cleanup) |
| <kbd>?</kbd> | Toggle keyboard shortcut overlay |
| <kbd>Esc</kbd> | Close open overlay, cancel active dictation, or hide the window |
| <kbd>Q</kbd> | Quit reverseuno (confirms if a dictation is active or uninserted) |

---

## Privacy

> [!NOTE]
> No telemetry, no account. Audio stays in memory and is sent only to your chosen STT provider (Deepgram or Mistral) while you dictate. If you enable the opt-in cleanup pass, only the transcript text is sent to OpenRouter. Saved API keys are stored with `0600` permissions and are never logged or shown again.

---

## Android

Looking for mobile dictation? Android APK builds are published separately on GitHub Releases:
latest release **[`android-v0.2.9`](https://github.com/nodaysidle/reverseuno/releases/tag/android-v0.2.9)** · [All Releases](https://github.com/nodaysidle/reverseuno/releases).

<details>
<summary>Coming from the older Electron version?</summary>

The native Qt 6 rewrite intentionally drops persistent history, snippets, and usage stats to stay minimal — the window keeps only the current run's transcripts in memory (while keeping vocabulary keyterms and an opt-in cleanup pass). The previous Electron/TypeScript codebase remains on the `backup/pre-omarchy-native` branch.

</details>

## License

MIT — see [LICENSE](LICENSE).
