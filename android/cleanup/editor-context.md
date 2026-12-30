# Local dictation context

The Holiday keyboard asks the focused Chuchu or SchildiChat composer once when starting a single-language English Qwen recording. Passwords, translation, email and fields opting out of learning skip the request. The existing field-words preference still controls automatic surrounding-text extraction.

## Editor contract

1. Set the boolean `ly.anoma.hex.DICTATION_CONTEXT` in `EditorInfo.extras`. Only advertise from the specific text editor.
2. Handle `InputConnection.performPrivateCommand` with the same action and a `ResultReceiver` under `reply`. Verify the current IME and input session. Forward unrelated actions.
3. Return result code 1 with ranked string array lists `terms` and `phrases`. Put the most useful spellings first. Send small plain excerpts only. Avoid credentials, links, code and message identifiers.
4. Hex accepts the first reply before decoding and ignores later replies. A missing reply costs no recording time. Each recording has a new receiver and an independent selection.

The keyboard sends terms first and adds whole words from the excerpts as space allows. It measures candidates with the loaded model's ordinary token vocabulary. The live target is 25 tokens, reserving about ten for excerpts. Existing vocabulary without editor context has a 90-token budget. A short, unfinished spoken clause can still supply a continuation after sealing a segment. The native replay guard of 512 tokens is separate from both limits. Unchanged prefixes can reuse the decoder cache.

The local cleanup tagger gets spellings only. Hints do not create global replacements. In a responding Chuchu Codex pane, the keyboard includes the host name after the highest-ranked term. English Polished also resolves split pronunciations of Chuchu in app-specific phrases and speech recognition discussions. This heuristic runs after user replacements, skips literal text, and leaves standalone numbers alone. The cleanup trace reports whether a repair occurred. Recording traces report term, excerpt and token counts and whether an editor reply was received, empty after filtering, or missing at the first decode. Normal test-build audio and transcript retention still applies, including words recognized from the recording.

## Inspect the last prompt

In the Holiday app open **Dictation → Last Qwen prompt → Show**. The first entry contains the exact system text passed with the audio. Each change, such as a continuation or an unhinted retry, adds a numbered pass. Identical successive prompts are shown once. The next Qwen keyboard recording replaces the list. Clear it manually or let it expire after ten minutes. The data lives in the keyboard process, so restarting the app or installing an update also removes it. Copying the text puts it on the system clipboard.

A short audio fragment can make Qwen repeat the prompt. Hex discards a preview when it closely matches the full prompt at an implausible speech rate. A final or sealed segment gets one retry without hints. The trace reports the event as `prompt_echo`.

While the keyboard is listening, the exact current hint text follows the waveform behind the dots in both the full and voice-only layouts. It appears once Qwen receives its first prompt. One microphone update advances the lettering and its wave together by one column. The meter follows microphone updates even when system animations are disabled. On wide displays the prompt repeats across the strip. While listening for the first words, the strip shows the active microphone reported by Android. “No prompt” means the current pass received no hints. Unhinted passes, other recordings and the transcribing state never show the previous text. The waveform shows the text on screen, including any room excerpts or continuation, so it can be visible during screen sharing.
