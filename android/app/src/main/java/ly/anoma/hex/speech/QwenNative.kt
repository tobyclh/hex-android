package ly.anoma.hex.speech

internal object QwenNative {
    external fun prepare(path: ByteArray): Boolean
    external fun countTokens(text: ByteArray): Int
    external fun decode(audio: ShortArray, hints: ByteArray, job: Long): ByteArray?
    external fun stages(): String?
    external fun abort(job: Long)
    external fun endRecording(job: Long)
    external fun release()
}
