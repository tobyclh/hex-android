package com.jossephus.chuchu.ui.terminal

import android.inputmethodservice.InputMethodService
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import ly.anoma.hex.keyboard.InputConnectionTarget
import ly.anoma.hex.keyboard.LiveDraft
import ly.anoma.hex.keyboard.terminalMirror
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HexChuchuTest {
    private val terminal = TerminalInputView(RuntimeEnvironment.getApplication())
    private val output = mutableListOf<String>()
    private val connection = terminal.onCreateInputConnection(EditorInfo())
    private val keyboard = object : InputMethodService() {
        override fun getCurrentInputConnection(): InputConnection = connection
    }

    init { terminal.onTerminalText = { output.add(it) } }

    @Test fun tapDeleteAndRetypeAcrossAnEmptyMirror() {
        val input = InputConnectionTarget(keyboard)
        assertTrue(input.commit("ls"))
        repeat(3) { assertTrue(input.deleteCodePointsBefore(1)) }
        assertTrue(input.commit("pwd"))
        assertEquals("ls\u007f\u007f\u007fpwd", output.joinToString(""))
    }

    @Test fun deleteDuringDictationKeepsTheEditAndResumesTheSuffix() {
        val live = LiveDraft(1, 1)
        val input = InputConnectionTarget(keyboard, editing = { letter ->
            if (live.text.isNotEmpty()) assertTrue(connection.finishComposingText())
            live.edit(letter)
        })
        fun preview(text: String) {
            live.update(text, true, { length ->
                if (live.text.isEmpty()) input.before(length) else {
                    val around = connection.getSurroundingText(length + 1, 1, 0)!!
                    terminalMirror(around.text.toString(), around.selectionStart, around.selectionEnd, length)
                }
            }, { connection.setComposingText(it, 1) })
        }
        preview("Test")
        preview("Test one")
        assertTrue(input.deleteCodePointsBefore(1))
        assertTrue(input.commit("X"))
        preview("Test one two")
        preview("Test one two three")
        input.finishComposing()
        assertEquals("Test one\u007fX two three", output.joinToString(""))
    }
}
