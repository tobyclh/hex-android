package ly.anoma.hex.speech

import android.os.Looper
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Exercise the real main-thread delivery queue with no microphone or native
 * model. Inject tickets at the points where Enter can race a recording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class PendingEnterTest {
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, true, false)
    private val deliveries = mutableListOf<String>()
    private val erased = mutableListOf<Long>()
    private val aborted = mutableListOf<Long>()
    private val recognizer = object : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard =
            error("Unexpected decode after Enter")
        override fun abort(job: Long) { aborted.add(job) }
    }
    private val mic = MicCapture(RuntimeEnvironment.getApplication(), recognizer, DictationPlace.Keyboard,
        { _, _ -> }, {}, { text, _, _, _ -> deliveries.add(text) }).apply {
        discardPreview = { erased.add(it) }
    }

    // Keep the audio queue private to MicCapture in the application.
    private val capture = MicCapture::class.java
    private val type = capture.declaredClasses.single { it.simpleName == "Ticket" }
    private fun ticket(field: Int) = type.declaredConstructors.single().apply { isAccessible = true }
        .newInstance(options, field, null, null)
    private fun field(name: String) = capture.getDeclaredField(name).apply { isAccessible = true }
    private fun method(name: String) = capture.declaredMethods.single { it.name == name }.apply { isAccessible = true }
    private fun cancelled(ticket: Any) = type.getDeclaredMethod("getCancelled").apply { isAccessible = true }
        .invoke(ticket) as Boolean
    private fun complete(ticket: Any, text: String) {
        method("complete").invoke(mic, ticket, null, text, text, options, false)
    }
    private fun drain() {
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(erased.isEmpty())
        assertEquals(SpeechPhase.Idle, mic.phase)
    }

    @After fun close() = mic.close()

    @Test fun enterPreservesTheCompositionAndRejectsAnAlreadyPostedResult() {
        val recording = ticket(55)
        field("active").set(mic, recording)
        complete(recording, "late result")
        assertFalse(mic.sendVisible(11))
        assertTrue(mic.sendVisible(55))
        assertFalse(mic.sendVisible(55))
        drain()
        assertTrue(cancelled(recording))
        assertTrue(deliveries.isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun pendingFinalAndNewRecordingRetireTogetherButAnotherFieldStillReceivesItsResult() {
        val priorField = ticket(6)
        val pending = ticket(9)
        val recording = ticket(9)
        val queue = field("queue").get(mic) as ArrayDeque<Any>
        queue.addLast(priorField)
        queue.addLast(pending)
        field("active").set(mic, recording)
        field("decoding").set(mic, pending)
        complete(pending, "replace submitted text")
        complete(recording, "submit again")
        assertTrue(mic.sendVisible(9))
        assertTrue(cancelled(pending))
        assertTrue(cancelled(recording))
        assertFalse(cancelled(priorField))
        assertEquals(1, aborted.size)
        complete(priorField, "the other field")
        drain()
        assertEquals(listOf("the other field"), deliveries)
        assertTrue(queue.isEmpty())
    }

    @Test fun enterBeatsTheRecordersHandoffToTheMainThread() {
        val recording = ticket(91)
        field("active").set(mic, recording)
        method("transcribe").invoke(mic, recording, ShortArray(20000), 20000, null)
        assertTrue(mic.sendVisible(91))
        drain()
        assertTrue(deliveries.isEmpty())
    }

    @Test fun enterDuringQwenDoesNotLoadTheAlternateRecognizer() {
        val recording = ticket(12)
        val session = QwenSession { _, _ -> error("unexpected decode") }
        type.getDeclaredField("session").apply { isAccessible = true }.set(recording, session)
        field("active").set(mic, recording)
        field("decoding").set(mic, recording)
        assertTrue(mic.sendVisible(12))
        assertTrue(aborted.isEmpty())
        drain()
    }
}
