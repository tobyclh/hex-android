# Hex Holiday for Android

This fork of [Hex](https://github.com/anomalyco/hex) is a working Android
dictation demo for the OpenCode team. The interaction takes its cue from
Gboard. Speak into an app, watch the words appear at the cursor, fix a name
on the keyboard, and keep talking. The draft stays in the app the whole time.

Consider an **empty editor**. Say “rebuild Chuchu” in a terminal.
The text around the cursor tells a recognizer very little about how to spell
the project. The terminal already knows which project you’re working on.
This fork lets the app offer that spelling when recording starts.

## What changed on Android

We started with [Hex’s Android keyboard at d6e6913](https://github.com/anomalyco/hex/tree/d6e6913cc10e0189343bc705d3a9858475696831/android).
The demo builds on the existing keyboard, vocabulary and dictation settings.

| Change | Why it matters |
| --- | --- |
| [Editable live text](android/app/src/main/java/ly/anoma/hex/keyboard/LiveDraft.kt) | The keyboard uses Android composing text. Typing commits the visible draft. After a short pause in typing, Hex aligns the revised transcript with the previous one and inserts new speech at the cursor. |
| [App-provided context](android/cleanup/editor-context.md) | The focused editor can offer ranked spellings and short excerpts for this recording. A project or room can supply its own vocabulary without adding every name to a global dictionary. |
| [On-device recognition](android/cleanup/asr-lab/jni/README.md) and [desktop Hex cleanup](android/cleanup/tagger/README.md) | Qwen3-ASR 1.7B revises the active segment as you speak. Silero checks for speech during pauses. In English Polished mode, Hex reuses its desktop tagger and adds rules for sentence breaks and spoken corrections. |

**Enter acts on the text you can see.** Plain Enter stops recognition and
performs the editor’s normal action, which may send the message or insert a
newline. Words still being decoded are discarded. Use **✓** or the optional
**left Alt+D** shortcut to finish recognition and include the last words.

## App integrations

Use Android builds from these forks that include the linked changes. Both
integrations are optional.

- **[Chuchu](https://github.com/tobyclh/chuchu)**, an SSH terminal.
  Its [terminal input connection](https://github.com/tobyclh/chuchu/blob/35ac3cc07b5131717dec710524cca959b4a52adf/android/app/src/main/java/com/jossephus/chuchu/ui/terminal/TerminalInputView.kt#L308-L346)
  serves hints from the focused Codex pane. Chuchu selects project names,
  technical terms and recent visible replies. An optional Herdr dictionary
  shares spellings across threads in the same project.
- **[Matrix chat](https://github.com/tobyclh/matrix-client)**, a SchildiChat Revenge fork.
  Its [Compose adapter](https://github.com/tobyclh/matrix-client/blob/3402693f3cffb4cefea4903acb8d196bd1dad209/composeApp/src/androidMain/kotlin/chat/schildi/revenge/compose/composer/DictationInput.android.kt)
  draws on names, frequently used words, the message being replied to and
  recent messages already loaded in the active room or thread.

## Add context to another Android app

For a small glossary, add this to an eligible text editor’s
`onCreateInputConnection` **after** the editor populates `outAttrs`.
Any app can use this path. Only include public spellings, since the selected
keyboard receives the extras whenever the input connection opens.

```kotlin
outAttrs.extras = (outAttrs.extras ?: android.os.Bundle()).apply {
    putStringArrayList(
        "ly.anoma.hex.DICTATION_TERMS",
        arrayListOf("OpenCode", "Chuchu", "SchildiChat")
    )
}
```

For context that changes while the field stays focused, use the
[request and reply protocol](android/cleanup/editor-context.md). These keys
are a Hex convention over Android’s input connection. The editor advertises
support, Hex requests hints once per recording, and the editor replies with
ranked terms and phrases. Decoding proceeds even if the app never replies.
The prototype [limits requests to the two packages above](android/app/src/main/java/ly/anoma/hex/keyboard/EditorContext.kt).
Adding a third dynamic adapter requires a keyboard change too.

To check an integration, offer a distinctive term, start a recording and
inspect **Last Qwen prompt**. Change rooms or projects and repeat. A missing
reply should leave dictation usable. The [context tests](android/app/src/test/java/ly/anoma/hex/speech/DictationContextTest.kt)
cover late replies, ranking and the prompt budget.

## Try the demo

1. [Build the optimized Holiday APK](android/cleanup/README.md#build) and install it alongside Hex. Select Hex Holiday as the keyboard.
2. Check the [arm64 requirements and model hash](android/cleanup/asr-lab/jni/README.md). The APK excludes the weights. Import the [mobile Qwen3-ASR GGUF](android/cleanup/asr-lab/README.md#prepare-the-mobile-model) under **Dictation → Qwen3-ASR 1.7B**.
3. Select English only. Enable **Use Qwen for English** and **Live preview**. Leave translation and **Fast live English** off. For cleanup, choose **Polished** and enable **Clean up what I say**.
4. Start dictating in an empty Codex prompt or Matrix composer. The waveform shows the microphone, then the active hints. Correct a word while speaking and continue the sentence. Finish with **✓**.
5. Open **Dictation → Last Qwen prompt → Show**. Compare the hints with a recording in another room or a plain text field. Check the prompt itself because a correct spelling can also come from cleanup.

**Privacy.** Room excerpts may appear on screen while sharing. The prompt
inspector keeps the last recording’s hints in memory for up to ten minutes.
[Saving audio, transcripts, exact prompts and timing logs](android/cleanup/README.md#recording-retention)
to Downloads is opt-in. Those files survive uninstall.

## What still needs work

Long recordings can fall behind on a busy phone. The current Qwen path
reprocesses the unfinished part of the recording. Corrections near an edit
can also cause missing or repeated words. The [paced replay](android/cleanup/asr-lab/jni/README.md#reproduce-a-paced-replay)
and [timing logs](android/cleanup/README.md#recording-retention) help separate
recognition time from time waiting for the worker.

For upstream adoption, the smallest starting point is the editable draft
and Enter behavior. They work without either companion app. The main design
question for richer context is how users should authorize individual editors
to share excerpts and control their visibility on screen.

## Upstream Hex

<details>
<summary>Desktop features, downloads and contributing to upstream Hex</summary>

<a href="https://opencode.ai"><picture><source media="(prefers-color-scheme: dark)" srcset="https://opencode.ai/brand/badges/opencode-built-with-g-dark-20.svg"><img alt="Built with OpenCode" src="https://opencode.ai/brand/badges/opencode-built-with-g-light-20.svg" height="20" /></picture></a>

Hex is local voice dictation for Mac, Windows and Linux. Hold a key, speak, and
it pastes.

## How it works

- hold the shortcut, speak, then let go
- Hex transcribes on your device and pastes into whatever app you're in
- the first run downloads a speech model; after that nothing leaves your machine
- experimental features live in Labs, at the bottom of the sidebar

## What it does

- hold the shortcut to dictate, or set Shortcut mode to Tap to start and stop
  with a press
- the text lands at the cursor in whatever app you're in
- Option-Shift-V pastes the last dictation again (Ctrl-Alt-V on Windows and Linux)
- History keeps your dictations, searchable, for 7 days by default
- Output runs every dictation through steps you choose (word replacements,
  built-in cleanups, your own scripts, an optional OpenCode rewrite), with
  different steps per app or website
- Vocabulary is one list of names Hex should know; Whisper and Qwen3-ASR read
  it while transcribing, Parakeet models read it with Labs › Vocabulary help
  on, and the OpenCode rewrite uses it
- Annotate records the screen while you draw and talk, on macOS, Linux and
  Windows (GNOME Wayland needs Labs › Annotate on GNOME)
- Turn on Labs › Screenshots on macOS to save and copy a still image.
  In stable builds, press ⌘⇧4 and drag to select an area, or press Space
  and click a window. If macOS uses that shortcut, choose another in the Lab.
  In macOS dev builds, **Open capture toolbar** defaults to ⌃⌥⌘1.
  To skip the toolbar, press ⌃⌥⌘2 and drag to **Capture area**, ⌃⌥⌘4
  and click to **Capture window**, or ⌃⌥⌘5 to **Capture full screen**
  on the display under the pointer. **Copy text** (⌃⌥⌘3) also skips the
  toolbar and shows only **OCR** beside the pointer. Press Escape to cancel
  a selection. Hex keeps your saved shortcuts.

  To use Apple's keys instead, go to **Capture → Screenshots → Shortcuts**
  and choose **Set up…** beside **Use macOS screenshot shortcuts**.
  Confirm to use ⇧⌘3 for full screen, ⇧⌘4 for area and ⇧⌘5 for the toolbar.
  The matching macOS shortcuts stay off when Hex quits. Choose **Restore…**
  in the same row to bring back your previous macOS and Hex bindings.
  Hex keeps any shortcuts you changed after setup.

  Click the thumbnail to edit. To hide
  details, select **Redact** and drag over them, then use **Copy**,
  **Send to…**, or **Save as…** (⌘S or the canvas context menu; stills no
  longer show a **Save** button in the toolbar). Still tools also have
  single-key shortcuts: **P** Pen, **A** Arrow, **B** Box, **T** Text,
  **R** Redact, and **C** Crop. **Annotate** on a card or history entry
  opens markup and never starts recording; choose **Narrate** in the editor
  when you want a live narrated Annotate capture of the canvas. The
  original file and the initial clipboard copy still contain the details
  you redact.
  In macOS dev builds, the Lab brings screenshots and Annotate together
  under **Capture** in the sidebar. **History** lists both. Use the
  **Screenshots** and **Annotate** tabs to configure each separately.
  Under **Screenshots → After capture**, choose **Save file**, **Copy
  file**, **Show quick access**, and **Open automatically** (**None**,
  **Markup**, or **Pin**); at least one action must stay on. Saving,
  copying and showing quick access are on by default, and **Open
  automatically** is off. **Copy file** puts the image (and its saved file)
  on the clipboard; with **Save file** off, Hex keeps a private temporary
  file alive while the clipboard references it. **Copy only** skips the
  saved file, quick-access card and history, copying just the image bytes.
  Choose lossless PNG or set the quality for JPEG. Both default to native
  pixels. **Scale Retina to 1x** under Image saves one pixel per point
  without changing recording resolution. For window shots, choose a
  wallpaper or transparent background, padding and shadow. Use PNG to keep
  transparency.
  Area and full-display shots freeze the screens before the picker opens,
  so you can select a tooltip or an open menu. Window shots capture just
  the selected window when you click. In dev builds, turn off **Freeze
  screen** to capture the live display at selection time instead.
  Shots are instant unless you click the timer in the picker. It counts
  down after selection, then captures the live screen. Press Escape to
  cancel. Under **Capture → Screenshots**, set **Timer delay** to 2s
  (default), 3s, 5s, or 10s. **Off** hides the timer button.
  In dev builds, **Toolbar position** puts the capture toolbar at **Top**
  (default), **Bottom**, **Center**, or **None** (**None** hides it while
  dragging an area or picking a window still works). **Show cursor
  coordinates and selection size** adds display-local coordinates in
  points and drag dimensions to the picker, and **Hide desktop icons**
  leaves Finder desktop icons out of still area and display captures
  (window captures and recordings are unchanged; your live desktop is
  untouched). Both are off by default. On stable, Unified capture and
  Auto-close screenshot cards remain separate Labs.
- In macOS dev builds, quick-access cards stack from **Quick access
  corner** (**Bottom left** by default, or another corner) and show
  **Copy**, **Delete…**, **Dismiss**, **Annotate** (or **Open video
  editor** for movies), and **Pin to screen** for stills when hovered or
  focused. **Dismiss** hides the card and preserves saved exports and history.
  A temporary file can expire once the clipboard and other views release it.
  **Delete…** asks before moving the card's file to the Trash, keeping any
  private history copy; **Pin to screen** opens a movable, resizable,
  always-on-top still (movies cannot be pinned).
- In macOS dev builds, **Keep screenshot history** is off by default. When
  on, Hex keeps private local copies and previews of still screenshots, for
  **7 days** by default (**Keep for** 1, 3, 7, or 30 days). Hex removes
  the oldest items first when history exceeds 500 screenshots or 512 MiB. Saved exports
  are separate and are never deleted when history expires or is cleared.
  History covers stills only, not text recognition, recordings, or narrated
  Annotate captures. **Show screenshot history** (⌃⌥⌘6 by default)
  opens a floating panel with the newest screenshot selected:
  arrow keys navigate, Return opens markup, Esc or ⌘W closes, and **Copy**,
  **Annotate**, and the **More** menu offer **Pin to screen**, **Save
  as…**, and **Remove from history…**. Shortening retention asks before
  removing older items; turning history off stops collecting and offers to
  clear private history without touching saved files.
- On macOS, Labs › Screen recording (off by default) records the screen with
  its own **Record screen** shortcut (⌃⌥⌘7 in dev builds, ⇧⌘5 in stable)
  and settings, independent of
  Screenshots and Annotate. Upgrades where recording was already available
  under Screenshots keep it on with the saved shortcut and preferences;
  otherwise it starts off. In dev builds, **After recording** offers **Save
  file** and **Show quick access** by default, plus **Copy file** (copies the
  movie file) and **Open video editor**; at least one must stay on.
  Choose a microphone and whether to record computer audio in the Lab,
  even with the toolbar hidden. Recording settings also cover **Scale Retina
  to 1x**, **Max resolution**, **Frame rate** (30 or 60 fps), **Codec**,
  and **Quality**. In dev builds the **Quick access corner** is shared
  with screenshots. **Send to…** reuses a matching saved movie or exports
  one to the configured folder so the link works after the editor closes.
  If saving or combining audio and video fails, Hex keeps the private
  recording bundle for recovery. It checks for bundles older than 24 hours
  at startup and hourly while any remain.
- On Windows and Linux, turn on Labs › Screen recording (off by default) to
  record independently of Annotate and Screenshots. Use **Start recording**
  and **Stop recording** on the Lab card, or assign a shortcut in the Lab;
  the shortcut starts unbound. On Windows, and on Linux under X11, Hex
  records the display under the pointer; on Wayland it goes through the
  desktop's ScreenCast portal to choose a screen. Hex saves the recording as
  an MP4 in **Saves to** (default `<Pictures>/Hex`). **Microphone** offers
  **None** or **Same as dictation**; with a microphone, Hex adds the audio
  to the MP4 as AAC when it can and otherwise saves a matching `.wav`
  file beside the MP4. In dev builds, **Copy file** copies the saved MP4 to
  the clipboard after saving; saving is required. Windows and Linux have no
  quick-access cards, video editor, encoding settings, or computer audio.
  If saving or adding audio fails, Hex keeps the private recording bundle
  for recovery; bundles older than 24 hours are removed at startup and
  hourly while any remain.
- To copy text in a macOS dev build, press ⌃⌥⌘3 or choose **Text** in
  the picker, then drag across the text. Apple Vision recognizes it on
  your Mac without a separate installation. Hex copies the text without
  saving an image or adding it to History. An empty or failed recognition
  leaves the clipboard unchanged; if you copy something else while Hex is
  reading, it preserves the newer clipboard and keeps the recognized text
  for 30 seconds. Press the Copy Text shortcut again during that time to
  copy the recognized text.
- an authenticated local API and the [TypeScript SDK](sdk/typescript/README.md)
  transcribe with the same model, for your own tools
- Meetings records a call and writes the transcript on macOS, Windows and Linux (off by default)

Output and History:

<img src="docs/images/output.png" width="600" alt="Hex output: the steps every dictation runs, a Try box, and different steps per app">

<img src="docs/images/history.png" width="600" alt="Hex history: past dictations, a search field, and one entry's raw transcript, app, processing and model">

## Speech models

Hex downloads one model the first time it runs and transcribes with it on your
machine from then on. On an English system that's Parakeet Unified English: it
writes while you talk, so the text is ready when you let go. Other languages
start with the model recommended for them. That model also serves meetings and
`hex transcribe`.

Settings' picker offers more, among others:

- Parakeet v3: 25 European languages, and it hears which one you speak
- Cohere Transcribe 2: the fewest wrong words, in 14 languages, with auto-detect and word timing
- Whisper large-v3-turbo: almost any language, and it reads your vocabulary
- Qwen3-ASR 0.6B: Chinese and 29 more, and it reads your vocabulary
- Nemotron 3.5 ASR: writes while you talk, in 27 languages
- Granite Speech 5.0: IBM's model, seven languages, with punctuation
- KoASR Nano 450M: Cohere 2.0 Nano, tuned for Korean mixed with English
- one-language models: ivrit.ai Whisper for Hebrew, GigaAM v3 for Russian,
  NB-Whisper for Norwegian, KB-Whisper for Swedish, QwenCleo-ASR for Egyptian
  Arabic
- more English models: Parakeet v2 and Underdog Bark 3.0

Add a GGUF model of your own with "Add model file…" in the picker.

## Downloads

Stable is the current release. Dev is the newest build of `dev` and updates
itself from the dev channel. The [changelog](https://anoma.ly/hex/changelog)
says what each release changed.

| Platform | Stable | Dev |
| --- | --- | --- |
| macOS (Apple silicon) | [DMG](https://anoma.ly/hex/download/macos-arm64-dmg) | [DMG](https://anoma.ly/hex/download/dev/macos-arm64-dmg) |
| Windows x64 | [Installer](https://anoma.ly/hex/download/windows-x64-setup) | [Installer](https://anoma.ly/hex/download/dev/windows-x64-setup) |
| Windows ARM64 | [Installer](https://anoma.ly/hex/download/windows-arm64-setup) | [Installer](https://anoma.ly/hex/download/dev/windows-arm64-setup) |
| Linux x86_64 | [Executable](https://anoma.ly/hex/download/linux-x64) | [Executable](https://anoma.ly/hex/download/dev/linux-x64) |
| Linux x86_64 (Debian, Ubuntu) | [.deb](https://anoma.ly/hex/download/linux-x64-deb) | [.deb](https://anoma.ly/hex/download/dev/linux-x64-deb) |
| Linux x86_64 (Fedora, openSUSE) | [.rpm](https://anoma.ly/hex/download/linux-x64-rpm) | [.rpm](https://anoma.ly/hex/download/dev/linux-x64-rpm) |
| Linux ARM64 | [Executable](https://anoma.ly/hex/download/linux-arm64) | [Executable](https://anoma.ly/hex/download/dev/linux-arm64) |
| Linux ARM64 (Debian, Ubuntu) | [.deb](https://anoma.ly/hex/download/linux-arm64-deb) | [.deb](https://anoma.ly/hex/download/dev/linux-arm64-deb) |
| Linux ARM64 (Fedora, openSUSE) | [.rpm](https://anoma.ly/hex/download/linux-arm64-rpm) | [.rpm](https://anoma.ly/hex/download/dev/linux-arm64-rpm) |

Or install with:

- Homebrew: `brew install --cask anomalyco/tap/hex`
- AUR: `yay -S hex-bin`
- install script (Linux): `curl -fsSL https://anoma.ly/hex/install-linux.sh | sh`
- Nix (Linux): `nix profile add github:anomalyco/hex`

## Command line

`hex transcribe meeting.m4a` prints a recording's transcript, whether or not
the app is running. It reads WAV, AIFF, CAF, FLAC, MP3, AAC, Ogg, WebM, MKV, and
MP4/M4A/MOV, including a video's soundtrack. The same `hex` controls the
running app (`hex status`, `hex dictation`, `hex settings`); see
[`docs/cli.md`](docs/cli.md).

On macOS the CLI is inside the app. Homebrew links it for you; otherwise link
it somewhere on your `PATH` that you own:

```sh
ln -s /Applications/Hex.app/Contents/MacOS/hex ~/.local/bin/hex
```

Linux and Windows installs put `hex` on your `PATH`.

## MCP server

Hex includes a built-in local Model Context Protocol (MCP) server. `hex mcp`
speaks MCP over stdio and serves the meetings Hex recorded on this machine,
read-only. It runs against Hex's local data without launching the app, needs no
API key, and sends no audio or text anywhere. Its tools are:

- `list_meetings`: recorded meetings, newest first
- `search_transcripts`: stemmed, fuzzy, BM25-ranked search over transcripts and notes
- `get_transcript`: a meeting as You/Them turns, optionally one time range or speaker
- `get_meeting_notes`: the stored title and summary, when there is one
- `get_chapters`: the topics a meeting moved through, when it has chapters

Each meeting is also a `hex-meeting://<meeting_id>` resource holding its
metadata, notes, and transcript as Markdown. Point an MCP client at it:

```json
{
  "mcpServers": {
    "hex": { "command": "hex", "args": ["mcp"] }
  }
}
```

The tools share their queries with `hex meetings`; see
[`docs/transcript-cli.md`](docs/transcript-cli.md) and
[anoma.ly/hex/mcp](https://anoma.ly/hex/mcp).

More docs are in [`docs/`](docs/README.md).

## Contributing

We don't take pull requests. [Open an issue](https://github.com/anomalyco/hex/issues/new/choose)
describing the bug or idea, and our agents usually turn it around fast.
Diagnoses, redacted logs, or diff snippets are welcome in the issue; if your
analysis shapes the fix, we credit you in the pull request that lands it.

MIT licensed.

</details>
