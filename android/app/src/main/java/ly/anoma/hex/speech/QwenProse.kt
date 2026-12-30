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
    private val models by lazy {
        (options.vocabulary + options.dictationContext?.freeze()?.terms.orEmpty())
            .filter { modelId.matches(it) }.associateBy { it.uppercase() }
    }

    // Only a spelling actually supplied for this recording may resolve a
    // split model name. Preserve literal numbers and conflicting identifiers.
    private fun modelNames(text: String): String {
        if (models.isEmpty()) return text
        return spokenId.replace(text) { match ->
            val (letter, number, suffix) = match.destructured
            val digits = SpokenNumbers.digits(number.lowercase())
            fun lookup(n: String) = models["$letter$n$suffix".uppercase()]
            val exact = lookup(digits)
            val before = text.substring(maxOf(0, match.range.first - 20), match.range.first)
            when {
                exact != null -> exact
                number.equals("seventy", true) && letter.equals("X", true) &&
                    suffix.equals("U", true) && devicePhrase.containsMatchIn(before) ->
                    lookup("17") ?: match.value
                else -> match.value
            }
        }
    }

    // Hints influence recognition but cannot force a homophone's spelling.
    // Defer to the user's words and keep non-graphics senses of Vulcan.
    private val graphicsSpelling by lazy {
        val terms = options.vocabulary + options.dictationContext?.freeze()?.terms.orEmpty() + options.fieldHints
        when {
            terms.any { it.equals("Vulcan", true) } ||
                options.replacements.any { vulcan.containsMatchIn(it.write) } ||
                options.fixes.any { vulcan.containsMatchIn(it.meant) } -> null
            terms.any { it.equals("Vulkan", true) } -> true
            else -> false
        }
    }

    private fun graphicsNames(text: String): String {
        if (!text.contains("vulcan", ignoreCase = true)) return text
        val supplied = graphicsSpelling ?: return text
        return vulcan.replace(text) { hit ->
            val nearby = text.substring(maxOf(0, hit.range.first - 96), minOf(text.length, hit.range.last + 97))
            val technical = graphics.containsMatchIn(nearby) || supplied && apiUse.containsMatchIn(nearby)
            if (technical && !otherSense.containsMatchIn(nearby))
                "Vulkan" else hit.value
        }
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
            val resolved = graphicsNames(modelNames(options.dictationContext?.resolveAppName(spoken) ?: spoken))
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
        private val vulcan = Regex("""(?i)(?<![\p{L}\p{N}_.@/\\#-])vulcan(?=$|[\s,;:!?)]|\.(?![\w./]))""")
        private val graphics = Regex("""(?i)\b(?:GPUs?|OpenGL|OpenCL|DirectX|Metal API|WebGPU|SPIR-V|GLSL|shaders?|graphics API|Adreno|Mali|Vulkan)\b""")
        private val apiUse = Regex("""(?i)\b(?:(?:try|use|using|enable|switch to|support|via|with) +vulcan|vulcan +(?:API|driver|backend|support|compute|pipeline|loader|renderer|SDK))\b""")
        private val otherSense = Regex("""(?i)\b(?:Star Trek|Spock|salute|planet|Roman|god|rocket|Centaur|bomber|Kawasaki)\b""")
        private val modelId = Regex("""[A-Z][0-9]{2,3}[A-Z]""")
        private val spokenId = Regex("""(?i)(?<![\w./-])([a-z])[ -]*([0-9]{2,3}|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)[ -]*([a-z])(?=$|[ ,.!?])""")
        private val devicePhrase = Regex("""(?i)\b(?:my|your|the|on|using|with) +$""")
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
