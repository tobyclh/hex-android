package ly.anoma.hex.speech

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest

internal object Holiday {
    private val approved = mapOf(
        "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031" to "Qwen3 0.6B",
        "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a" to "Qwen3 1.7B"
    )
    fun prefs(context: Context) = context.getSharedPreferences("holiday", Context.MODE_PRIVATE)
    private fun model(context: Context) = File(context.noBackupFilesDir, "editor.gguf")
    fun installed(context: Context) = if (model(context).isFile) prefs(context).getString("model", null) else null

    fun importModel(context: Context, uri: Uri, asr: Boolean = false): String {
        val temp = File.createTempFile("editor", ".part", context.noBackupFilesDir)
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        require(output.channel.position() + n <= 2_000_000_000L)
                        output.write(buffer, 0, n)
                        sha.update(buffer, 0, n)
                    }
                }
            }
            val digest = sha.digest().joinToString("") { "%02x".format(it) }
            if (asr) {
                require(digest == "aa8b1e9a46ef58292bc9068c771e4d73a869ae7879b503740a63f01bed9d0752")
                check(temp.renameTo(QwenSpeech.model(context)))
                return "Qwen3-ASR 1.7B"
            }
            val name = approved[digest]
                ?: error("Use an original Qwen3 0.6B or 1.7B Q8_0 GGUF")
            check(temp.renameTo(model(context)))
            prefs(context).edit().putString("model", name).apply()
            return name
        } finally { temp.delete() }
    }

    private external fun rewrite(path: ByteArray, text: ByteArray, terms: ByteArray): ByteArray?
    private val ready by lazy { runCatching { System.loadLibrary("holiday") }.isSuccess }

    fun apply(context: Context, original: String, options: SpeechOptions): String {
        if (!options.clean || options.translate || options.style == Style.Verbatim || options.spoken != DictationLanguage.English ||
            original.length !in 12..3000 || CleanupGuard.literal(original) || "<|" in original || !prefs(context).getBoolean("semantic", false) ||
            !model(context).isFile || !ready) return original
        val terms = options.recognitionHints.filter { it.length in 2..64 && '<' !in it && '\n' !in it }
            .distinct().take(32).joinToString(", ").take(480)
        return runCatching {
            val output = rewrite(model(context).absolutePath.toByteArray(), original.toByteArray(), terms.toByteArray())
                ?.decodeToString(throwOnInvalidSequence = true)?.trim().orEmpty()
            if (CleanupGuard.accept(original, output, terms)) output else original
        }.getOrDefault(original)
    }
}

internal object CleanupGuard {
    private val tokens = Regex("""[\p{L}\p{N}_]+(?:'[\p{L}]+)?""")
    private val critical = Regex("""(?i)\b(?:\w+n't|never|no|not|without|only|maybe|might|probably|unless|except|ctrl|alt|backspace|shift|enter|delete|install|build|deploy|send|push|pull)\b|\d+(?:[.:/-]\d+)*""")
    private val code = Regex("""(?:\x60[^\x60]+\x60|https?://\S+|(?:^|\s)(?:--?|[./~])[\w./-]+|\b\w+_\w+\b|\b[a-z]+[A-Z]\w*\b)""")
    fun literal(text: String) = code.containsMatchIn(text)
    fun accept(before: String, after: String, terms: String): Boolean {
        if (after.length !in before.length * 6 / 10..before.length * 13 / 10 + 8 ||
            after.contains('<') || after.contains('\n') || code.containsMatchIn(before)) return false
        fun criticalWords(s: String) = critical.findAll(s.lowercase().replace('’', '\'')).map { it.value }.toList()
        if (criticalWords(before) != criticalWords(after)) return false
        fun words(s: String) = tokens.findAll(s.lowercase().replace('’', '\'')).map { it.value }.toList()
        val source = words(before)
        val output = words(after)
        // Preserve requested formatting and do not introduce invented turns or repetitions.
        if (after.contains('\uFFFD') || before.contains('\n') || after.count { it == '?' } < before.count { it == '?' }) return false
        if (output.groupingBy { it }.eachCount().any { (key, n) -> n > maxOf(1, source.count { it == key }) }) return false
        if (source.isEmpty() || output.isEmpty()) return false
        if (source.first() in setOf("can","could","would","why","how","what","when","where","should","do","is") &&
            source.first() != output.first()) return false
        val allowed = (source + words(terms)).toSet()
        return output.all { it in allowed } && source.count { it in output } * 10 >= source.size * 6
    }
}
