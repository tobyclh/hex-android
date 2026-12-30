# Android Qwen3-ASR experiment

The Android keyboard and the standalone benchmark share a mobile weight
format. The keyboard [checks the exact model hash](jni/README.md) before
import. The benchmark targets Android devices with dot product and I8MM
support.

## Prepare the mobile model

Use a Linux x86-64 host with the Android NDK 27.0.12077973,
CMake, Ninja, Python, PyTorch, numpy, safetensors, tqdm and llama.cpp gguf-py.

Run [build.sh](build.sh) from a fresh directory. It checks out the pinned upstream
revision and its ggml submodule, patches the converter and runtime, and
builds an Android CLI under pack/. With official Qwen3-ASR-1.7B weights
in `MODEL` and llama.cpp gguf-py on `PYTHONPATH`, run

    python3 asr/scripts/convert_hf_to_gguf.py --input "$MODEL" --output pack/asr.gguf --type q4_0

    sha256sum pack/asr.gguf

Compare the result with the [pinned SHA-256](jni/README.md). Copy the
matching file to your device and select it in **Dictation → Qwen3-ASR 1.7B**.
The keyboard can use the file without the benchmark executable.

## Standalone benchmark

The experimental format keeps embeddings and eligible encoder matrices at
Q8_0 and uses Q4_0 for decoder matrices. The reference used upstream Q4_1.
The test clips are mono PCM16 WAV at 16 kHz. Transfer pack/ and your WAVs
to private executable storage and run from that directory.

    LD_LIBRARY_PATH=. ./bench two.wav two.wav four.wav eight.wav eight.wav long.wav

Set HINTS to a text file of space-separated Qwen token IDs for an optional
project glossary. The decoder uses the model-specific English prefix. Each
line reports file, seconds, high-water RSS in KiB and text. Use private output
files. By default each input is decoded independently in a warm process.

The optional Vulkan experiment needs Vulkan and SPIR-V headers, glslc,
-DGGML_VULKAN=ON and QWEN_USE_VRAM=1 at runtime. The patch handles integrated
GPU enumeration. Adreno 840 produced repeated punctuation and Mali-G720
used over 7 GiB peak RSS. Do not ship this backend.

## 29 December 2026

Single Termux trials, four CPU threads on each device. Doze and scheduling
make the measurements noisy. Times exclude model loading and UI work.

| 22.86 s VAPER excerpt | CPU Q4_1 | CPU mixed Q4_0 | Vulkan Q4_1 |
| --- | ---: | ---: | ---: |
| Xiaomi 17 Ultra | 20.10 s | 13.48 s | Failed on first short clip |
| Galaxy Tab S10 Ultra | 31.53 s | 26.15 s | 29.41 s |

The smaller model was 1,971,401,376 bytes. It wrote Vulcan instead of
Vulkan on the eight-second clip on both devices, but recovered Vulkan on
the longer clip. Neither phone result proves sustained streaming throughput.

## Foreground, packed kernels and incremental replay

See [edge](edge/README.md) for the second round of device experiments,
including the optional Nemotron, Vulkan and NNAPI checks. Use a fresh
checkout directory when upgrading from the original patch.
