package ly.anoma.hex.speech

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import ly.anoma.hex.BuildConfig

/** The same 16 kHz mono PCM fed to ASR, including pauses. Never save recognizer context or text. */
internal fun writeRecording(out: OutputStream, pcm: ShortArray, count: Int) {
    require(count in 1..pcm.size)
    val bytes = count * 2
    val buffer = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
        .putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
    out.write(buffer.array(), 0, buffer.position())
    var at = 0
    while (at < count) {
        val n = minOf(count - at, buffer.capacity() / 2)
        buffer.clear()
        buffer.asShortBuffer().put(pcm, at, n)
        out.write(buffer.array(), 0, n * 2)
        at += n
    }
}

internal object DebugRecordings {
    internal val writer = Executors.newSingleThreadExecutor { task ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "Hex recording files")
    }
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS", Locale.ROOT)
    fun enabled(context: Context) = BuildConfig.DIAGNOSTICS &&
        Holiday.prefs(context).getBoolean("saveRecordings", BuildConfig.SAVE_TEST_RECORDINGS)

    fun start(context: Context, source: DictationPlace): RecordingLog? {
        if (!enabled(context)) return null
        val time = stamp.format(Instant.now().atZone(ZoneId.systemDefault()))
        return RecordingLog(context.applicationContext, "Hex-$time-$source").also {
            it.event("start rate=16000 time=relative_ns ranges=half_open_samples utc=${Instant.now()} ${BuildConfig.BUILD_TYPE} ${BuildConfig.VERSION_NAME} ${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT}")
        }
    }
}

/** One trace per capture. Only the writer thread touches MediaStore and file handles.
 * Log only recognizer output and status, never editor contents, vocabulary or credentials. */
internal class RecordingLog(private val app: Context, private val stem: String) {
    private val start = System.nanoTime()
    private var log: OutputStream? = null
    private var closed = false
    private var failed = false

    private fun create(extension: String, mime: String, pending: Boolean): android.net.Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$stem.$extension")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Hex Recordings/")
            put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
        }
        return checkNotNull(app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    }

    private fun status(message: String) {
        Holiday.prefs(app).edit().putString("recordingStatus", message).apply()
    }

    fun event(message: String, finish: Boolean = false) = at(System.nanoTime(), message, finish)

    fun at(now: Long, message: String, finish: Boolean = false) {
        val ns = now - start
        DebugRecordings.writer.execute {
            if (closed) return@execute
            try {
                val stream = log ?: checkNotNull(app.contentResolver.openOutputStream(create("txt", "text/plain", false)))
                    .also { log = it }
                stream.write(("$ns " + message.replace("\n", "\\n").replace("\r", "\\r") + "\n").toByteArray())
                if (finish) {
                    closed = true
                    stream.close()
                }
            } catch (e: Exception) {
                closed = true
                failed = true
                runCatching { log?.close() }
                status("Could not save $stem.txt (${e.javaClass.simpleName})")
            }
        }
    }

    fun audio(pcm: ShortArray, count: Int) {
        if (count <= 0) return
        DebugRecordings.writer.execute {
            val resolver = app.contentResolver
            try {
                val uri = create("wav", "audio/wav", true)
                try {
                    checkNotNull(resolver.openOutputStream(uri)).buffered().use { writeRecording(it, pcm, count) }
                    val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    check(resolver.update(uri, publish, null, null) == 1)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                if (!failed) status("Last saved $stem.wav")
            } catch (e: Exception) {
                status("Could not save $stem.wav (${e.javaClass.simpleName}). Check available storage.")
            }
        }
    }
}
