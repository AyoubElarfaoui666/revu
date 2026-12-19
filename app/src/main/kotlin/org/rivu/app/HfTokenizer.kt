package org.rivu.app

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale

internal data class EncodedSequence(
    val inputIds: LongArray,
    val attentionMask: LongArray,
)

/**
 * Pure-Kotlin streaming loader and encoder for Hugging Face `tokenizer.json`.
 *
 * Supports the three exact tokenizer families specified in Rivu V2 Section 10:
 *  1. WordPiece + BertNormalizer + BertPreTokenizer (`hotchpotch/bekko-static-embedding-v1`)
 *  2. Unigram (SentencePiece) + Precompiled(NFKC) + WhitespaceSplit + Metaspace (`cross-encoder/mmarco-mMiniLMv2-L12-H384-v1`)
 *  3. BPE (byte_fallback) + Replace(" "->"▁") + Metaspace (`Horizon-Labs/multilingual-reranker-small`)
 *
 * Streams JSON directly into compact maps/arrays without building a DOM tree, keeping
 * peak RAM low even on 34 MB BPE tokenizers.
 */
internal class HfTokenizer private constructor(
    private val modelType: ModelType,
    private val normalizer: NormalizerSpec,
    private val preTokenizer: PreTokenizerSpec,
    private val singleSpec: PostSpec,
    private val pairSpec: PostSpec,
    private val defaultMaxLen: Int,
    private val defaultTruncateOnlySecond: Boolean,
    private val unkId: Int,
    private val wpPrefix: String,
    private val wpMaxCharsPerWord: Int,
    private val wpVocab: HashMap<String, Int>,
    private val uniVocab: HashMap<String, Int>,
    private val uniScores: FloatArray,
    private val uniMaxPieceLen: Int,
    private val uniMinScore: Float,
    private val bpeVocab: HashMap<String, Int>,
    private val bpeMergeRanks: HashMap<String, Int>,
    private val bpeByteFallback: Boolean,
    private val bpeFuseUnk: Boolean,
) {
    private enum class ModelType { WORDPIECE, UNIGRAM, BPE }

    private data class NormalizerSpec(
        val type: String = "",
        val lowercase: Boolean = false,
        val stripAccents: Boolean = false,
        val cleanText: Boolean = false,
        val handleChinese: Boolean = false,
        val replaceFrom: String = "",
        val replaceTo: String = "",
    )

    private data class PreTokenizerSpec(
        val type: String = "",
        val whitespaceSplit: Boolean = false,
        val metaspace: Boolean = false,
        val metaspaceChar: Char = '\u2581',
        val metaspacePrependAlways: Boolean = false,
        val metaspaceSplit: Boolean = true,
    )

    private data class PostSpec(
        val prefixIds: IntArray,
        val midIds: IntArray,
        val suffixIds: IntArray,
    )

    fun encodeSingle(text: String, maxLength: Int = defaultMaxLen): EncodedSequence {
        val raw = tokenizeRaw(text)
        val cap = maxLength.coerceAtLeast(8)
        val budget = (cap - singleSpec.prefixIds.size - singleSpec.suffixIds.size).coerceAtLeast(1)
        val trimmed = if (raw.size > budget) raw.subList(0, budget) else raw
        val total = singleSpec.prefixIds.size + trimmed.size + singleSpec.suffixIds.size
        val ids = LongArray(total)
        val mask = LongArray(total) { 1L }
        var p = 0
        for (id in singleSpec.prefixIds) ids[p++] = id.toLong()
        for (id in trimmed) ids[p++] = id.toLong()
        for (id in singleSpec.suffixIds) ids[p++] = id.toLong()
        return EncodedSequence(ids, mask)
    }

    fun encodePair(
        query: String,
        document: String,
        maxLength: Int = defaultMaxLen,
        onlySecond: Boolean = defaultTruncateOnlySecond,
    ): EncodedSequence {
        val a = tokenizeRaw(query).toMutableList()
        val b = tokenizeRaw(document).toMutableList()
        val cap = maxLength.coerceAtLeast(16)
        val specials = pairSpec.prefixIds.size + pairSpec.midIds.size + pairSpec.suffixIds.size
        val budget = (cap - specials).coerceAtLeast(2)
        if (onlySecond) {
            val maxA = (budget / 2).coerceAtLeast(1)
            while (a.size > maxA && a.size + b.size > budget) a.removeAt(a.lastIndex)
            while (a.size + b.size > budget && b.isNotEmpty()) b.removeAt(b.lastIndex)
            while (a.size + b.size > budget && a.isNotEmpty()) a.removeAt(a.lastIndex)
        } else {
            // LongestFirst truncation (matches HF tokenizers default)
            while (a.size + b.size > budget) {
                if (a.size > b.size && a.isNotEmpty()) a.removeAt(a.lastIndex)
                else if (b.isNotEmpty()) b.removeAt(b.lastIndex)
                else if (a.isNotEmpty()) a.removeAt(a.lastIndex)
                else break
            }
        }
        val total = specials + a.size + b.size
        val ids = LongArray(total)
        val mask = LongArray(total) { 1L }
        var p = 0
        for (id in pairSpec.prefixIds) ids[p++] = id.toLong()
        for (id in a) ids[p++] = id.toLong()
        for (id in pairSpec.midIds) ids[p++] = id.toLong()
        for (id in b) ids[p++] = id.toLong()
        for (id in pairSpec.suffixIds) ids[p++] = id.toLong()
        return EncodedSequence(ids, mask)
    }

    internal fun tokenizeRaw(text: String): List<Int> {
        if (text.isEmpty()) return emptyList()
        val norm = applyNormalizer(text)
        if (norm.isEmpty()) return emptyList()
        val pieces = applyPreTokenizer(norm)
        if (pieces.isEmpty()) return emptyList()
        val out = ArrayList<Int>(pieces.size * 2)
        when (modelType) {
            ModelType.WORDPIECE -> for (piece in pieces) encodeWordPiece(piece, out)
            ModelType.UNIGRAM -> for (piece in pieces) encodeUnigram(piece, out)
            ModelType.BPE -> for (piece in pieces) encodeBpe(piece, out)
        }
        return out
    }

    private fun applyNormalizer(text: String): String {
        return when (normalizer.type) {
            "BertNormalizer" -> {
                val sb = StringBuilder(text.length + 16)
                var i = 0
                while (i < text.length) {
                    val cp = text.codePointAt(i)
                    i += Character.charCount(cp)
                    if (normalizer.cleanText) {
                        if (cp == 0 || cp == 0xFFFD) continue
                        if (cp == '\t'.code || cp == '\n'.code || cp == '\r'.code) {
                            sb.append(' ')
                            continue
                        }
                        val t = Character.getType(cp)
                        if (t == Character.CONTROL.toInt() || t == Character.FORMAT.toInt()) continue
                    }
                    if (normalizer.handleChinese && isCjk(cp)) {
                        sb.append(' ')
                        sb.appendCodePoint(cp)
                        sb.append(' ')
                    } else {
                        sb.appendCodePoint(cp)
                    }
                }
                var res = sb.toString()
                if (normalizer.stripAccents) {
                    val nfd = Normalizer.normalize(res, Normalizer.Form.NFD)
                    val clean = StringBuilder(nfd.length)
                    for (k in nfd.indices) {
                        val c = nfd[k]
                        if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) clean.append(c)
                    }
                    res = clean.toString()
                }
                if (normalizer.lowercase) res = res.lowercase(Locale.ROOT)
                res
            }
            "Precompiled" -> {
                // SentencePiece XLM-RoBERTa NFKC + whitespace normalization
                val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
                val sb = StringBuilder(nfkc.length)
                var prevSpace = true
                for (c in nfkc) {
                    if (c.isWhitespace() || c == '\u00A0' || c == '\u200B') {
                        if (!prevSpace) {
                            sb.append(' ')
                            prevSpace = true
                        }
                    } else if (c.code != 0 && c.code != 0xFFFD) {
                        sb.append(c)
                        prevSpace = false
                    }
                }
                if (sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
                sb.toString()
            }
            "Replace" -> {
                if (normalizer.replaceFrom.isNotEmpty()) text.replace(normalizer.replaceFrom, normalizer.replaceTo) else text
            }
            else -> text
        }
    }

    private fun applyPreTokenizer(text: String): List<String> {
        if (preTokenizer.type == "BertPreTokenizer") {
            val out = ArrayList<String>(16)
            val cur = StringBuilder()
            fun flush() {
                if (cur.isNotEmpty()) {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
            }
            for (c in text) {
                when {
                    c.isWhitespace() -> flush()
                    isBertPunctuation(c) -> {
                        flush()
                        out.add(c.toString())
                    }
                    else -> cur.append(c)
                }
            }
            flush()
            return out
        }
        if (preTokenizer.whitespaceSplit && preTokenizer.metaspace) {
            val rep = preTokenizer.metaspaceChar
            val out = ArrayList<String>(16)
            var start = -1
            for (i in 0..text.length) {
                val ws = i == text.length || text[i].isWhitespace()
                if (ws) {
                    if (start >= 0) {
                        out.add(rep + text.substring(start, i))
                        start = -1
                    }
                } else if (start < 0) {
                    start = i
                }
            }
            return out
        }
        if (preTokenizer.metaspace) {
            val rep = preTokenizer.metaspaceChar
            val normalized = text.replace(' ', rep)
            val prefixed = if (preTokenizer.metaspacePrependAlways && normalized.isNotEmpty() && normalized[0] != rep) {
                rep + normalized
            } else normalized
            if (!preTokenizer.metaspaceSplit) return listOf(prefixed)
            val out = ArrayList<String>(16)
            var start = 0
            for (i in 1 until prefixed.length) {
                if (prefixed[i] == rep) {
                    out.add(prefixed.substring(start, i))
                    start = i
                }
            }
            if (start < prefixed.length) out.add(prefixed.substring(start))
            return out
        }
        return text.split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    private fun encodeWordPiece(word: String, out: MutableList<Int>) {
        if (word.length > wpMaxCharsPerWord) {
            out.add(unkId)
            return
        }
        val sub = ArrayList<Int>(4)
        var start = 0
        val n = word.length
        while (start < n) {
            var end = n
            var found = -1
            while (end > start) {
                val candidate = if (start > 0) wpPrefix + word.substring(start, end) else word.substring(start, end)
                val id = wpVocab[candidate]
                if (id != null) {
                    found = id
                    break
                }
                end--
            }
            if (found < 0) {
                out.add(unkId)
                return
            }
            sub.add(found)
            start = end
        }
        out.addAll(sub)
    }

    private fun encodeUnigram(piece: String, out: MutableList<Int>) {
        val n = piece.length
        if (n == 0) return
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(n + 1) { -1 }
        val tokId = IntArray(n + 1) { unkId }
        best[0] = 0.0
        val unkPenalty = (uniMinScore - 10.0).toDouble()
        for (i in 0 until n) {
            val cur = best[i]
            if (cur == Double.NEGATIVE_INFINITY) continue
            val maxEnd = minOf(n, i + uniMaxPieceLen)
            var matched = false
            for (end in (i + 1)..maxEnd) {
                val id = uniVocab[piece.substring(i, end)] ?: continue
                matched = true
                val cand = cur + uniScores[id]
                if (cand > best[end]) {
                    best[end] = cand
                    prev[end] = i
                    tokId[end] = id
                }
            }
            if (!matched) {
                val step = Character.charCount(piece.codePointAt(i))
                val end = (i + step).coerceAtMost(n)
                val cand = cur + unkPenalty
                if (cand > best[end]) {
                    best[end] = cand
                    prev[end] = i
                    tokId[end] = unkId
                }
            }
        }
        val rev = ArrayList<Int>(8)
        var pos = n
        while (pos > 0) {
            val p = prev[pos]
            if (p < 0) break
            rev.add(tokId[pos])
            pos = p
        }
        var lastWasUnk = false
        for (k in rev.indices.reversed()) {
            val id = rev[k]
            if (id == unkId) {
                if (!lastWasUnk) {
                    out.add(id)
                    lastWasUnk = true
                }
            } else {
                out.add(id)
                lastWasUnk = false
            }
        }
    }

    private fun encodeBpe(piece: String, out: MutableList<Int>) {
        if (piece.isEmpty()) return
        // Fast path: whole piece already in vocab and no merges needed? Wait — in BPE we must follow merge ranks
        // so splitting into characters and applying lowest-rank merges guarantees exact Hugging Face parity!
        val symbols = ArrayList<String>(piece.length)
        var i = 0
        while (i < piece.length) {
            val cp = piece.codePointAt(i)
            val len = Character.charCount(cp)
            symbols.add(piece.substring(i, i + len))
            i += len
        }
        while (symbols.size >= 2) {
            var bestRank = Int.MAX_VALUE
            var bestIdx = -1
            for (k in 0 until symbols.size - 1) {
                val rank = bpeMergeRanks[symbols[k] + "\u0000" + symbols[k + 1]] ?: continue
                if (rank < bestRank) {
                    bestRank = rank
                    bestIdx = k
                }
            }
            if (bestIdx < 0) break
            val left = symbols[bestIdx]
            val right = symbols[bestIdx + 1]
            val merged = left + right
            var j = 0
            while (j < symbols.size - 1) {
                if (symbols[j] == left && symbols[j + 1] == right) {
                    symbols[j] = merged
                    symbols.removeAt(j + 1)
                } else {
                    j++
                }
            }
        }
        var prevUnk = false
        for (sym in symbols) {
            val id = bpeVocab[sym]
            if (id != null) {
                out.add(id)
                prevUnk = false
            } else if (bpeByteFallback) {
                val bytes = sym.toByteArray(StandardCharsets.UTF_8)
                for (b in bytes) {
                    val hexKey = "<0x%02X>".format(Locale.ROOT, b.toInt() and 0xFF)
                    val bid = bpeVocab[hexKey]
                    if (bid != null) {
                        out.add(bid)
                        prevUnk = false
                    } else if (!bpeFuseUnk || !prevUnk) {
                        out.add(unkId)
                        prevUnk = true
                    }
                }
            } else if (!bpeFuseUnk || !prevUnk) {
                out.add(unkId)
                prevUnk = true
            }
        }
    }

    companion object {
        private fun isBertPunctuation(c: Char): Boolean {
            val code = c.code
            if (code in 33..47 || code in 58..64 || code in 91..96 || code in 123..126) return true
            return when (Character.getType(c)) {
                Character.CONNECTOR_PUNCTUATION.toInt(),
                Character.DASH_PUNCTUATION.toInt(),
                Character.START_PUNCTUATION.toInt(),
                Character.END_PUNCTUATION.toInt(),
                Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
                Character.FINAL_QUOTE_PUNCTUATION.toInt(),
                Character.OTHER_PUNCTUATION.toInt() -> true
                else -> false
            }
        }

        private fun isCjk(cp: Int): Boolean =
            cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
                cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF ||
                cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F

        fun load(file: File): HfTokenizer {
            BufferedInputStream(FileInputStream(file), 65536).use { bis ->
                val reader = StreamingJsonReader(InputStreamReader(bis, StandardCharsets.UTF_8))
                return parseRoot(reader)
            }
        }

        private fun parseRoot(r: StreamingJsonReader): HfTokenizer {
            var modelType = ModelType.WORDPIECE
            var normalizer = NormalizerSpec()
            var preTokenizer = PreTokenizerSpec()
            var defaultMaxLen = 512
            var defaultOnlySecond = false
            var unkToken = "[UNK]"
            var unkId = 0
            var wpPrefix = "##"
            var wpMaxChars = 100
            var bpeByteFallback = false
            var bpeFuseUnk = false

            val wpVocab = HashMap<String, Int>()
            val uniVocab = HashMap<String, Int>()
            val uniScoresList = ArrayList<Float>()
            var uniMaxPieceLen = 1
            var uniMinScore = 0f
            val bpeVocab = HashMap<String, Int>()
            val bpeMergeRanks = HashMap<String, Int>()

            val specialMap = HashMap<String, Int>()
            var singleTokens = emptyList<String>()
            var pairTokens = emptyList<String>()

            r.expectObjectStart()
            while (r.hasMoreInObject()) {
                when (r.readKey()) {
                    "truncation" -> {
                        if (r.peekNull()) {
                            r.readNull()
                        } else {
                            r.expectObjectStart()
                            while (r.hasMoreInObject()) {
                                when (r.readKey()) {
                                    "max_length" -> defaultMaxLen = r.readLong().toInt().coerceIn(16, 512)
                                    "strategy" -> defaultOnlySecond = (r.readString() == "OnlySecond")
                                    else -> r.skipValue()
                                }
                            }
                            r.expectObjectEnd()
                        }
                    }
                    "normalizer" -> {
                        if (r.peekNull()) {
                            r.readNull()
                        } else {
                            normalizer = parseNormalizer(r)
                        }
                    }
                    "pre_tokenizer" -> {
                        if (r.peekNull()) {
                            r.readNull()
                        } else {
                            preTokenizer = parsePreTokenizer(r)
                        }
                    }
                    "post_processor" -> {
                        if (r.peekNull()) {
                            r.readNull()
                        } else {
                            r.expectObjectStart()
                            while (r.hasMoreInObject()) {
                                when (r.readKey()) {
                                    "single" -> singleTokens = parseTemplateSeq(r)
                                    "pair" -> pairTokens = parseTemplateSeq(r)
                                    "special_tokens" -> {
                                        r.expectObjectStart()
                                        while (r.hasMoreInObject()) {
                                            val k = r.readKey()
                                            var firstId = -1
                                            r.expectObjectStart()
                                            while (r.hasMoreInObject()) {
                                                if (r.readKey() == "ids") {
                                                    r.expectArrayStart()
                                                    while (r.hasMoreInArray()) {
                                                        val v = r.readLong().toInt()
                                                        if (firstId < 0) firstId = v
                                                    }
                                                    r.expectArrayEnd()
                                                } else r.skipValue()
                                            }
                                            r.expectObjectEnd()
                                            if (firstId >= 0) specialMap[k] = firstId
                                        }
                                        r.expectObjectEnd()
                                    }
                                    else -> r.skipValue()
                                }
                            }
                            r.expectObjectEnd()
                        }
                    }
                    "model" -> {
                        r.expectObjectStart()
                        while (r.hasMoreInObject()) {
                            when (r.readKey()) {
                                "type" -> {
                                    modelType = when (r.readString()) {
                                        "WordPiece" -> ModelType.WORDPIECE
                                        "Unigram" -> ModelType.UNIGRAM
                                        "BPE" -> ModelType.BPE
                                        else -> error("Unsupported tokenizer model type")
                                    }
                                }
                                "unk_token" -> if (r.peekNull()) r.readNull() else unkToken = r.readString()
                                "unk_id" -> if (r.peekNull()) r.readNull() else unkId = r.readLong().toInt()
                                "continuing_subword_prefix" -> if (r.peekNull()) r.readNull() else wpPrefix = r.readString()
                                "max_input_chars_per_word" -> if (r.peekNull()) r.readNull() else wpMaxChars = r.readLong().toInt()
                                "byte_fallback" -> if (r.peekNull()) r.readNull() else bpeByteFallback = r.readBoolean()
                                "fuse_unk" -> if (r.peekNull()) r.readNull() else bpeFuseUnk = r.readBoolean()
                                "vocab" -> {
                                    if (r.peekChar() == '[') {
                                        // Unigram vocab: [[piece, score], ...]
                                        r.expectArrayStart()
                                        var idx = 0
                                        while (r.hasMoreInArray()) {
                                            r.expectArrayStart()
                                            val piece = r.readString()
                                            check(r.hasMoreInArray()) { "Missing Unigram score" }
                                            val score = r.readDouble().toFloat()
                                            while (r.hasMoreInArray()) r.skipValue()
                                            r.expectArrayEnd()
                                            uniVocab[piece] = idx
                                            uniScoresList.add(score)
                                            if (piece.length > uniMaxPieceLen) uniMaxPieceLen = piece.length
                                            if (idx == 0 || score < uniMinScore) uniMinScore = score
                                            idx++
                                        }
                                        r.expectArrayEnd()
                                    } else {
                                        // WordPiece or BPE vocab: {piece: id, ...}
                                        val target = if (modelType == ModelType.BPE) bpeVocab else wpVocab
                                        r.expectObjectStart()
                                        while (r.hasMoreInObject()) {
                                            val k = r.readKey()
                                            val v = r.readLong().toInt()
                                            target[k] = v
                                        }
                                        r.expectObjectEnd()
                                    }
                                }
                                "merges" -> {
                                    if (r.peekNull()) {
                                        r.readNull()
                                    } else {
                                        r.expectArrayStart()
                                        var rank = 0
                                        while (r.hasMoreInArray()) {
                                            if (r.peekChar() == '[') {
                                                r.expectArrayStart()
                                                val a = r.readString()
                                                check(r.hasMoreInArray()) { "Missing BPE merge partner" }
                                                val b = r.readString()
                                                while (r.hasMoreInArray()) r.skipValue()
                                                r.expectArrayEnd()
                                                bpeMergeRanks[a + "\u0000" + b] = rank++
                                            } else {
                                                val line = r.readString()
                                                val sp = line.indexOf(' ')
                                                if (sp > 0) {
                                                    bpeMergeRanks[line.substring(0, sp) + "\u0000" + line.substring(sp + 1)] = rank++
                                                }
                                            }
                                        }
                                        r.expectArrayEnd()
                                    }
                                }
                                else -> r.skipValue()
                            }
                        }
                        r.expectObjectEnd()
                    }
                    else -> r.skipValue()
                }
            }
            r.expectObjectEnd()

            // If vocab was parsed before "type" appeared in JSON (defensive):
            if (modelType == ModelType.BPE && bpeVocab.isEmpty() && wpVocab.isNotEmpty()) {
                bpeVocab.putAll(wpVocab)
                wpVocab.clear()
            } else if (modelType == ModelType.WORDPIECE && wpVocab.isEmpty() && bpeVocab.isNotEmpty()) {
                wpVocab.putAll(bpeVocab)
                bpeVocab.clear()
            }

            if (modelType == ModelType.WORDPIECE) {
                unkId = wpVocab[unkToken] ?: unkId
            } else if (modelType == ModelType.BPE) {
                unkId = bpeVocab[unkToken] ?: unkId
            }

            val singleSpec = buildPostSpec(singleTokens, specialMap)
            val pairSpec = buildPostSpec(pairTokens, specialMap)
            val uniScores = FloatArray(uniScoresList.size) { uniScoresList[it] }

            return HfTokenizer(
                modelType = modelType,
                normalizer = normalizer,
                preTokenizer = preTokenizer,
                singleSpec = singleSpec,
                pairSpec = pairSpec,
                defaultMaxLen = defaultMaxLen,
                defaultTruncateOnlySecond = defaultOnlySecond,
                unkId = unkId,
                wpPrefix = wpPrefix,
                wpMaxCharsPerWord = wpMaxChars,
                wpVocab = wpVocab,
                uniVocab = uniVocab,
                uniScores = uniScores,
                uniMaxPieceLen = uniMaxPieceLen,
                uniMinScore = uniMinScore,
                bpeVocab = bpeVocab,
                bpeMergeRanks = bpeMergeRanks,
                bpeByteFallback = bpeByteFallback,
                bpeFuseUnk = bpeFuseUnk,
            )
        }

        private fun parseNormalizer(r: StreamingJsonReader): NormalizerSpec {
            var type = ""
            var lowercase = false
            var stripAccents = false
            var cleanText = false
            var handleChinese = false
            var replaceFrom = ""
            var replaceTo = ""
            r.expectObjectStart()
            while (r.hasMoreInObject()) {
                when (r.readKey()) {
                    "type" -> type = r.readString()
                    "lowercase" -> lowercase = r.readBoolean()
                    "strip_accents" -> stripAccents = if (r.peekNull()) { r.readNull(); lowercase } else r.readBoolean()
                    "clean_text" -> cleanText = r.readBoolean()
                    "handle_chinese_chars" -> handleChinese = r.readBoolean()
                    "pattern" -> {
                        r.expectObjectStart()
                        while (r.hasMoreInObject()) {
                            if (r.readKey() == "String") replaceFrom = r.readString() else r.skipValue()
                        }
                        r.expectObjectEnd()
                    }
                    "content" -> replaceTo = r.readString()
                    else -> r.skipValue()
                }
            }
            r.expectObjectEnd()
            return NormalizerSpec(type, lowercase, stripAccents, cleanText, handleChinese, replaceFrom, replaceTo)
        }

        private fun parsePreTokenizer(r: StreamingJsonReader): PreTokenizerSpec {
            var type = ""
            var whitespaceSplit = false
            var metaspace = false
            var metaspaceChar = '\u2581'
            var prependAlways = false
            var split = true
            r.expectObjectStart()
            while (r.hasMoreInObject()) {
                when (r.readKey()) {
                    "type" -> {
                        type = r.readString()
                        if (type == "WhitespaceSplit") whitespaceSplit = true
                        if (type == "Metaspace") metaspace = true
                    }
                    "replacement" -> r.readString().firstOrNull()?.let { metaspaceChar = it }
                    "add_prefix_space" -> if (r.readBoolean()) prependAlways = true
                    "prepend_scheme" -> prependAlways = (r.readString() != "never")
                    "split" -> split = r.readBoolean()
                    "pretokenizers" -> {
                        r.expectArrayStart()
                        while (r.hasMoreInArray()) {
                            val sub = parsePreTokenizer(r)
                            if (sub.whitespaceSplit) whitespaceSplit = true
                            if (sub.metaspace) {
                                metaspace = true
                                metaspaceChar = sub.metaspaceChar
                                prependAlways = prependAlways || sub.metaspacePrependAlways
                                split = sub.metaspaceSplit
                            }
                        }
                        r.expectArrayEnd()
                    }
                    else -> r.skipValue()
                }
            }
            r.expectObjectEnd()
            return PreTokenizerSpec(type, whitespaceSplit, metaspace, metaspaceChar, prependAlways, split)
        }

        private fun parseTemplateSeq(r: StreamingJsonReader): List<String> {
            val out = ArrayList<String>()
            r.expectArrayStart()
            while (r.hasMoreInArray()) {
                r.expectObjectStart()
                while (r.hasMoreInObject()) {
                    when (r.readKey()) {
                        "SpecialToken" -> {
                            var id = ""
                            r.expectObjectStart()
                            while (r.hasMoreInObject()) {
                                if (r.readKey() == "id") id = r.readString() else r.skipValue()
                            }
                            r.expectObjectEnd()
                            if (id.isNotEmpty()) out.add("S:$id")
                        }
                        "Sequence" -> {
                            var id = "A"
                            r.expectObjectStart()
                            while (r.hasMoreInObject()) {
                                if (r.readKey() == "id") id = r.readString() else r.skipValue()
                            }
                            r.expectObjectEnd()
                            out.add("Q:$id")
                        }
                        else -> r.skipValue()
                    }
                }
                r.expectObjectEnd()
            }
            r.expectArrayEnd()
            return out
        }

        private fun buildPostSpec(tokens: List<String>, specialMap: Map<String, Int>): PostSpec {
            val pre = ArrayList<Int>()
            val mid = ArrayList<Int>()
            val suf = ArrayList<Int>()
            var stage = 0 // 0=before A, 1=after A before B, 2=after B
            val hasB = "Q:B" in tokens
            for (t in tokens) {
                when {
                    t == "Q:A" -> stage = 1
                    t == "Q:B" -> stage = 2
                    t.startsWith("S:") -> {
                        val id = specialMap[t.substring(2)] ?: continue
                        when {
                            stage == 0 -> pre.add(id)
                            stage == 1 && hasB -> mid.add(id)
                            else -> suf.add(id)
                        }
                    }
                }
            }
            return PostSpec(pre.toIntArray(), mid.toIntArray(), suf.toIntArray())
        }
    }
}

/** Zero-dependency low-memory pull JSON reader (works on both JVM unit tests and Android). */
private class StreamingJsonReader(private val reader: Reader) {
    private val buf = CharArray(32768)
    private var pos = 0
    private var len = 0
    private val sb = StringBuilder(256)

    private fun fill(): Boolean {
        val n = reader.read(buf, 0, buf.size)
        if (n <= 0) {
            pos = 0
            len = 0
            return false
        }
        pos = 0
        len = n
        return true
    }

    private fun nextChar(): Int {
        if (pos >= len && !fill()) return -1
        return buf[pos++].code
    }

    private fun peekRaw(): Int {
        if (pos >= len && !fill()) return -1
        return buf[pos].code
    }

    private fun skipWs() {
        while (true) {
            val c = peekRaw()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) pos++ else return
        }
    }

    fun peekChar(): Char {
        skipWs()
        val c = peekRaw()
        return if (c < 0) '\u0000' else c.toChar()
    }

    fun peekNull(): Boolean = peekChar() == 'n'

    fun readNull() {
        skipWs()
        repeat(4) { nextChar() }
    }

    fun expectObjectStart() {
        skipWs()
        check(nextChar() == '{'.code) { "Expected '{'" }
    }

    fun expectObjectEnd() {
        skipWs()
        check(nextChar() == '}'.code) { "Expected '}'" }
    }

    fun hasMoreInObject(): Boolean {
        skipWs()
        val c = peekRaw()
        if (c == '}'.code || c < 0) return false
        if (c == ','.code) {
            pos++
            skipWs()
        }
        return peekRaw() != '}'.code
    }

    fun expectArrayStart() {
        skipWs()
        check(nextChar() == '['.code) { "Expected '['" }
    }

    fun expectArrayEnd() {
        skipWs()
        check(nextChar() == ']'.code) { "Expected ']'" }
    }

    fun hasMoreInArray(): Boolean {
        skipWs()
        val c = peekRaw()
        if (c == ']'.code || c < 0) return false
        if (c == ','.code) {
            pos++
            skipWs()
        }
        return peekRaw() != ']'.code
    }

    fun readKey(): String {
        val k = readString()
        skipWs()
        check(nextChar() == ':'.code) { "Expected ':' after key $k" }
        return k
    }

    fun readString(): String {
        skipWs()
        check(nextChar() == '"'.code) { "Expected '\"'" }
        sb.setLength(0)
        while (true) {
            val c = nextChar()
            if (c < 0) error("Unterminated string")
            if (c == '"'.code) return sb.toString()
            if (c == '\\'.code) {
                when (val esc = nextChar()) {
                    '"'.code -> sb.append('"')
                    '\\'.code -> sb.append('\\')
                    '/'.code -> sb.append('/')
                    'b'.code -> sb.append('\b')
                    'f'.code -> sb.append('\u000C')
                    'n'.code -> sb.append('\n')
                    'r'.code -> sb.append('\r')
                    't'.code -> sb.append('\t')
                    'u'.code -> {
                        var hex = 0
                        repeat(4) {
                            val h = nextChar()
                            val d = when (h) {
                                in '0'.code..'9'.code -> h - '0'.code
                                in 'a'.code..'f'.code -> h - 'a'.code + 10
                                in 'A'.code..'F'.code -> h - 'A'.code + 10
                                else -> error("Bad unicode escape")
                            }
                            hex = (hex shl 4) or d
                        }
                        sb.append(hex.toChar())
                    }
                    else -> sb.append(esc.toChar())
                }
            } else {
                sb.append(c.toChar())
            }
        }
    }

    private fun readToken(): String {
        skipWs()
        sb.setLength(0)
        while (true) {
            val c = peekRaw()
            if (c < 0 || c == ','.code || c == '}'.code || c == ']'.code || c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) break
            sb.append(c.toChar())
            pos++
        }
        return sb.toString()
    }

    fun readLong(): Long = readToken().toLong()
    fun readDouble(): Double = readToken().toDouble()
    fun readBoolean(): Boolean = readToken() == "true"

    fun skipValue() {
        when (peekChar()) {
            '"' -> readString()
            '{' -> {
                expectObjectStart()
                while (hasMoreInObject()) {
                    readKey()
                    skipValue()
                }
                expectObjectEnd()
            }
            '[' -> {
                expectArrayStart()
                while (hasMoreInArray()) skipValue()
                expectArrayEnd()
            }
            else -> readToken()
        }
    }
}
