package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class DictationContextTest {
    @Test fun codexUsesRepliesToRankTermsWithoutReadingBackProgressText() {
        val mailbox = DictationContext(terminal = true)
        mailbox.offer(listOf("A42X", "Hex", "Qwen", "Herdr", "B12Y", "Gboard", "Vulkan"),
            listOf("I’ll use the A42X for the GPU test with Vulkan.", "Checking OpenCL on Adreno."))
        val packed = QwenHints("Ari", mailbox, { it.decodeToString().split(", ").size }).bytes.decodeToString()
        assertEquals("A42X, Ari, GPU, Vulkan, OpenCL, Chuchu, Hex, Qwen, Herdr, B12Y", packed)
        assertTrue("B12Y" in mailbox.freeze().terms)
    }

    @Test fun codexSkipsStatusTextAndDoesNotInventCapitalizedTerms() {
        val mailbox = DictationContext(terminal = true)
        mailbox.offer(listOf("English", "Polished", "Ordinary", "Hex", "Tool output", "Interface"),
            listOf("Messages to be submitted after the next tool call GPU", "Now I will test the keyboard."))
        assertEquals("Chuchu, Hex", QwenHints("", mailbox).bytes.decodeToString())
    }

    @Test fun focusedModePromotesTheLastProjectTermWhenItAppearsInAReply() {
        val mailbox = DictationContext(terminal = true)
        val terms = listOf("Chuchu") + (1..98).map { "Tooling$it" } + "Vulkan"
        mailbox.offer(terms, listOf("Please try Vulkan on the GPU."))
        val packed = QwenHints("", mailbox, { 40 }).bytes.decodeToString()
        assertTrue(packed.startsWith("Vulkan, GPU, Chuchu"))
        assertFalse(packed.contains("Tooling98"))
        assertEquals(100, mailbox.freeze().terms.size)
    }

    @Test fun codexAcceptsAHundredSpellingsAndStaysInsideTheNativeTokenGuard() {
        val terms = listOf("Chuchu") + (1..99).map { "Module$it" }
        val mailbox = DictationContext(terminal = true, fullProject = true).apply { offer(terms, emptyList()) }
        fun pack(cost: Int) = QwenHints("", mailbox, { bytes ->
            (bytes.decodeToString().split(", ").size * cost).takeIf { it <= 512 } ?: -1
        }).bytes.decodeToString().split(", ")
        assertEquals(terms.toSet(), pack(4).toSet())
        assertEquals(85, pack(6).size)
    }

    @Test fun recordingTraceIncludesEveryPromptAndUnhintedRetry() {
        val prompt = "Qwen, Vulkan".toByteArray()
        for (pass in 1..2) assertEquals("prompt pass=$pass preview=true tokens=4 text=Qwen, Vulkan",
            promptEvent(pass, true, prompt) { 4 })
        assertEquals("prompt pass=3 preview=false tokens=0 text=",
            promptEvent(3, false, byteArrayOf()) { error("no hints") })
    }

    @Test fun largeProjectPrefixStaysCachedAndShortRecitalsAreRejected() {
        val mailbox = DictationContext(terminal = true, fullProject = true)
        mailbox.offer((1..100).map { "Module$it" }, emptyList())
        val hints = QwenHints("", mailbox, { 315 })
        val initial = hints.bytes
        assertEquals(0, hints.after("When the server restarts."))
        assertSame(initial, hints.bytes)
        val middle = (40..47).joinToString(" ") { "Module$it" }
        assertTrue(hints.echoesPrompt(middle, 16000))
        assertFalse(hints.echoesPrompt(middle, 8 * 16000))
    }

    @Test fun freezeOnFirstPreviewAndIgnoreLateOrDuplicateReplies() {
        val first = DictationContext()
        val hints = QwenHints("", first)
        first.offer(listOf("Chuchu", "CHUCHU", "<|end|>", "/home/user"), listOf("Try it", "ignore\nthis"))
        assertEquals("Chuchu, Try it", hints.bytes.decodeToString())
        first.offer(listOf("Other"), emptyList())
        hints.after("When the client sends data.")
        assertTrue(hints.bytes.decodeToString().startsWith("Chuchu, Try it, "))
        hints.after("Done.")
        assertEquals("Chuchu, Try it", hints.bytes.decodeToString())
        val second = DictationContext()
        assertEquals("", QwenHints("", second).bytes.decodeToString())
        second.offer(listOf("Late"), emptyList())
        assertTrue(second.freeze().terms.isEmpty())
    }

    @Test fun distinguishMissingReplyFromEmptyHintsWithoutLoggingVocabulary() {
        val logs = mutableListOf<String>()
        fun capture(mailbox: DictationContext) {
            QwenHints("private", mailbox, { it.size }, { logs.add(it) }).bytes
        }
        capture(DictationContext())
        capture(DictationContext().apply { offer(emptyList(), emptyList()) })
        assertEquals(listOf("missing", "empty"), logs.map { it.substringAfter("reply=") })
        assertTrue(logs.none { "private" in it })
    }

    @Test fun editorDoesNotCrowdOutPersonalTermsOrDeviceModels() {
        val mailbox = DictationContext()
        mailbox.offer(listOf("Hex", "Android", "Matrix", "Herdr", "X17U"), listOf("New project"))
        val packed = QwenHints("Ari", mailbox).bytes.decodeToString()
        assertTrue(packed, packed.startsWith("Hex, Ari, X17U"))
    }

    @Test fun keepWholeTermsBeforeExcerptsAndBoundCost() {
        val mailbox = DictationContext()
        mailbox.offer(listOf("x".repeat(30), "babe", "Miso"), listOf("Hello there my friend"))
        val logs = mutableListOf<String>()
        val hints = QwenHints("OverlongVocabulary", mailbox, { it.size }, { logs.add(it) })
        assertEquals("babe, Miso, Hello there", hints.bytes.decodeToString())
        assertEquals(listOf("context terms=2 excerpts=1 tokens=23 reply=received"), logs)
        assertEquals("a, b", QwenHints("a, " + "x".repeat(99) + ", b").bytes.decodeToString())
    }
}
