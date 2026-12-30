#include <algorithm>
#include <chrono>
#include <cstdio>
#include <android/performance_hint.h>
#include <unistd.h>
#include <sched.h>
#include <sys/system_properties.h>
#include <cstring>
#include "qwen3_asr.h"
#include <asm/hwcap.h>
#include <atomic>
#include <jni.h>
#include <memory>
#include <mutex>
#include <sys/auxv.h>
#include <unordered_map>

extern "C" int hex_worker_tid(ggml_threadpool_t, int);
static APerformanceHintSession *session;
static int32_t leader;
static jlong recording;
// X17U experiment: schedule one worker per eligible CPU during a decode.
// Pool threads persist, so restore every prior mask even on errors or abort.
static bool x17u() {
  static const bool match = [] {
    char model[PROP_VALUE_MAX]{};
    __system_property_get("ro.product.model", model);
    return strcmp(model, "25128PNA1C") == 0;
  }();
  return match;
}

struct Placement {
  struct Saved { pid_t tid; cpu_set_t mask; };
  Saved saved[8]{};
  int used = 0;
  void apply(ggml_threadpool_t pool, int count) {
    cpu_set_t allowed;
    if (!pool || !x17u() || count > 8 ||
        sched_getaffinity(0, sizeof(allowed), &allowed) || CPU_COUNT(&allowed) != 8) return;
    for (int i = 0; i < count; ++i) {
      // On this model 6 and 7 are the two highest-frequency cores.
      const int cpu = 7 - i;
      if (!CPU_ISSET(cpu, &allowed)) continue;
      const pid_t tid = i == 0 ? gettid() : hex_worker_tid(pool, i);
      Saved &old = saved[used];
      if (tid <= 0 || sched_getaffinity(tid, sizeof(old.mask), &old.mask) ||
          !CPU_ISSET(cpu, &old.mask)) continue;
      cpu_set_t one;
      CPU_ZERO(&one);
      CPU_SET(cpu, &one);
      if (sched_setaffinity(tid, sizeof(one), &one) == 0) {
        old.tid = tid;
        ++used;
      }
    }
  }
  ~Placement() {
    for (int i = used - 1; i >= 0; --i)
      sched_setaffinity(saved[i].tid, sizeof(cpu_set_t), &saved[i].mask);
  }
};
static Placement *active_placement;
static int worker_count() {
  cpu_set_t allowed;
  if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) return 4;
  return std::clamp(CPU_COUNT(&allowed), 1, 8);
}
extern "C" void hex_hint_workers(ggml_threadpool_t pool, int count) {
  if (pool && active_placement) active_placement->apply(pool, count);
  if (__builtin_available(android 33, *)) {
    if (pool && leader == gettid()) return;
    if (session) APerformanceHint_closeSession(session);
    session = nullptr;
    leader = 0;
    if (!pool) return;
    leader = gettid();
    int32_t ids[8] = {gettid()};
    for (int i = 1; i < count; ++i) ids[i] = hex_worker_tid(pool, i);
    auto manager = APerformanceHint_getManager();
    if (manager) session = APerformanceHint_createSession(manager, ids, count, 1000000000LL);
    fprintf(stderr, "ADPF threads=%d active=%d\n", count, session != nullptr);
  }
}

namespace {
std::mutex lock;
std::unique_ptr<qwen3_asr::Qwen3ASR> model;
std::unordered_map<std::string, int> pieces;
std::atomic<jlong> aborted{0};
jlong current = 0;
bool cancelled() {
  const auto id = aborted.load();
  return current && (current == id || (current < 0 && -current == id));
}
std::string bytes(JNIEnv *env, jbyteArray arr) {
  std::string data(env->GetArrayLength(arr), '\0');
  if (!data.empty())
    env->GetByteArrayRegion(arr, 0, data.size(),
                            reinterpret_cast<jbyte *>(data.data()));
  return data;
}
// Match ordinary text pieces only. Never admit special control IDs from a
// field.
template <typename Tokens> void tokenize(const std::string &s, Tokens &ids) {
  ids.clear();
  if (s.empty())
    return;
  if (pieces.empty())
    for (int i = 0; i < 151643; ++i) {
      auto word = model->piece(i);
      if (!word.empty())
        pieces.emplace(std::move(word), i);
    }
  for (size_t pos = 0; pos < s.size();) {
    // Guard direct JNI replays separately from the keyboard's live latency budget.
    if (ids.size() >= 512) {
      ids.clear();
      return;
    }
    size_t n = std::min<size_t>(48, s.size() - pos);
    while (n) {
      auto it = pieces.find(s.substr(pos, n));
      if (it != pieces.end()) {
        ids.push_back(it->second);
        pos += n;
        break;
      }
      --n;
    }
    if (!n) {
      ids.clear();
      return;
    }
  }
}
} // namespace
#define METHOD(name) Java_ly_anoma_hex_speech_QwenNative_##name
extern "C" JNIEXPORT jint JNICALL METHOD(countTokens)(JNIEnv *env, jobject, jbyteArray text) {
  std::lock_guard guard(lock);
  if (!model) return -1;
  try {
    decltype(model->hints) ids;
    tokenize(bytes(env, text), ids);
    return ids.empty() ? -1 : static_cast<jint>(ids.size());
  } catch (...) {
    return -1;
  }
}
extern "C" JNIEXPORT jboolean JNICALL METHOD(prepare)(JNIEnv *env, jobject,
                                                      jbyteArray path) {
  std::lock_guard guard(lock);
  if (model)
    return true;
  constexpr unsigned long required = HWCAP_ASIMDDP | HWCAP_ASIMDHP | HWCAP_FPHP;
  if (!(getauxval(AT_HWCAP2) & HWCAP2_I8MM) ||
      (getauxval(AT_HWCAP) & required) != required)
    return false;
  try {
    auto next = std::make_unique<qwen3_asr::Qwen3ASR>();
    if (!next->load_model(bytes(env, path)))
      return false;
    next->cancelled = cancelled;
    model = std::move(next);
    return true;
  } catch (...) {
    return false;
  }
}
extern "C" JNIEXPORT void JNICALL METHOD(abort)(JNIEnv *, jobject, jlong job) {
  aborted.store(job);
}
extern "C" JNIEXPORT void JNICALL METHOD(endRecording)(JNIEnv *, jobject, jlong job) {
  std::lock_guard guard(lock);
  if (!model || recording != job) return;
  hex_hint_workers(nullptr, 0);
  model->clear_recording();
  recording = 0;
}
extern "C" JNIEXPORT void JNICALL METHOD(release)(JNIEnv *, jobject) {
  std::lock_guard guard(lock);
  hex_hint_workers(nullptr, 0);
  recording = 0;
  model.reset();
  pieces.clear();
}
// Read immediately on the calling transcription worker, never across tickets.
static thread_local char stages[256];
extern "C" JNIEXPORT jstring JNICALL METHOD(stages)(JNIEnv *env, jobject) {
  return stages[0] ? env->NewStringUTF(stages) : nullptr;
}
extern "C" JNIEXPORT jbyteArray JNICALL METHOD(decode)(JNIEnv *env, jobject,
                                                       jshortArray audio,
                                                       jbyteArray hints,
                                                       jlong job) {
  std::lock_guard guard(lock);
  stages[0] = 0;
  const jlong owner = job < 0 ? -job : job;
  const bool first = recording != owner;
  if (first && model) {
    hex_hint_workers(nullptr, 0);
    model->clear_recording();
    recording = owner;
  }
  current = job;
  int n = env->GetArrayLength(audio);
  if (!model || n <= 0 || n > 16000 * 24 || cancelled())
    return nullptr;
  try {
    tokenize(bytes(env, hints), model->hints);
    std::vector<jshort> pcm(n);
    env->GetShortArrayRegion(audio, 0, n, pcm.data());
    std::vector<float> samples(n);
    for (int i = 0; i < n; i++)
      samples[i] = pcm[i] / 32768.f;
    qwen3_asr::transcribe_params p;
    p.language = "English";
    // Avoid waking a full pool on the first short partial. Subsequent
    // passes can use more workers, always within the calling thread's mask.
    const int eligible = worker_count();
    p.n_threads = first && job < 0 && n <= 48000 ? std::min(4, eligible) : eligible;
    p.max_tokens = std::min(224, 24 + n / 2000);
    p.print_timing = false;
    auto start = std::chrono::steady_clock::now();
    Placement placement;
    active_placement = &placement;
    model->prefill_ms = -1;
    model->prefix_tokens = 0;
    auto r = model->transcribe(samples.data(), n, p);
    if (r.success) {
      std::snprintf(stages, sizeof(stages),
          "stages mel_ms=%lld encoder_ms=%lld prefill_ms=%lld decoder_ms=%lld prefix_tokens=%d tokens=%zu threads=%d",
          (long long)r.t_mel_ms, (long long)r.t_encode_ms, (long long)model->prefill_ms,
          (long long)r.t_decode_ms, model->prefix_tokens, r.tokens.size(), p.n_threads);
    }
    active_placement = nullptr;
    fprintf(stderr, "placed=%d\n", placement.used);
    if (__builtin_available(android 33, *)) {
      if (session) {
        auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - start).count();
        fprintf(stderr, "ADPF report=%d\n", APerformanceHint_reportActualWorkDuration(session, ns));
      }
    }
    if (!r.success || r.tokens.size() >= size_t(p.max_tokens) || cancelled() ||
        r.text.empty())
      return nullptr;
    auto result = env->NewByteArray(r.text.size());
    if (result)
      env->SetByteArrayRegion(result, 0, r.text.size(),
                              reinterpret_cast<const jbyte *>(r.text.data()));
    return result;
  } catch (...) {
    active_placement = nullptr;
    return nullptr;
  }
}
