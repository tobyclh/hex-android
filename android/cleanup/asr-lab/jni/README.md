# Qwen3-ASR in Hex Holiday

Build from android with ANDROID_HOME set and NDK 27.0.12077973 installed.

    ./gradlew :app:assembleOptimized :app:testOptimizedUnitTest

Holiday packaging compiles a separate arm64 library. The build pins the recognizer
and ggml, disables external debugging in ggml, hides non-JNI exports and checks
imports. The model stays out of the APK. Only the verified mobile GGUF with
SHA-256 aa8b1e9a46ef58292bc9068c771e4d73a869ae7879b503740a63f01bed9d0752
is accepted. Import it under Settings → Dictation → Qwen3-ASR 1.7B. Choose
English, enable Use Qwen for English, and turn on Live preview for the keyboard.
These switches affect the Holiday build only. CPU support requires Arm dot product,
I8MM and scalar and vector FP16. Weights are repacked in memory. The decoder releases after 45 s idle.

Home and keyboard use one recognizer session per recording. Qwen receives
the existing bounded vocabulary and field hints as ordinary token pieces.
Special tokens are excluded. Greedy longest-piece matching approximates the
official tokenizer. The first preview is eligible after 1.3 s of audio. Further snapshots arrive
at least one second apart, with at most one partial in flight. Long recordings are divided
at the quietest 160 ms in the 12–16 s range. The keyboard shows
interim words as a composing draft. A failed segment invokes the existing
recognizer on the recording. A negative Silero speech check on the whole
chunk skips the decode and preserves earlier words. Qwen uses local formatting.
See [desktop cleanup](../../tagger/README.md) for
the paced recording test with both the detector and the cleanup model.

## Reproduce a paced replay

    AUDIO=/absolute/path/to/input.wav bash cleanup/asr-lab/jni/replay.sh

Copy the four hashed outputs to a private executable directory in Termux.
From there, with MODEL set to the verified GGUF and HINTS to an optional
short comma-separated glossary, run

    chmod 400 Hex-Qwen.apk replay.jar
    chmod 500 libhexqwen.so
    cat /proc/self/cpuset
    grep Cpus_allowed_list /proc/self/status
    export CLASSPATH="$PWD/replay.jar:$PWD/Hex-Qwen.apk"
    /system/bin/app_process /system/bin Replay "$MODEL" input.raw "${HINTS:-}"

The runner calls the APK's QwenSession and JNI decoder. It simulates the
microphone clock, reports partial input time, completion time and character
count, then final wait, total lag after stop and raw transcript. It checks
abort and releases the model. Treat output as private. It bypasses Android
microphone permissions, the IME UI, text formatting and insertion. A run
from SSH may use a smaller CPU set than foreground Termux or an active IME.

For Fast live English, run the same preparation with VARIANT=debug FAST_LIVE=1 on a
debug build containing the English asset. Also copy libhexenglish.so and
para110.gguf. Use the same CLASSPATH and run

    chmod 500 libhexenglish.so
    LD_LIBRARY_PATH="$PWD" /system/bin/app_process /system/bin Replay para110.gguf input.raw "" --fast

This uses four Parakeet threads, no hints and half-second steps. It prints
the final character count only. Timing excludes installing the bundled model.

## Compare repeated previews with one pass

Run the paced Qwen command above twice on the same recording. Append
`--once` to the second invocation after the hints argument. Keep the CPU
set and glossary fixed. This experimental replay uses the same JNI model
but bypasses the keyboard's QwenSession segmentation. It waits for 3.5 s
of audio initially, then 6 s after each cut. It chooses a low-energy 100 ms
interval in the last 1.5 s of available audio, with an 8 s segment cap and
up to 10 s for the final segment. Each sample is submitted exactly once.
Segment output reports the end timestamp in the source audio, time of
delivery and total characters. Compare both final texts for word splits
before considering this for the keyboard. No app setting changes.

Use `--long` in place of `--once` to start with 6 s and then wait for
7.5 s after each cut. This trades first-word latency for additional context.

## Incremental multi-pass path

The recognizer caches convolution results per second and encoder features
per eight-second window. Both require matching normalized mel samples.
A louder suffix can invalidate earlier samples. The decoder reuses the
matching prompt and identical leading audio embeddings. It checks up to
12 proposed tokens from the previous result per causal forward pass. At the
first differing greedy prediction it continues from that prediction and
overwrites the rejected suffix. New audio can still revise any word in the
current segment. The recording ID scopes reusable model state. Stopping
can interrupt an obsolete preview between graph operations.

The native pool starts with up to four workers for short first previews
and uses up to eight eligible CPUs afterwards. It shares workers across
the encoder and decoder. On the tested X17U model with all eight CPUs
available, placement temporarily assigns each worker a separate CPU. The
prior affinity is restored after each call. Other models use Android's
placement. On API 33+ the bridge requests an optional performance hint
session with a one-second target for the calling thread and pool workers.
A session can be unavailable or paused by Android. The application never
changes system CPU sets, clock speeds or thermal rules.

Append `--fixed` to the replay invocation for 3/6/9/12/15 second snapshots
without sleep. Use `--verify` with at least 15 seconds to compare their UTF-8
results against matching fresh decodes. This also aborts an in-flight
preview and checks recovery. `--legacy` tests three-second first preview
timing while retaining incremental computation.

Use `--verify-enter` with at least 15 seconds of audio starting with speech.
This aborts an in-flight preview and an in-flight final decode using the
positive recording ID that Enter sends. After each abort it checks a fresh
recording against the first three seconds. The abort and drain times measure
the native signal and decoder return. They exclude editor and UI latency.

Run `python3 cleanup/asr-lab/jni/compare_replays.py old.log new.log`
on stdout logs of paced runs with the same source to compare timing and final
text without displaying the transcript. The logs themselves contain speech.
The strict `--verify` mode reports all differences and tests abort recovery
before returning a failure for any changed result. `--cold12` isolates a
fresh 12-second result for comparison with a previous native library.

## Vulkan replay experiment

Use a host glslc and set VULKAN_SDK to the absolute prefix containing
include/vulkan and share/cmake/SPIRV-Headers. After preparing the regular
optimized replay, run this separately from Gradle in android/.

    bash cleanup/asr-lab/jni/build.sh --vulkan-lab

This writes app/build/qasr/vk/bench.so separately from the packaged CPU
library. Copy it to the private Termux replay directory as vk.so. Keep the
CPU library as cpu.so and use the same model, APK, audio and hints throughout.
With CLASSPATH exported as above, compare the first five nested snapshots.

    chmod 500 cpu.so vk.so
    ln -sfn cpu.so libhexqwen.so
    /system/bin/app_process /system/bin Replay "$MODEL" input.raw "$HINTS" --fixed
    ln -sfn vk.so libhexqwen.so
    QWEN_USE_VRAM=1 ENCODER_ONLY=1 /system/bin/app_process /system/bin Replay "$MODEL" input.raw "$HINTS" --fixed

Check stderr for the selected device and encoder. Omitting ENCODER_ONLY
also routes the decoder to Vulkan. Monitor available memory during testing.
The old full GPU experiment used over 7 GiB. Keep hardware trials out of
the live keyboard until text, latency and memory have been validated.

Set HEX_MM=1 with QWEN_USE_VRAM=1 for the direct Q4_0 and Q8_0 shader
on contiguous 2D inputs. The shader reads 32-weight blocks, unpacks each
group of four once per lane, reuses it across four token columns, and
accumulates in FP32. No new model conversion is needed. Other shapes use
the existing backend. HEX_CPU_ENCODER=1 keeps the encoder on the CPU.
Choose either this or ENCODER_ONLY, leaving both unset for full Vulkan.

For the lab binary, GGML_VK_PERF_LOGGER=1 collects GPU timestamp queries.
HEX_SPLITS=1 reports the backend, node count, scheduled input bytes,
input preparation time in microseconds including synchronization, graph
time in microseconds, and first operation. Synchronous profiling distorts
latency. Run again with these switches unset for comparison.

Set HEX_STAGES=1 with the new APK and replay jar to print per-call timing.
The matching Downloads TXT and latency CSV also include mel, encoder,
prefill and decoder milliseconds, reused prefix length, tokens and threads.
Decoder time includes prefill. Stage fields are absent on failed requests.

## Paired recording benchmark

Use this to compare two fixed prompts on the same device and model.
Run the Android checks first to build the optimized app and replay files.
Keep the run directory outside the repository. It contains audio, names,
recognizer output and prompt text. From android/ on the host, run

    lab=cleanup/asr-lab/jni
    python3 "$lab/prepare_corpus.py" "$RUN" \
        --source phone "$PHONE_WAVS" --source tablet "$TABLET_WAVS" \
        --short "$BASELINE_PROMPT" --long "$CANDIDATE_PROMPT"

Each source directory contains mono 16 kHz signed 16-bit WAVs and optional
matching TXT traces. Each prompt file contains one line of plain text.
The script deduplicates PCM, shuffles with a reproducible seed and alternates
the order within each pair. Keep the same manifest for future comparisons.

Copy the contents of app/build/prose-replay and RUN/input into the same
private directory on the Android device. Use a verified local model readable
by the replay process. Run in that directory

    umask 077
    chmod 400 app-code.jar replay.jar
    CLASSPATH=replay.jar:app-code.jar /system/bin/app_process /system/bin \
        CorpusReplay "$MODEL" jobs >results.tsv 2>timing.log

Collect results.tsv into RUN. The model loads once. Each row starts a new
recording with a fresh cache and processes the complete input through
QwenSession and default Polished cleanup. This isolates prompt cost.
The app's live snapshots, editor delivery, vocabulary-aware replacements,
continuation changes and echo retries are outside this measurement.

For accuracy, listen to each clip and put its near-verbatim reference in
RUN/references.json, keyed by the PCM filename in meta.json. Use an empty
string for confirmed silence and null to exclude unintelligible audio.
The optional --reviewed argument accepts older editorial JSONL references.
Scores against logged drafts and edited prose are comparisons only.
Use raw output for speech recognition error, since cleanup can correctly
remove hesitations that appear in the listening reference.

    python3 "$lab/corpus_report.py" "$RUN"
    python3 "$lab/corpus_report.py" "$RUN" --json > "$RUN/summary.json"

RTF divides recognition time by audio duration. Lower is faster. The
speed comparison uses clips with two successful results. Error scoring
includes missed speech and insertions on silence. To fail a regression
check, supply --max-rtf-increase-pct and/or --max-wer-increase-pp with
the acceptable increase for the candidate. These checks require complete
pairs. A word error limit also rejects increases in either missing speech
clips or silent clips with invented words, even if overall WER improves.
Keep a separate live timing comparison for the keyboard.

### Comparing two APKs

Freeze the first run. Copy its input directory and meta.json to a new
private run directory, then replay those same files with the candidate
APK and store the new results.tsv there. Keep the device, model, CPU
settings and thermal conditions comparable. To benchmark only the short
prompt, select just those rows from jobs before replaying the candidate.

    python3 "$lab/corpus_report.py" "$RUN" --candidate "$NEW_RUN" --prompt short \
        --max-rtf-increase-pct 10 --max-wer-increase-pp 1

The example budgets allow 10% extra recognition time and one percentage
point of additional word error. The comparison checks both directories'
PCM against the baseline hashes and requires identical prompt files and
token counts. It uses the baseline listening references for both APKs.
Run again with `--prompt long` for the larger glossary.

### Comparing Qwen with Parakeet

Use a verified Parakeet TDT-CTC 110M file and the same PCM, job list and
comma-space separated terms as the Qwen run. Run inside the private device
directory with the newly built replay.jar first on the classpath.

    LD_LIBRARY_PATH="$PWD" CLASSPATH=replay.jar:app-code.jar /system/bin/app_process /system/bin \
        CorpusReplay "$PARAKEET_MODEL" jobs --parakeet >results.tsv 2>timing.log

The runner gives Parakeet four threads and the native vocabulary array.
The timestamp table is stripped off. The token column is zero because
this decoder rescores words instead of consuming a text prompt. The
comparison requires the same prompt bytes and checks the PCM hashes.

    python3 "$lab/corpus_report.py" "$RUN" --candidate "$PARAKEET_RUN" \
        --prompt short --parakeet-candidate

This isolates the decoder under the same QwenSession segmentation and
Silero detector. Compare the raw column before formatting. The live Fast
English keyboard uses different segment lengths and sentence restoration.
For vocabulary-only corrections, run both sets of raw transcripts through
[the same words file](../../README.md#checking-a-words-file).
