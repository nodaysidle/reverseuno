# reverseuno handoff

Branch `feat/omarchy-native`, HEAD `41761c2` (docs(agents): say how to verify a change). Updated 2026-11-30.

## Goal

Land the Mistral speech-to-text provider next to Deepgram and close the 2026-11-30 code audit, then commit once the
app has been used for real in Hyprland.

## Done (all uncommitted in the working tree)

Owner's in-progress Mistral work:
- Provider setting with a key per provider (Deepgram, Mistral); Settings UI for both.
- Mistral batch transcription and realtime stream in `src/stt.cpp`.

Audit fixes, 2026-11-30:
- Mic unplug no longer crashes: `src/capture.cpp` handles `stateChanged` queued.
- Mistral live stream sends language and vocabulary in `session.update`.
- Dead code removed: `isHeadlessCommand`, `Stt::busy`, `Theme::readAccent`.
- CLI error strings translated; `Config::save` errors and the paste "timeout" error translated too.
- Vocabulary field counts as typing for shortcuts, and shows the saved (trimmed, de-duplicated) list again after
  editing (`src/Main.qml`).
- A cancel during a running paste still restores the clipboard and marks the text delivered
  (`Backend::onInsertFinished`).
- Cleanup prompt no longer assumes English and forbids translating.
- Theme colour defaults exist once: `Palette` in `src/theme.h`, held as `Theme::m_palette`.
- Hotkey/autostart installs keep only the 3 newest `<file>.bak.*` backups (`src/hypr.cpp`, test
  `hyprKeepsOnlyTheThreeNewestBackups`).
- SPEC.md, AGENTS.md, GLOSSARY.md, src/SKILL.md updated for Mistral; SPEC.md also states the keep-3 backup rule.
- `.gitignore` now lists `.optim-jev/` and `plans/` (local artifacts, never commit them).
- `./bin/build` warning-free, `./bin/test` 92 passed.

## Left

- Nothing is committed.
- The app has not been launched in a real Hyprland session since these changes. Owner rule: not done until it is
  launched the normal way and the main flows (dictate, paste, cancel, Setup installs, provider switch) are used.
- No live run against Deepgram, Mistral or OpenRouter yet.

## Key files

- `src/stt.cpp`, `src/stt.h`: Deepgram and Mistral batch and stream.
- `src/backend.cpp`, `src/backend.h`: state machine, settings, paste/cancel handling.
- `src/config.cpp`, `src/config.h`: settings file, per-provider keys.
- `src/capture.cpp`: microphone capture.
- `src/hypr.cpp`: managed Hyprland blocks and backups.
- `src/theme.cpp`, `src/theme.h`: Omarchy theme colours.
- `src/Main.qml`, `src/i18n/en.json`: UI and its string catalog.
- `tests/reverseuno_tests.cpp`; `SPEC.md`, `GLOSSARY.md`.

## Open questions

- Does Mistral's batch endpoint accept one repeated `context_bias` multipart field per vocabulary word? That is what
  `src/stt.cpp` sends; not yet confirmed against Mistral's docs.
