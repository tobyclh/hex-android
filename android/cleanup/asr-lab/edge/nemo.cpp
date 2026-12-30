#include "c-api.h"
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
using namespace std;
using Clock = chrono::steady_clock;
double seconds(Clock::time_point t) {
  return chrono::duration<double>(Clock::now() - t).count();
}
int main(int argc, char **argv) {
  SherpaOnnxOnlineRecognizerConfig c{};
  c.decoding_method = "greedy_search";
  c.model_config.num_threads = getenv("THREADS") ? atoi(getenv("THREADS")) : 3;
  c.model_config.provider = getenv("PROVIDER") ? getenv("PROVIDER") : "cpu";
  c.model_config.tokens = "tokens.txt";
  c.model_config.transducer = {"encoder.int8.onnx", "decoder.int8.onnx",
                               "joiner.int8.onnx"};
  auto t = Clock::now();
  auto r = SherpaOnnxCreateOnlineRecognizer(&c);
  if (!r)
    return 1;
  printf("load %.3f\n", seconds(t));
  for (int i = 1; i < argc; i++) {
    auto w = SherpaOnnxReadWave(argv[i]);
    if (!w || w->sample_rate != 16000)
      return 2;
    auto s = SherpaOnnxCreateOnlineStream(r);
    t = Clock::now();
    double total = 0;
    string prev;
    for (int k = 0; k <= w->num_samples;) {
      int count = min(1600, w->num_samples - k);
      double end = (k + count) / 16000.;
      if (getenv("PACE"))
        this_thread::sleep_until(t + chrono::duration<double>(end));
      auto a = Clock::now();
      if (count)
        SherpaOnnxOnlineStreamAcceptWaveform(s, 16000, w->samples + k, count);
      else {
        float pad[12800] = {};
        SherpaOnnxOnlineStreamAcceptWaveform(s, 16000, pad, 12800);
        SherpaOnnxOnlineStreamInputFinished(s);
      }
      while (SherpaOnnxIsOnlineStreamReady(r, s))
        SherpaOnnxDecodeOnlineStream(r, s);
      auto res = SherpaOnnxGetOnlineStreamResult(r, s);
      double dt = seconds(a);
      total += dt;
      if (prev != res->text || dt > .01)
        printf("step %.3f %.3f %.3f %zu\n", end, dt, seconds(t),
               string(res->text).size());
      prev = res->text;
      SherpaOnnxDestroyOnlineRecognizerResult(res);
      if (!count) {
        printf("result %s %.3f %.3f %.3f %s\n", argv[i], end, total, seconds(t),
               prev.c_str());
        fflush(stdout);
        break;
      }
      k += count;
    }
    SherpaOnnxDestroyOnlineStream(s);
    SherpaOnnxFreeWave(w);
  }
  SherpaOnnxDestroyOnlineRecognizer(r);
}
