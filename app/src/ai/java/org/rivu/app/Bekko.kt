package org.rivu.app

import java.io.File

internal val AI_SUPPORTED by lazy { runCatching { System.loadLibrary("bekko") }.isSuccess }

internal fun openBekko(file: File): Encoder {
    check(AI_SUPPORTED)
    return Bekko(file)
}

/** Text-only GGUF JNI wrapper (ModernBERT, Gemma-Embedding Harrier, Qwen3 RANK reranker). Zero image/vision paths. */
private class Bekko(file: File) : Encoder {
    private external fun open(path: ByteArray): Long
    private external fun vector(handle: Long, text: ByteArray): FloatArray?
    private external fun release(handle: Long)
    private var handle = open(file.absolutePath.toByteArray()).also { check(it != 0L) }

    @Synchronized override fun encode(text: List<String>): List<FloatArray> {
        check(handle != 0L)
        return text.map { checkNotNull(vector(handle, it.toByteArray())) }
    }

    @Synchronized override fun close() {
        if (handle != 0L) release(handle)
        handle = 0L
    }
}
