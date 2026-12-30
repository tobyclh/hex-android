# Local dictation context

The Holiday keyboard asks the focused Chuchu or SchildiChat composer once when starting a single-language English Qwen recording. Passwords, translation, email and fields opting out of learning skip the request. The existing field-words preference still controls automatic surrounding-text extraction.

## Choosing an integration

For a static glossary, set the `ly.anoma.hex.DICTATION_TERMS` string array
list on `EditorInfo.extras` when creating the input connection. Hex checks
the first 32 entries. Each spelling must be 2–64 characters and use letters,
digits, spaces or `.+#_-`. These extras are visible to the current keyboard.
Use only non-sensitive terms. The user’s own vocabulary and the final token
budget can further limit what reaches the model.

For changing conversation context, see the [keyboard request](../app/src/main/java/ly/anoma/hex/keyboard/EditorContext.kt)
and [response filtering](../app/src/main/java/ly/anoma/hex/speech/DictationContext.kt).
The current package list is `com.jossephus.chuchu.kit` and `chat.schildi.revenge`.
A third app requires extending that list and providing its own editor adapter.
The demo adapters check for the Holiday keyboard (`ly.anoma.hex.holiday`).
Never return private excerpts to an arbitrary caller.

## Editor contract

1. Set the boolean `ly.anoma.hex.DICTATION_CONTEXT` in `EditorInfo.extras`. Only advertise from the specific text editor.
2. Handle `InputConnection.performPrivateCommand` with the same action and a `ResultReceiver` under `reply`. Verify the current IME and input session. Forward unrelated actions.
3. Return result code 1 with ranked string array lists `terms` and `phrases`. Put the most useful spellings first. Send small plain excerpts only. Avoid credentials, links, code and message identifiers.
4. Hex accepts the first reply before decoding and ignores later replies. A missing reply costs no recording time. Each recording has a new receiver and an independent selection.

Hex accepts up to 100 terms from Chuchu or 24 from Matrix and up to
three phrases. Chuchu filters tool and interface blocks. Hex uses the
recent replies to rank matching project spellings and technical identifiers.
The Codex prompt contains terms only. It prioritizes those mentions,
personal vocabulary, the first six project entries and two device identifiers.
**Dictation → Use full Chuchu glossary** allows up to 100 ranked entries
in the prompt. It is off by default because the first preview must process
the entire list. Hex checks the assembled text against the loaded model’s
512-token guard and falls back to fitting whole terms when necessary.

The full filtered list remains available to Polished cleanup for resolving
spoken model names even if they do not fit the speech prompt. For example,
“X seventeen U” can match a supplied `X17U`. There is one narrower heuristic
for “my X seventy U” in device-related phrases. It requires `X17U` in the
current dictionary, gives a supplied `X70U` priority and leaves explicit
digits alone. Use Verbatim for literal transcription.

For Matrix, the keyboard reserves ten of 25 live tokens for room excerpts
when available. Existing vocabulary without editor context has a 90-token
target. A short unfinished spoken clause can supply a continuation after
a segment ends if it fits the original 90-token allowance. Hex leaves longer
prompts unchanged so Qwen can reuse the cached prefix.

English Polished recognizes the Vulkan spelling in graphics discussions.
Explicit preferences, quoted text, paths and other common meanings of Vulcan
have separate regression tests.

The local cleanup tagger gets spellings only. Hints do not create global replacements. In a responding Chuchu Codex pane, the keyboard includes the host name after the highest-ranked term. English Polished also resolves split pronunciations of Chuchu in app-specific phrases and speech recognition discussions. This heuristic runs after user replacements, skips literal text, and leaves standalone numbers alone. The cleanup trace reports whether a repair occurred. When **Save test recordings and logs** is on, the TXT in Downloads also records the exact hints on every decode, including retries. This can include names and private room excerpts. The context event records counts and whether a reply arrived before decoding.

## Inspect the last prompt

In the Holiday app open **Dictation → Last Qwen prompt → Show**. The first entry contains the exact system text passed with the audio. Each change, such as a continuation or an unhinted retry, adds a numbered pass. Identical successive prompts are shown once. The next Qwen keyboard recording replaces the list. Clear it manually or let it expire after ten minutes. The inspector lives in the keyboard process, so restarting the app or installing an update clears the display. Existing TXT files remain in Downloads. Copying the text puts it on the system clipboard.

A short audio fragment can make Qwen repeat the prompt. Hex discards a preview when it closely matches the full prompt at an implausible speech rate. A final or sealed segment gets one retry without hints. The trace reports the event as `prompt_echo`.

While the keyboard is listening, the exact current hint text follows the waveform behind the dots in both the full and voice-only layouts. It appears once Qwen receives its first prompt. One microphone update advances the lettering and its wave together by one column. The meter follows microphone updates even when system animations are disabled. On wide displays the prompt repeats across the strip. While listening for the first words, the strip shows the active microphone reported by Android. “No prompt” means the current pass received no hints. Unhinted passes, other recordings and the transcribing state never show the previous text. The waveform shows the text on screen, including any room excerpts or continuation, so it can be visible during screen sharing.
