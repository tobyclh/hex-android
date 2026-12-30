package ly.anoma.hex.speech

/** One mailbox per recording. Never wait for the editor on the microphone or decoder thread. */
internal class DictationContext @JvmOverloads constructor(
    val terminal: Boolean = false,
    private val fullProject: Boolean = false,
) {
    val source get() = if (terminal) "Chuchu" else "Matrix"
    class Selection(val terms: List<String>, val phrases: List<String>, val replied: Boolean = true)
    private var selection: Selection? = null

    @Synchronized fun offer(terms: List<String>, phrases: List<String>) {
        if (selection != null) return
        val words = terms.take(if (terminal) 100 else 24).filter { it.length in 2..40 && it.any(Char::isLetter) &&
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

    // The start of a Codex reply is often a status update. Use it to rank
    // project names and pick up identifiers, without feeding prose back to ASR.
    // Keep the full dictionary available to spelling repair independently.
    fun terminalTerms(snapshot: Selection): List<String> {
        val known = snapshot.terms.associateBy { it.lowercase() }
        val recent = snapshot.phrases.flatMap { line ->
            if (interfaceText.containsMatchIn(line)) return@flatMap emptyList()
            identifier.findAll(line).mapNotNull { hit ->
                val word = hit.value.trimEnd('.')
                val key = word.lowercase()
                if (key in generic || word.length !in 2..32) null
                else known[key] ?: word.takeIf { it.drop(1).any(Char::isUpperCase) }
            }.toList()
        }.distinctBy { it.lowercase() }
        val pinned = snapshot.terms.filterNot { it.lowercase() in generic }
        // A project can span unrelated topics. Keep every term mentioned
        // in the latest replies, even if it ranked last in the dictionary.
        val background = if (fullProject) pinned else {
            val devices = pinned.filter { it.any(Char::isDigit) && it.any(Char::isUpperCase) }
            pinned.take(6) + devices.take(2)
        }
        return (recent + background).distinctBy { it.lowercase() }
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
        val identifier = Regex("""(?<![\w.-])[A-Za-z][A-Za-z0-9_+#.-]{1,31}(?![\w-])""")
        val interfaceText = Regex("""(?i)^(?:tool output|interface|tool call|command output|background terminal|messages? to be submitted|working|running|explored|called|edited|ran|context compacted|reconnecting|waiting)\b""")
        val generic = setOf("tool output", "tool", "output", "interface", "tool call", "command output", "english", "polished", "ordinary", "recognition", "received", "context",
            "preview", "final", "latest", "first", "last", "both", "next", "now", "this", "that",
            "the", "and", "for", "your", "you", "try", "here", "there", "when", "after", "before",
            "working", "running", "updated", "tested", "testing", "installed", "done", "checking",
            "utc", "jst", "am", "pm")
        val alias = Regex("""(?i)(?<![\w./-])(?:two[ -]two|choo[ -]choo|chu[ -]chu)(?=[ ,.!?]|$)""")
        val appVerb = Regex("""(?i)\b(?:open|launch|install|reinstall|update|rebuild|restart|work on|switch to|dictate in|dictating in|crashing (?:in|with)) +$""")
        val appNoun = Regex("""(?i)^ +(?:app|apk|terminal|build|fork|repo|client|integration|crashes|is crashing)\b""")
        val pronunciation = Regex("""(?i)\b(?:say|saying|pronounce|pronouncing|dictate|dictating) +$""")
        val recognition = Regex("""(?i)\b(?:(?:mis)?recogni[sz](?:e|es|ed|ing)|recognition|transcrib(?:e|ed|ing|es)|transcription|spell(?:ing|s|ed)?)\b""")
        val otherSense = Regex("""(?i)\b(?:train|engine|score|number|digits?|version|code|port|times|point|plus|minus|equals|hundred|thousand)\b""")
        val followingNumber = Regex("""(?i)^\s*(?:\d|(?:zero|one|two|three|four|five|six|seven|eight|nine|ten|files|tabs|windows|servers|copies)\b)""")
    }
}
