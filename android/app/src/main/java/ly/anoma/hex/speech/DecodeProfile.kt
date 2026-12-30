package ly.anoma.hex.speech

import android.os.Process
import java.io.File
import java.util.Locale

/** One recording, confined to its transcription worker. Never retains audio, hints or text. */
internal class DecodeProfile {
    var nativeTiming: ((Long, Long) -> Unit)? = null
    var trace: ((String) -> Unit)? = null
    private val recording = linkedSetOf<String>()
    private val finishing = linkedSetOf<String>()
    private var requested = 0L
    private var elapsed = 0L
    private var cpu = 0L
    private var calls = 0

    // Read this thread rather than the main thread or the recorder. The mask is
    // eligibility, not a count of CPUs actually scheduled by Android.
    fun allowed(): String = runCatching {
        File("/proc/self/task/${Process.myTid()}/status").useLines { lines ->
            lines.first { it.startsWith("Cpus_allowed_list:") }.substringAfter(':').trim()
        }
    }.getOrDefault("unknown")

    fun measure(samples: Int, stopped: () -> Boolean, decode: () -> String?): String? {
        val startMask = allowed()
        val afterStop = stopped()
        val startCpu = Process.getElapsedCpuTime()
        val start = System.nanoTime()
        try {
            return decode()
        } finally {
            val duration = System.nanoTime() - start
            val used = Process.getElapsedCpuTime() - startCpu
            nativeTiming?.invoke(start, start + duration)
            val endMask = allowed()
            sample(samples, duration, used, afterStop, startMask, stopped(), endMask)
            trace?.invoke("native duration_ns=$duration cpu_ms=$used allowed=$startMask end_allowed=$endMask stopped=$afterStop")
        }
    }

    internal fun sample(samples: Int, nanos: Long, cpuMs: Long, stopped: Boolean, startMask: String,
                        ended: Boolean, endMask: String) {
        (if (stopped) finishing else recording).add(startMask)
        (if (ended) finishing else recording).add(endMask)
        requested += samples
        elapsed += nanos
        cpu += cpuMs
        calls++
    }

    fun report(samples: Int, lagNs: Long, fallback: Boolean): String {
        val seconds = samples / 16000.0
        val compute = elapsed / 1e9
        val cores = if (elapsed > 0) cpu * 1e6 / elapsed else 0.0
        return buildString {
            append("Allowed CPUs while recording ${recording.joinToString(" / ").ifEmpty { "unsampled" }}")
            append(", after stop ${finishing.joinToString(" / ").ifEmpty { "unsampled" }}. ")
            append(String.format(Locale.US,
                "%.1f s audio, %.1f s submitted in %d calls, %.1f s decoding. Process averaged %.1f cores. ",
                seconds, requested / 16000.0, calls, compute, cores))
            if (lagNs >= 0) append(String.format(Locale.US, "Stop to result %.2f s.", lagNs / 1e9))
            if (fallback) append(" Used fallback recognizer.")
        }
    }
}
