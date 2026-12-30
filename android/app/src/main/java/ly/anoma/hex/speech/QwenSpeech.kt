package ly.anoma.hex.speech

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object QwenSpeech {
    fun model(context: Context) = File(context.noBackupFilesDir, "qwen-asr.gguf")
    @Volatile private var loaded = false
    private val ready by lazy {
        runCatching { System.loadLibrary("hexqwen") }.isSuccess.also { loaded = it }
    }
    private val idle = Executors.newSingleThreadScheduledExecutor()
    private var expiry: java.util.concurrent.ScheduledFuture<*>? = null
    val inspector = PromptInspector()
    private val guard = Any()
    private var generation = 0L

    private fun <T> using(path: ByteArray, action: () -> T): T? = synchronized(guard) {
        if (!ready) return null
        expiry?.cancel(false)
        val ticket = ++generation
        try {
            if (QwenNative.prepare(path)) action() else null
        } finally {
            expiry = idle.schedule({
                synchronized(guard) { if (ticket == generation) QwenNative.release() }
            }, 45, TimeUnit.SECONDS)
        }
    }

    fun enabled(context: Context) = Holiday.prefs(context).getBoolean("qwenAsr", true)

    fun session(context: Context, options: SpeechOptions, place: DictationPlace, job: Long,
                profile: DecodeProfile, stopped: () -> Boolean, cancelled: () -> Boolean): QwenSession? {
        if (!ly.anoma.hex.BuildConfig.HOLIDAY || place !in listOf(DictationPlace.Keyboard, DictationPlace.Home) ||
            options.translate || options.spoken != DictationLanguage.English || options.languages.size != 1 ||
            !enabled(context) || !model(context).isFile) return null
        val path = model(context).absolutePath.toByteArray()
        val count = PromptTokenCount(QwenNative::countTokens)
        val vocabulary = options.recognitionHints.filter { it.length in 2..64 && '<' !in it && '\n' !in it }
            .distinct().take(if (options.dictationContext?.terminal == true) 100 else 24).joinToString(", ")
        val hints = QwenHints(vocabulary, options.dictationContext, count) { profile.trace?.invoke(it) }
        val inspect = place == DictationPlace.Keyboard
        if (inspect) {
            inspector.begin(job, options.dictationContext?.source ?: "Keyboard")
            idle.schedule({ inspector.clear(job) }, 10, TimeUnit.MINUTES)
        }
        lateinit var session: QwenSession
        session = QwenSession { pcm, preview ->
            if (cancelled()) null else runCatching {
                using(path) {
                    if (cancelled()) return@using null
                    val pass = session.pass
                    // An unhinted retry belongs to the same sample range and
                    // logical pass. Measure each native call independently.
                    fun decode(prompt: ByteArray, attempt: Int): String? {
                        if (inspect) inspector.record(job, pass, prompt, count)
                        profile.trace?.invoke(promptEvent(pass, preview, prompt, attempt, count))
                        val decoded = profile.measure(pcm.size, stopped) {
                            QwenNative.decode(pcm, prompt, if (preview) -job else job)
                                ?.decodeToString(throwOnInvalidSequence = true)?.trim()
                        }
                        profile.trace?.let { emit ->
                            QwenNative.stages()?.let { emit("$it pass=$pass attempt=$attempt") }
                        }
                        return decoded
                    }
                    val text = decode(hints.bytes, 1)
                    if (text != null && hints.echoesPrompt(text, pcm.size)) {
                        profile.trace?.invoke("prompt_echo pass=$pass preview=$preview")
                        // Let the next partial bring more audio. A seal must make progress.
                        if (preview || cancelled()) null else decode(byteArrayOf(), 2)
                    } else text
                }
            }.onFailure { profile.trace?.invoke("decode_error type=${it.javaClass.simpleName}") }.getOrNull()
        }.also {
            it.detector = DesktopVad.forRecording(context)
            it.boundaries = DesktopVad.boundaries(context)
            if (QwenProse.enabled(options)) it.hints = hints
        }
        return session
    }

    fun warm(context: Context) = using(model(context).absolutePath.toByteArray()) { true } == true
    // Never block the IME thread on an in-flight native computation. The
    // native owner check protects a subsequent recording from late cleanup.
    fun end(job: Long) {
        if (loaded) idle.execute { QwenNative.endRecording(job) }
    }

    fun abort(job: Long) { if (loaded) QwenNative.abort(job) }
}
