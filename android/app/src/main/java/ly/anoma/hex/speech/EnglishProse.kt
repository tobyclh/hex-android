package ly.anoma.hex.speech

/** Small English repairs outside the desktop tagger's action set. Leave
 * quoted speech, literal input and technical surfaces alone. */
internal object EnglishProse {
    private val literalInput = Regex("""(?i)[\x60"“”]|\b(?:literally|verbatim|quote|type exactly|as written|password|passphrase)\b""")
    fun literal(text: String) = literalInput.containsMatchIn(text)

    private val stop = Regex("""(?<![\w./-])([A-Za-z]+)\. +([A-Z][a-zA-Z]*)\b""")
    private val condition = Regex("""(?i)(?:^|, |(?:I|we) (?:think|believe) )((?:when(?:ever)?|if|unless|once|while|as soon as) [^,;:.?!\n]{3,114})$""")
    private val plainClause = Regex("""[A-Za-z']+(?: [A-Za-z']+){2,6}""")
    private val newSubject = Regex("""(?i)\b(?:we|I|they|he|she|you|then|please|otherwise)\b""")
    private fun dependentClause(text: String): String? {
        val clause = condition.find(text)?.groupValues?.get(1) ?: return null
        if (newSubject.containsMatchIn(clause.substringAfter(' ').substringAfter(' ', ""))) return null
        return clause
    }

    /** Use only the uncompleted part of one clause as Qwen's next audio
     * context. Never copy editor text or an arbitrary command into a prompt. */
    fun continuationHint(previous: String): String? {
        if (literal(previous)) return null
        val last = previous.trimEnd('.', ',', ' ').substringAfterLast(". ")
        return dependentClause(last)?.takeIf { it.length <= 48 && plainClause.matches(it) }
    }
    private val qualifier = Regex("""^At least (?:in|on|for|with|from|as far as) [^,;:.!?\n]{1,55}(?:\.|$)""")
    private val independent = Regex("""(?i)\b(?:I|we|he|she|it|they|you|will|would|can|is|are|was|were|has|have|does|did|should|could|works?|runs?)\b""")
    private val relative = Regex("""^(?:(?:Which|Since|Because|So that|Unless) (?:it|that|this|we|you|they|I|he|she|the|means|makes|is|was|would|should|can)\b[^,;:.!?\n]{2,140}|If (?:I|you) think about it)(?:\.|$)""")
    private val quantifier = Regex("""(?i)\b(?:a lot|lots|plenty|most|some|none|all|much) of$""")
    private val massNoun = Regex("""punctuation|information|feedback|advice|software|evidence|traffic|equipment""")
    private val missingVerb = Regex("""(?i)^the (?:only |best |main )?(?:way|time|reason|thing|option|solution|goal|problem)\b""")
    private val complementStart = Regex("""\b(?:conclude|assume|think|ensure|suspect|suggest|implies|means|believe|tell|confirm) that$""")
    private val prepositional = Regex("""^(?:For|With|On|In) (?:the )?[A-Z]{2,8}[0-9]*\.(?: |$)""")
    private val subjects = setOf("I", "You", "They", "She", "He", "It", "We", "That", "This")
    private val degrees = setOf("more", "less", "very", "quite", "really", "much", "too")
    private val incomplete = setOf("the", "an", "a", "my", "your", "our", "their", "and", "or", "because", "whether")
    private val description = Regex("""(?:[a-z]{3,}(?:ed|ive|able|ible|ous|ful|ent|ant|ical)|fast|slow|clear|safe|stable|useful|likely|accurate|reliable|efficient|expensive|quick|easy|hard|good|different)""")

    fun join(raw: String, cuts: Set<Int>): String {
        if (literal(raw)) return raw
        return stop.replace(raw) { match ->
            val (left, right) = match.destructured
            val dot = match.range.first + left.length
            val cut = dot in cuts
            val rightStart = match.range.last + 1 - right.length
            val tail = raw.substring(rightStart, minOf(raw.length, rightStart + 165))
            val before = raw.substring(maxOf(0, dot - 150), dot).substringAfterLast(". ").substringAfterLast('\n')
            if (SpokenText.droppingFinalFullStop("$left.") == "$left.") return@replace match.value
            val lower = right.lowercase()
            val adjective = description.matches(lower) && right.drop(1).none(Char::isUpperCase)
            val quantified = left == "of" && quantifier.containsMatchIn(before)
            val gap = when {
                right in subjects && dependentClause(before) != null -> ", "
                quantified && (cut || massNoun.matches(lower)) -> " "
                (tail.startsWith("Is to ") || tail.startsWith("Is that if ")) &&
                    missingVerb.containsMatchIn(before) -> " "
                qualifier.find(tail)?.let { !independent.containsMatchIn(it.value) } == true -> ", "
                prepositional.containsMatchIn(tail) && left.length > 2 && left.last().isLowerCase() -> " "
                relative.containsMatchIn(tail) && left.last().isLowerCase() -> if (right == "Which") ", " else " "
                cut && right in subjects && complementStart.containsMatchIn(before) -> " "
                cut && (tail.startsWith("But to ") || tail.startsWith("And to ")) -> ", "
                cut && left in degrees && adjective -> " "
                cut && left in incomplete -> " "
                else -> return@replace match.value
            }
            val next = SpokenText.continuingSentence(right, {
                SpokenText.commonWord(it, "en") || it == "since" || it == "unless" ||
                    adjective || quantified && massNoun.matches(lower)
            })
            left + gap + next
        }
    }

    private val auxiliary = Regex("""\b(does(?:n['’]t)?|did(?:n['’]t)?|can|could|would|will|should|might) ((?:(?:not|really|still|even|actually|already) ){0,2})(feels|seems|looks|sounds|works|runs|makes|takes|gets|keeps|needs|supports|happens|requires|starts|stops|shows|uses|fails|breaks|helps|gives|sends|says|does|has|goes)\b""")
    private val singular = Regex("""(?i)\b((?:if|when|whenever|once|while) (?:a|the|this|each) (?:user|person|app|service|client|server|device|model|process|worker|keyboard|system)) (press|click|tap|type|start|stop|try|open|close|send|receive|run|finish|fail|need|want|have|do|use|make|get)\b""")
    private val keys = Regex("""\b(press(?:es|ed|ing)?|hit(?:s|ting)?|tap(?:s|ped|ping)?) (enter|backspace|escape|tab|spacebar)\b""")
    private val uncountable = Regex("""(?i)((?:^|[.?!,] |I think |but )(?:a lot of |most of the |the |this |some |all |too much )?(?:${massNoun.pattern})) are\b""")
    private val repeatedPredicate = Regex("""\b(is|are) ((?:(?:just|really|very|too) )?)([a-z]{3,}),? (or|and) \1 \2(?=[a-z])""")
    private val complement = Regex("""\b(feels?|looks?|sounds?) ((?:much )?(?:more|less) [a-z]+ (?:experience|solution|approach|problem|issue|option|choice|version|example|design|interface|product))(?=[.,!? ]|$)""")
    private val many = Regex("""\b([Tt]here)(?:['’]s| is)( not)? (many|a few|several) (reason|option|issue|change|problem|example|way|step|feature|thing|case|question)s?\b""")
    private val hedge = Regex("""(?i) and (?:a lot |much )?((?:more|less) [a-z]+)[.,] (?:and |well, )?(maybe|perhaps|probably) not \1(?=[.,! ]|$)""")
    // “I mean” alone also introduces elaboration. Only treat that form
    // as a change of mind with an explicit “sorry” or “no”.
    private val correction = Regex("""(?i)(?<!\S)([a-z0-9]+)[,.]? (?:(?:no|sorry)[,.]? I mean|(?:(?:no|sorry)[,.]? )?(?:make that|I meant|correction))[,:]? (?:the )?([a-z0-9]+)(?=[,.!?]?(?:\s|$))""")
    private val kinds = listOf(
        "one two three four five six seven eight nine ten eleven twelve",
        "monday tuesday wednesday thursday friday saturday sunday",
        "today tomorrow yesterday tonight",
        "true false", "on off", "enable disable", "first second third fourth fifth"
    ).map { it.split(' ').toSet() }
    private fun kind(word: String): Int = when {
        word.all(Char::isDigit) -> kinds.size
        word.length > 1 && word.all(Char::isUpperCase) && !negatives.matches(word) -> kinds.size + 1
        else -> kinds.indexOfFirst { word.lowercase() in it }
    }

    fun repair(text: String): String {
        if (literal(text)) return text
        var result = correction.replace(text) {
            val (old, new) = it.destructured
            if (kind(old) >= 0 && kind(old) == kind(new)) new else it.value
        }
        result = hedge.replace(result) { ", but " + it.groupValues[2].lowercase() + " not " + it.groupValues[1] }
        result = auxiliary.replace(result) {
            val (verb, modifiers, form) = it.destructured
            val base = when (form) {
                "has" -> "have"
                "does", "goes" -> form.dropLast(2)
                else -> form.dropLast(1)
            }
            "$verb $modifiers$base"
        }
        result = singular.replace(result) {
            val (subject, verb) = it.destructured
            if (verb.any(Char::isUpperCase)) return@replace it.value
            val form = when (verb) {
                "press", "finish", "do" -> verb + "es"
                "try" -> "tries"
                "have" -> "has"
                else -> verb + "s"
            }
            "$subject $form"
        }
        result = keys.replace(result) { it.groupValues[1] + " " + it.groupValues[2].replaceFirstChar(Char::uppercaseChar) }
        result = repeatedPredicate.replace(result) {
            val (verb, modifier, first, conjunction) = it.destructured
            "$verb $modifier$first $conjunction "
        }
        result = uncountable.replace(result) { it.groupValues[1] + " is" }
        result = many.replace(result) {
            val (subject, negative, quantifier, noun) = it.destructured
            "$subject are$negative $quantifier ${noun}s"
        }
        return complement.replace(result) { it.groupValues[1] + " like a " + it.groupValues[2] }
    }

    private val negatives = Regex("""(?i)\b(?:no|not|never|nothing|without|none|neither|nor|cannot|[a-z]+n['’]t)\b""")
    private val danglingCue = Regex("""(?i)\b(?:to|at|for|on|the|a) (?:I meant?|make that|sorry)\b""")
    private val technical = Regex("""\d|[/_@=]|--|[a-z][A-Z]|[A-Z]{2}|[a-z]\.[a-z]""")
    fun safe(source: String, result: String): Boolean {
        if (source == result) return true
        fun negations(text: String) = negatives.findAll(text).map { it.value.lowercase() }.toList()
        fun protectedTokens(text: String) = text.split(' ', '\t', '\n').filter(technical::containsMatchIn)
            .map { it.trimEnd('.', ',', ':', ';', '!', '?') }
        if (negations(source) != negations(result) || danglingCue.containsMatchIn(result) ||
            result.isBlank() && source.length >= 16) return false
        // The desktop formatter can create a new token like main.rs from
        // "main dot rs". Existing identifiers and numbers must stay in order.
        val remaining = protectedTokens(result).iterator()
        return protectedTokens(source).all { token -> remaining.asSequence().any { it == token } }
    }
}
