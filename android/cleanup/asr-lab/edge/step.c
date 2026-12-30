#include "onnxruntime_c_api.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
extern OrtStatus *
OrtSessionOptionsAppendExecutionProvider_Nnapi(OrtSessionOptions *, uint32_t);
#define TRY(x)                                                                 \
  do {                                                                         \
    OrtStatus *err = (x);                                                      \
    if (err) {                                                                 \
      fprintf(stderr, "%s\n", api->GetErrorMessage(err));                      \
      api->ReleaseStatus(err);                                                 \
      return 1;                                                                \
    }                                                                          \
  } while (0)
static double now(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec + t.tv_nsec * 1e-9;
}
// Shapes from sherpa-onnx English 560 ms encoder metadata. Batch 1, empty
// caches.
int main(int argc, char **argv) {
  if (argc != 2)
    return 2;
  const OrtApi *api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
  OrtEnv *env;
  TRY(api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "step", &env));
  OrtAllocator *a;
  TRY(api->GetAllocatorWithDefaultOptions(&a));
  const char *names[] = {"audio_signal", "length", "cache_last_channel",
                         "cache_last_time", "cache_last_channel_len"};
  const char *outputs[] = {"outputs", "encoded_lengths",
                           "cache_last_channel_next", "cache_last_time_next",
                           "cache_last_channel_next_len"};
  int64_t dims[][4] = {
      {1, 128, 65}, {1}, {1, 24, 70, 1024}, {1, 24, 1024, 8}, {1}};
  int rank[] = {3, 1, 4, 4, 1};
  OrtValue *inputs[5];
  for (int i = 0; i < 5; ++i) {
    int length = i == 1 || i == 4;
    TRY(api->CreateTensorAsOrtValue(a, dims[i], rank[i],
                                    length
                                        ? ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64
                                        : ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT,
                                    &inputs[i]));
    void *p;
    TRY(api->GetTensorMutableData(inputs[i], &p));
    int n = 1;
    for (int j = 0; j < rank[i]; j++)
      n *= dims[i][j];
    if (length)
      *(int64_t *)p = i == 1 ? 65 : 0;
    else
      for (int j = 0; j < n; j++)
        ((float *)p)[j] = i ? 0.f : ((j * 13) % 37 - 18) * .1f;
  }
  for (int provider = 0; provider <= 1; ++provider) {
    OrtSessionOptions *opts;
    TRY(api->CreateSessionOptions(&opts));
    TRY(api->SetIntraOpNumThreads(opts, 3));
    if (provider)
      TRY(OrtSessionOptionsAppendExecutionProvider_Nnapi(opts, 4));
    OrtSession *s;
    double begin = now();
    TRY(api->CreateSession(env, argv[1], opts, &s));
    printf("nnapi=%d load=%.3f\n", provider, now() - begin);
    fflush(stdout);
    for (int i = 0; i < 6; i++) {
      OrtValue *out[5] = {0};
      begin = now();
      TRY(api->Run(s, NULL, names, (const OrtValue *const *)inputs, 5, outputs,
                   5, out));
      double elapsed = now() - begin;
      OrtTensorTypeAndShapeInfo *shape;
      size_t n;
      TRY(api->GetTensorTypeAndShape(out[0], &shape));
      TRY(api->GetTensorShapeElementCount(shape, &n));
      void *p;
      TRY(api->GetTensorMutableData(out[0], &p));
      float *v = p;
      double sum = 0;
      for (size_t j = 0; j < n; ++j)
        sum += v[j] * v[j];
      printf("step=%d time=%.4f elements=%zu norm2=%.6f\n", i, elapsed, n, sum);
      fflush(stdout);
      if (!n || !isfinite(sum))
        return 3;
      api->ReleaseTensorTypeAndShapeInfo(shape);
      for (int j = 0; j < 5; j++)
        api->ReleaseValue(out[j]);
    }
    api->ReleaseSession(s);
    api->ReleaseSessionOptions(opts);
  }
  for (int i = 0; i < 5; i++)
    api->ReleaseValue(inputs[i]);
  api->ReleaseEnv(env);
}
