package ly.anoma.hex.keyboard

import android.os.*
import android.view.inputmethod.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Implements
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

// The built-in shadow calls onReceiveResult on the remote proxy itself.
// Use Android's ResultReceiver.send implementation to exercise its parcelled binder.
@Implements(ResultReceiver::class)
class PlatformReceiver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, shadows = [PlatformReceiver::class])
@LooperMode(LooperMode.Mode.PAUSED)
class EditorContextTest {
    private val key = "ly.anoma.hex.DICTATION_CONTEXT"
    private val handler = Handler(Looper.getMainLooper())

    @Test fun optInAndParcelRoundTripForEachRecording() {
        val editor = EditorInfo().apply { packageName = "chat.schildi.revenge" }
        var requests = 0
        val connection = object : InputConnectionWrapper(null, true) {
            override fun performPrivateCommand(action: String?, data: Bundle?): Boolean {
                assertEquals(key, action)
                requests++
                // The editor has no access to classes defined by the IME.
                assertEquals(ResultReceiver::class.java, data!!.getParcelable("reply", ResultReceiver::class.java)!!.javaClass)
                val parcel = Parcel.obtain()
                try {
                    parcel.writeBundle(data)
                    parcel.setDataPosition(0)
                    val reply = parcel.readBundle()!!.getParcelable("reply", ResultReceiver::class.java)!!
                    reply.send(1, Bundle().apply {
                        putStringArrayList("terms", arrayListOf("room$requests"))
                        putStringArrayList("phrases", arrayListOf("hello there"))
                    })
                } finally { parcel.recycle() }
                return true
            }
        }
        assertNull(requestContext(editor, connection, handler))
        editor.extras = Bundle().apply { putBoolean(key, true) }
        val first = requestContext(editor, connection, handler)!!
        editor.packageName = "com.jossephus.chuchu.kit"
        val second = requestContext(editor, connection, handler)!!
        editor.packageName = "other.app"
        assertNull(requestContext(editor, connection, handler))
        assertEquals(2, requests)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("room1"), first.freeze().terms)
        assertEquals(listOf("room2", "Chuchu"), second.freeze().terms)
        assertEquals(listOf("hello there"), second.freeze().phrases)
    }
}
