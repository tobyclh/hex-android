package ly.anoma.hex.speech

/** Collapse only short, unambiguous repetitions in English prose. */
internal object Conservative {
    private val literal = Regex("""(?i)(?:[`"“”$\\<>]|://|(?:^|\s)(?:--?|[./~])\w|\b(?:type|literally|verbatim|exactly as|as spoken|as written|quote|repeat|twice|password|passphrase|token value|api key|secret|credential)\b)""")
    // Exclude emphasis, content words, negations, corrections and repetitions across sentence boundaries.
    private val repeated = Regex("""(?<![\p{L}\p{N}_./-])(what sort of|what kind of|in terms of|as|the|to|of|and|we|you|I)(?:[ \t]+\1)+(?![\p{L}\p{N}_./-])""")

    fun eligible(options: SpeechOptions) = options.clean && !options.translate &&
        options.style != Style.Verbatim && options.spoken == DictationLanguage.English

    fun edit(text: String): String {
        if (text.length !in 12..12000 || literal.containsMatchIn(text)) return text
        val matches = repeated.findAll(text).take(17).toList()
        if (matches.size !in 1..16 || matches.any { it.value.length > 100 }) return text
        val result = StringBuilder(text)
        for (match in matches.asReversed()) {
            result.replace(match.range.first, match.range.last + 1, match.groupValues[1])
        }
        return result.toString()
    }
}
