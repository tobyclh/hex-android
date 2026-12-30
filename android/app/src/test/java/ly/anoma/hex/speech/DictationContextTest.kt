package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class DictationContextTest {
    @Test fun recordingTraceIncludesEveryPromptAndUnhintedRetry() {
        val prompt = "Qwen, Vulkan".toByteArray()
        for (pass in 1..2) assertEquals("prompt pass=$pass preview=true tokens=4 text=Qwen, Vulkan",
            promptEvent(pass, true, prompt) { 4 })
        assertEquals("prompt pass=3 preview=false tokens=0 text=",
            promptEvent(3, false, byteArrayOf()) { error("no hints") })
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
