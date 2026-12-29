#include "llama.h"
#include <chrono>
#include <iostream>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include <sys/stat.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

namespace {
using namespace std;
using Clock = chrono::steady_clock;
mutex lockModel;
unique_ptr<llama_model, decltype(&llama_model_free)> model(nullptr, llama_model_free);
ino_t loaded = 0;

string edit(const string &path, const string &text, const string &terms, int timeout) {
    lock_guard<mutex> guard(lockModel);
    auto start = Clock::now();
    struct stat info{};
    if (stat(path.c_str(), &info)) return {};
    if (!model || loaded != info.st_ino) {
        model.reset();
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        model.reset(llama_model_load_from_file(path.c_str(), params));
        loaded = info.st_ino;
        if (!model) return {};
    }
    auto cp = llama_context_default_params();
    cp.n_ctx = 2048;
    cp.n_batch = 1024;
    cp.n_threads = cp.n_threads_batch = 4;
    unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(model.get(), cp), llama_free);
    if (!ctx) return {};
    string prompt =
        "<|im_start|>system\nProofread the transcript below. Output only the edited text. "
        "Punctuate and remove hesitations and abandoned starts. Resolve spoken corrections by keeping the last choice. "
        "Keep questions as questions. Keep negatives, uncertainty, jargon and technical details. "
        "No answers, explanations or new information. /no_think"
        "<|im_end|>\n<|im_start|>user\nPreferred spellings: " + terms +
        "\nTranscript: " + text +
        "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
    auto vocab = llama_model_get_vocab(model.get());
    vector<llama_token> tokens(1024);
    int n = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), tokens.size(), false, true);
    if (n <= 0 || n > 1024) return {};
    auto batch = llama_batch_get_one(tokens.data(), n);
    unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_init_greedy(), llama_sampler_free);
    string result;
    llama_token token;
    for (int i = 0; i < 800; ++i) {
        if (Clock::now()-start > chrono::milliseconds(timeout) || llama_decode(ctx.get(), batch)) return {};
        token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return result;
        char buf[512];
        int length = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, false);
        if (length <= 0) return {};
        result.append(buf, length);
        if (result.size() > text.size()*2+64) return {};
        batch = llama_batch_get_one(&token, 1);
    }
    return {};
}
}
#ifdef __ANDROID__
extern "C" JNIEXPORT jbyteArray JNICALL
Java_ly_anoma_hex_speech_Holiday_rewrite(JNIEnv *env, jobject, jbyteArray path, jbyteArray text, jbyteArray terms) {
    auto read = [env](jbyteArray a) {
        std::string s(env->GetArrayLength(a), 0);
        env->GetByteArrayRegion(a, 0, s.size(), reinterpret_cast<jbyte*>(s.data()));
        return s;
    };
    try {
        auto out = edit(read(path), read(text), read(terms), 15000);
        auto bytes = env->NewByteArray(out.size());
        if (bytes) env->SetByteArrayRegion(bytes, 0, out.size(), reinterpret_cast<const jbyte*>(out.data()));
        return bytes;
    } catch (...) { return nullptr; }
}
#else
int main(int argc, char **argv) {
    if (argc != 2) return 2;
    std::string line;
    while (std::getline(std::cin, line)) {
        auto i = line.find('\t');
        if (i == std::string::npos) return 2;
        auto out = edit(argv[1], line.substr(i+1), line.substr(0,i), 60000);
        for (auto &c : out) if (c == '\n' || c == '\r') c = ' ';
        std::cout << out << std::endl;
    }
}
#endif
