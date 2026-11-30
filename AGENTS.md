# AGENTS.md

## Rules

- No audio on disk (frames stay in memory); no analytics or telemetry. API keys are never logged or echoed to the window; each goes only to its own service (Deepgram or Mistral, whichever is the chosen provider; OpenRouter for the opt-in "Fix misheard words" pass, which sends transcript text, never audio).
- Hyprland config is edited only by the Setup buttons, inside the managed marked blocks.
- Every visible string is `qsTr`/`tr` with a key in `src/i18n/en.json` (a test enforces it).
- No file dialogs; if one is ever needed use `org.freedesktop.portal.FileChooser`, never `QFileDialog`.
- No stubs or incomplete handlers in the dictation pipeline.
- Verify: `./bin/build` then `./bin/test`; both must exit 0.

## Agent skills

### Issue tracker

Issues live in GitHub Issues for `nodaysidle/reverseuno` (via `gh`). See `docs/agents/issue-tracker.md`.

### Domain docs

Single-context: one `GLOSSARY.md` + `docs/adr/` at the repo root. See `docs/agents/domain.md`.
