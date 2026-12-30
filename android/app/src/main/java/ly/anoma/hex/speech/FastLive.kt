package ly.anoma.hex.speech

import android.content.Context
import java.io.File

internal object FastLive {
    fun enabled(context: Context) = Holiday.prefs(context).getBoolean("fastLive", false)

    fun bundled(context: Context) = runCatching {
        context.assets.openFd("para110.gguf").use { it.length > 0 }
    }.getOrDefault(false)

    @Synchronized fun prepare(context: Context) {
        val store = ModelStore.english
        if (store.verified(context) != null) return
        val dir = context.noBackupFilesDir
        val tmp = File.createTempFile("english", ".tmp", dir)
        try {
            context.assets.open("para110.gguf").use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            check(tmp.renameTo(File(dir, store.fileName)))
            check(store.verified(context) != null)
        } finally { tmp.delete() }
    }
}
