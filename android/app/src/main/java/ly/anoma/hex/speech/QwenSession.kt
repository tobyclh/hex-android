package ly.anoma.hex.speech

/** One owner per microphone ticket. All calls run on its transcription queue.
 * Input snapshots start at sample zero. Only a completed segment advances offset. */
internal class QwenSession @JvmOverloads constructor(private val fast: Boolean = false, private val decode: (ShortArray, Boolean) -> String?) {
    var trace: ((String) -> Unit)? = null
    var detector: ((ShortArray, Int) -> Boolean?)? = null
    var boundaries: ((ShortArray, Int) -> IntArray?)? = null
    var hints: QwenHints? = null
    var confirmedSilence = false
        private set
    private var detectedAt = -1
    private var checked = 0
    private var heard = false
    var pass = 0
        private set
    private var fragmentAt = -1
    private var previewThrough = 0
    internal var nowNanos: () -> Long = System::nanoTime

    private fun infer(chunk: ShortArray, first: Int, partial: Boolean, kind: String): String? {
        val id = ++pass
        trace?.invoke("infer_start pass=$id kind=$kind first=$first end=${first + chunk.size}")
        try {
            val result = decode(chunk, partial)
            trace?.invoke("infer_end pass=$id text=$result")
            return result
        } catch (e: Throwable) {
            trace?.invoke("infer_end pass=$id error=${e.javaClass.simpleName}")
            throw e
        }
    }

    private var offset = 0
    private val written = mutableListOf<String>()
    // Offset of the last character at each forced audio cut in the raw
    // joined text. A sustained pause is a different kind of boundary.
    private var writtenLength = 0
    private val cuts = mutableSetOf<Int>()
    val forcedCuts: Set<Int> get() = cuts
    private var lastSpeechStart = 0

    private fun detect(pcm: ShortArray, first: Int, base: Int, kind: String): Boolean? {
        val check = detector ?: return null
        val start = System.nanoTime()
        val speech = check(pcm, first)
        trace?.invoke("vad kind=$kind first=${base + first} end=${base + pcm.size} speech=$speech ns=${System.nanoTime() - start}")
        if (speech == null) detector = null
        return speech
    }

    // Steady room noise can cross the volume threshold many times a second.
    // Once speech has been heard, use a long, completely speech-free suffix
    // as a boundary too. Leave 750 ms of context on each side of the gap.
    private fun quietTail(pcm: ShortArray): Pair<Int, Int>? {
        val size = pcm.size - offset
        if (!heard || offset != detectedAt || size <= checked || size !in 3 * rate until block) return null
        // After an early cut a syllable such as "as" can sound like a
        // single letter in isolation. Give the next clause a chance to
        // disambiguate it before committing that hypothesis permanently.
        if (fragmentAt == offset && size < 5 * rate) return null
        val first = pcm.size - 5 * rate / 2
        if (detect(pcm, first, 0, "pause") != false) return null
        return first + contextSamples to pcm.size - contextSamples
    }

    // Each preview extends the same audio. A positive result remains valid
    // for that prefix. After a negative, check new audio with overlap for
    // words spanning snapshots. Always verify a negative on the full chunk
    // before sealing it. A forced cut can be shorter than the last preview.
    private fun containsSpeech(pcm: ShortArray, complete: Boolean): Boolean {
        if (detector == null) return true
        val growing = offset == detectedAt && pcm.size >= checked
        if (growing && heard) return true
        val first = if (growing && !complete) maxOf(0, checked - contextSamples) else 0
        val speech = detect(pcm, first, offset, if (complete) "full" else "preview")
        confirmedSilence = speech == false && written.isEmpty()
        if (speech == null) return true
        detectedAt = offset
        checked = pcm.size
        heard = speech
        return speech
    }

    // The mic can be both quiet and noisy. A fixed volume threshold cannot
    // distinguish a soft syllable from a breath. Ask Silero where speech
    // actually ended, including gaps crossed while a previous decode was busy.
    private fun phraseBoundary(pcm: ShortArray, stop: Int): Pair<Int, Int>? {
        val find = boundaries ?: return null
        val size = stop - offset
        if (size < 4 * rate) return null
        val start = System.nanoTime()
        val spans = find(if (stop == pcm.size) pcm else pcm.copyOf(stop), offset)
        if (spans == null) boundaries = null
        var cut = 0
        if (spans != null) {
            for (i in 1 until spans.size step 2) {
                val end = spans[i]
                val next = spans.getOrNull(i + 1) ?: size
                if (end < 3 * rate || next - end < rate / 2) continue
                // Keep every sample. A long quiet tail is handled separately.
                cut = offset + end + minOf((next - end) / 2, rate / 2)
                break
            }
        }
        trace?.invoke("boundary first=$offset end=$stop cut=$cut ns=${System.nanoTime() - start}")
        return if (cut == 0) null else cut to cut
    }

    fun update(pcm: ShortArray, final: Boolean): String? {
        if (pcm.size < offset) return null
        val started = nowNanos()
        val previous = offset
        // A fixed loudness cutoff can split quiet speech into apparent pauses.
        // With Silero available, reserve the energy shortcut for near-digital silence.
        val floor = if (detector != null && !fast) 8L else 131L
        val limit = if (fast) 6 * rate else block
        var paused = false
        while (offset < pcm.size) {
            val gap = if (fast) null else pause(pcm, offset, minOf(pcm.size, offset + limit), floor)
                ?: phraseBoundary(pcm, minOf(pcm.size, offset + limit))
                ?: if (!final) quietTail(pcm) else null
            if (gap == null && pcm.size - offset < limit) break
            val end = gap?.first ?: boundary(pcm, offset, limit, if (fast) 2 else 4)
            val chunk = pcm.copyOfRange(offset, end)
            val before = written.size
            if (audible(chunk, floor) && containsSpeech(chunk, complete = true)) {
                val text = infer(chunk, offset, false, "seal")?.trim()
                // A failed partial must not disable every later update. Leave the
                // offset untouched so the next pass can retry the missing audio.
                if (text.isNullOrEmpty()) return null
                lastSpeechStart = offset
                if (written.isNotEmpty()) writtenLength++
                writtenLength += text.length
                if (gap == null && !fast) cuts.add(writtenLength - 1)
                written.add(text)
                hints?.let {
                    val added = it.after(text)
                    trace?.invoke("continuation chars=$added")
                }
            }
            if (gap != null && end < gap.second) trace?.invoke("skip_silence first=$end end=${gap.second}")
            offset = gap?.second ?: end
            paused = gap != null
            // A busy decoder may cross several pauses between updates. Show
            // progress after one new phrase instead of holding the editor for
            // the whole backlog. Never move a displayed preview backwards.
            if (!final && boundaries != null && written.size > before &&
                end > previewThrough && (pcm.size - offset >= 3 * rate ||
                    pcm.size - offset >= rate * 5 / 4 && nowNanos() - started >= 1_000_000_000L)) {
                previewThrough = end
                trace?.invoke("yield_phrase end=$end remaining=${pcm.size - offset}")
                return written.joinToString(" ")
            }
        }
        // A new partial may already be obsolete by the time this segment finishes.
        // Leave the tail for the next snapshot or for the final request.
        if (!final && previous != offset && !paused) return written.joinToString(" ").ifBlank { null }
        val tail = pcm.copyOfRange(offset, pcm.size)
        if (!audible(tail, floor)) {
            if (final && written.isEmpty() && detector != null) confirmedSilence = true
            return written.joinToString(" ").ifBlank { null }
        }
        if (!final && tail.size < (if (fast) rate / 2 else rate * 5 / 4)) return written.joinToString(" ").ifBlank { null }
        // Do not feed 10-15 seconds of accumulated background noise into
        // the first preview after a pause. Advance only after a full check.
        val advance = !final && tail.size >= 3 * rate
        if (!containsSpeech(tail, complete = final || advance)) {
            if (advance) {
                val next = pcm.size - contextSamples
                trace?.invoke("skip_noise first=$offset end=$next")
                offset = next
            }
            return written.joinToString(" ").ifBlank { null }
        }
        val text = infer(tail, offset, !final, if (final) "final" else "preview")?.trim()
        if (!text.isNullOrEmpty()) {
            if (!final) previewThrough = pcm.size
            fragmentAt = if (boundaries != null && written.isNotEmpty() && text.count(Char::isLetterOrDigit) <= 2)
                offset else -1
            return (written + text).joinToString(" ")
        }
        // A short trailing breath can pass the energy gate but yield no tokens.
        // Retry with the preceding phrase before falling back to the entire recording.
        if (!fast || !final || written.isEmpty()) return null
        val joined = infer(pcm.copyOfRange(lastSpeechStart, pcm.size), lastSpeechStart, false, "retry")
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return (written.dropLast(1) + joined).joinToString(" ")
    }

    companion object {
        const val rate = 16000
        const val block = 16 * rate
        private const val contextSamples = rate * 3 / 4
        // A sustained quiet stretch separates utterances. Retain soft consonants on
        // both sides. When speech resumes the next pass starts near that speech,
        // rather than feeding Qwen all the preceding silence again.
        private fun pause(pcm: ShortArray, start: Int, stop: Int, floor: Long): Pair<Int, Int>? {
            val frame = rate / 50
            val quiet = rate * 12 / 10
            if (stop - start < quiet) return null
            var since = start
            for (i in start..stop - frame step frame) {
                var energy = 0L
                for (j in i until i + frame) energy += pcm[j].toLong() * pcm[j]
                if (energy > floor * floor * frame) {
                    if (i - since >= quiet) return cut(start, since, i)
                    since = i + frame
                }
            }
            return if (stop - since >= quiet) cut(start, since, stop) else null
        }

        private fun cut(start: Int, since: Int, until: Int): Pair<Int, Int> =
            (if (since == start) start else since + rate / 2) to (until - rate * 3 / 10)

        private fun audible(samples: ShortArray, floor: Long): Boolean {
            var energy = 0L
            for (i in samples.indices) {
                val v = samples[i].toLong()
                energy += v * v
                if ((i + 1) % 320 == 0 || i == samples.lastIndex) {
                    if (energy > floor * floor * (i % 320 + 1)) return true
                    energy = 0
                }
            }
            return false
        }

        // Split near the quietest 160 ms of the last few seconds. Keep every sample.
        private fun boundary(pcm: ShortArray, start: Int, limit: Int, searchSeconds: Int): Int {
            var best = Long.MAX_VALUE
            var end = start + limit
            for (i in start + limit - searchSeconds * rate..start + limit - 2560 step 320) {
                var energy = 0L
                for (j in i until i + 2560) energy += pcm[j].toLong() * pcm[j]
                if (energy <= best) { best = energy; end = i + 1280 }
            }
            return end
        }
    }
}

/** One recording only. Preserve configured vocabulary and reset the short
 * hint at every seal. Nothing from a disposable preview is fed back to ASR. */
internal class QwenHints @JvmOverloads constructor(
    private val vocabulary: String,
    private val context: DictationContext? = null,
    private val count: (ByteArray) -> Int = { it.size },
    private val trace: ((String) -> Unit)? = null,
) {
    private var used = 0
    private val original by lazy { pack() }
    private var continued: ByteArray? = null
    val bytes: ByteArray get() = continued ?: original

    // Called inside QwenSpeech.using after load. Use the exact tokenizer of the loaded GGUF.
    private fun pack(): ByteArray {
        val snapshot = context?.freeze()
        val terminal = context?.terminal == true
        val phrases = if (terminal) emptyList() else snapshot?.phrases.orEmpty()
        val contextual = !snapshot?.terms.isNullOrEmpty() || !snapshot?.phrases.isNullOrEmpty()
        val limit = when {
            terminal && contextual -> 512
            contextual -> 25
            else -> 90
        }
        var prompt = ""
        fun append(value: String, budget: Int): Boolean {
            val next = if (prompt.isEmpty()) value else "$prompt, $value"
            val tokens = count(next.toByteArray())
            if (tokens !in 1..budget) return false
            prompt = next
            used = tokens
            return true
        }
        // A long editor list used to crowd out every user spelling. Keep the
        // top app hint, make room for personal terms, and surface model IDs.
        val supplied = if (terminal && snapshot != null) context.terminalTerms(snapshot)
            else snapshot?.terms.orEmpty()
        val personal = vocabulary.split(", ").filter { it.isNotBlank() }
        val ids = if (terminal) emptyList() else supplied.filter { it.any(Char::isDigit) && it.any(Char::isUpperCase) }
        val terms = (supplied.take(1) + personal.take(2) + ids.take(2) + supplied + personal)
            .distinctBy { it.lowercase() }
        val reserved = if (phrases.isEmpty()) limit else 15
        // Tokenize the whole project once when it fits. Never silently
        // discard the prompt if the native tokenizer rejects an oversize list.
        val candidates = if (terminal) terms.take(100) else terms
        var accepted = 0
        if (terminal && candidates.isNotEmpty() && append(candidates.joinToString(", "), limit)) {
            accepted = candidates.size
        } else for (term in candidates) {
            if (used >= reserved) break
            if (append(term, reserved)) accepted++
        }
        var excerpts = 0
        for (phrase in phrases) {
            if (limit - used < 4 || excerpts >= 2) break
            val words = phrase.trim().split(' ').take(12)
            for (size in words.size downTo 2) {
                if (append(words.take(size).joinToString(" "), limit)) {
                    excerpts++
                    break
                }
            }
        }
        if (snapshot != null) {
            val reply = when {
                !snapshot.replied -> "missing"
                !contextual -> "empty"
                else -> "received"
            }
            trace?.invoke("context terms=$accepted excerpts=$excerpts tokens=$used reply=$reply")
        }
        return prompt.toByteArray()
    }

    // Very short breaths can make the decoder recite the system prompt. Require
    // both implausible speech density and a near-complete match. Case, spacing,
    // hyphenation and a number transcribed in words can differ in the echo.
    fun echoesPrompt(text: String, samples: Int): Boolean {
        if (bytes.isEmpty() || text.length < 32) return false
        val heard = text.filter(Char::isLetterOrDigit).lowercase()
        if (heard.length < 32 || heard.length * 16000L <= samples * 32L) return false
        val prompt = bytes.decodeToString().filter(Char::isLetterOrDigit).lowercase()
        if (prompt.length < 32) return false
        // A short clip can recite just one run of terms from a long glossary.
        if (heard in prompt) return true
        val prefix = prompt.commonPrefixWith(heard).length
        val suffix = prompt.drop(prefix).commonSuffixWith(heard.drop(prefix)).length
        return (prefix + suffix) * 5 >= maxOf(prompt.length, heard.length) * 4
    }

    fun after(segment: String): Int {
        continued = null
        val cue = EnglishProse.continuationHint(segment) ?: return 0
        val prefix = original
        val suffix = cue.toByteArray()
        // Changing even the last term invalidates the entire cached prefix.
        // Keep a large project glossary stable across phrase boundaries.
        if (used + 2 + suffix.size > 90) return 0
        continued = if (prefix.isEmpty()) suffix else prefix + ", ".toByteArray() + suffix
        return cue.length
    }
}
