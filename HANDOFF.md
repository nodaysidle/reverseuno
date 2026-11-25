# ReverseUno Handoff — Review Fixes & Floating HUD Pill

## 1. Summary & Current State

- **Branch**: `feat/omarchy-native` (HEAD: `5ca6b60`, `Rewrite as a native Omarchy Qt Quick app`)
- **Build & Test Verification**:
  - `bin/build`: **PASS** with **0 compiler warnings** (`-DHAVE_LAYERSHELLQT -lLayerShellQtInterface` linked into `build/reverseuno`).
  - `bin/test`: **85 passed, 0 failed, 0 skipped** (Qt Test, offscreen), including 6 new C++ regression tests, `showHud` persistence/corrupt-config fallback tests, and `*.qml` i18n catalog coverage.
  - Runtime QML smoke test (`QT_QPA_PLATFORM=offscreen`): `Main.qml` and `Hud.qml` load with 0 QML errors or binding warnings.
- **Installed Package**: `reverseuno 0.3.0-1` built via `makepkg -f` and installed via `sudo pacman -U` (`/usr/bin/reverseuno`), with `layer-shell-qt` added to `pkgbuild/PKGBUILD` `depends` and `libLayerShellQtInterface.so.6` dynamically linked.
- **Uncommitted Working Tree** (21 modified tracked files, `+737 / -150`, plus 1 new source file):
  - **Modified**: `pkgbuild/PKGBUILD`, `reverseuno.pro`, `src/Main.qml`, `src/backend.cpp`, `src/backend.h`, `src/capture.cpp`, `src/cli.cpp`, `src/config.cpp`, `src/config.h`, `src/hypr.cpp`, `src/i18n/en.json`, `src/main.cpp`, `src/paste.cpp`, `src/paste.h`, `src/resources.qrc`, `src/stt.cpp`, `src/stt.h`, `src/theme.cpp`, `src/theme.h`, `src/tray.cpp`, `tests/reverseuno_tests.cpp`
  - **Added**: `src/Hud.qml`
  - **Untracked (local workspace artifacts, do not commit)**: `.optim-jev/`, `plans/`

---

## 2. Code Review Findings & Fixes

### Critical
1. **Unchecked `QJsonArray::first()` & missing HTTP 200 validation on Deepgram responses** (`src/stt.cpp`)
   - *Issue*: Calling `.first()` on empty `channels`/`alternatives` arrays asserted `!isEmpty()` (`SIGABRT` in debug, UB in release). Mid-body network errors or malformed JSON on HTTP 200 produced `ok=true, text=""` ("No speech heard").
   - *Fix*: Replaced `.first()` with `.at(0)` at all three JSON parse sites; validated `reply->error() == QNetworkReply::NoError` and `QJsonParseError` before marking batch results `ok=true`.
2. **Stream error/timeout during `finish()` pasted truncated/interim text instead of falling back to batch STT** (`src/stt.cpp`, `src/backend.cpp`)
   - *Issue*: `SttStream::complete()` treated non-empty text (including unfinalized `m_interim`) as `ok=true` even after WebSocket error or `m_finishTimeout`, skipping `runBatch()`. Empty interim frames also left stale `m_interim`.
   - *Fix*: Updated `SttStream::complete(bool allowSuccess)` so errors/timeouts return `ok=false` (triggering `runBatch()` on the full in-memory clip), built final `SttResult::text` from `m_finals` only, and cleared `m_interim` on empty interim frames.

### Major
3. **TOCTOU exposure of Deepgram API key on disk** (`src/config.cpp`)
   - *Issue*: `~/.config/reverseuno` was created with `0755` and `QSaveFile` wrote plaintext `apiKey` under default umask (`0644`) before `chmod 0600`.
   - *Fix*: Enforced `0700` on the config directory and called `file.setPermissions(ReadOwner | WriteOwner)` immediately after `file.open()` (before `file.write()`), checking the return value.
4. **Clipboard restore race on rapid dictations & wiping unsupported MIME types** (`src/backend.cpp`, `src/paste.h`, `src/paste.cpp`)
   - *Issue*: `deliver()` called `insert()` before `flushRestore()`, losing the user's original clipboard on back-to-back dictations within 500ms; `Paste::restore()` ran `wl-copy --clear` on non-text/non-PNG MIME types (e.g. `image/jpeg`, `text/uri-list`). Also fixed single-shot `m_restoreTimer.isActive()` gating restoration on timer expiry.
   - *Fix*: Flushed pending clipboard restore before `insert()` snapshots the clipboard; added `Snapshot::hasOther` to skip `wl-copy --clear` when unsupported MIME types were present; ensured `~Backend()`/`quit()` wait for `m_pool` before synchronous `flushRestore(true)`.
5. **Use-after-destruction in `Stt` and `SttStream`** (`src/stt.h`, `src/stt.cpp`)
   - *Issue*: Missing destructors allowed `~QWebSocket()` / `~QNetworkAccessManager()` to emit signals into already-destroyed sibling members.
   - *Fix*: Added `~Stt()` and `~SttStream()` calling `abort()`.
6. **Main-thread blocking in `deliver()` / `Paste::insert()`** (`src/backend.h`, `src/backend.cpp`, `src/paste.cpp`)
   - *Issue*: `QThread::msleep(settleMs)` and synchronous `QProcess::waitForFinished()` calls froze the Qt GUI and D-Bus event loop, preventing `"inserting"` from painting and timing out CLI calls.
   - *Fix*: Replaced blocking sleep/process waits with `m_settleTimer` + a serialized 1-thread `QThreadPool` (`m_pool`) guarded by generation counter `m_deliveryGen`.
7. **`reverseuno transcribe` `ffmpeg` stderr deadlock & unbounded input** (`src/cli.cpp`)
   - *Issue*: Reading only `stdout` deadlocked when `ffmpeg` wrote >64 KB to `stderr`; no timeout or PCM cap risked OOM/WAV overflow; `-` flags and `name:part.mp3` protocol strings were unguarded.
   - *Fix*: Drained capped `stderr` in the read loop, enforced a 60s timeout and 100 MB PCM cap, rejected leading `-` flags, and passed `"file:" + QFileInfo(file).absoluteFilePath()` to `ffmpeg -i`.
8. **Waveform `Repeater` churn & `ComboBox` state desync** (`src/Main.qml`, `src/i18n/en.json`)
   - *Issue*: `Repeater { model: backend.levels }` recreated 48 `Rectangle` delegates 20–50×/s; declarative `ComboBox.currentIndex` bindings broke after user interaction; unplugged saved mics silently displayed `"Default microphone"`.
   - *Fix*: Switched `Repeater` to `model: 48` bound to `backend.levels[index]`; synchronized Settings/Setup `ComboBox`es via `Binding on currentIndex` + `onModelChanged`; surfaced disconnected saved microphones as `"%1 (disconnected)"`.
9. **Shortcut leakage, destructive `Escape`, missing `"inserting"` UI & drawer UX** (`src/Main.qml`, `src/backend.h`, `src/backend.cpp`, `src/i18n/en.json`)
   - *Issue*: `Space`/`Enter`/`Ctrl+C` fired inside Setup/Help drawers; `Escape` killed the daemon; drawers lacked click-to-dismiss scrims and scrollbars; `"inserting"` had no distinct UI state; error banner had no dismiss button.
   - *Fix*: Guarded shortcuts with `!win.setupVisible && !win.helpVisible`; changed `Escape` to `backend.cancel()` when busy or `win.hide()` when idle; added backdrop scrims and `ScrollBar.vertical`; added `"inserting"` pill styling + `"Inserting…"` status text; added error banner `"Dismiss"` button wired to `backend.clearError()`.
10. **1s `hyprctl` polling loop, hardcoded colors & stale live-retranslate bindings** (`src/theme.h`, `src/theme.cpp`, `src/Main.qml`)
    - *Issue*: `m_roundingPoll` spawned `hyprctl` every 1s indefinitely (~28k spawns/8h); surface colors were hardcoded dark grays; JS `stateWord()` wrapper did not reliably re-evaluate on `QQmlEngine::retranslate()`.
    - *Fix*: Removed the 1s timer in favor of a Hyprland `.socket2.sock` `configreloaded>>` `QLocalSocket` listener + `refreshRounding()` on window show; parsed and exposed live Omarchy `colors.toml` palette properties (`dark`, `background`, `surface`, `surfaceAlt`, `border`, `foreground`, `muted`, `danger`, `success`, `warning`); replaced `stateWord()` with reactive `stateText` using direct `qsTr()` bindings.

### Minor
11. **Audio capture ownership & tail clipping** (`src/backend.h`, `src/backend.cpp`, `src/capture.cpp`): Passed `nullptr` parent to `std::make_unique<MicCapture>(nullptr)` (removing dual ownership), removed unused `m_streamUsable`, cleared `m_pcm` immediately after WAV encoding, and drained `m_io->readAll()` + disconnected `m_io` before `m_source->stop()`.
12. **Headless CLI crash on unknown commands** (`src/main.cpp`): Set `QT_QPA_PLATFORM=offscreen` for all commands other than `open` and `daemon`.
13. **Tray icon temp path** (`src/tray.cpp`): Replaced predictable `/tmp/reverseuno-tray` fallback with `QStandardPaths::CacheLocation`.
14. **`Theme` destructor signal safety** (`src/theme.cpp`): Disconnected `m_roundingProcess` and `m_hyprSocket` before `kill()` in `~Theme()`.
15. **Small safety cleanups** (`src/hypr.cpp`, `src/paste.cpp`): Escaped `\n`/`\r` in `Hypr::luaString()`; corrected focus-lost error text when `copyText()` fails.
16. **Accessibility & labeling** (`src/Main.qml`, `src/i18n/en.json`): Labeled all 3 Settings `ComboBox`es (`Language`, `Insert mode`, `Microphone`) and made history rows keyboard-focusable with `Accessible.role` / `Accessible.name`.
17. **Regression tests** (`tests/reverseuno_tests.cpp`): Added 6 C++ regression tests (malformed/empty Deepgram JSON, stream error -> batch fallback, connected `SttStream` destruction, unsupported MIME clipboard preservation, back-to-back dictation clipboard race, `clearError()`), `showHud` config persistence/fallback assertions, and `*.qml` i18n coverage.

---

## 3. Floating HUD Pill (UI/UX QoL)

- **Architecture** (`src/Hud.qml`, `src/resources.qrc`, `reverseuno.pro`, `src/main.cpp`, `pkgbuild/PKGBUILD`):
  - Full-capsule dark floating pill (`height: 38`, `radius: height / 2`) positioned top-center below the Omarchy bar (`y: 44`).
  - Uses `LayerShellQt::Window` (`LayerOverlay`, `AnchorTop`, `margins(0, 44, 0, 0)`, `exclusiveZone(-1)`, `KeyboardInteractivityNone`, `activateOnShow(false)`, `wantsToBeOnActiveScreen(true)`) so it floats above fullscreen/tiled apps without stealing keyboard focus.
  - Guarded by `HAVE_LAYERSHELLQT` (detected in `reverseuno.pro`) and `QGuiApplication::platformName().startsWith("wayland")` so offscreen tests and non-Wayland runs remain unaffected.
- **Live Omarchy `colors.toml` Dark-Pill Theming** (`src/theme.h`, `src/theme.cpp`):
  - Exposes live `hudBackground`, `hudBorder`, and `hudSilver` properties derived from Omarchy's `colors.toml`, subtly tinted to the active theme while staying dark and legible even under light Omarchy themes.
- **Organic Wave Visualizer** (`src/Hud.qml`):
  - 3-layer muted-silver undulating wave ribbons rendered on `Canvas` with Hann edge tapering so waves fade cleanly to flat at both ends.
  - Gentle drift when quiet, smooth amplitude envelope driven by `backend.levels` while speaking, and calm low-amplitude shimmer during `transcribing`/`inserting`.
  - Animation `waveTimer` is gated on `hud.visible && hud.showWaves` (zero idle CPU).
- **State Lifecycle**:
  - `listening` / `transcribing` / `inserting`: active pill with live waves / shimmer.
  - `done`: brief 800ms confirmation, then smooth opacity fade-out.
  - `error`: compact clickable status pill for 4s that opens the main window on tap.
  - `idle`: smooth fade-out and hide.
- **Setting** (`src/config.h`, `src/config.cpp`, `src/backend.h`, `src/backend.cpp`, `src/Main.qml`, `src/i18n/en.json`):
  - `showHud` boolean persisted in `config.json` (default `true`), exposed on `Backend`, and controlled via a **"Show floating HUD"** `Switch` in Settings.

---

## 4. What This Improves

- **Reliability**: Eliminates crash vectors on malformed Deepgram payloads and destructor races; guarantees full-clip batch fallback on WebSocket drop/timeout; prevents `ffmpeg` deadlocks in CLI transcription; preserves clipboard contents across rapid dictations and arbitrary MIME types.
- **Security & Privacy**: Closes the API key file-permission TOCTOU window (`0700` dir, `0600` before write), removes predictable `/tmp` tray fallback, and hardens `ffmpeg` argument handling against flag/protocol injection.
- **UI & Event-Loop Responsiveness**: Non-blocking paste/restore keeps the GUI and D-Bus responsive during insertion; eliminates 20–50×/s QML delegate churn; fixes shortcut leakage, destructive `Escape`, and Settings/Setup control sync.
- **CPU & Power**: Removes ~28,000 idle `hyprctl` process spawns per 8-hour session via event-driven Hyprland IPC; gates HUD `Canvas` animation strictly to active visibility.
- **Hold-to-Talk UX**: Gives immediate, non-intrusive peripheral feedback in daemon mode without opening the 980×660 window or stealing focus from the target app.

---

## 5. Verification & Next Steps

### Re-verify Build & Tests
```bash
cd /home/arch/dev/nodaysidle/reverseuno
bin/build
bin/test
```

### Launch Daemon
```bash
reverseuno daemon &
# or launch the full window:
reverseuno &
```

### Commit Changes
All changes are currently uncommitted on `feat/omarchy-native`. Stage only the tracked changes and `src/Hud.qml` (leaving untracked `.optim-jev/` and `plans/` out):
```bash
git status --short
git add pkgbuild/PKGBUILD reverseuno.pro src/ tests/ HANDOFF.md
git commit -m "fix: harden STT/clipboard/UI and add LayerShell floating HUD pill"
```
