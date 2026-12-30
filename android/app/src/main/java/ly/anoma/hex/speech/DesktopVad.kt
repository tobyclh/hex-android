package ly.anoma.hex.speech

import android.content.Context
import java.io.File

/** Desktop's Silero model, shared with the offline replay. All file and
 * model work happens on the transcription queue. Null keeps the RMS gate. */
internal object DesktopVad {
    private const val asset = "silero-vad-v6.2-F32.gguf"
    private var installed: String? = null
    external fun segments(path: String, pcm: ShortArray, first: Int): IntArray?

    @Synchronized private fun install(app: Context): String {
        installed?.let { return it }
        System.loadLibrary("hexenglish")
        val file = File(app.noBackupFilesDir, "silero-0d871a80.gguf")
        if (file.length() != 1_241_056L) {
            val part = File(file.parentFile, file.name + ".part")
            app.assets.open(asset).use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.length() == 1_241_056L && part.renameTo(file))
        }
        return file.absolutePath.also { installed = it }
    }

    fun forRecording(context: Context): (ShortArray, Int) -> Boolean? {
        val app = context.applicationContext
        return { pcm, first -> runCatching { checkSpeech(install(app), pcm, first) }.getOrNull() }
    }

    fun boundaries(context: Context): (ShortArray, Int) -> IntArray? {
        val app = context.applicationContext
        return { pcm, first -> runCatching { segments(install(app), pcm, first) }.getOrNull() }
    }

    fun checkSpeech(path: String, pcm: ShortArray, first: Int): Boolean? =
        segments(path, pcm, first)?.isNotEmpty()
}
