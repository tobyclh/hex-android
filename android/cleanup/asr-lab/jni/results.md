# Hex Holiday Qwen integration • 30 December 2026

APK SHA-256 f9abfb769d60c0b6926e6f846d9e3998b20952f2947239c466f77297614c3561.
The debug build and 649 JVM tests passed. The test-only instrumentation
package exercised a partial and a final through the installed Xiaomi app with
its own preferences and private model. An eight-second PCM fixture took 727 ms
to load the model, 2347 ms to preview three seconds, then 4580 ms to decode
eight seconds. The test also verified that SpeechRequest did not route to
Qwen. The test package and fixture were removed.

Paced replay used 79.787 seconds of English technical speech with six supplied
glossary entries. These are app_process runs of the APK's session and JNI,
including loading once per run. Stop latency includes waiting on a pending
decode. It excludes formatting, cleanup and insertion. Thermal samples are
battery sensor readings before each run. Both devices matched six of seven
technical term checks. Both wrote Vulcan for Vulkan.

| Device / run | First partial (s) | Updates | Stop lag (s) | Battery °C |
| --- | ---: | ---: | ---: | ---: |
| X17U 1 | 4.78 | 18 | 4.573 | 33.8 |
| X17U 2 | 4.92 | 14 | 8.681 | 34.3 |
| X17U 3 | 5.06 | 15 | 5.122 | 35.2 |
| X17U 4 | 5.07 | 15 | 7.552 | 35.6 |
| X17U 5 | 5.11 | 14 | 6.988 | 35.9 |
| X17U 6 | 5.11 | 14 | 8.228 | 36.5 |
| S10U background | 7.19 | 8 | 24.397 | unavailable |

The final six phone replays followed two runs of a shorter-window variant,
for 638 seconds of audio in the sequence. Battery temperature ended at
36.8 °C. Thermal status was zero at each run start. The phone was charging.
The tablet only allowed cores 0–3 and restricted battery telemetry.
No claim of foreground tablet latency, battery drain or live microphone
performance follows from these replays. The slowest tablet final waited
18.425 s for previous work. The final build can discard provisional work
but still must complete every outstanding speech segment.

## Fast live English on S10U

Debug APK bca1e6e6340a07535ff7037fd82301ea383f915ee66d4fc05d0305626e96633b.
654 JVM tests passed. Same 79.787 s fixture on cores 0–3, four threads,
no glossary, 500 ms cadence. First nonempty partial 1.61 s, final 804
characters at 0.673 s after stop including 0.099 s waiting for the worker.
The original fast run returned no final after a tokenless last chunk.
Retrying that tail with the last sealed phrase produced the final above.
A separate 4 s replay overlapped the middle of this run and finalized
in 0.624 s. These numbers exclude first-use asset extraction, formatting
and Android editor delivery. Transcript accuracy was not scored.

## Qwen keyboard CPU diagnostics

S10U background Termux replay of pack-8.wav with the Qwen CPU diagnostic
debug APK (SHA-256 c258ef573a46fac420f516e2bd7e45c1aa86147accd24abcef8fb233f16a211f).
The decoder thread was allowed CPUs 0–3 before and after stop. The process
averaged 3.6 CPU cores across native decode calls. The first preview appeared
at 7.63 s. Three calls submitted 18.6 s for 8.0 s of audio, including a
cancelled preview. Native decoding took 14.6 s in total. The result arrived
9.58 s after stop. Submitted duration includes interrupted requests, so it
overstates fully decoded audio. These measurements do not establish the IME
CPU mask. Check Last Qwen keyboard recording in Dictation for that measurement.

## Overlap comparison on S10U

Paced pack-22.86.wav, Qwen3-ASR 1.7B, hints Vulkan, VAPER and Animation
Previewer. Runs used the installed CPU build's JNI and background Termux on
CPUs 0–3, averaging 3.8 cores. One run each. Times in seconds exclude model
loading and IME delivery. The installed keyboard's mask was unavailable.

| Mode | First text | Stop lag | Decode wall time | Audio submitted |
| --- | ---: | ---: | ---: | ---: |
| Current session | 6.62 | 19.92 | 39.7 | 45.2 |
| Single pass, short | 7.10 | 5.68 | 22.1 | 22.9 |
| Single pass, long | 11.37 | 7.14 | 21.3 | 22.9 |

Current session reported zero window or KV prefix hits in all calls. Its
submitted duration includes an interrupted 12.71 s preview. The short
variant lost the holiday reference and changed quickly to correctly.
The longer variant retained both but delayed first text. All three rendered
Vulkan as Vulcan. No production routing or segmentation changes.

## X17U incremental replay, 30 December 2026

The active Hex IME and its Hex transcription thread were in /top-app with
CPUs 0–7 eligible. The phone reported maximum frequencies of 3.6288 GHz
on 0–5 and 4.608 GHz on 6–7. Background Termux used / with 0–7 eligible.
Android accepted ADPF calls but dumpsys performance_hint showed
AllowedByProcState false for the benchmark UID. No speed change can be
attributed to the hints. This says nothing about the S10U IME's CPU set.

The fixed sequence used 3, 6, 9, 12 and 15 seconds from pack-22.86.wav,
with identical glossary and the same mobile Qwen3-ASR 1.7B weights. Initial
stock pool totals in order for 4, 8, 6, 2 and 4 threads were 13.34, 20.28,
17.20, 18.23 and 15.05 s. Several initial calls stalled. Reused workers,
prompt reuse and batched draft verification took 10.54 s at six threads
and 9.26 s at eight in separate trials. With the one-second convolution
cache and temporary per-worker placement the sequence took 8.34 s and
matched all five stock partials. Two- and four-second transformer window
experiments lost or changed Vaper. Both were discarded.

Paced multi-pass comparison, one observation per row on the 22.86 s clip.
No microphone, display delivery or cold import in these measurements.
All final transcripts matched byte for byte including the Vulcan error.

| Run | First text (s) | Nonempty previews | Median preview decode (s) | Stop lag (s) |
| --- | ---: | ---: | ---: | ---: |
| Previous build | 4.19 | 6 | 2.13 | 3.625 |
| Incremental, 3 s initial wait, unpinned | 4.33 | 7 | 1.28 | 1.332 |
| Incremental, 2.1 s initial wait, unpinned | 13.74 | 4 | 2.41 | 1.323 |
| Incremental, 2.1 s initial wait, scoped placement | 3.01 | 7 | 1.02 | 1.328 |

Decoder wall time for the first and last rows was 18.1 and 9.9 s.
Submitting overlapping audio is intentional. The convolution, encoder and
KV caches can reuse subsets. Comparing submitted seconds alone overstates
the repeated computation. The candidate's native .text and ELF build ID
matched those in the packaged APK. Peak distribution and sustained
interactive performance require more samples.

The packaged debug APK SHA-256 was
8f77e85cc2b56ddd94a16f356e7eb8886e894ae4b00f1911749597b8c466f685.
On the paced 79.787 s VAPER recording, the packaged version produced 26
nonempty partials. First at 3.00 s, median preview decode 1.43 s, stop lag
1.041 s, decoder wall time 38.7 s, 7.6 process CPU cores on average during
calls. Temporary placement succeeded for four threads initially and eight on
each subsequent call. The unpinned incremental run had first text 3.18 s,
stop lag 1.026 s and identical final text. Placement has no established
steady-state advantage. These are app_process replays, not a live IME test.
Battery readings during the experiments rose from 22.5 to 33.1 °C with no
thermal escalation observed in the samples. Screen state and other activity
were uncontrolled. This is not a power measurement.

Strict cached-vs-fresh verification flagged one mismatch. At 12 s, a fresh
decode gave “animation viewer” and incremental recognition gave “animation
previewer”. The previous binary had exactly the same difference between its
fresh 12 s run and all five fixed incremental sequences. The other four
snapshots matched fresh outputs. Aborting a 15 s preview mid-computation
and decoding 6 s on the same job recovered the expected text. No claim of
bit-identical cached vs fresh inference is warranted.

## S10U Vulkan replay • 30 December 2026

Optimized Holiday (APK 2529e83f), same Qwen3-ASR 1.7B mixed Q4_0 model, same hints and recording. Replay --fixed requested five growing snapshots with incremental caches. Termux over SSH was restricted to CPUs 0–3. The GPU was Mali-G720-Immortalis MC12. The loader and relevant compute backends reported GPU selection. These are sequential background observations, with uncontrolled thermals. They do not measure foreground typing latency.

Times in seconds. Total excludes loading. Peak RSS is sampled process memory in GiB, which can include shared mappings.

| Backend | Load | 3 s | 6 s | 9 s | 12 s | 15 s | Total | Peak RSS |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| CPU | 1.488 | 3.794 | 4.370 | 5.683 | 4.003 | 11.638 | 29.494 | unmeasured |
| Vulkan encoder, CPU decoder | 2.269 | 5.623 | 7.442 | 9.180 | 4.242 | 14.368 | 40.863 | 5.52 |
| Vulkan encoder and decoder | 2.644 | 12.528 | 14.790 | 17.502 | 9.427 | 27.719 | 81.970 | 6.24 |
| CPU repeat | 1.502 | 4.404 | 4.552 | 5.862 | 4.377 | 12.344 | 31.553 | 2.46 |

All four runs returned identical text at 15 seconds. Both GPU runs changed the 12-second wording. Retain the CPU backend for daily use. Vulkan is available separately through build.sh --vulkan-lab.

## 30 December • Qwen mobile kernels

Use the JNI README's fixed replay with the VAPER recording, Qwen3-ASR
1.7B mixed Q4_0, and identical prompts. These are elapsed seconds for
five overlapping snapshots ending at 3, 6, 9, 12 and 15 s. They exclude
loading. Background Termux used CPUs 0–3 on the S10U and 0–7 on X17U.
Clock rates, suspend and thermals were uncontrolled. The numbers are
individual runs, not predictions for a live keyboard.

| Configuration | S10U | X17U |
|---|---:|---:|
| Previous CPU | 29.49, 31.55 | 6.36 |
| Stock full Vulkan | 81.97 | — |
| Direct Q4_0 and Q8_0 shader | 36.41 | no valid output |
| FP16 CPU encoder, direct GPU decoder | 36.31 | — |
| Arm FP16 CPU trial | 14.46 | 5.72 |
| Arm FP16 CPU from signed 00d9c960 APK | 18.67 | 5.14 |

The final 15 s outputs matched the CPU reference on both devices. The
12 s draft changed from previewer to viewer on the FP16 CPU. Two further
S10U clips had matching text at all six snapshot endpoints. Totals fell
from 13.45 to 6.45 s and from 15.21 to 7.59 s. These are comparisons with
earlier hypotheses, not word error rates. X17U FP16 incremental versus
cold checks matched at all five endpoints and passed cancellation recovery.
The S10U 19 s paced replay with a five-second pause produced the first
partial at 2.38 s and finished 5.61 s after stop, previously 4.48 and
9.80 s. Faster preview scheduling increased the number of calls.

### GPU diagnosis

GPU timestamps for the second snapshot showed 7.62 s spent in 168 Q4_0
multiplies during 8.15 s of prefill. The 87-column shapes took nearly the
same time as the 67-column shapes. A 10-column verification pass spent
another 3.85 s in those multiplies. Across two snapshots the scheduler
reported 1,830,388 bytes of input copies and 20.1 ms input preparation
including synchronization. This excludes initial weight loading and
explicit output reads. The GPU handled all 29 measured graph splits.
Use vk_timings.py with the .err files to reproduce the timing breakdown.

Mali reported subgroup size 16 and no integer dot or cooperative matrix
support in this Vulkan path. Generic quantized tiling rounds small token
dimensions up to large workgroups. The direct shader computes 32 rows by
four tokens per workgroup, unpacking each weight once per lane and reusing
it across four columns without shared-memory barriers. The same 87-column
operations took 1.68 s, the 10-column ones 0.18 s. Profiling changes timing.
GPU operator timings include first-use effects. The change bundles multiple
optimizations, so attributing all the gain to one mechanism is unwarranted.

The CPU already had dot-product and I8MM support. Arm vector FP16 enables
the eight-lane half FMA path in ggml. Convolution graph times typically
fell from roughly 300 to 60 ms per one-second block in the paired runs.
Both devices report the required FP16 features. Runtime checks reject
unsupported CPUs before model load. The 4-bit model file is unchanged.

The experimental half-dot GPU version on Mali and the direct GPU run on
Adreno both reached the 48-token limit on three seconds and the test
processes were killed without usable text. The cause of termination is
unconfirmed. Keep the direct shader lab-only. Do not infer a hardware
ceiling from these shapes or this driver.

The rebuilt lab library repeated the two-snapshot test in 13.38 s,
with 1.71 s for the 87-column Q4 operations. The original direct kernel
trial took 12.55 s against 31.90 s for the profiled generic version.

## Qwen preview latency across pauses

A 36.32 s recording played twice without resetting the session provided
72.64 s of paced input. Each device ran the previous build (c042aea8)
and the phrase boundary change once with the same hints, Qwen model and
prose cleanup. The harness bypasses the microphone, keyboard and editor.
X17U had cores 0–7 available. The Y700 background replay used cores 4–7.

| Device and build | Audio submitted (s) | Snapshot to draft median / p90 / max (s) | First draft (s) | Stop lag (s) |
| --- | ---: | ---: | ---: | ---: |
| X17U previous | 340.6 | 1.43 / 2.17 / 3.81 | 2.04 | 0.013 |
| X17U phrase boundaries | 245.9 | 0.74 / 1.12 / 2.14 | 2.04 | 0.021 |
| Y700 previous | 147.6 | 5.52 / 9.08 / 18.69 | 10.38 | 5.772 |
| Y700 phrase boundaries | 116.1 | 3.90 / 10.23 / 13.09 | 14.39 | 7.302 |

Run `python3 compare_replays.py before.log after.log` on the paced logs.
It reports differences in the final transcript with exit status 1.
Snapshot time includes only updates that ran inference. To account for
backlog, the script also measures from the last decoded sample to a change
in draft length. That median fell from 1.47 to 0.79 s on the X17U.
This proxy misses same-length revisions and includes any trailing silence.

The X17U median snapshot time was 0.67 s in the first half and 0.88 s
in the second. Punctuation varied between repetitions. The Y700 still
fell behind, with a worse first draft and stop lag on this run. These
results cover one sample with pauses. Uninterrupted speech still uses
the longer fallback window.
