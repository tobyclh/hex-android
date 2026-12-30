package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class ConservativeTest {
    @Test fun onlyLocalRepetitionsCanChange() {
        val s = "We have a punchline, but we we shouldn't remove it. I wonder what sort of what sort of rig?"
        assertEquals("We have a punchline, but we shouldn't remove it. I wonder what sort of rig?", Conservative.edit(s))
    }

    @Test fun protectedAndUnchangedTextStaysLocal() {
        for (s in listOf("This is very very important.", "I think we should. We should keep it.",
            "Run `we we` unchanged.", "Type the the as written", "Keep the words the the exactly as spoken.", "Visit https://example.org/ and and read.",
            "No no no, don't deploy it.", "It's a little bit boring, I think.")) {
            assertEquals(s, Conservative.edit(s))
        }
    }

    @Test fun longInputAndExcessiveRepetitionsStayIntact() {
        for (text in listOf("we we go ".repeat(17), "we ".repeat(40), "and and " + "x".repeat(12000))) {
            assertEquals(text, Conservative.edit(text))
        }
    }
}
