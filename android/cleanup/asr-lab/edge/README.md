# Android ASR experiments

Use the parent instructions to build Qwen in an empty scratch directory.
Pass `-DGGML_CPU_KLEIDIAI=ON` to build.sh. Then run edge/build-tools.sh
from that same scratch directory. This adds sherpa-onnx 1.12.40, the
English Nemotron 0.6B 560 ms model and ONNX Runtime probes to pack/.
Use Android API 29 or higher. Copy matrix.sh and experiments.sh into pack/.
Keep the converted model, WAVs, glossary and output logs private.

For the optional GPU test, use a second scratch directory to build with
Vulkan enabled per the parent README. Copy libggml.so and libggml-vulkan.so
from that build into pack/vk/. Keep the CPU library from the KleidiAI build.
ENCODER_ONLY leaves decoder weights and compute on the CPU.

Prepare nested prefixes from a single 16 kHz mono recording. Set AUDIO to
the recording's path.

    for t in 2 8 22.86; do
        ffmpeg -i "$AUDIO" -t "$t" -ac 1 -ar 16000 "pack/pack-$t.wav"
    done
    for t in 10 16.5; do
        ffmpeg -i "$AUDIO" -t "$t" -ac 1 -ar 16000 "pack/$t.wav"
    done

Put the optional token IDs in pack/vaper.ids. Put two full recordings in
pack/org.wav and pack/vaper.wav. Transfer pack/ to the device. In that
directory run each command separately and let it finish before the next.

    bash matrix.sh >matrix.log 2>&1
    bash experiments.sh >experiments.log 2>&1
    export LD_LIBRARY_PATH="$PWD"
    (cd nemo && ../ntest ../org.wav ../vaper.wav) >nemo.log
    (cd nemo && PACE=1 ../ntest ../pack-22.86.wav) >>nemo.log

Run matrix.sh once from a visible terminal and once over SSH. Check the
reported CPU set. The last two runs pack 168 decoder matrices at load time.
The embedding table stays mapped. Packing costs about 0.7 GiB extra RSS.
For Nemotron, step records give audio position, processing time, elapsed
time and output bytes. Result records give filename, audio seconds, total
compute seconds, elapsed seconds and text. Only paced runs measure live lag.

Run `python3 check.py experiments.log` on the host. WINDOW groups up to
800 mel frames per encoder call. CACHE compares normalized features and
reuses matching encoder outputs. It reuses decoder KV state only through
an identical prompt and matching audio prefix. Changed normalization can
invalidate old windows. Text generation starts over. This is a bounded
test with growing WAV prefixes and a 98-token output cap. It still
computes full mel features, retains the current recording's windows and
does not implement indefinite streaming or stable text commitment.

A GPU run can succeed with empty or inaccurate text. Review the transcript.
The sherpa Android package can silently use CPU for NNAPI requests. Inspect
placement.log for the separate direct ONNX Runtime probe. The step executable
times one synthetic encoder chunk with empty context, first on CPU and then
with NNAPI enabled and NNAPI CPU fallback disabled. Unassigned operations
still use ONNX Runtime CPU kernels. Compare output norms as a basic sanity
check. This synthetic test cannot establish transcript accuracy.

[Device results](results.md) include CPU scheduling, cache equivalence and accelerator timings.
