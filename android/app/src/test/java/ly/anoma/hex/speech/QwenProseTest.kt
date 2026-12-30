package ly.anoma.hex.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QwenProseTest {
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false)
    private fun format(text: String, vararg cuts: Int) = QwenProse(options) { value, _, _, _ -> value }.format(text, cuts.toSet())

    @Test fun graphicsContextCorrectsTheHomophoneAcrossPreviewAndFinal() {
        val prose = QwenProse(options) { value, _, _, _ -> value }
        val start = "Try a GPU solution. I think earlier, just using Vulcan"
        assertEquals("Try a GPU solution. I think earlier, just using Vulkan.",
            prose.format(start, emptySet()))
        assertEquals("Try a GPU solution. I think earlier, just using Vulkan didn't help.",
            prose.format("$start didn't help.", emptySet()))
        assertEquals("Vulkan shaders work.", format("vulcan shaders work."))
        for (text in listOf("Meet a Vulcan.", "The GPU renders a Vulcan salute.",
            "Try GPU files vulcan.so and /tmp/vulcan.", "Use GPU flag --vulcan.",
            "Type exactly Vulcan on the GPU.")) assertEquals(text, format(text))
    }

    @Test fun suppliedGraphicsNameRespectsExplicitSpellings() {
        val context = DictationContext().apply { offer(listOf("Vulkan"), emptyList()) }
        val supplied = options.copy(dictationContext = context)
        fun render(config: SpeechOptions, text: String) =
            QwenProse(config) { value, _, _, _ -> value }.format(text, emptySet())
        assertEquals("Meet a Vulcan.", render(supplied, "Meet a Vulcan."))
        assertEquals("Try Vulkan.", render(supplied, "Try Vulcan."))
        assertEquals("Try Vulcan.", render(supplied.copy(vocabulary = listOf("Vulcan")), "Try Vulcan."))
        assertEquals("Try Vulcan.", render(supplied.copy(replacements =
            listOf(WordReplacement("alternate", "Vulcan"))), "Try alternate."))
        assertEquals("Try Vulcan.", render(supplied.copy(style = Style.Verbatim), "Try Vulcan."))
    }

    @Test fun forcedCutsAreNotAutomaticallySentenceBoundaries() {
        val first = "This version seems much more."
        val raw = "$first Reliable on mobile."
        assertEquals("This version seems much more reliable on mobile.", format(raw, first.lastIndex))
        assertEquals(raw, format(raw))
        val real = "We can do more. Please test it."
        assertEquals(real, format(real, real.indexOf('.')))
        assertEquals("It runs on the GPU.", format("It runs on the. GPU.", 14))
        assertEquals("Will it help? Probably.", format("Will it help? Probably.", 12))
        assertEquals("Use v3.1. Then stop.", format("Use v3.1. Then stop.", 8))
    }

    @Test fun keepRawSegmentsAndDistinguishASilenceFromAForcedCut() {
        val first = "The panel looks more."
        val second = "Consistent now."
        val recorded = ShortArray(QwenSession.block + QwenSession.rate * 3) { 600 }
        val session = QwenSession { pcm, _ -> if (pcm.size > QwenSession.rate * 8) first else second }
        assertEquals(first, session.update(recorded, false))
        val raw = session.update(recorded, true)!!
        assertEquals("$first $second", raw)
        assertEquals(setOf(first.lastIndex), session.forcedCuts)
        assertEquals("The panel looks more consistent now.", format(raw, first.lastIndex))
        val paused = QwenSession { _, _ -> "First." }
        paused.update(ShortArray(40000) { 500 } + ShortArray(32000), false)
        assertTrue(paused.forcedCuts.isEmpty())
    }

    @Test fun preservesIndependentSentencesAndQuestions() {
        assertEquals("When the user presses Enter, they expect an answer.",
            format("When the user press enter. They expect an answer."))
        assertEquals("I like the speed, at least on Android.", format("I like the speed. At least on Android."))
        assertEquals("Use this client since it handles offline drafts.",
            format("Use this client. Since it handles offline drafts."))
        for (text in listOf("Which is better? The smaller one.", "I remember when it crashed. They fixed it.",
            "Run it. Since then, nobody has complained.", "The API. Which one should we use?",
            "If the job fails, keep the logs. We will investigate.", "Let the user press Enter.",
            "I agree. If it rains we should leave.", "I agree. If the app works, ship it.",
            "One job is done. At least on Linux it works.")) assertEquals(text, format(text))
    }

    @Test fun inflectionAndExplicitSpokenRepairs() {
        assertEquals("It does still feel fast, but it doesn't work offline.",
            format("It does still feels fast, but it doesn't works offline."))
        assertEquals("When the app tries again, it should stop on failure.",
            format("When the app try again, it should stops on failure."))
        assertEquals("It runs faster, but maybe not more efficiently.",
            format("It runs faster and a lot more efficiently. And maybe not more efficiently."))
        assertEquals("Set the limit to 25.", format("Set the limit to 20. No, make that 25."))
        assertEquals("Try the GPU.", format("Try the CPU. Sorry, I meant the GPU."))
        assertEquals("Leave the flag false.", format("Leave the flag true, I meant false."))
        assertEquals("The feedback is really useful.", format("The feedback are really useful."))
        assertEquals("No, do not change it. I meant what I said.", format("No, do not change it. I meant what I said."))
    }

    @Test fun joinsIncompleteSubjectsButKeepsQuestionsAndInstructionsSeparate() {
        assertEquals("A lot of feedback is useful.", format("A lot of. Feedback are useful."))
        assertEquals("Some of the examples were missing.", format("Some of. The examples were missing.", 7))
        assertEquals("The only way to recover is to retry.", format("The only way to recover. Is to retry."))
        assertEquals("Leave it running unless the service stops.", format("Leave it running. Unless the service stops."))
        for (text in listOf("That's all I can think of. Please check it.",
            "The only option is to stop. Is that safe?",
            "Don't do it. Unless the service stops, leave it running.",
            "Use most of it. Is to be or not to be a question?")) {
            assertEquals(text, format(text))
        }
    }

    @Test fun distinguishClarificationsFromCorrections() {
        assertEquals("Set it to five.", format("Set it to three, sorry, I mean five."))
        assertEquals("Use the CPU.", format("Use the GPU. No, I meant the CPU."))
        for (text in listOf("I tested the CPU. I mean GPU support is optional.",
            "We worked on Friday. I mean Saturday was a holiday.", "When the user PRESS Enter.")) {
            assertEquals(text, EnglishProse.repair(text))
        }
    }

    @Test fun noDoubleDeletionAndNoLostNegation() {
        val model = QwenProse(options) { _, _, _, _ -> "Do change the setting." }
        assertEquals("Do not change the setting.", model.format("Do not change the setting.", emptySet()))
        val veto = QwenProse(options) { text, _, _, _ -> text }
        assertEquals("We need to go, actually, we should stay.",
            veto.format("We need to go, actually, we should stay.", emptySet()))
        assertFalse(EnglishProse.safe("Set it to red.", "Set it to I meant blue."))
    }

    @Test fun onlyEnglishPolishedCleanupInvokesTheTagger() {
        for (skip in listOf(options.copy(clean = false), options.copy(style = Style.Verbatim),
            options.copy(style = Style.Casual), options.copy(style = Style.Notes), options.copy(translate = true),
            options.copy(spoken = DictationLanguage.Spanish))) {
            val text = "It does seems clear. Since we fixed it."
            val prose = QwenProse(skip) { _, _, _, _ -> error("unexpected model request") }
            assertEquals(SpokenText.format(text, skip), prose.format(text, emptySet()))
        }
        val literal = QwenProse(options) { _, _, _, _ -> error("literal input must skip model") }
        assertEquals("Type exactly “it does works.”", literal.format("Type exactly “it does works.”", emptySet()))
    }

    @Test fun respectsVocabAndSettingsAndCachesOnlySuccessfulPasses() {
        var calls = 0
        val configured = options.copy(vocabulary = listOf("OpenGL"), fieldHints = listOf("react-query", "k8s"),
            lowercase = true, endWithPeriod = false,
            replacements = listOf(WordReplacement("blue bird", "BlueBird")))
        val prose = QwenProse(configured) { text, terms, fields, budget ->
            assertTrue("BlueBird" in terms && "OpenGL" in terms)
            assertFalse("react-query" in terms)
            assertEquals("react-query\nk8s", fields)
            assertTrue(budget in 1..180)
            assertTrue("BlueBird" in text)
            if (++calls == 1) null else text
        }
        repeat(3) { assertEquals("use bluebird with opengl", prose.format("Use blue bird with opengl.", emptySet())) }
        assertEquals(2, calls)
    }

    @Test fun longDraftRescoresOnlyTheChangingSuffix() {
        val inputs = mutableListOf<String>()
        val prose = QwenProse(options) { text, _, _, _ -> inputs += text; text }
        val prefix = List(10) { "This sentence has five words." }.joinToString(" ")
        for (last in listOf("First.", "Next.", "Next.")) {
            assertEquals("$prefix $last", prose.format("$prefix $last", emptySet()))
        }
        assertEquals(3, inputs.size)
        assertTrue(inputs.last().length < prefix.length)
    }

    @Test fun repairsAgreementAndHesitantRepeats() {
        assertEquals("A lot of punctuation is just unnecessary or weird.",
            format("A lot of punctuation are just unnecessary, or are just weird."))
        assertEquals("It does feel like a more polished experience.",
            format("It does feels more polished experience."))
        assertEquals("There are not many reasons to keep it on CPU.",
            format("There's not many reason to keep it on CPU."))
        assertEquals("It works if I think about it.", format("It works. If I think about it."))
    }

    @Test fun correctionCanCrossTheFortyFifthWordWithoutTouchingTechnicalTokens() {
        val prefix = List(8) { "This sentence has five words." }.joinToString(" ")
        assertEquals("$prefix Set the limit to 25.", format("$prefix Set the limit to 20. No, make that 25."))
        for (raw in listOf("Use 1.7, I meant 2.0.", "Use 1, I meant 2.0.", "Use --on, I meant off.",
            "Use /bin/CPU. I meant GPU.", "I said NO, I meant OK.", "Use 1, I meant 2,000.")) {
            assertEquals(raw, EnglishProse.repair(raw))
        }
    }

    @Test fun preserveExistingIdentifiersWhileAllowingDeveloperFormatting() {
        assertTrue(EnglishProse.safe("Try main dot rs with --test and v1.2.", "Try main.rs with --test and v1.2."))
        assertTrue(EnglishProse.safe("Check cloud sync on GPU.", "Check CloudSync on GPU."))
        assertFalse(EnglishProse.safe("Keep config.json and 2.0.", "Keep config.yaml and 2.0."))
        assertFalse(EnglishProse.safe("Use --no-verify on X17U.", "Use --verify on X17U."))
        assertFalse(EnglishProse.safe("Test GPU, then CPU.", "Test CPU, then GPU."))
        assertFalse(EnglishProse.safe("Run it twice on CPU and CPU.", "Run it twice on CPU."))
    }

    @Test fun contextOnlyUsesShortUnfinishedClausesAndResetsOnTheNextBoundary() {
        val saved = "CloudSync, Qwen3"
        val hints = QwenHints(saved)
        val clause = "when the client sends data"
        assertEquals(clause.length, hints.after("One thing is, I think $clause."))
        assertEquals("$saved, $clause", hints.bytes.decodeToString())
        for (raw in listOf("A normal sentence.", "When it works we should ship.",
            "If you run /bin/ls.", "If you run --delete.", "Type exactly. When it works.",
            "I wonder when the job starts.", "If you see this variable in the service after the reboot.")) {
            assertEquals(0, hints.after(raw))
            assertEquals(saved, hints.bytes.decodeToString())
        }
        val full = "x".repeat(87)
        val crowded = QwenHints(full)
        assertEquals(0, crowded.after("If the upload succeeds."))
        assertEquals(full, crowded.bytes.decodeToString())
    }

    @Test fun partialRecognitionNeverFeedsItselfIntoTheNextUpdate() {
        val hints = QwenHints("")
        val prompts = mutableListOf<String>()
        val session = QwenSession { _, _ ->
            prompts.add(hints.bytes.decodeToString())
            if (prompts.size < 3) "When the server restarts." else "It should reconnect."
        }
        session.hints = hints
        val audio = ShortArray(QwenSession.block + 32000) { 600 }
        session.update(audio.copyOf(32000), false)
        session.update(audio, false)
        session.update(audio, true)
        assertEquals(listOf("", "", "When the server restarts"), prompts)
    }
}
