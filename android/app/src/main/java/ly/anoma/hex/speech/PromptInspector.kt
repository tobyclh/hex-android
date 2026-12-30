package ly.anoma.hex.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The keyboard and settings share one process. Never serialize this into preferences,
 * saved activity state, recording logs or diagnostic reports. */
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
