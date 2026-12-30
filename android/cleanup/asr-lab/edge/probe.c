#include "onnxruntime_c_api.h"
#include <stdio.h>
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
static void logger(void *p, OrtLoggingLevel sev, const char *cat,
                   const char *id, const char *loc, const char *msg) {
  fprintf(stderr, "%s %s\n", loc, msg);
}
int main(int argc, char **argv) {
  const OrtApi *api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
  OrtEnv *env;
  OrtSessionOptions *opts;
  TRY(api->CreateEnvWithCustomLogger(logger, NULL, ORT_LOGGING_LEVEL_VERBOSE,
                                     "probe", &env));
  TRY(api->CreateSessionOptions(&opts));
  TRY(api->SetIntraOpNumThreads(opts, 2));
  TRY(OrtSessionOptionsAppendExecutionProvider_Nnapi(opts, 4));
  for (int i = 1; i < argc; i++) {
    fprintf(stderr, "model %s\n", argv[i]);
    OrtSession *s;
    TRY(api->CreateSession(env, argv[i], opts, &s));
    api->ReleaseSession(s);
  }
  api->ReleaseSessionOptions(opts);
  api->ReleaseEnv(env);
}
