package ly.anoma.hex.keyboard

import android.os.Bundle
import android.os.Handler
import android.os.Parcel
import android.os.ResultReceiver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import ly.anoma.hex.speech.DictationContext

private const val ACTION = "ly.anoma.hex.DICTATION_CONTEXT"

internal fun requestContext(editor: EditorInfo, connection: InputConnection?, handler: Handler,
                            fullProject: Boolean = false): DictationContext? {
    if (connection == null || editor.packageName !in setOf("com.jossephus.chuchu.kit", "chat.schildi.revenge")) return null
    return runCatching {
        if (editor.extras?.getBoolean(ACTION) != true) return null
        val mailbox = DictationContext(terminal = editor.packageName == "com.jossephus.chuchu.kit",
            fullProject = fullProject)
        val receiver = object : ResultReceiver(handler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (resultCode != 1 || resultData == null) return
                runCatching {
                    mailbox.offer(resultData.getStringArrayList("terms").orEmpty(),
                        resultData.getStringArrayList("phrases").orEmpty())
                }
            }
        }
        // Bundle writes the runtime class name. Only the framework ResultReceiver is
        // available in the editor process. Keep the anonymous subclass on the IME side.
        val parcel = Parcel.obtain()
        val proxy = try {
            receiver.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
        connection.performPrivateCommand(ACTION, Bundle().apply { putParcelable("reply", proxy) })
        mailbox
    }.getOrNull()
}
