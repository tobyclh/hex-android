package ly.anoma.hex.speech

/** Per recording, used on the transcription queue for previews and the final pass.
 * The desktop tagger operates on words. Only this layer knows which periods
 * came at an arbitrary audio cut, or that the preceding draft was identical. */
internal class QwenProse(
    private val options: SpeechOptions,
    private val edit: (String, String, String, Int) -> String? = DesktopTagger::edit,
) {
    // Default English profile for text-only replay on a phone.
    constructor() : this(SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false))

    private val vocabulary = (options.vocabulary + options.fixes.map { it.meant } +
        options.replacements.map { it.write }).distinct().joinToString("\n")
    private val fields by lazy {
        (options.dictationContext?.freeze()?.terms.orEmpty() + options.fieldHints).distinct().joinToString("\n")
    }
    private val cached = linkedMapOf<String, String>()

    fun format(raw: String, cuts: Set<Int>, trace: ((String) -> Unit)? = null): String {
        if (!enabled(options)) return SpokenText.format(raw, options)
        val start = System.nanoTime()
        var calls = 0
        var misses = 0
        var hits = 0
        var vetoes = 0
        val literal = EnglishProse.literal(raw) || '\n' in raw
        val joined = if (literal) raw else EnglishProse.join(raw, cuts)
        var repairs = 0
        val result = SpokenText.format(joined, options) cleanup@ { spoken ->
            if (literal || EnglishProse.literal(spoken)) return@cleanup spoken
            val pieces = ArrayList<String>()
            // A correction can straddle the sentence that starts the next
            // cache block. Resolve explicit cues before making those cuts.
            val resolved = options.dictationContext?.resolveAppName(spoken) ?: spoken
            if (resolved != spoken) repairs++
            for (piece in blocks(EnglishProse.repair(resolved))) {
                val previous = cached[piece]
                if (previous != null) {
                    hits++
                    pieces.add(previous)
                    continue
                }
                // Do not run the older deletion rules on the result of the
                // model. A second pass could undo a vocabulary/safety veto.
                val remainingMs = 180 - ((System.nanoTime() - start) / 1_000_000L).toInt()
                val tagged = if (remainingMs > 0) {
                    calls++
                    edit(piece, vocabulary, fields, remainingMs)
                } else null
                val candidate = tagged ?: run {
                    misses++
                    SpokenCleanup.clean(piece, "en")
                }
                val text = if (EnglishProse.safe(piece, candidate)) candidate else {
                    vetoes++
                    piece
                }
                if (tagged != null) {
                    if (cached.size >= 16) cached.remove(cached.keys.first())
                    cached[piece] = text
                }
                pieces.add(text)
            }
            pieces.joinToString(" ")
        }
        trace?.invoke("cleanup ns=${System.nanoTime() - start} calls=$calls cached=$hits fallback=$misses vetoed=$vetoes context_repair=$repairs chars=${result.length}")
        return result
    }

    companion object {
        fun enabled(options: SpeechOptions) = options.clean && !options.translate &&
            options.style == Style.Polished && options.spoken == DictationLanguage.English

        // Split long prompts deterministically. Only the moving tail needs
        // another inference when more words arrive. Prefer complete sentences.
        private val word = Regex("""\S+""")
        private fun blocks(text: String): List<String> {
            val pieces = ArrayList<String>()
            var offset = 0
            var count = 0
            for (match in word.findAll(text)) {
                count++
                if (count >= 90 || count >= 45 && match.value.last() in ".!?") {
                    val end = match.range.last + 1
                    pieces.add(text.substring(offset, end).trim())
                    offset = end
                    count = 0
                }
            }
            text.substring(offset).trim().takeIf(String::isNotEmpty)?.let(pieces::add)
            return pieces
        }
    }
}
