#include "qwen3_asr.h"
#include <chrono>
#include <cstdlib>
#include <iostream>
#include <sys/resource.h>
using namespace std;
using C = chrono::steady_clock;
int main(int argc, char **argv) {
  qwen3_asr::Qwen3ASR asr;
  auto start = C::now();
  if (!asr.load_model("asr.gguf")) {
    cerr << asr.get_error() << endl;
    return 1;
  }
  cout << "load " << chrono::duration<double>(C::now() - start).count() << endl;
  qwen3_asr::transcribe_params p;
  p.n_threads = getenv("THREADS") ? atoi(getenv("THREADS")) : 4;
  p.max_tokens = 98;
  p.language = "English";
  for (int i = 1; i < argc; i++) {
    start = C::now();
    auto r = asr.transcribe(argv[i], p);
    struct rusage ru{};
    getrusage(RUSAGE_SELF, &ru);
    cout << argv[i] << " " << chrono::duration<double>(C::now() - start).count()
         << " " << ru.ru_maxrss << " " << r.text << endl;
    if (!r.success) {
      cerr << r.error_msg << endl;
      return 2;
    }
  }
}
