# Android ASR device trials • 29 December 2026

Local file replay in Termux, regular app users. Qwen3-ASR 1.7B used the same mixed Q4_0 decoder and Q8_0 encoder/embedding file on both devices, forced English, project token IDs and four inference threads. The APK and keyboard stayed unchanged. Each number below is one observation. Temperature, scheduling and sleep were uncontrolled. Timers exclude model loading and may exclude device suspend.

## Full decode of 22.86 seconds

| Environment | GGML repack | KleidiAI | Hybrid Vulkan encoder + KleidiAI decoder |
| --- | ---: | ---: | ---: |
| S10U foreground, eligible cores 0–7 | 12.13 s | 13.47 s | untested |
| S10U background, eligible cores 0–3 | 21.51 s | 22.81 s | 19.26 s |
| X17U cores 0–7 | 7.45 s | 7.52 s | empty output across all three lengths |

The tablet's first foreground baseline and two-thread run overlapped another job and are excluded. The foreground KleidiAI run partly overlapped graph preparation. The clean foreground eight-second four-thread baseline was 6.72 s and repacking reduced it to 4.45 s. Three threads took 8.08 s unpacked. Background unpacked times were 21.13 s with two threads, 15.20 s with three and 11.94–13.83 s with four. The Xiaomi unpacked runs were noisy, with two threads fastest for that sweep. A single sweep cannot establish the optimal count.

Repacking 168 matrices raised peak RSS from roughly 1.6 to 2.3 GiB. The hybrid tablet run peaked at 5.44 GiB and changed wording. The packed CPU transcripts still wrote Vulcan at eight seconds and Vulkan with more context. Repack recovered VAPER on the longer excerpt. Performance does not guarantee correct technical vocabulary.

## Streaming tests

Nemotron 560 ms, three CPU threads, unhinted English. Both devices matched 5/10 ORG terms and 1/7 VAPER terms by the existing normalized phrase test. That test measures exact terminology, not general word error rate. The two recordings totaled 264.79 seconds. Tablet compute was 64.90 s, phone compute 36.79 s. The phone slept intermittently during testing. On a separately paced 22.86-second replay the tablet finished 286 ms after stop and the phone 152 ms after stop. First nonempty text appeared at 1.93 s and 1.89 s including initial silence.

Qwen windowed replay with KleidiAI compared identical prefixes at 10, 16.5 and 22.86 seconds. All six cached outputs exactly matched the corresponding windowed controls. At 16.5 seconds no mel window was identical. At 22.86 seconds two windows and 236 decoder positions were reusable. The tablet's last update fell from 21.78 to 8.52 s, the phone's from 7.62 to 3.89 s. That last increment contained 6.36 s of speech input. The background tablet fell behind. Foreground incremental performance remains unmeasured. No sustained or simultaneous two-model test ran.

## Direct hardware check

The Xiaomi exposed only the NNAPI reference device. The Samsung exposed MediaTek DSP, MDLA and Neuron devices. The prebuilt sherpa library reported an API 21 build and fell back to CPU. A separate direct ONNX Runtime 1.24.3 probe with NNAPI CPU fallback disabled assigned 222 encoder partitions to NNAPI and left 3,688 nodes on the CPU. On identical synthetic 560 ms inputs with empty state, median warm latency across five runs was 127.9 ms on CPU versus 429.1 ms with NNAPI. Session load rose from 4.97 to 16.13 s. Output sizes and squared norms agreed. The comparison applies to this model export and runtime. Vendor-native QNN and NeuroPilot were not tested.

Use CPU repacking for the next Hex in-app trial. Keep glossary-conditioned Qwen for technical corrections. Measure foreground incremental lag and sustained power before deciding whether a second recognizer is worthwhile.
