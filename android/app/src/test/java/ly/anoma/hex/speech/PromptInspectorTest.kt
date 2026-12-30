package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class PromptInspectorTest {
    @Test fun inspectorAndTraceShareTokenCountAcrossPassesAndUnhintedRetries() {
        val inspector = PromptInspector()
        inspector.begin(7, "Chuchu")
        var calls = 0
        val count = PromptTokenCount { calls++; it.size }
        val prompt = "Qwen".toByteArray()
        inspector.record(7, 1, prompt, count)
        assertEquals("prompt pass=1 preview=false tokens=4 text=Qwen", promptEvent(1, false, prompt, 1, count))
        val empty = byteArrayOf()
        inspector.record(7, 1, empty, count)
        assertEquals("prompt pass=1 attempt=2 preview=false tokens=0 text=", promptEvent(1, false, empty, 2, count))
        inspector.record(7, 2, prompt.copyOf(), count)
        assertEquals(listOf(1, 1, 2), inspector.latest.value!!.passes.map { it.number })
        assertEquals(1, calls)
        assertEquals(6, count("Vulkan".toByteArray()))
        assertEquals(2, calls)
    }

    @Test fun waveformDistinguishesPendingAndEmptyFromOtherJobs() {
        val inspector = PromptInspector()
        inspector.begin(2, "Matrix")
        inspector.record(2, 1, "a name".toByteArray()) { 2 }
        assertEquals("a name", inspector.promptFor(2)?.text)
        assertNull(inspector.promptFor(3))
        inspector.begin(3, "Chuchu")
        assertNull(inspector.promptFor(2))
        assertEquals(0, inspector.promptFor(3)?.number)
        inspector.record(3, 1, "Qwen".toByteArray()) { 2 }
        inspector.record(3, 2, "Qwen, when it works".toByteArray()) { 6 }
        assertEquals("Qwen, when it works", inspector.promptFor(3)?.text)
        inspector.record(3, 3, byteArrayOf()) { 0 }
        assertEquals(3, inspector.promptFor(3)?.number)
        assertEquals("", inspector.promptFor(3)?.text)
        inspector.clear(3)
        assertNull(inspector.promptFor(3))
    }

    @Test fun captureOnlyChangedPromptsAndIgnoreLateOrClearedCallbacks() {
        val inspector = PromptInspector()
        val hints = QwenHints("Chuchu, Hex")
        inspector.begin(4, "Chuchu")
        fun submit(pass: Int) = inspector.record(4, pass, hints.bytes) { it.size }
        submit(1)
        submit(2)
        hints.after("When the server restarts.")
        submit(3)
        hints.after("Done.")
        submit(4)
        val passes = inspector.latest.value!!.passes
        assertEquals(listOf(1, 3, 4), passes.map { it.number })
        assertEquals(listOf("Chuchu, Hex", "Chuchu, Hex, When the server restarts", "Chuchu, Hex"), passes.map { it.text })
        inspector.begin(5, "Matrix")
        submit(5)
        inspector.clear(4)
        assertTrue(inspector.latest.value!!.passes.isEmpty())
        inspector.record(5, 1, byteArrayOf()) { error("empty") }
        assertEquals(0, inspector.latest.value!!.passes.single().tokens)
        inspector.clear(5)
        inspector.record(5, 2, hints.bytes) { it.size }
        assertNull(inspector.latest.value)
    }

    @Test fun rejectOnlyDenseCopiesOfThePrompt() {
        val hints = QwenHints("phone-debloat, Chuchu, English, Polished, Ordinary, Recognition received all 25 context tokens but still",
            count = { 25 })
        val echo = "phone debloat, Chu chu, English, Polished, Ordinary, Recognition received all twenty five context tokens but still."
        assertTrue(hints.echoesPrompt(echo, 20800))
        assertTrue(hints.echoesPrompt(hints.bytes.decodeToString(), 20800))
        assertFalse(hints.echoesPrompt(echo, 160000))
        assertFalse(hints.echoesPrompt("English Polished is recognizing Chuchu correctly now.", 20800))
        assertFalse(QwenHints("Chuchu").echoesPrompt("Chuchu.", 20800))
    }
}
