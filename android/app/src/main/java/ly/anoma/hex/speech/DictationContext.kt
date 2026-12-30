package ly.anoma.hex.speech

/** One mailbox per recording. Never wait for the editor on the microphone or decoder thread. */
internal class DictationContext(private val terminal: Boolean = false) {
    val source get() = if (terminal) "Chuchu" else "Matrix"
    class Selection(val terms: List<String>, val phrases: List<String>, val replied: Boolean = true)
    private var selection: Selection? = null

    @Synchronized fun offer(terms: List<String>, phrases: List<String>) {
        if (selection != null) return
        val words = terms.take(24).filter { it.length in 2..40 && it.any(Char::isLetter) &&
            it.all { c -> c.isLetterOrDigit() || c in " .+#_'-" } }.distinctBy { it.lowercase() }
        val lines = phrases.take(3).filter { it.length in 2..192 && it.any(Char::isLetter) &&
            it.all { c -> c.isLetterOrDigit() || c in " .,+#_’'!?-()" } }
        // Only Chuchu answers from a focused Codex pane. The terminal title can be
        // missing under a multiplexer, so include the host name after the top project.
        val ranked = if (terminal && (words.isNotEmpty() || lines.isNotEmpty())) {
            (words.take(1) + "Chuchu" + words.drop(1)).distinctBy { it.lowercase() }
        } else words
        selection = Selection(ranked, lines)
    }

    @Synchronized fun freeze(): Selection =
        selection ?: Selection(emptyList(), emptyList(), replied = false).also { selection = it }

    /** A hint is soft evidence. Only resolve the ambiguous sounds in an app-name
     * slot in Polished prose, after explicit user replacements have run. */
    fun resolveAppName(text: String): String {
        if (!terminal || "Chuchu" !in freeze().terms) return text
        return alias.replace(text) { hit ->
            val before = text.substring(maxOf(0, hit.range.first - 64), hit.range.first)
            val after = text.substring(hit.range.last + 1).take(64)
            if ((appVerb.containsMatchIn(before) || appNoun.containsMatchIn(after) ||
                    pronunciation.containsMatchIn(before) && recognition.containsMatchIn(before + " " + after)) &&
                !otherSense.containsMatchIn(before + " " + after) &&
                !followingNumber.containsMatchIn(after)) "Chuchu" else hit.value
        }
    }

    private companion object {
        val alias = Regex("""(?i)(?<![\w./-])(?:two[ -]two|choo[ -]choo|chu[ -]chu)(?=[ ,.!?]|$)""")
        val appVerb = Regex("""(?i)\b(?:open|launch|install|reinstall|update|rebuild|restart|work on|switch to|dictate in|dictating in|crashing (?:in|with)) +$""")
        val appNoun = Regex("""(?i)^ +(?:app|apk|terminal|build|fork|repo|client|integration|crashes|is crashing)\b""")
        val pronunciation = Regex("""(?i)\b(?:say|saying|pronounce|pronouncing|dictate|dictating) +$""")
        val recognition = Regex("""(?i)\b(?:(?:mis)?recogni[sz](?:e|es|ed|ing)|recognition|transcrib(?:e|ed|ing|es)|transcription|spell(?:ing|s|ed)?)\b""")
        val otherSense = Regex("""(?i)\b(?:train|engine|score|number|digits?|version|code|port|times|point|plus|minus|equals|hundred|thousand)\b""")
        val followingNumber = Regex("""(?i)^\s*(?:\d|(?:zero|one|two|three|four|five|six|seven|eight|nine|ten|files|tabs|windows|servers|copies)\b)""")
    }
}
