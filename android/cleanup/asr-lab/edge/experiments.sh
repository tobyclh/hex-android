set -eu
export LD_LIBRARY_PATH=$PWD HINTS=vaper.ids
cat /proc/self/cpuset;grep Cpus_allowed_list /proc/self/status
echo hybrid
[ -e vk/libggml-vulkan.so ] && LD_LIBRARY_PATH=$PWD/vk:$LD_LIBRARY_PATH ENCODER_ONLY=1 QWEN_USE_VRAM=1 PACK=CPU_KLEIDIAI timeout 90 ./bench pack-2.wav pack-8.wav pack-22.86.wav || echo "Hybrid run failed"
echo window
export PACK=CPU_KLEIDIAI WINDOW=1
timeout 150 ./bench 10.wav 16.5.wav pack-22.86.wav
echo cached
CACHE=1 timeout 150 ./bench 10.wav 16.5.wav pack-22.86.wav
echo nnapi
if ./devices|grep -q type=4;then (cd nemo; PROVIDER=nnapi timeout 120 ../ntest ../pack-22.86.wav);fi
if ./devices | grep -q type=4; then
    timeout 90 ./probe nemo/*.onnx 2>placement.log
    timeout 120 ./step nemo/encoder.int8.onnx
fi
