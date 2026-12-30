package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class QwenSessionTest {
    @Test fun quietSpeechGetsLiveAndFinalDecodesWithoutAnEnergySpike() {
        val audio = ShortArray(37120) { if (it % 2 == 0) 56 else -56 }
        val session = QwenSession { chunk, _ ->
            assertArrayEquals(audio, chunk)
            "A quiet sentence."
        }
        session.detector = { _, _ -> true }
        assertEquals("A quiet sentence.", session.update(audio, false))
        assertEquals("A quiet sentence.", session.update(audio, true))
        assertFalse(session.confirmedSilence)
    }

    @Test fun nearDigitalSilenceCannotTriggerFallback() {
        val session = QwenSession { _, _ -> error("decoded silence") }
        session.detector = { _, _ -> error("unnecessary VAD") }
        val silence = ShortArray(48000) { 2 }
        assertNull(session.update(silence, false))
        assertNull(session.update(silence, true))
        assertTrue(session.confirmedSilence)
    }

    @Test fun noisySilenceNeverReachesTheDecoderOrTriggersAlternateAsr() {
        val noise = ShortArray(QwenSession.block + 64000) { 175 }
        val session = QwenSession { _, _ -> error("decoded noise") }
        val starts = mutableListOf<Int>()
        session.detector = { _, first -> starts += first; false }
        assertNull(session.update(noise.copyOf(32000), false))
        assertNull(session.update(noise.copyOf(48000), false))
        assertNull(session.update(noise, true))
        assertEquals(listOf(0, 0, 0, 0), starts)
        assertTrue(session.confirmedSilence)
    }

    @Test fun silenceAfterAForcedCutKeepsTheFieldAndResumedSpeechStillArrives() {
        val speech = ShortArray(160000) { 2000 }
        val noise = ShortArray(160000) { 180 }
        val paused = speech + noise
        val resumed = paused + ShortArray(32000) { 3000 }
        val session = QwenSession { pcm, _ ->
            when {
                pcm.contains(3000.toShort()) -> "Second."
                pcm.contains(2000.toShort()) -> "First."
                else -> error("unexpected decode during pause")
            }
        }
        val events = mutableListOf<String>()
        session.trace = { events += it }
        session.detector = { pcm, first -> (first until pcm.size).any { pcm[it] >= 1000 } }
        assertEquals("First.", session.update(paused, false))
        assertEquals("First.", session.update(paused, false))
        assertTrue(events.any { it.startsWith("vad ") && "speech=false" in it })
        assertEquals("First. Second.", session.update(resumed, false))
        val checked = events.count { it.startsWith("vad ") }
        assertEquals("First. Second.", session.update(resumed, true))
        assertEquals(checked, events.count { it.startsWith("vad ") })
        assertFalse(session.confirmedSilence)
    }

    @Test fun finalRechecksTheWholeNegativeAndUnavailableDetectorDoesNotLoseSpeech() {
        val audio = ShortArray(40000) { 250 }
        val session = QwenSession { _, _ -> "Quiet reply." }
        var calls = 0
        session.detector = { _, first -> ++calls >= 3 && first == 0 }
        assertNull(session.update(audio.copyOf(28000), false))
        assertNull(session.update(audio, false))
        assertEquals("Quiet reply.", session.update(audio, true))
        assertFalse(session.confirmedSilence)
        val missing = QwenSession { _, _ -> "Speech." }
        missing.detector = { _, _ -> null }
        assertEquals("Speech.", missing.update(audio, true))
        assertFalse(missing.confirmedSilence)
    }

    @Test fun movingThroughNoisySilenceKeepsAShortLeadInForTheNextPreview() {
        val events = mutableListOf<String>()
        val lengths = mutableListOf<Int>()
        val session = QwenSession { pcm, _ ->
            lengths += pcm.size
            if (pcm.contains(3000.toShort())) "Second." else "First."
        }
        session.detector = { pcm, first -> (first until pcm.size).any { pcm[it] >= 1000 } }
        session.trace = { events += it }
        val rate = QwenSession.rate
        val speech = ShortArray(rate * 2) { 2000 }
        val noisy = speech + ShortArray(rate * 20) { 180 }
        assertEquals("First.", session.update(speech, false))
        for (i in 3..22) assertEquals("First.", session.update(noisy.copyOf(i * rate), false))
        val resumed = noisy + ShortArray(rate * 2) { 3000 }
        assertEquals("First. Second.", session.update(resumed, false))
        assertTrue(lengths.last() in (rate * 2 + rate * 3 / 4)..(rate * 5))
        assertEquals("First. Second.", session.update(resumed, true))
        assertTrue(events.any { it.startsWith("vad kind=pause") && "speech=false" in it })
        assertTrue(events.any { it.startsWith("skip_noise ") })
    }

    @Test fun earlySpeechBeyondAShortenedCutMustNotAdmitTheEarlierNoise() {
        val noise = ShortArray(14 * QwenSession.rate) { 150 }
        val sample = noise + ShortArray(3 * QwenSession.rate) { 2000 }
        val session = QwenSession { pcm, _ ->
            assertTrue(pcm.contains(2000.toShort()))
            "Speech."
        }
        session.detector = { pcm, _ -> pcm.contains(2000.toShort()) }
        assertEquals("Speech.", session.update(sample.copyOf(15 * QwenSession.rate), false))
        assertEquals("Speech.", session.update(sample, true))
        assertFalse(session.confirmedSilence)
    }

    @Test fun emptyTailRetriesOnlyLastPhrase() {
        val audio = ShortArray(13 * QwenSession.rate) { 800 }
        val session = QwenSession(fast = true) { chunk, _ ->
            when {
                chunk.size < 32000 -> ""
                chunk.size > 96000 -> "last phrase"
                else -> "sealed"
            }
        }
        assertEquals("sealed sealed", session.update(audio, false))
        assertEquals("sealed last phrase", session.update(audio, true))
    }

    @Test fun fastDraftKeepsAllSealedWords() {
        val audio = ShortArray(13 * QwenSession.rate) { 800 }
        var calls = 0
        val session = QwenSession(fast = true) { _, _ -> "word${++calls}" }
        assertEquals("word1", session.update(audio.copyOf(8000), false))
        assertEquals("word2 word3", session.update(audio, false))
        assertEquals("word2 word3 word4", session.update(audio, true))
    }

    @Test fun completedAudioIsNotRepeatedAndTailSurvives() {
        val audio = ShortArray(QwenSession.block * 3 + 2000) { (1000 + it % 8192).toShort() }
        val chunks = mutableListOf<ShortArray>()
        val session = QwenSession { pcm, _ -> chunks += pcm; "part${chunks.size}" }
        val final = session.update(audio, true)
        assertEquals(chunks.indices.joinToString(" ") { "part${it + 1}" }, final)
        assertArrayEquals(audio, chunks.fold(shortArrayOf()) { a, b -> a + b })
        assertTrue(chunks.all { it.size <= QwenSession.block })
    }

    @Test fun sealingDoesNotDelayFinalByAlsoDecodingThePreviewTail() {
        val audio = ShortArray(QwenSession.block + 3 * QwenSession.rate) { 800 }
        var samples = 0
        var calls = 0
        val session = QwenSession { pcm, _ -> samples += pcm.size; calls++; "part$calls" }
        assertEquals("part1", session.update(audio, false))
        assertEquals(1, calls)
        assertEquals("part1 part2", session.update(audio, true))
        assertEquals(audio.size, samples)
    }

    @Test fun partialTextIsReplacedAndNeverDuplicated() {
        val audio = ShortArray(5 * QwenSession.rate) { 1000 }
        val session = QwenSession { pcm, _ -> pcm.size.toString() }
        assertEquals("48000", session.update(audio.copyOf(48000), false))
        assertEquals("80000", session.update(audio, true))
    }

    @Test fun interruptedPreviewDoesNotPoisonFinal() {
        val session = QwenSession { _, preview -> if (preview) null else "saved" }
        val audio = ShortArray(3 * QwenSession.rate) { 1000 }
        assertNull(session.update(audio, false))
        assertEquals("saved", session.update(audio, true))
    }

    @Test fun pauseAndResumeKeepsBothUtterancesAndSkipsSilentPreviews() {
        val first = ShortArray(48000) { 1000 }
        val paused = first + ShortArray(5 * 16000)
        val resumed = paused + ShortArray(48000) { 2000 }
        val chunks = mutableListOf<ShortArray>()
        val session = QwenSession { pcm, _ ->
            chunks += pcm
            if (pcm.contains(2000.toShort())) "second" else "first"
        }
        val events = mutableListOf<String>()
        session.trace = { events.add(it) }
        assertEquals("first", session.update(first, false))
        assertEquals("first", session.update(paused, false))
        assertEquals("first", session.update(paused + ShortArray(8000), false))
        assertEquals(2, chunks.size)
        assertEquals("first second", session.update(resumed, false))
        assertEquals("first second", session.update(resumed, true))
        assertTrue(chunks.all { it.size <= 56000 })
        val starts = events.filter { it.startsWith("infer_start") }
        assertEquals(chunks.size, starts.size)
        assertEquals(chunks.size, events.count { it.startsWith("infer_end") })
        assertTrue(events.any { it.startsWith("skip_silence") })
        starts.forEachIndexed { index, event ->
            val firstSample = event.substringAfter("first=").substringBefore(" ").toInt()
            val end = event.substringAfter("end=").toInt()
            assertArrayEquals(resumed.copyOfRange(firstSample, end), chunks[index])
        }
    }

    @Test fun retryMissingMiddleWithoutDroppingSpeechOrRepeatingSealedWords() {
        var calls = 0
        val session = QwenSession { _, _ -> if (++calls == 2) null else "ok" }
        assertNull(session.update(ShortArray(16000), false))
        assertEquals(0, calls)
        val audio = ShortArray(QwenSession.block * 3) { 1200 }
        assertNull(session.update(audio, false))
        assertEquals(2, calls)
        val recovered = session.update(audio, true)
        assertEquals("ok ok ok ok", recovered)
        assertEquals(5, calls)
    }

    @Test fun earlyPartialAndLocalCleanup() {
        val session = QwenSession { _, _ -> "Ah, hmm, use the HMM model with 10 mm." }
        val spoken = session.update(ShortArray(20800) { 800 }, false)!!
        val options = SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false)
        assertEquals("Use the HMM model with 10 mm.", SpokenText.format(spoken, options))
        assertEquals(spoken, SpokenText.format(spoken, options.copy(style = Style.Verbatim)))
    }
}
