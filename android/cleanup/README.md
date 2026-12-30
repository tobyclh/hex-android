# Hex Holiday for Android

Local experimental arm64 Holiday variant based on upstream d6e6913. The package
`ly.anoma.hex.holiday` installs beside Hex. Keep the same debug signing key for updates.
The production and preview targets are upstream package identities. Use the optimized Holiday APK for daily tests.

## Build

Use JDK 21, Android SDK 36, NDK 27.0.12077973, Android CMake 3.22.1, host CMake 3.22+
with Ninja, patch, curl, unzip and a C++17 compiler on Linux x86_64. Holiday also
uses Rust 1.99.1 for the desktop cleanup runtime. Run from android/ with ANDROID_HOME set.

```sh
rustup toolchain install 1.99.1 --profile minimal
rustup target add aarch64-linux-android --toolchain 1.99.1
./gradlew :app:assembleOptimized :app:testOptimizedUnitTest
python3 -B cleanup/test_latency.py
python3 -B cleanup/test_trace.py
cleanup/build.sh host
cleanup/asr.sh
```

For a separate debug build with offline Fast live English, set `HEX_ENGLISH_ASSETS` to a directory containing
only `para110.gguf` (Parakeet TDT-CTC 110M, SHA-256 pinned in ModelStore)
when running Gradle. All files in this directory become debug APK assets.
The app copies and verifies the model on its transcription worker at first use.

The pinned llama.cpp build is isolated from Whisper's ggml. It reuses the Android
in-process backtrace patch and passes the same native import and export checks.
The APK contains the llama.cpp license. Editor weights are separate.

Debug and optimized builds fetch the two desktop artifacts on the build host
and verify the pins in tagger/assets.sh. The Android package includes Hex's
schema-3 ONNX cleanup tagger and Silero VAD v6.2. The Qwen ASR weights stay
separate. Both new stages run locally, with no downloads on the keyboard.
See [desktop cleanup and replay](tagger/README.md).

## Regression checks

From android/, run the suite with a local Chuchu checkout

    bash cleanup/check-dictation.sh /absolute/path/to/chuchu/android

It runs the optimized Hex tests, builds and verifies the APK, compiles
the replay programs, runs the Python tests and uses Robolectric to connect
Hex's production input adapter to Chuchu's real Android input connection.
Without the path, it skips the terminal integration tests. No microphone
or personal recordings are needed.

| Failure to catch | Tests |
| --- | --- |
| Typing works but Backspace changes only the local mirror | HexChuchuTest and TerminalBackspaceTest |
| Editing during dictation loses the suffix or repeats words | HexChuchuTest and LiveDraftTest |
| Enter resends a draft, Ctrl+Backspace closes a tab, paste fails | HardwareEnterTest, WordEraseTest and ClipboardPasteShortcutTest |
| A contraction duplicates its prefix | HardwareTypingTest and KeyboardAuditFixesTest |
| A pause hides later speech, or progress waits on two decodes | QwenSessionTest |
| Tool headings leak into hints or a project loses its glossary | CodexDictationTest, EditorContextTest and DictationContextTest |
| An unhinted retry overwrites a timing row | PromptInspectorTest and test_latency.py |

For performance, compare real keyboard traces on the same device and
similar workloads. Choose acceptable limits for the comparison. For example

    python3 cleanup/live_latency.py new/*.txt --baseline old/*.txt --max-regression-pct 10

Add `--phase late` to check just the final third of each capture. This
catches slowdowns that only occur in long dictations. The comparison
requires timing samples in the selected phase for both sets of traces.
This measures the time from a queued snapshot to accepted composing text.
The gap between two writes also includes pauses. The audio age uses the
last decoded sample, which can be silence. None measures screen repaint.
The [paired recording benchmark](asr-lab/jni/README.md#paired-recording-benchmark)
measures recognition time and word error separately.

## Recording retention

**Save test recordings and logs** is off by default. For diagnostics, enable it
under Dictation in Holiday, debug or Preview. To default to recording on a
dedicated test device, set `hexSaveTestRecordings=true` in the ignored
`android/local.properties`. The in-app preference takes precedence.

When enabled, every captured dictation, including cancelled
and failed recognition attempts, is saved as a 16 kHz mono WAV in
**Downloads/Hex Recordings**. A background writer uses Android MediaStore.
Files are shared storage, survive app removal, and contain all captured
speech including pauses. Allow about 1.9 MB per minute. Delete them in
the system file manager. Turning this off affects future recordings.
The matching TXT includes recognized words, CPU eligibility, errors and timing.
For Qwen it also includes the exact hint text used on each decode, including
room excerpts or terms from the editor. Each `prompt` record includes the
request, logical pass, preview flag, token count and text. An unhinted
retry has `attempt=2` and zero tokens. Inspect these files locally. Clearing
the prompt inspector leaves these files in Downloads.
Production release does not enable the recording writer.

Run `python3 cleanup/latency.py "Hex-….txt" > passes.csv` from android/.
Every line starts with monotonic nanoseconds since the recording ticket opened.
Match events by request (p for preview, f for final) and pass. The queued end
is the snapshot length for Qwen. Each inference uses WAV samples [first, end)
at 16,000 Hz, including any overlap with earlier passes. Native timestamps are
written after the call returns. Use their values for ordering across threads.

Ready means the read containing the last sample returned to Hex. Queue wait
ends when the worker picks up the snapshot. Inference includes model access
and CPU checks. Native time measures the JNI decode and string conversion.
Result and editor offer times belong to the whole request, so multiple passes
can share them. An accepted composition means the editor returned true.
None of these measure screen rendering or word-level alignment. Blank cells
mean an event was absent. Automatic stops use capture end if no stop was logged.

The TXT logs include a vad event for each speech check. Its first and end
samples describe the exact range inspected. The speech field is true, false
or null if the detector was unavailable. A negative preview is checked again
on the full segment before skipping it. A skip_noise event identifies audio
discarded after a full negative check. A skip_silence event identifies a gap
between segments. A continuation event records the number of characters added
to Qwen's hints for the next segment, or zero if cleared.
The cleanup event records elapsed
nanoseconds, calls, cache hits, fallback blocks and vetoes per request. The
CSV repeats those metrics on each pass of that request. A send_visible event
marks Enter. There is no final transcript request for that action.

## Try it

Install app/build/outputs/apk/optimized/app-optimized.apk and complete Hex Holiday setup.
In Dictation, enable Live preview. With English selected and translation off,
Qwen is the default on all devices once imported. An explicit opt-out is
preserved. Fast live English is an optional Parakeet override for the keyboard
in builds with the model bundled. It defaults off on all devices. Qwen uses
the desktop cleanup model for live previews and final text when English,
Polished and Clean up what I say are selected. Verbatim preserves hesitations.
Fast live English skips cleanup.
Both skip semantic editing.

For other recognition modes, optionally enable Clean up what I say and
Conservative cleanup with English selected, outside Verbatim. This bypasses
false-start deletion and the semantic editor. Ordinary spelling, style, custom
replacements and spoken formatting settings still apply. Only adjacent repeats
of a short list of words and phrases can be collapsed. This works offline.

For the separate local semantic editor choose Local editor model and select
one of the pinned file hashes in Holiday.kt. The importer copies and verifies
the file before replacing a working model.

- [Qwen3 0.6B Q8_0](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/resolve/23749fefcc72300e3a2ad315e1317431b06b590a/Qwen3-0.6B-Q8_0.gguf)
- [Qwen3 1.7B Q8_0](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/90862c4b9d2787eaed51d12237eafdfe7c5f6077/Qwen3-1.7B-Q8_0.gguf)

Enable Clean up what I say and Semantic cleanup, and use English outside Verbatim.
Labs → Keyboard → Hardware keyboard → Dictation shortcut includes left Alt+D.
Prefer Word replacements for recurring recognition errors with known spellings.

Live preview uses Android composing text at the cursor. The waveform stays in
the keyboard. Plain Enter, numpad Enter or the keyboard's Enter key ends
dictation immediately and performs the editor's usual action on the visible
text. Anything still being recognized is intentionally omitted. Use Alt+D
or ✓ to finish recognition and include the last words. Modified Enter keys
retain their normal behavior. Install Chuchu 0.6.0.16 or later so a hardware
Enter can still reach Hex after manual edits clear the terminal mirror.

Typing during dictation commits the visible draft. After 800 ms
without typing, new previews continue at the cursor. Hex aligns the last 24
words of the previous hypothesis to find the new portion. If recognition
rewrites the boundary substantially, check for missing or duplicated words.
Cancelling removes only the remaining active composition. Chuchu mirrors composing changes to the terminal immediately, so
previews there stop updating beyond 960 UTF-16 units to avoid resetting its
mirror. The final result can be longer. Fast live English checks every half
second and splits near quiet points at 4–6 seconds. Qwen starts previews at 1.3 seconds and requests
another after one second or when the decoder becomes free. Near-silence for
1.2 seconds can seal a segment early. After four seconds, Hex also checks
Silero speech timestamps for pauses of at least half a second starting at
least three seconds into the segment. This catches pauses that passed while
Qwen was decoding. Both sides of the split retain all audio. The recording
trace logs the sample range, cut position (zero for no cut) and detector
time in nanoseconds under `boundary`. When three or more seconds of audio
remain after a new phrase, Hex can show that phrase before decoding the
rest. If recognition has already taken a second, 1.25 seconds of
remaining audio is enough. Stop still processes the remaining audio. Continuous speech splits at
12–16 seconds. Other recognizers preview only their initial
four or eight seconds. Only one preview can be pending. Keyboard and Home stop
after three minutes. Local semantic editing takes the baseline formatted transcript, with a 1024-token
input ceiling including instructions and a 15 s generation budget checked between
decode steps. Over-budget, malformed, code-like or rejected edits fall back to the
baseline. Always review the result. The filters cannot guarantee meaning preservation.
In an ordinary editable field without a signature, Undo after an AI change restores
the baseline while still at the insertion point. Undo again removes the dictation.
On a terminal, review in a draft editor before sending.

Editors can set EditorInfo.extras string array list ly.anoma.hex.DICTATION_TERMS
for up to 32 hints at dictation start. For changing context in Chuchu and Matrix, see the
[editor contract](editor-context.md).

## Compare recordings

Keep audio and outputs outside the repository. Requires ffmpeg and Python 3.
Use your own local audio. The host recognizer defaults to the bundled tiny model.
The editor CLI runs the same C++ prompt and greedy decoder with a longer deadline.
It exposes raw proposals before Android formatting and guard checks.

```sh
python3 cleanup/prepare.py --terms 'Spinny,Herdr,Chuchu' /path/to/audio.m4a > /tmp/segments.jsonl
python3 cleanup/compare.py cleanup/examples.jsonl /path/to/Qwen3-0.6B-Q8_0.gguf
```

Review each timestamped segment against the recording. Fill reference with a
human edit, keep with required phrases and drop with abandoned phrases. Pass
the reviewed JSONL as the first argument to compare.py. Its substring checks
are smoke tests only. Review changed intent, omitted conditions and corrections
across segment boundaries by ear. The five synthetic examples caught missed
self-corrections and misspelled project names on both Qwen models.

## Checking a words file

Save a .hexwords file from Dictation settings. From android/, after
building the optimized variant, pass one raw transcript per line through
the same Android import, whole-word replacements and spelling rules.

    bash cleanup/replay-words.sh "$WORDS" < "$RAW" > "$CORRECTED"
    bash cleanup/replay-words.sh "$WORDS" --check < "$CASES"

The second command expects one input and its expected output per row,
separated by a tab. Include cases that must stay unchanged. This check
starts with an empty dictionary and rejects skipped entries. It excludes
learned fixes, device-specific context, ASR and prose cleanup. Keep files
private, including corrected transcripts. No microphone or device is used.
