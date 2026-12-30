package ly.anoma.hex.keyboard

import org.junit.Assert.*
import org.junit.Test

class LiveDraftTest {
    @Test fun chuchuKeepsUpdatingAfterStaleSelectionAndUnavailableRead() {
        val draft = LiveDraft(7, 3)
        var field = ""
        val compose = { s: String -> field = s; true }
        draft.update("first", true, { "\n" }, compose)
        draft.selection(1029, 1029, -1, -1)
        draft.update("must wait", true, { null }, compose)
        assertEquals("first", field)
        val before = { n: Int -> terminalMirror("\n$field\n", field.length + 1, field.length + 1, n) }
        draft.update("first and second", true, before, compose)
        assertEquals("first and second", field)
        assertTrue(draft.owns(before))
        field = "different length"
        assertFalse(draft.owns(before))
    }

    @Test fun neverReplaceSelectionsOrEditedMirrors() {
        assertNull(terminalMirror("\nfirst\n", 4, 6, 5))
        assertNull(terminalMirror("\nfirst\n", 4, 4, 5))
        assertNull(terminalMirror("xfirst\n", 6, 6, 5))
        assertNull(terminalMirror("\nfirstx", 6, 6, 5))
        val draft = LiveDraft(8, 3)
        draft.update("first", false, { "" }, { true })
        draft.selection(5, 5, -1, -1)
        assertFalse(draft.owns { "first" })
    }

    @Test fun correctionIsOutsideAllLaterPreviewsAndFinal() {
        val draft = LiveDraft(1, 1)
        var committed = ""
        val compose = { value: String -> committed = value; true }
        draft.update("Use queen.", true, { "\n" }, compose)
        draft.edit(true)
        committed = "Use Qwen"
        draft.update("Use Queen", true, { "\n" }, compose)
        assertEquals("Use Qwen", committed)
        draft.update("Use Queen on the tablet.", true, { "\n" }, compose)
        assertEquals(" on the tablet.", committed)
        assertEquals("on the S10U.", draft.remainder("Use queen on the S10U."))
        draft.edit(false)
        assertEquals("", draft.remainder("Use Queen on the tablet."))
        assertEquals("Continue.", draft.remainder("Use Queen on the tablet. Continue."))
    }

    @Test fun alignsWordSplitsAndRepeatedPhrases() {
        assertEquals("tomorrow", speechAfterEdit("Use GitHub now.", "Use Git Hub now tomorrow"))
        assertEquals("tomorrow", speechAfterEdit("Use Git Hub now.", "Use GitHub now tomorrow"))
        assertEquals("go again", speechAfterEdit("Go again.", "Go again go again"))
    }
}
