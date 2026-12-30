// Rust's Android standard library uses PR_SET_NAME when spawning a named
// thread. Use the NDK thread naming API. No process-control operations are
// available to this library, and the APK import check still runs unchanged.
#include <errno.h>
#include <pthread.h>
#include <stdarg.h>
#include <sys/prctl.h>

int __wrap_prctl(int option, ...) {
    if (option != PR_SET_NAME) {
        errno = ENOTSUP;
        return -1;
    }
    va_list args;
    va_start(args, option);
    const char *name = va_arg(args, const char *);
    va_end(args);
    int result = pthread_setname_np(pthread_self(), name);
    if (result == 0) return 0;
    errno = result;
    return -1;
}
