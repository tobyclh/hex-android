package ly.anoma.hex.speech

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** One desktop model shared by Home and the keyboard. Only Holiday ships it.
 * No assets, native calls or file IO on the IME thread. */
internal object DesktopTagger {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var expiry: ScheduledFuture<*>? = null
    @Volatile private var ready = false
    private external fun prepare(folder: String): Boolean
    external fun workers(): Int
    private external fun clean(input: String, terms: String, fields: String, budgetMs: Int): String?
    private external fun release()

    // Also used by the offline APK replay runner with the very same three files.
    fun open(folder: String): Boolean {
        ready = prepare(folder)
        return ready
    }

    fun warm(context: Context, log: RecordingLog?) {
        val app = context.applicationContext
        worker.execute {
            expiry?.cancel(false)
            if (!ready) {
                val start = System.nanoTime()
                ready = runCatching {
                    System.loadLibrary("hextagger")
                    open(install(app).absolutePath)
                }.getOrDefault(false)
                log?.event("tagger_load ready=$ready threads=${if (ready) workers() else 0} ns=${System.nanoTime() - start}")
            }
            keepWarm()
        }
    }

    private fun keepWarm() {
        expiry?.cancel(false)
        if (ready) expiry = worker.schedule({
            ready = false
            release()
        }, 90, TimeUnit.SECONDS)
    }

    fun edit(text: String, terms: String, fields: String, budgetMs: Int): String? {
        if (!ready) return null
        worker.execute(::keepWarm)
        return clean(text, terms, fields, budgetMs)
    }

    // The directory name includes the pinned release digest. Publish the
    // entire bundle at once so an interrupted first launch can simply retry.
    private fun install(context: Context): File {
        val folder = File(context.noBackupFilesDir, "cleanup-v3-e8e468e3")
        if (folder.isDirectory) return folder
        val part = File(context.noBackupFilesDir, "cleanup-v3-e8e468e3.part")
        check(part.isDirectory || part.mkdir())
        for (name in listOf("runtime.json", "tokenizer.json", "cleanup_tagger_v3.int8.onnx")) {
            context.assets.open("cleanup-v3/$name").use { source ->
                File(part, name).outputStream().use { source.copyTo(it) }
            }
        }
        check(part.renameTo(folder) || folder.isDirectory)
        return folder
    }
}
