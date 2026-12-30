package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class TerminalProseTest {
    private fun context(terminal: Boolean = true) = DictationContext(terminal).apply {
        offer(listOf("Hex", "X17U", "Matrix"), listOf("Test the new keyboard"))
    }
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, true, false,
        dictationContext = context())
    private fun render(raw: String, opts: SpeechOptions = options) =
        QwenProse(opts) { text, _, _, _ -> text }.format(raw, emptySet())

    @Test fun repairOnlyInAnAppContext() {
        val input = "For example, when I say two two now. It is still recognized incorrectly."
        assertTrue(render(input).contains("when I say Chuchu now"))
        assertTrue(render("It transcribes it differently when I pronounce two two.").contains("pronounce Chuchu"))
        assertTrue(render("Start to work on Choo Choo.").contains("work on Chuchu"))
        assertTrue(render("The Chu Chu terminal.").contains("Chuchu terminal"))
        assertTrue(render(input, options.copy(dictationContext = context(false))).contains("two two"))
        assertTrue(render(input, options.copy(dictationContext = DictationContext(true))).contains("two two"))
        assertTrue(render(input, options.copy(style = Style.Verbatim)).contains("two two"))
        assertTrue(render("Open two two.", options.copy(replacements =
            listOf(WordReplacement("two two", "MyApp")))).contains("MyApp"))
    }

    @Test fun splitDeviceNamesUseTheWholeDictionaryEvenOutsideThePrompt() {
        val raw = "It is slow on my X Seventy U."
        assertTrue(render(raw).contains("X17U"))
        assertTrue(render("Try X seventeen U.").contains("X17U"))
        assertTrue(render("Try X 17 U.").contains("X17U"))
        assertFalse(render("Type exactly my X Seventy U.").contains("X17U"))
        assertFalse(render("The value is X seventy U.").contains("X17U"))
        assertFalse(render("Try my X 70 U.").contains("X17U"))
        assertTrue(render(raw, options.copy(dictationContext = null)).contains("X Seventy U."))
        assertTrue(render(raw, options.copy(vocabulary = listOf("X70U"))).contains("X70U"))
        assertTrue(render("On my S ten U.", options.copy(vocabulary = listOf("S10U"))).contains("S10U"))
    }

    @Test fun protectLiteralNumericAndUnrelatedUses() {
        for (sample in listOf("Two two.", "Open two two files in the train.", "Type exactly open two two.",
            "Install two two point five.", "Open two two three.", "Switch to two two for the score.",
            "Open choo-choo train.", "Say two two now.", "When I say two two now, start counting.", "Open two two files.", "Two two is a tie.", "I saw a choo choo train.")) {
            assertFalse(sample, render(sample).contains("Chuchu"))
        }
    }
}
