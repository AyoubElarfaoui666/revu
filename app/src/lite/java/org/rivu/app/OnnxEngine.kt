package org.rivu.app

import java.io.File

internal const val ONNX_SUPPORTED = false

internal fun openOnnxEncoder(modelFile: File, tokenizerFile: File): Encoder = error("Lite build")

internal fun openOnnxReranker(modelFile: File, tokenizerFile: File, maxLength: Int = 384): PairReranker = error("Lite build")
