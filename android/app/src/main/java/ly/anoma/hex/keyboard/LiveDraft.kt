package ly.anoma.hex.keyboard

/** Only the composition created by this recording can be replaced or cancelled.
 * Editing commits the visible prefix. Future revisions own only the new suffix. */
internal class LiveDraft(val job: Long, val field: Int) {
    var text = ""
        private set
    private var interrupted = false
    private var terminal = false

    private var shown = ""
    private var frozen = ""
    val edited get() = frozen.isNotEmpty()
    var terminalSpace = false
        private set

    fun edit(space: Boolean) {
        if (text.isNotEmpty()) frozen = shown
        text = ""
        interrupted = false
        terminalSpace = space
    }

    fun remainder(transcript: String): String {
        if (!edited) return transcript
        return speechAfterEdit(frozen, transcript)
    }

    fun selection(start: Int, end: Int, from: Int, to: Int) {
        // Chuchu reports both padded IME offsets and EditText callbacks.
        // Its current mirror, checked immediately before every write, is authoritative.
        if (text.isEmpty()) return
        if (start != end || (!terminal && (from < 0 || end != to || to - from != text.length)))
            interrupted = true
    }

    fun owns(before: (Int) -> String?): Boolean {
        if (interrupted || text.isEmpty()) return !interrupted
        val actual = before(text.length) ?: return false
        if (actual != text) interrupted = true
        return !interrupted
    }

    fun update(partial: String, terminal: Boolean, before: (Int) -> String?, compose: (String) -> Boolean) {
        this.terminal = terminal
        val clean = remainder(partial).filterNot { it.isISOControl() }.trim()
        if (clean.isEmpty() || interrupted) return
        // Chuchu resets its mirror at 1024 UTF-16 units. Never send terminal control sequences.
        if (terminal && (clean.length > 960 || clean.any { it.isSurrogate() })) return
        if (!owns(before)) return
        val prefix = if (terminal && terminalSpace) "x" else if (text.isEmpty()) before(1) else null
        val draft = if (text.isEmpty()) dictationInsertion(clean, prefix, null, false)
            else if (text.startsWith(' ')) " $clean" else clean
        if (draft != text && compose(draft)) {
            text = draft
            shown = partial
        }
    }
}

internal fun terminalMirror(snapshot: String, start: Int, end: Int, length: Int): String? {
    if (start != end || start != length + 1 || snapshot.length != length + 2 ||
        snapshot.first() != '\n' || snapshot.last() != '\n') return null
    return snapshot.substring(1, start)
}

// Qwen revises the whole hypothesis, including casing, punctuation and word splits.
// Align the last words of the displayed prefix near its old boundary. Bound the
// edit-distance matrix even for a three-minute message.
private val token = Regex("\\S+")
internal fun speechAfterEdit(prefix: String, transcript: String): String {
    val old = token.findAll(prefix).toList()
    val next = token.findAll(transcript).toList()
    if (old.isEmpty()) return transcript
    if (next.isEmpty()) return ""
    fun key(word: MatchResult) = word.value.trim { !it.isLetterOrDigit() }.lowercase()
    // A spelling change like GitHub -> Git Hub costs no spoken words.
    val joined = old.joinToString("", transform = ::key)
    if (joined.isNotEmpty()) {
        var matched = 0
        for ((i, match) in next.withIndex()) {
            val part = key(match)
            if (!joined.startsWith(part, matched)) break
            matched += part.length
            if (matched == joined.length)
                return next.getOrNull(i + 1)?.let { transcript.substring(it.range.first) }.orEmpty()
        }
    }
    val start = (old.size - 24).coerceAtLeast(0)
    if (start >= next.size) return ""
    val words = next.subList(start, minOf(next.size, old.size + 8)).map(::key)
    var costs = IntArray(words.size + 1) { it }
    for (word in old.drop(start).map(::key)) {
        val row = IntArray(costs.size)
        row[0] = costs[0] + 1
        for (j in words.indices) {
            row[j+1] = minOf(row[j] + 1, costs[j+1] + 1, costs[j] + if (word == words[j]) 0 else 1)
        }
        costs = row
    }
    val cut = costs.indices.minWith(compareBy({ costs[it] }, { kotlin.math.abs(start + it - old.size) }))
    return next.getOrNull(start + cut)?.let { transcript.substring(it.range.first) }.orEmpty()
}
