# Desktop cleanup in Hex Holiday

Build from the Android directory as described in [the build notes](../README.md).
The optimized and debug variants share the files in this directory. The build
reads the desktop sources from the same checkout. Keep the Android directory
inside the Hex tree.

## What runs

* Qwen3-ASR still owns speech recognition. The Silero VAD model and settings
  come from desktop Hex. Its CPU runtime shares the transcribe.cpp library
  with Parakeet. A confirmed speech prefix needs no further presence checks.
  While speech is ongoing, a 2.5 second suffix without speech can end a chunk
  even in a noisy room. A negative check must cover the whole chunk before
  the cursor advances. A 750 ms overlap protects word boundaries. The full
  recording is retained whenever recording retention is enabled.
* With English, Polished and Clean up what I say enabled, a short unfinished
  condition such as “when the server restarts” can help Qwen recognize the
  next segment. The hint comes from a completed audio segment in this recording.
  Each new segment replaces or clears the hint. Existing vocabulary takes
  precedence. A disposable preview never becomes a hint.
* The Rust crate builds the desktop BPE, schema-3 runtime, CRF decoder,
  safety checks, compound vocabulary, developer token normalization and English
  casing. The Android adapter selects Qwen3 and prose. The ONNX model runs
  through Tract. One process-wide warm-up chooses between the single-thread
  executor and desktop's four-worker pool. The model unloads after 90 idle seconds.
* QwenProse applies the user's Android spellings, protects literal input, and
  handles clear agreement errors and explicit spoken corrections across
  segments. A hard audio cut and a pause carry different evidence for joining
  a sentence. Only the most recent 16 successful blocks are cached, in memory,
  for one recording. A changed prefix is rescored. Cleanup targets 180 ms per
  update. The runtime checks deadlines between inference windows, so an
  individual window can take longer. An unavailable model uses the Android
  rules. A failed identifier or negation check keeps the text before tagging.
* An explicit Enter bypasses further inference. The checkmark and the
  dictation shortcut still allow recognition of unpreviewed speech.

## Reproduce on an ARM64 Android device

After building the optimized APK run the following on the host.

    bash cleanup/tagger/replay.sh
    python3 -B cleanup/tagger/trace.py /path/to/Hex-*.txt > /private/path/hypotheses.txt

The script verifies the APK signature, extracts its unchanged DEX and three
libraries, and builds the two test drivers. Copy the files printed by the
script from app/build/prose-replay into a private executable Termux directory,
keeping the cleanup-v3 folder. Verify the printed hashes. Keep both inputs
and outputs private. They contain speech. Neither driver starts the microphone.

    chmod 400 replay.jar app-code.jar
    chmod 500 libhex*.so
    export CLASSPATH="$PWD/replay.jar:$PWD/app-code.jar"
    /system/bin/app_process /system/bin ReplayProse < hypotheses.txt > cleaned.txt

Each input line is a raw hypothesis. A tab indicates a forced audio cut.
A blank line resets the recording cache. Each output line contains cleanup
timings, a tab and formatted text. Model load time and thread count go to
standard error. The driver uses the default English Polished profile with
empty vocabulary. It measures text processing only.

For a paced test with the detector, Qwen and cleanup, also supply the verified
mobile GGUF and 16 kHz mono signed little-endian PCM as described in
[Qwen replay](../asr-lab/jni/README.md). In the same directory run

    /system/bin/app_process /system/bin Replay "$MODEL" input.raw "" --prose > paced.log

The test preloads both large models, decodes snapshots on a simulated
microphone clock and requests a normal final pass. Inspect vad and cleanup
timings separately. The continuation event shows the length of the added hint.
A background Termux CPU set can differ from the keyboard.
These drivers do not test the editor's InputConnection or delivery of a key.
