#include <jni.h>

#include <algorithm>
#include <memory>
#include <mutex>
#include <vector>

#include "transcribe.h"
#include "transcribe/vad.h"

namespace {
// A run starts from a fresh state. No audio or recurrent state crosses
// recordings. Keep the small model and session on one CPU worker.
struct Detector {
    transcribe_model *model = nullptr;
    transcribe_vad_session *session = nullptr;

    ~Detector() {
        transcribe_vad_session_free(session);
        transcribe_model_free(model);
    }

    bool open(const char *path) {
        transcribe_log_set([](transcribe_log_level, const char *, void *) {}, nullptr);
        transcribe_model_load_params params;
        transcribe_model_load_params_init(&params);
        params.backend = TRANSCRIBE_BACKEND_CPU;
        if (transcribe_model_load_file(path, &params, &model) != TRANSCRIBE_OK) return false;
        transcribe_vad_session_params options;
        transcribe_vad_session_params_init(&options);
        options.n_threads = 1;
        return transcribe_vad_session_init(model, &options, &session) == TRANSCRIBE_OK;
    }

    jintArray detect(JNIEnv *env, const std::vector<float> &pcm) {
        transcribe_vad_params params;
        transcribe_vad_params_init(&params);
        // Match src/transcription/speech_detector.rs, including short replies.
        params.threshold = 0.4;
        params.min_speech_ms = 160;
        if (transcribe_vad_run(session, pcm.data(), static_cast<int>(pcm.size()), &params) != TRANSCRIBE_OK)
            return nullptr;
        transcribe_vad_result result;
        transcribe_vad_result_init(&result);
        if (transcribe_vad_get_result(session, &result) != TRANSCRIBE_OK) return nullptr;
        // Return padded [start, end) pairs, relative to the supplied slice.
        // An empty array is confirmed silence. Null always means unavailable.
        std::vector<jint> bounds;
        for (int i = 0; i < result.n_segments; ++i) {
            transcribe_vad_segment segment;
            transcribe_vad_segment_init(&segment);
            if (transcribe_vad_get_segment(session, i, &segment) != TRANSCRIBE_OK ||
                segment.start_sample < 0 || segment.end_sample <= segment.start_sample ||
                segment.end_sample > static_cast<int64_t>(pcm.size())) return nullptr;
            bounds.push_back(static_cast<jint>(segment.start_sample));
            bounds.push_back(static_cast<jint>(segment.end_sample));
        }
        auto out = env->NewIntArray(static_cast<jsize>(bounds.size()));
        if (out && !bounds.empty())
            env->SetIntArrayRegion(out, 0, static_cast<jsize>(bounds.size()), bounds.data());
        return out;
    }
};

std::mutex guard;
std::unique_ptr<Detector> detector;
}

// Failure means unavailable. Only a successful negative result may skip ASR.
extern "C" JNIEXPORT jintArray JNICALL
Java_ly_anoma_hex_speech_DesktopVad_segments(JNIEnv *env, jobject, jstring file, jshortArray input, jint first) {
    try {
        const auto end = env->GetArrayLength(input);
        if (first < 0 || first >= end || end - first > 16 * 16000) return nullptr;
        std::lock_guard<std::mutex> lock(guard);
        if (!detector) {
            auto next = std::make_unique<Detector>();
            const char *path = env->GetStringUTFChars(file, nullptr);
            if (!path) return nullptr;
            bool opened = false;
            try { opened = next->open(path); } catch (...) {}
            env->ReleaseStringUTFChars(file, path);
            if (!opened) return nullptr;
            detector = std::move(next);
        }
        std::vector<jshort> raw(end - first);
        env->GetShortArrayRegion(input, first, end - first, raw.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<float> pcm(raw.size());
        std::transform(raw.begin(), raw.end(), pcm.begin(), [](jshort s) { return s / 32768.f; });
        return detector->detect(env, pcm);
    } catch (...) { return nullptr; }
}
