package ly.anoma.hex.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// One per recording. Packing, the inspector and diagnostics all ask about
// the same hint bytes. Avoid repeating the JNI tokenizer on every preview.
internal class PromptTokenCount(private val count: (ByteArray) -> Int) : (ByteArray) -> Int {
    private var previous: ByteArray? = null
    private var tokens = 0

    override fun invoke(bytes: ByteArray): Int {
        if (bytes.isEmpty()) return 0
        if (!bytes.contentEquals(previous)) {
            tokens = count(bytes)
            previous = bytes
        }
        return tokens
    }
}

// Only the optional recording writer receives this event. Include repeated
// calls and the empty prompt of a retry, even if the inspector was cleared.
internal fun promptEvent(pass: Int, preview: Boolean, bytes: ByteArray, attempt: Int = 1,
                         count: (ByteArray) -> Int): String {
    val tokens = if (bytes.isEmpty()) 0 else count(bytes)
    val retry = if (attempt == 1) "" else " attempt=$attempt"
    return "prompt pass=$pass$retry preview=$preview tokens=$tokens text=" + bytes.decodeToString()
}

/** In-memory inspector shared by the keyboard and settings. */
internal class PromptInspector {
    class Pass(val number: Int, val text: String, val tokens: Int)
    class Recording(val job: Long, val source: String, val started: Long, val passes: List<Pass>)

    private val state = MutableStateFlow<Recording?>(null)
    val latest = state.asStateFlow()

    // The inspector also keeps the previous recording for Settings. Never draw
    // that history on another editor's waveform, including while Qwen warms up.
    private val pending = Pass(0, "", 0)
    fun promptFor(job: Long): Pass? = state.value?.takeIf { it.job == job }
        ?.let { it.passes.lastOrNull() ?: pending }

    @Synchronized fun begin(job: Long, source: String) {
        state.value = Recording(job, source, System.currentTimeMillis(), emptyList())
    }

    @Synchronized fun record(job: Long, pass: Int, bytes: ByteArray, count: (ByteArray) -> Int) {
        val current = state.value?.takeIf { it.job == job } ?: return
        val text = bytes.decodeToString()
        if (current.passes.lastOrNull()?.text == text) return
        val entry = Pass(pass, text, if (bytes.isEmpty()) 0 else count(bytes))
        state.value = Recording(job, current.source, current.started, current.passes + entry)
    }

    @Synchronized fun clear(job: Long) {
        if (state.value?.job == job) state.value = null
    }
}
