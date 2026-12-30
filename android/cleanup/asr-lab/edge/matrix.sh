set -eu
export LD_LIBRARY_PATH=$PWD HINTS=vaper.ids
for n in 4 2 3 4; do
 echo "threads=$n"; cat /proc/self/cpuset;grep Cpus_allowed_list /proc/self/status
 THREADS=$n timeout 75 ./bench pack-8.wav
done
for p in CPU_REPACK CPU_KLEIDIAI;do
 PACK=$p timeout 120 ./bench pack-2.wav pack-8.wav pack-22.86.wav
done
