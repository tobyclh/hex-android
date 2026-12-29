package ly.anoma.hex.speech

import android.view.KeyEvent
import ly.anoma.hex.keyboard.HardwareShortcut
import org.junit.Assert.*
import org.junit.Test

class HolidayTest {
    @Test fun preserveUserIntent() {
        assertFalse(CleanupGuard.accept("Don't build or install it", "Build or install it.", ""))
        assertFalse(CleanupGuard.accept("Meet at 7 on Friday", "Meet at 8 on Friday.", ""))
        assertFalse(CleanupGuard.accept("Can you check Ctrl Backspace", "You can check Ctrl Backspace.", ""))
        assertFalse(CleanupGuard.accept("Check the service", "Check the service logs.", ""))
        assertFalse(CleanupGuard.accept("Run git push --dry-run", "Run git push.", ""))
    }
    @Test fun allowConservativeCleanup() {
        assertTrue(CleanupGuard.accept("um can you check the herder tab", "Can you check the Herdr tab?", "Herdr"))
        assertTrue(CleanupGuard.accept("I think we we should wait", "I think we should wait.", ""))
    }
    @Test fun physicalKeyboard() {
        val alt = KeyEvent.META_ALT_ON
        val pick = HardwareShortcut.AltD
        assertTrue(pick.matches(KeyEvent.KEYCODE_D, alt))
        assertFalse(pick.matches(KeyEvent.KEYCODE_D, alt or KeyEvent.META_ALT_RIGHT_ON))
        assertFalse(pick.matches(KeyEvent.KEYCODE_D, alt or KeyEvent.META_CTRL_ON))
        assertFalse(pick.matches(KeyEvent.KEYCODE_D, 0))
        assertFalse(pick.matches(KeyEvent.KEYCODE_W, KeyEvent.META_CTRL_ON))
    }
}
