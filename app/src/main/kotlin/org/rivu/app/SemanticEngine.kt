package org.rivu.app

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

/** Text-only embedding encoder contract. Zero image/thumbnail/audio methods. */
internal interface Encoder : AutoCloseable {
    fun encode(text: List<String>): List<FloatArray>
}

/** Text-only cross-encoder / neural reranker contract scoring `(query, document)` pairs into `[0, 1]`. */
internal interface PairReranker : AutoCloseable {
    fun score(query: String, document: String): Double
}

internal data class StageTelemetry(
    val mode: ModeId,
    val destination: DestinationId,
    val encoderAsset: String,
    val rerankerAsset: String,
    val encodedCount: Int,
    val shortlistSize: Int,
    val rerankedPairs: Int,
    val positionChanges: Int,
    val imageBytesSeen: Long = 0L,
    val encoderLoadMs: Double = 0.0,
    val encoderRunMs: Double = 0.0,
    val rerankerLoadMs: Double = 0.0,
    val rerankerRunMs: Double = 0.0,
    val rerankSkippedReason: String = "",
    val stage1Order: List<String> = emptyList(),
    val stage2Order: List<String> = emptyList(),
)

internal fun dot(x: FloatArray, y: FloatArray): Double {
    require(x.size == y.size && x.isNotEmpty())
    var sum = 0.0
    for (i in x.indices) sum += x[i] * y[i]
    return sum
}

internal fun sanitizeModelText(s: String, maxChars: Int): String = s
    .replace("<|", "< |")
    .replace("|>", "| >")
    .replace("\r", " ")
    .replace("\n", " ")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(maxChars)

internal fun harrierQueryPrompt(query: String, isMusic: Boolean = false): String {
    val task = if (isMusic) {
        "Given a listener's music taste, retrieve matching songs and performances"
    } else {
        "Given a viewer's interests, retrieve relevant videos"
    }
    return "Instruct: $task\nQuery: ${sanitizeModelText(query, 160)}"
}

internal fun rerankPrompt(query: String, document: String, isMusic: Boolean = false): String {
    val instruct = if (isMusic) {
        "Given a listener's music taste, retrieve matching songs and performances"
    } else {
        "Given a viewer's interests, retrieve relevant videos"
    }
    return "<|im_start|>system\nJudge whether the Document meets the requirements based on the Query and the Instruct provided. Note that the answer can only be \"yes\" or \"no\".<|im_end|>\n" +
        "<|im_start|>user\n<Instruct>: $instruct\n<Query>: " + sanitizeModelText(query, 160) +
        "\n<Document>: " + sanitizeModelText(document, 220) + "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
}

/** Wraps a GGUF `LLAMA_POOLING_TYPE_RANK` session (Qwen3-Reranker Q4_K_M / Q6_K) as a [PairReranker]. */
internal class GgufQwenReranker(
    private val encoder: Encoder,
    private val isMusic: Boolean = false,
) : PairReranker {
    override fun score(query: String, document: String): Double {
        val prompt = rerankPrompt(query, document, isMusic)
        val out = encoder.encode(listOf(prompt)).single()
        check(out.size == 1 && out[0].isFinite() && out[0] in 0f..1f) { "Invalid Qwen3 reranker output" }
        return out[0].toDouble()
    }

    override fun close() = encoder.close()
}

/** Disk-backed bounded cache keyed by canonical ID, content hash, model+tokenizer SHA, dimension, and preprocessing version. */
internal class VectorDiskCache(private val root: File, private val maxEntries: Int = 1200) {
    private val sha256 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    private fun hash(input: String): String {
        val d = sha256.get()!!
        d.reset()
        return d.digest(input.toByteArray()).hex()
    }

    private fun file(key: String) = File(root, "${hash(key)}.vec")

    fun getVector(modelKey: String, key: String): FloatArray? = runCatching {
        val f = file("v|$PREPROCESS_VERSION|$modelKey|$key")
        if (!f.isFile || f.length() < 8 || f.length() > 65536) return null
        val bytes = f.readBytes()
        if (bytes.size % 4 != 0) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(bytes.size / 4) { buf.float }
        if (out.isEmpty() || out.any { !it.isFinite() }) return null
        f.setLastModified(System.currentTimeMillis())
        out
    }.getOrNull()

    fun putVector(modelKey: String, key: String, vector: FloatArray) = runCatching {
        root.mkdirs()
        val f = file("v|$PREPROCESS_VERSION|$modelKey|$key")
        val tmp = File(root, "${f.name}.tmp")
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in vector) buf.putFloat(x)
        tmp.writeBytes(buf.array())
        if (!tmp.renameTo(f)) tmp.delete()
    }

    fun getScore(modelKey: String, profileVersion: Long, task: String, key: String): Double? = runCatching {
        val f = file("s|$PREPROCESS_VERSION|$modelKey|$profileVersion|$task|$key")
        if (!f.isFile || f.length() != 8L) return null
        val value = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).double
        if (!value.isFinite()) return null
        f.setLastModified(System.currentTimeMillis())
        value
    }.getOrNull()

    fun putScore(modelKey: String, profileVersion: Long, task: String, key: String, score: Double) = runCatching {
        if (!score.isFinite()) return@runCatching
        root.mkdirs()
        val f = file("s|$PREPROCESS_VERSION|$modelKey|$profileVersion|$task|$key")
        val tmp = File(root, "${f.name}.tmp")
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(score)
        tmp.writeBytes(buf.array())
        if (!tmp.renameTo(f)) tmp.delete()
    }

    fun prune(maxAgeMs: Long = 7 * 24 * HOUR): Long {
        val now = System.currentTimeMillis()
        val files = root.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var kept = 0
        var used = 0L
        for (f in files) {
            if (f.name.endsWith(".tmp") || now - f.lastModified() > maxAgeMs || kept >= maxEntries) {
                f.delete()
            } else {
                kept++
                used += maxOf(4096L, f.length())
            }
        }
        return used
    }

    fun sizeBytes(): Long = root.listFiles().orEmpty().sumOf { maxOf(4096L, it.length()) }
    fun clear() { root.deleteRecursively() }
}

/**
 * Text-only two-stage local AI engine (Sections 7 & 10):
 *   Stage 1: Mode-specific text embedding encoder (Bekko Static / Bekko A8M / Bekko A25M / Harrier 270M)
 *            -> persist validated vectors -> release encoder session.
 *   Stage 2: Mode-specific dedicated neural reranker (mMARCO MiniLM / Horizon Small / Qwen3 Q4_K_M / Qwen3 Q6_K)
 *            -> score shortlisted `(interest, candidate)` pairs -> release session in background.
 *
 * Strictly one native session at a time; never loads encoder and reranker together; zero image/thumbnail inputs.
 */
/** Pure-Kotlin bounded LRU cache usable on both Android and pure JVM unit tests. */
internal class BoundedLru<K, V>(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<K, V>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxEntries
    }
    @Synchronized fun get(key: K): V? = map[key]
    @Synchronized fun put(key: K, value: V) { map[key] = value }
    @Synchronized fun evictAll() { map.clear() }
}

private fun defaultConstrained(app: Context, mode: ModeId, alreadyLoaded: Boolean): Boolean {
    val power = app.getSystemService(PowerManager::class.java) ?: return false
    val am = app.getSystemService(ActivityManager::class.java) ?: return false
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    val minMb = if (alreadyLoaded) 180 else mode.minMemoryMb()
    return info.lowMemory || info.availMem < minMb * 1_000_000L || power.isPowerSaveMode ||
        (Build.VERSION.SDK_INT >= 29 && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
}

internal class SemanticEngine(
    private val app: Context?,
    private val files: ModelFiles?,
    private val ggufEncoderFactory: (File) -> Encoder = ::openBekko,
    private val onnxEncoderFactory: (File, File) -> Encoder = ::openOnnxEncoder,
    private val onnxRerankerFactory: (File, File, Int) -> PairReranker = ::openOnnxReranker,
    private val cacheRoot: File = File(checkNotNull(app).cacheDir, "embeddings-v2-$PREPROCESS_VERSION"),
    private val isConstrained: (ModeId, Boolean) -> Boolean = { mode, loaded ->
        if (app == null) false else defaultConstrained(app, mode, loaded)
    },
    private val isModelReady: (ModeId, Boolean) -> Boolean = { mode, bg ->
        val f = files
        when {
            f == null -> false
            bg -> f.verifyReadySync(mode)
            else -> f.state.value.ready && f.mode == mode
        }
    },
    private val isAbiReady: (ModeId) -> Boolean = { mode -> files?.isAbiSupported(mode) ?: true },
    private val isPlaybackStarting: () -> Boolean = { PlaybackService.starting.value },
    private val assetFile: (Asset) -> File = { it.file(checkNotNull(files).installed) },
) {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val memory = BoundedLru<String, FloatArray>(320)
    private val scoreMemory = BoundedLru<String, Double>(512)
    internal val disk = VectorDiskCache(cacheRoot)
    private var encoderSession: Encoder? = null
    private var encoderKey: String? = null
    private var rerankerSession: PairReranker? = null
    private var rerankerKey: String? = null
    val message = MutableStateFlow("")
    val lastTelemetry = MutableStateFlow<StageTelemetry?>(null)
    @Volatile var active = false

    fun trim() {
        scope.launch {
            releaseAll()
            message.value = "Fallback · model unloaded"
            memory.evictAll()
            scoreMemory.evictAll()
        }
    }

    private fun releaseEncoder() {
        runCatching { encoderSession?.close() }
        encoderSession = null
        encoderKey = null
    }

    private fun releaseReranker() {
        runCatching { rerankerSession?.close() }
        rerankerSession = null
        rerankerKey = null
    }

    private fun releaseAll() {
        releaseEncoder()
        releaseReranker()
    }

    private fun openStage1(mode: ModeId): Pair<Encoder, Double> {
        val encAsset = mode.encoderAsset()
        val tokAsset = mode.encoderTokenizerAsset()
        val key = "${encAsset.sha}|${tokAsset?.sha.orEmpty()}"
        if (encoderKey == key && encoderSession != null) return encoderSession!! to 0.0
        releaseAll() // Never keep encoder & reranker resident simultaneously.
        val t0 = System.nanoTime()
        val created = when (encAsset.backend) {
            RuntimeBackend.ONNX -> {
                val tokFile = assetFile(checkNotNull(tokAsset))
                onnxEncoderFactory(assetFile(encAsset), tokFile)
            }
            RuntimeBackend.LLAMA_CPP -> ggufEncoderFactory(assetFile(encAsset))
            else -> error("Unsupported encoder backend")
        }
        val loadMs = (System.nanoTime() - t0) / 1e6
        encoderSession = created
        encoderKey = key
        return created to loadMs
    }

    private fun openStage2(mode: ModeId, isMusic: Boolean): Pair<PairReranker, Double> {
        val rrAsset = mode.rerankerAsset()
        val tokAsset = mode.rerankerTokenizerAsset()
        val key = "${rrAsset.sha}|${tokAsset?.sha.orEmpty()}|$isMusic"
        if (rerankerKey == key && rerankerSession != null) return rerankerSession!! to 0.0
        releaseAll() // Explicitly unload Stage 1 encoder before loading Stage 2 reranker.
        val t0 = System.nanoTime()
        val created: PairReranker = when (rrAsset.backend) {
            RuntimeBackend.ONNX -> {
                val tokFile = assetFile(checkNotNull(tokAsset))
                onnxRerankerFactory(assetFile(rrAsset), tokFile, 384)
            }
            RuntimeBackend.LLAMA_CPP -> GgufQwenReranker(ggufEncoderFactory(assetFile(rrAsset)), isMusic)
            else -> error("Unsupported reranker backend")
        }
        val loadMs = (System.nanoTime() - t0) / 1e6
        rerankerSession = created
        rerankerKey = key
        return created to loadMs
    }

    suspend fun releaseAndClear(clear: Boolean = false) {
        active = false
        withContext(dispatcher) {
            releaseAll()
            memory.evictAll()
            scoreMemory.evictAll()
            if (clear) {
                disk.clear()
                app?.let {
                    File(it.cacheDir, "embeddings-$REVISION-p2").deleteRecursively()
                    File(it.cacheDir, "embeddings-$REVISION-v1").deleteRecursively()
                }
            }
            message.value = ""
        }
    }

    fun close(clear: Boolean = false) {
        active = false
        scope.launch {
            releaseAll()
            memory.evictAll()
            scoreMemory.evictAll()
            if (clear) {
                disk.clear()
                app?.let {
                    File(it.cacheDir, "embeddings-$REVISION-p2").deleteRecursively()
                    File(it.cacheDir, "embeddings-$REVISION-v1").deleteRecursively()
                }
            }
            message.value = ""
        }
    }

    private fun constrained(mode: ModeId, alreadyLoaded: Boolean = false): Boolean =
        isConstrained(mode, alreadyLoaded)

    private fun buildAnchors(data: LibraryData, route: Route, context: Video?): List<String> {
        val raw = when {
            route.destination == DestinationId.SEARCH -> listOf(route.value)
            context != null -> listOf(context.document())
            route.destination == DestinationId.MUSIC -> {
                val tracks = MusicPolicy.localLibraryTracks(data)
                data.prefs.musicSeeds.take(3) +
                    tracks.take(5).map { "${it.title} ${it.author}".trim() } +
                    data.prefs.boosts.filterKeys { it.startsWith("music:") }.values.toList().takeLast(2)
            }
            route.destination == DestinationId.CUSTOM_FEED -> {
                val feed = data.tabs.find { it.route() == route }
                val primary = listOfNotNull(
                    feed?.topic?.takeIf { it.isNotBlank() }?.let(DiscoveryTopics::expand),
                    feed?.description?.takeIf { it.isNotBlank() },
                )
                primary + data.prefs.topics.take(2) + RecommendationEngine.seeds(data, false).take(2).map { it.title }
            }
            route.destination == DestinationId.PODCASTS -> {
                val subjects = RecommendationEngine.podcastSubjects(data).take(4).map { "${DiscoveryTopics.expand(it)} podcast" }
                val likedTitles = data.liked.take(4).map { it.title }
                subjects + likedTitles + data.prefs.topics.take(2).map { "${DiscoveryTopics.expand(it)} podcast" } + listOf("podcast full episode")
            }
            route.destination == DestinationId.LIVE -> {
                data.prefs.topics.take(3) +
                    data.subscriptions.take(3).map { it.name } +
                    RecommendationEngine.seeds(data, false).take(2).map { it.title }
            }
            else -> {
                data.prefs.topics.take(3) +
                    data.prefs.boosts.filterKeys { it.startsWith("${route.destination == DestinationId.SHORTS}:") }.values.toList().takeLast(2) +
                    RecommendationEngine.seeds(data, route.destination == DestinationId.SHORTS).take(4).map { it.title } +
                    data.searches.take(2)
            }
        }
        return raw.map { sanitizeModelText(it, 120) }.filter { it.isNotEmpty() }.distinct().take(8)
    }

    /** One immutable model installation check per discovery run. The engine still
     * checks cancellation, privacy, ABI and device limits before every inference. */
    inner class BackgroundBatch(private val mode: ModeId) {
        private val verified by lazy { isModelReady(mode, true) }
        fun readyFor(target: ModeId) = mode == target && verified
    }

    suspend fun prepare(
        data: LibraryData,
        route: Route,
        context: Video?,
        videos: List<Video>,
        background: Boolean = false,
        charging: Boolean = true,
        maxRerankOverride: Int? = null,
        skipRerankForAblation: Boolean = false,
        batch: BackgroundBatch? = null,
    ): Semantics? = withContext(dispatcher) {
        val mode = data.prefs.mode
        val modelReady = if (background && batch != null) batch.readyFor(mode) else isModelReady(mode, background)
        fun available() = active && data.prefs.ai && !data.prefs.privateMode && data.prefs.enabled &&
            isAbiReady(mode) && modelReady && !isPlaybackStarting()
        if (!available() || videos.isEmpty()) {
            if (!modelReady && data.prefs.ai) message.value = "Fallback · ${mode.label} models not installed"
            return@withContext null
        }

        val isMusic = route.destination == DestinationId.MUSIC
        val encAsset = mode.encoderAsset()
        val encTok = mode.encoderTokenizerAsset()
        val rrAsset = mode.rerankerAsset()
        val rrTok = mode.rerankerTokenizerAsset()
        val encCacheTag = "${encAsset.sha}|${encTok?.sha.orEmpty()}|${encAsset.revision}"
        val rrCacheTag = "${rrAsset.sha}|${rrTok?.sha.orEmpty()}|${rrAsset.revision}"

        try {
            val anchors = buildAnchors(data, route, context)
            if (anchors.isEmpty()) {
                message.value = "Fallback · no interests yet"
                return@withContext null
            }

            fun checkReady() {
                ensureActive()
                val loaded = encoderSession != null || rerankerSession != null
                check(available() && !constrained(mode, alreadyLoaded = loaded)) { "Resources unavailable" }
            }
            checkReady()

            val poolLimit = if (background) 60 else 40
            val candidates = videos.distinctBy { canonicalVideoUrl(it.url) }.take(poolLimit)
            val taskTag = "${route.destination.name}:${route.title}"
            val profileVersion = data.prefs.profileVersion

            // ── Stage 1: Dedicated text embedding encoder across multiple interests ──
            var encLoadMs = 0.0
            val tEncStart = System.nanoTime()
            var expectedDim = 0

            fun encodeText(cacheKey: String, text: String): FloatArray {
                checkReady()
                val memKey = "$encCacheTag:$cacheKey"
                memory.get(memKey)?.let { cached ->
                    if (expectedDim == 0) expectedDim = cached.size
                    if (cached.size == expectedDim && dot(cached, cached) in .995..1.005) return cached
                }
                disk.getVector(encCacheTag, cacheKey)?.let { cached ->
                    if (expectedDim == 0) expectedDim = cached.size
                    if (cached.size == expectedDim && dot(cached, cached) in .995..1.005) {
                        memory.put(memKey, cached)
                        return cached
                    }
                }
                val (sess, loadMs) = openStage1(mode)
                encLoadMs += loadMs
                val vec = sess.encode(listOf(text)).single()
                if (expectedDim == 0) expectedDim = vec.size
                check(vec.size == expectedDim && dot(vec, vec) in .995..1.005) { "Invalid unit embedding" }
                memory.put(memKey, vec)
                disk.putVector(encCacheTag, cacheKey, vec)
                return vec
            }

            val queryVecs = anchors.map { anchor ->
                val qText = if (encAsset == ModelRegistry.harrier270mEncoder) {
                    harrierQueryPrompt(anchor, isMusic)
                } else {
                    anchor
                }
                encodeText("q|${if (isMusic) "m" else "g"}|$qText", qText)
            }

            val embedScores = LinkedHashMap<String, Double>(candidates.size)
            for (v in candidates) {
                val canonId = canonicalVideoUrl(v.url)
                val doc = sanitizeModelText(v.document(), 320)
                val docVec = encodeText("d|$canonId|$doc", doc)
                val sim = queryVecs.maxOf { dot(it, docVec) }.coerceIn(0.0, 1.0)
                embedScores[canonId] = sim
            }
            val encRunMs = ((System.nanoTime() - tEncStart) / 1e6 - encLoadMs).coerceAtLeast(0.0)

            // Persist vectors before releasing encoder so encoder and reranker are never resident together!
            releaseEncoder()

            val stage1Sorted = candidates.sortedByDescending { embedScores[canonicalVideoUrl(it.url)] ?: 0.0 }
            val stage1Order = stage1Sorted.map { canonicalVideoUrl(it.url) }

            val canRerankInBg = !background || charging || !mode.requiresChargingInBackgroundRerank()
            val shortlistCap = when {
                skipRerankForAblation -> 0
                !canRerankInBg -> 0
                maxRerankOverride != null -> maxRerankOverride.coerceIn(0, stage1Sorted.size)
                background && !charging -> minOf(8, mode.startingShortlist(), stage1Sorted.size)
                background -> minOf(mode.startingShortlist(), stage1Sorted.size)
                else -> minOf(mode.startingShortlist(), stage1Sorted.size)
            }
            val shortlist = stage1Sorted.take(shortlistCap)

            // ── Stage 2: Dedicated neural cross-encoder / reranker on shortlist ──
            var rrLoadMs = 0.0
            val tRrStart = System.nanoTime()
            val finalScores = LinkedHashMap<String, Double>(candidates.size)
            val rerankRaw = LinkedHashMap<String, Double>(shortlist.size)
            var rerankSkippedReason = ""

            if (shortlist.isEmpty()) {
                rerankSkippedReason = when {
                    skipRerankForAblation -> "ablation_stage1_only"
                    !canRerankInBg -> "charging_required_background"
                    else -> "empty_shortlist"
                }
                finalScores.putAll(embedScores)
            } else {
                val querySummary = anchors.take(3).joinToString("; ") { sanitizeModelText(it, 48) }
                for (v in shortlist) {
                    checkReady()
                    val canonId = canonicalVideoUrl(v.url)
                    val doc = sanitizeModelText(v.document(), 220)
                    val scoreKey = "$canonId|$querySummary|$doc"
                    val memKey = "$rrCacheTag:$profileVersion:$taskTag:$scoreKey"
                    val cached = scoreMemory.get(memKey) ?: disk.getScore(rrCacheTag, profileVersion, taskTag, scoreKey)
                    val s = cached ?: run {
                        val (rr, loadMs) = openStage2(mode, isMusic)
                        rrLoadMs += loadMs
                        rr.score(querySummary, doc).also { fresh ->
                            check(fresh.isFinite() && fresh in 0.0..1.0) { "Invalid rerank score" }
                            scoreMemory.put(memKey, fresh)
                            disk.putScore(rrCacheTag, profileVersion, taskTag, scoreKey, fresh)
                        }
                    }
                    rerankRaw[canonId] = s
                }
                // Validate non-degenerate reranker output when scoring >= 3 distinct candidates.
                val distinctTitles = shortlist.map { sanitizeModelText(it.document(), 120) }.distinct().size
                if (rerankRaw.size >= 3 && distinctTitles >= 3) {
                    val minS = rerankRaw.values.min()
                    val maxS = rerankRaw.values.max()
                    check(maxS - minS > 1e-6) { "Degenerate constant reranker output" }
                }
                // Blend without double-counting: reranker dominates shortlist order while preserving smooth scores.
                for (v in candidates) {
                    val canonId = canonicalVideoUrl(v.url)
                    val eSim = embedScores[canonId] ?: 0.0
                    val rScore = rerankRaw[canonId]
                    finalScores[canonId] = if (rScore != null) {
                        (0.85 * rScore + 0.15 * eSim).coerceIn(0.0, 1.0)
                    } else {
                        (eSim * 0.65).coerceIn(0.0, 1.0)
                    }
                }
            }
            val rrRunMs = ((System.nanoTime() - tRrStart) / 1e6 - rrLoadMs).coerceAtLeast(0.0)

            val stage2Order = candidates
                .sortedByDescending { finalScores[canonicalVideoUrl(it.url)] ?: 0.0 }
                .map { canonicalVideoUrl(it.url) }
            val posChanges = stage1Order.indices.count { i -> stage1Order[i] != stage2Order[i] }

            lastTelemetry.value = StageTelemetry(
                mode = mode,
                destination = route.destination,
                encoderAsset = encAsset.localName,
                rerankerAsset = rrAsset.localName,
                encodedCount = candidates.size,
                shortlistSize = shortlist.size,
                rerankedPairs = rerankRaw.size,
                positionChanges = posChanges,
                imageBytesSeen = 0L,
                encoderLoadMs = encLoadMs,
                encoderRunMs = encRunMs,
                rerankerLoadMs = rrLoadMs,
                rerankerRunMs = rrRunMs,
                rerankSkippedReason = rerankSkippedReason,
                stage1Order = stage1Order,
                stage2Order = stage2Order,
            )

            checkReady()
            check(finalScores.isNotEmpty())
            val detail = when {
                rerankRaw.isNotEmpty() -> " · ${candidates.size} encoded, ${rerankRaw.size} reranked"
                rerankSkippedReason == "charging_required_background" -> " · retrieval only (charging needed for rerank)"
                else -> " · ${candidates.size} encoded"
            }
            message.value = "${mode.label}$detail"
            Semantics { finalScores[canonicalVideoUrl(it.url)] }
        } catch (e: CancellationException) {
            releaseAll()
            throw e
        } catch (e: Throwable) {
            if (e !is Exception && e !is LinkageError && e !is OutOfMemoryError) throw e
            val wasConstrained = constrained(mode, alreadyLoaded = encoderSession != null || rerankerSession != null)
            if (BuildConfig.DEBUG) {
                runCatching { android.util.Log.w("RivuAI", "mode=${mode.label} fallback: ${e.javaClass.simpleName}: ${e.message}", e) }
            }
            releaseAll()
            message.value = "Fallback · " + if (wasConstrained) "resource limit" else "inference unavailable"
            null
        } finally {
            // Never hold native sessions resident between background discovery jobs.
            if (background) releaseAll()
        }
    }
}
