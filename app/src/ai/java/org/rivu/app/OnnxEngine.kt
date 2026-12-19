package org.rivu.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.sqrt

internal val ONNX_SUPPORTED: Boolean by lazy {
    runCatching { OrtEnvironment.getEnvironment() != null }.getOrDefault(false)
}

internal fun openOnnxEncoder(modelFile: File, tokenizerFile: File): Encoder {
    check(ONNX_SUPPORTED) { "ONNX Runtime unavailable" }
    return OnnxStaticEncoder(modelFile, tokenizerFile)
}

internal fun openOnnxReranker(modelFile: File, tokenizerFile: File, maxLength: Int = 384): PairReranker {
    check(ONNX_SUPPORTED) { "ONNX Runtime unavailable" }
    return OnnxCrossEncoder(modelFile, tokenizerFile, maxLength)
}

private fun newSession(env: OrtEnvironment, modelFile: File): OrtSession {
    val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(2)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    return opts.use { env.createSession(modelFile.absolutePath, it) }
}

/**
 * Text-only ONNX static embedding encoder (`hotchpotch/bekko-static-embedding-v1` INT8 128D).
 * Inputs: `input_ids`, `attention_mask` (INT64 `[1, seq]`).
 * Output: `sentence_embedding` (FLOAT `[1, 128]`), L2-normalized once.
 */
private class OnnxStaticEncoder(modelFile: File, tokenizerFile: File) : Encoder {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = HfTokenizer.load(tokenizerFile)
    private var session: OrtSession? = newSession(env, modelFile)

    @Synchronized override fun encode(text: List<String>): List<FloatArray> {
        val s = checkNotNull(session) { "ONNX encoder closed" }
        val inputNames = s.inputNames
        return text.map { raw ->
            val enc = tokenizer.encodeSingle(raw, maxLength = 512)
            val seqLen = enc.inputIds.size.toLong()
            val shape = longArrayOf(1L, seqLen)
            val idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.inputIds), shape)
            val maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.attentionMask), shape)
            val typeTensor = if ("token_type_ids" in inputNames) {
                OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(enc.inputIds.size)), shape)
            } else null
            try {
                val feeds = LinkedHashMap<String, OnnxTensor>(3)
                feeds["input_ids"] = idsTensor
                if ("attention_mask" in inputNames) feeds["attention_mask"] = maskTensor
                if (typeTensor != null) feeds["token_type_ids"] = typeTensor
                s.run(feeds).use { result ->
                    val rawOut = extractFloatVector(result[0].value)
                    check(rawOut.isNotEmpty() && rawOut.size <= 4096) { "Invalid embedding shape" }
                    var sumSq = 0.0
                    for (v in rawOut) {
                        check(v.isFinite()) { "Non-finite embedding" }
                        sumSq += v.toDouble() * v.toDouble()
                    }
                    check(sumSq > 0.0 && sumSq.isFinite()) { "Zero norm embedding" }
                    val inv = (1.0 / sqrt(sumSq)).toFloat()
                    FloatArray(rawOut.size) { i -> rawOut[i] * inv }
                }
            } finally {
                idsTensor.close()
                maskTensor.close()
                typeTensor?.close()
            }
        }
    }

    @Synchronized override fun close() {
        runCatching { session?.close() }
        session = null
    }
}

/**
 * Text-only ONNX cross-encoder reranker (`mMARCO MiniLMv2 ARM64 INT8` and `Horizon multilingual-reranker-small`).
 * Feeds joint `(query, document)` pairs with each model's own tokenizer & post-processor,
 * reads the relevance logit, and applies sigmoid to produce a `[0, 1]` score.
 */
private class OnnxCrossEncoder(
    modelFile: File,
    tokenizerFile: File,
    private val maxLength: Int,
) : PairReranker {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = HfTokenizer.load(tokenizerFile)
    private var session: OrtSession? = newSession(env, modelFile)

    @Synchronized override fun score(query: String, document: String): Double {
        val s = checkNotNull(session) { "ONNX reranker closed" }
        val inputNames = s.inputNames
        val enc = tokenizer.encodePair(query, document, maxLength = maxLength)
        val seqLen = enc.inputIds.size.toLong()
        val shape = longArrayOf(1L, seqLen)
        val idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.inputIds), shape)
        val maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.attentionMask), shape)
        val typeTensor = if ("token_type_ids" in inputNames) {
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(enc.inputIds.size)), shape)
        } else null
        try {
            val feeds = LinkedHashMap<String, OnnxTensor>(3)
            feeds["input_ids"] = idsTensor
            if ("attention_mask" in inputNames) feeds["attention_mask"] = maskTensor
            if (typeTensor != null) feeds["token_type_ids"] = typeTensor
            s.run(feeds).use { result ->
                val logits = extractFloatVector(result[0].value)
                check(logits.isNotEmpty()) { "Empty reranker output" }
                val logit = logits[0].toDouble()
                check(logit.isFinite()) { "Non-finite reranker logit" }
                val prob = 1.0 / (1.0 + exp(-logit.coerceIn(-40.0, 40.0)))
                check(prob.isFinite() && prob in 0.0..1.0) { "Invalid reranker score" }
                return prob
            }
        } finally {
            idsTensor.close()
            maskTensor.close()
            typeTensor?.close()
        }
    }

    @Synchronized override fun close() {
        runCatching { session?.close() }
        session = null
    }
}

private fun extractFloatVector(value: Any?): FloatArray = when (value) {
    is FloatArray -> value
    is Array<*> -> when (val first = value.firstOrNull()) {
        is FloatArray -> first
        is Array<*> -> (first.firstOrNull() as? FloatArray) ?: error("Unexpected 3D ONNX output")
        else -> error("Unexpected ONNX output array element: ${first?.javaClass}")
    }
    else -> error("Unexpected ONNX output type: ${value?.javaClass}")
}
