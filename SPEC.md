# reverseuno behaviour spec

The contract the code follows. Where code and this file disagree, fix one of them deliberately.

## Scope

Hold a key, speak, release: the text is inserted into the window that was active when the key went
down. One native binary (C++, Qt Quick). Two speech providers, picked in Settings: Deepgram (default) or
Mistral. A vocabulary list and an opt-in cleanup pass are the only text helpers. No snippets, stats or saved
history: the window lists this run's transcripts (the last 50), in memory.

## Session

`idle -> listening -> transcribing -> inserting -> done`, or `error`. `start`, `stop`, `cancel` and
`toggle` act on one session at a time.

- `start` while a session runs is refused ("busy"). Without a key or a microphone it ends in `error`.
- A clip under 250 ms, or with no frame above the speech threshold, produces no text ("Too short" /
  "No speech heard") and returns to `idle`.
- Recording stops itself at 5 minutes.
- `cancel` aborts capture, the socket and any request, and returns to `idle`. `stop` outside `listening` is refused.
  A paste that is already running cannot be stopped: the text still lands, counts as delivered, and the clipboard
  is restored as usual.
- An error keeps its reason in the window until the next `start`.

## Audio

`QAudioSource`, 16 kHz mono int16, in memory only (never on disk). Frames feed the stream live and are kept
for the single-request fallback.

## Speech to text

Both providers work the same way: a live stream while the key is held, and one batch request with the whole
WAV clip when the stream failed, timed out or gave no final text. `reverseuno transcribe` uses the batch
request. Frames recorded while the socket connects are queued (up to 20 MB) and flushed on open. Interim text
is shown; only final text is inserted. On stop the stream is closed and waited on for at most 2.5 s.

Deepgram (model `nova-3`):

- Stream: `wss://api.deepgram.com/v1/listen?model=nova-3&encoding=linear16&sample_rate=16000&channels=1&interim_results=true&smart_format=true&punctuate=true&endpointing=300&utterance_end_ms=1000&language=<code|multi>`,
  header `Authorization: Token <key>`, `{"type":"KeepAlive"}` every 8 s. `is_final` segments accumulate. On stop
  send `{"type":"CloseStream"}` and wait for `Metadata`.
- Batch: `POST https://api.deepgram.com/v1/listen?model=nova-3&smart_format=true&punctuate=true&language=<code>`
  (`detect_language=true` for auto) with the WAV clip.

Mistral (models `voxtral-mini-transcribe-realtime-3` for the stream, `voxtral-mini-transcribe-3` for batch):

- Stream: `wss://api.mistral.ai/v1/audio/transcriptions/realtime?model=<model>`, header `Authorization: Bearer <key>`.
  After `session.created` send `session.update` (`audio_format` `pcm_s16le` at 16 kHz, `language` unless auto,
  `context_bias` with the vocabulary), then frames as base64 `input_audio.append`. `transcription.text.delta`
  is the interim text. On stop send `input_audio.end` and wait for `transcription.done`, whose text is the result.
- Batch: `POST https://api.mistral.ai/v1/audio/transcriptions`, multipart form: `model`, `language` unless auto,
  one `context_bias` field per vocabulary word, and the WAV as `file`.

Both:

- `REVERSEUNO_STT_URL` and `REVERSEUNO_STT_WS_URL` override the endpoints (tests).
- A 401 or 403 reads "Deepgram rejected the API key" or "Mistral rejected the API key"; the key is never logged or echoed.

## Vocabulary and cleanup

- Vocabulary: a comma-separated list of words to spell exactly, saved in the settings file. At most 100 are
  sent. Deepgram gets them as `keyterm` parameters, only when a language is set (not with auto); Mistral gets
  them as `context_bias`.
- Cleanup ("Fix misheard words"): off by default, and only available when `OPENROUTER_API_KEY` is in the
  environment. After transcription the text (never audio) goes to OpenRouter
  (`anthropic/claude-haiku-5.5`, `REVERSEUNO_CLEANUP_URL` overrides the endpoint for tests) to fix misheard
  words, grammar and punctuation without translating. It fails open: an error, a 6 s timeout, an empty reply
  or a much longer one keeps the original transcript.

## Insertion

Modes: `paste` (default), `type`, `copy`. The active Hyprland window is read at key down
(`hyprctl -j activewindow`) and refocused if it changed (`hyprctl dispatch focuswindow address:<addr>`, then the
Lua form). If focus cannot be restored, or paste fails, the text stays on the clipboard and an error is reported.

Paste: snapshot the clipboard, `wl-copy` the text, Ctrl+V via `wtype` (Shift+Insert when the window class is a
terminal or code editor: ghostty, monstar, alacritty, kitty, foot, wezterm, xterm, konsole, code, cursor, zed, windsurf,
jetbrains and its IDEs), then after 500 ms restore the snapshot only if the clipboard still equals what was written.
A clipboard that held something other than text or a PNG is left alone rather than cleared.
`type` pipes the text to `wtype -`. The text waits until 180 ms after the key came up.

## Settings and key

`~/.config/reverseuno/config.json`, mode 0600 in a 0700 folder, written atomically; a corrupt file is moved
aside. It holds the provider, one key per provider, language, insert mode, microphone, the HUD switch, the
cleanup switch and the vocabulary. Key: `DEEPGRAM_API_KEY` or `MISTRAL_API_KEY` for the chosen provider, else
that provider's saved key. The window never reads a key back.

## Setup, hotkeys and autostart

A Setup view lists: key (write-only field), microphone (picker), tools (`wl-copy`, `wl-paste`, `wtype`, `hyprctl`,
`ffmpeg`, with the `omarchy pkg add ...` command for the missing ones), hotkeys, autostart. It opens by itself
when the key, microphone or a tool is missing, and from the Setup button or the tray menu.

Hotkeys (keysym names, so they work on every layout): hold `F8` = start on press, stop on release; `SUPER + U` toggles;
`F12` cancels. `Install hotkeys` and `Install autostart` each maintain one block between `-- >>> reverseuno` and
`-- <<< reverseuno` in `bindings.lua` (`o.bind_hold`, `o.bind`, and an `o.window` rule: float, centre, 980x660) and
`autostart.lua` (`o.launch_on_start("<binary> daemon")`), using the absolute binary path (`/usr/bin/reverseuno`, else
`PATH`, else the running binary). An existing marked block, including an old one, is replaced in place and nothing
outside the markers changes. Before a change the file is copied to `<file>.bak.<epoch>`, written atomically (through a
symlink if it is one), then `hyprctl reload` and `hyprctl configerrors` run; a new error restores the old file and
reloads again, and the error is shown in the window. After a successful install only the 3 newest backups of
that file are kept. A second install changes nothing. `REVERSEUNO_HYPR_DIR`
overrides `~/.config/hypr`. Right Super is never bound.

## Tray

A StatusNotifierItem (`Qt.labs.platform` `SystemTrayIcon`) shows `src/tray.svg` recoloured to the theme accent and
redrawn when the accent changes; a white badge while listening, a dimmed N while transcribing, a red badge on error.
The tooltip is the state word. Left click shows or hides the window; the menu has Start/Stop dictation, Open reverseuno,
Setup and Quit.

## HUD

A small floating pill at the top centre of the screen (a layer-shell overlay on Wayland; it never takes focus),
on by default with a "Show floating HUD" switch in Settings. It shows moving waves while listening,
transcribing and inserting, the result for 0.8 s when done, and the error for 4 s; a click on the error opens
the window.

## Control

Single instance on the session bus, `io.github.nodaysidle.Reverseuno`, object `/`, methods `Start`, `Stop`,
`Toggle`, `Cancel`, `Show`, `Quit`. CLI: see the README. Non-window commands run with `QT_QPA_PLATFORM=offscreen`.

## Window

One `ApplicationWindow` (title and app id `reverseuno`), Material dark or light, colours and corner radius from the Omarchy
theme and Hyprland, strings through the Omarchy language. Shows the state, a level meter, interim and last
transcript, this run's history, an error banner for missing tools, key, microphone or network, and settings.
Keys: Space, Ctrl+C or Enter, S or Ctrl+comma, `?`, Q to quit, Esc to close a panel, cancel a session or hide the
window. Closing the window hides it.

## Acceptance

`bin/build` has no compiler or QML warnings. `bin/test` passes. A real microphone and real paste can only
be checked by hand on a Hyprland session.
