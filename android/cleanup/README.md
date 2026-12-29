# Hex Holiday for Android

Local experimental arm64 debug variant based on upstream d6e6913. The package
`ly.anoma.hex.holiday` installs beside Hex. Keep the same debug signing key for updates.
The production and preview targets are upstream package identities. Use only the debug APK.

## Build

Use JDK 21, Android SDK 36, NDK 27.0.12077973, Android CMake 3.22.1, host CMake 3.22+
with Ninja, patch and a C++17 compiler. Run from android/ with ANDROID_HOME set.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
cleanup/build.sh host
cleanup/asr.sh
```

The pinned llama.cpp build is isolated from Whisper's ggml. It reuses the Android
in-process backtrace patch and passes the same native import and export checks.
The APK contains the llama.cpp license. Editor weights are separate.

## Try it

Install app/build/outputs/apk/debug/app-debug.apk and complete Hex Holiday setup.
In Dictation, enable Live preview. For editing choose Local editor model and select
one of the pinned file hashes in Holiday.kt. The importer copies and verifies
the file before replacing a working model.

- [Qwen3 0.6B Q8_0](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/resolve/23749fefcc72300e3a2ad315e1317431b06b590a/Qwen3-0.6B-Q8_0.gguf)
- [Qwen3 1.7B Q8_0](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/90862c4b9d2787eaed51d12237eafdfe7c5f6077/Qwen3-1.7B-Q8_0.gguf)

Enable Clean up what I say and Semantic cleanup, and use English outside Verbatim.
Labs → Keyboard → Hardware keyboard → Dictation shortcut includes left Alt+D.
Prefer Word replacements for recurring recognition errors with known spellings.

The keyboard previews a rolling eight seconds of speech in the strip, aiming for
a refresh every two seconds with at most one preview queued. The preview is read-only.
Keyboard and Home stop after three minutes. Final recognition uses the complete
recording. Editing takes the baseline formatted transcript, with a 1024-token
input ceiling including instructions and a 15 s generation budget checked between
decode steps. Over-budget, malformed, code-like or rejected edits fall back to the
baseline. Always review the result. The filters cannot guarantee meaning preservation.
In an ordinary editable field without a signature, Undo after an AI change restores
the baseline while still at the insertion point. Undo again removes the dictation.
On a terminal, review in a draft editor before sending.

Editors can set EditorInfo.extras string array list ly.anoma.hex.DICTATION_TERMS
for up to 32 hints at dictation start. No app-side adapters, room indexing,
synchronization or external speech service are included here.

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
