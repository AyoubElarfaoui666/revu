package org.rivu.app

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.os.storage.StorageManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

internal const val REVISION = "4acacdea60b9393ae247a6ebf5b5707938c9755b"
internal const val PREPROCESS_VERSION = "p3"
internal const val MAX_PACKAGE_REVIEW_BYTES = 800_000_000L

internal fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

internal fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().hex()
}

internal enum class AssetRole { ENCODER, ENCODER_TOKENIZER, RERANKER, RERANKER_TOKENIZER }
internal enum class RuntimeBackend { ONNX, LLAMA_CPP, TOKENIZER }

internal data class Asset(
    val path: String,
    val localName: String,
    val bytes: Long,
    val sha: String,
    val repo: String,
    val revision: String,
    val role: AssetRole,
    val backend: RuntimeBackend,
    val license: String,
    val supportedAbis: Set<String> = setOf("arm64-v8a", "x86_64"),
    val runtime: String,
) {
    fun file(root: File) = File(root, localName)
    fun url() = "https://huggingface.co/$repo/resolve/$revision/$path"
    fun valid(root: File): Boolean {
        val f = file(root)
        return f.isFile && f.length() == bytes && sha256File(f) == sha
    }
    fun compatibleWith(abis: Array<String>): Boolean = abis.any { it in supportedAbis }
}

/**
 * Exact, immutable, SHA-256-pinned Rivu V2 model registry (Section 10).
 * Every mode uses a dedicated text embedding encoder AND a separate neural reranker.
 * Zero vision/thumbnail/projector models.
 */
internal object ModelRegistry {
    // Mode 1: AI (~167.2 MB) — ONNX Runtime (Bekko Static 128D INT8 + mMARCO mMiniLMv2 ARM64 INT8)
    val bekkoStaticEncoder = Asset(
        path = "onnx/model_int8_dim128.onnx",
        localName = "bekko-static-model_int8_dim128.onnx",
        bytes = 26_400_965L,
        sha = "b848886b593c3b00e99815482ac1e963f93f194ed087390c2ee769d14206e1ab",
        repo = "hotchpotch/bekko-static-embedding-v1",
        revision = "c18167b8f244c1bc6de21ce9b710bac8a29c4615",
        role = AssetRole.ENCODER,
        backend = RuntimeBackend.ONNX,
        license = "MIT",
        runtime = "ONNX Runtime (CPU)",
    )
    val bekkoStaticTokenizer = Asset(
        path = "tokenizer.json",
        localName = "bekko-static-tokenizer.json",
        bytes = 5_104_874L,
        sha = "308823060352e35bf9fff6b42ef343f31cc68fa800e284568cc44e9cc0f70a73",
        repo = "hotchpotch/bekko-static-embedding-v1",
        revision = "c18167b8f244c1bc6de21ce9b710bac8a29c4615",
        role = AssetRole.ENCODER_TOKENIZER,
        backend = RuntimeBackend.TOKENIZER,
        license = "MIT",
        runtime = "HfTokenizer (WordPiece)",
    )
    val mmarcoReranker = Asset(
        path = "onnx/model_qint8_arm64.onnx",
        localName = "mmarco-model_qint8_arm64.onnx",
        bytes = 118_620_017L,
        sha = "1825907d6c1a9001ff78124780bbde20a614a8c3df3b63409cf3c72c6fe5c8b4",
        repo = "cross-encoder/mmarco-mMiniLMv2-L12-H384-v1",
        revision = "1427fd652930e4ba29e8149678df786c240d8825",
        role = AssetRole.RERANKER,
        backend = RuntimeBackend.ONNX,
        license = "Apache-2.0",
        runtime = "ONNX Runtime (CPU)",
    )
    val mmarcoTokenizer = Asset(
        path = "tokenizer.json",
        localName = "mmarco-tokenizer.json",
        bytes = 17_082_660L,
        sha = "62c24cdc13d4c9952d63718d6c9fa4c287974249e16b7ade6d5a85e7bbb75626",
        repo = "cross-encoder/mmarco-mMiniLMv2-L12-H384-v1",
        revision = "1427fd652930e4ba29e8149678df786c240d8825",
        role = AssetRole.RERANKER_TOKENIZER,
        backend = RuntimeBackend.TOKENIZER,
        license = "Apache-2.0",
        runtime = "HfTokenizer (Unigram)",
    )

    // Mode 2: AI Pro (~421.4 MB) — GGUF encoder (Bekko A8M Q8_0) + ONNX reranker (Horizon multilingual small quantized)
    val bekkoA8mEncoder = Asset(
        path = "bekko-embedding-v1-a8m-Q8_0.gguf",
        localName = "bekko-embedding-v1-a8m-Q8_0.gguf",
        bytes = 118_639_520L,
        sha = "0b0214214287e90ffb98ffb47e1071e5b193fb420d1d99b2ec8aab0ebb507fc0",
        repo = "hotchpotch/bekko-embedding-v1-a8m-GGUF",
        revision = REVISION,
        role = AssetRole.ENCODER,
        backend = RuntimeBackend.LLAMA_CPP,
        license = "MIT",
        runtime = "llama.cpp (JNI)",
    )
    val horizonReranker = Asset(
        path = "onnx/model_quantized.onnx",
        localName = "horizon-model_quantized.onnx",
        bytes = 268_407_694L,
        sha = "f913154682468bfe92d6a7e02ed4e994e548c112fddc74452b573b17c949046e",
        repo = "Horizon-Labs/multilingual-reranker-small",
        revision = "71cee4be46041e0d204350b57189e5903fe735e1",
        role = AssetRole.RERANKER,
        backend = RuntimeBackend.ONNX,
        license = "Apache-2.0",
        runtime = "ONNX Runtime (CPU)",
    )
    val horizonTokenizer = Asset(
        path = "tokenizer.json",
        localName = "horizon-tokenizer.json",
        bytes = 34_363_439L,
        sha = "7925f638b5444897efe3b4608eed56c1652f0ed39c2662c8302de1bc264c6088",
        repo = "Horizon-Labs/multilingual-reranker-small",
        revision = "71cee4be46041e0d204350b57189e5903fe735e1",
        role = AssetRole.RERANKER_TOKENIZER,
        backend = RuntimeBackend.TOKENIZER,
        license = "Apache-2.0",
        runtime = "HfTokenizer (BPE)",
    )

    // Mode 3: Super AI (~533.5 MB) — GGUF encoder (Bekko A25M Q8_0) + GGUF reranker (Qwen3 0.6B Q4_K_M)
    val bekkoA25mEncoder = Asset(
        path = "bekko-embedding-v1-a25m-Q8_0.gguf",
        localName = "bekko-embedding-v1-a25m-Q8_0.gguf",
        bytes = 137_000_384L,
        sha = "f905325002c0ac60729f0abefaf5ea515a8e233f74fe07445ec2a613b5694795",
        repo = "hotchpotch/bekko-embedding-v1-a25m-GGUF",
        revision = "e66a79ccc629ecce20a9c54c55bf3d5a8d7a4b13",
        role = AssetRole.ENCODER,
        backend = RuntimeBackend.LLAMA_CPP,
        license = "MIT",
        runtime = "llama.cpp (JNI)",
    )
    val qwen3RerankerQ4 = Asset(
        path = "Qwen3-Reranker-0.6B-Q4_K_M.gguf",
        localName = "Qwen3-Reranker-0.6B-Q4_K_M.gguf",
        bytes = 396_476_288L,
        sha = "c04f5f5657c52e04538c455e8c62817db3d3b795b39e9f547f8581510445f075",
        repo = "Voodisss/Qwen3-Reranker-0.6B-GGUF-llama_cpp",
        revision = "eb9ad47d4e53c2a6abd6158b505f1539d1c5650c",
        role = AssetRole.RERANKER,
        backend = RuntimeBackend.LLAMA_CPP,
        license = "Apache-2.0",
        runtime = "llama.cpp (JNI)",
    )

    // Mode 4: Ultra AI (~794.6 MB) — GGUF encoder (Harrier 270M Q8_0) + GGUF reranker (Qwen3 0.6B Q6_K)
    val harrier270mEncoder = Asset(
        path = "harrier-270m-q8_0.gguf",
        localName = "harrier-270m-q8_0.gguf",
        bytes = 299_748_064L,
        sha = "30cae2288307c5a39911bbacb303314380aeecc8aab31cd4a0df095e54cc02a5",
        repo = "Seneelya/harrier-oss-v1-270m-GGUF",
        revision = "8c9ec314f20448ea5b2bcd8d9a25e0efe67cf3c1",
        role = AssetRole.ENCODER,
        backend = RuntimeBackend.LLAMA_CPP,
        license = "MIT",
        runtime = "llama.cpp (JNI)",
    )
    val qwen3RerankerQ6 = Asset(
        path = "Qwen3-Reranker-0.6B-Q6_K.gguf",
        localName = "Qwen3-Reranker-0.6B-Q6_K.gguf",
        bytes = 494_879_136L,
        sha = "5916ab2926388177a0a7b6eedfd909d214a29592ce35153a7d9ff86c08e4b99e",
        repo = "Voodisss/Qwen3-Reranker-0.6B-GGUF-llama_cpp",
        revision = "eb9ad47d4e53c2a6abd6158b505f1539d1c5650c",
        role = AssetRole.RERANKER,
        backend = RuntimeBackend.LLAMA_CPP,
        license = "Apache-2.0",
        runtime = "llama.cpp (JNI)",
    )

    val allAssets: List<Asset> = listOf(
        bekkoStaticEncoder, bekkoStaticTokenizer, mmarcoReranker, mmarcoTokenizer,
        bekkoA8mEncoder, horizonReranker, horizonTokenizer,
        bekkoA25mEncoder, qwen3RerankerQ4,
        harrier270mEncoder, qwen3RerankerQ6,
    )

    val activeShas: Set<String> = allAssets.mapTo(hashSetOf()) { it.sha }
    val activeLocalNames: Set<String> = allAssets.mapTo(hashSetOf()) { it.localName }

    // Known retired 0.5.3 / 0.4.0 filenames eligible for user-confirmed cleanup (never auto-deleted without consent).
    val retiredFilenames: Set<String> = setOf(
        "embeddinggemma-2-Q8_0.gguf",
        "mmproj-Q8_0.gguf",
        "Qwen.Qwen3-Reranker-0.6B.Q4_K_M.gguf",
    )
}

internal fun ModeId.manifest(): List<Asset> = when (this) {
    ModeId.AI -> listOf(
        ModelRegistry.bekkoStaticEncoder,
        ModelRegistry.bekkoStaticTokenizer,
        ModelRegistry.mmarcoReranker,
        ModelRegistry.mmarcoTokenizer,
    )
    ModeId.PRO -> listOf(
        ModelRegistry.bekkoA8mEncoder,
        ModelRegistry.horizonReranker,
        ModelRegistry.horizonTokenizer,
    )
    ModeId.SUPER -> listOf(
        ModelRegistry.bekkoA25mEncoder,
        ModelRegistry.qwen3RerankerQ4,
    )
    ModeId.ULTRA -> listOf(
        ModelRegistry.harrier270mEncoder,
        ModelRegistry.qwen3RerankerQ6,
    )
}

internal fun ModeId.encoderAsset(): Asset = manifest().first { it.role == AssetRole.ENCODER }
internal fun ModeId.encoderTokenizerAsset(): Asset? = manifest().firstOrNull { it.role == AssetRole.ENCODER_TOKENIZER }
internal fun ModeId.rerankerAsset(): Asset = manifest().first { it.role == AssetRole.RERANKER }
internal fun ModeId.rerankerTokenizerAsset(): Asset? = manifest().firstOrNull { it.role == AssetRole.RERANKER_TOKENIZER }

internal fun ModeId.startingShortlist(): Int = when (this) {
    ModeId.AI -> 10
    ModeId.PRO -> 15
    ModeId.SUPER -> 20
    ModeId.ULTRA -> 30
}

internal fun ModeId.minMemoryMb(): Int = when (this) {
    ModeId.AI -> 260
    ModeId.PRO -> 450
    ModeId.SUPER -> 550
    ModeId.ULTRA -> 650
}

internal fun ModeId.requiresChargingInBackgroundRerank(): Boolean = when (this) {
    ModeId.AI -> false // Section 8.B.1: AI may score a small batch on eligible battery power
    ModeId.PRO, ModeId.SUPER, ModeId.ULTRA -> true
}

internal val totalBytes: Long = ModeId.AI.manifest().sumOf { it.bytes }

internal data class ModeStorageBreakdown(
    val fullPackageBytes: Long,
    val verifiedAvailableBytes: Long,
    val remainingTransferBytes: Long,
    val tempFreeSpaceRequiredBytes: Long,
    val exceedsReviewCeiling: Boolean = fullPackageBytes > MAX_PACKAGE_REVIEW_BYTES,
)

internal data class Transfer(
    val status: String = "Checking models",
    val bytes: Long = 0,
    val speed: Long = 0,
    val running: Boolean = false,
    val ready: Boolean = false,
    val currentFile: String = "",
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val fileBytes: Long = 0,
    val fileTotalBytes: Long = 0,
)

/**
 * Pure digest-based asset inventory helper (usable in JVM unit tests and Android).
 * Never matches installed weights by displayed size — verifies exact SHA-256 digests.
 */
internal object AssetInventory {
    /** Scan [dir] and return SHA-256 -> File for every regular file matching a known V2 asset digest. */
    fun verifiedDigests(dir: File): Map<String, File> {
        if (!dir.isDirectory) return emptyMap()
        val expectedBySize = ModelRegistry.allAssets.groupBy { it.bytes }
        val result = LinkedHashMap<String, File>()
        for (f in dir.listFiles().orEmpty()) {
            if (!f.isFile) continue
            val candidates = expectedBySize[f.length()] ?: continue
            val digest = runCatching { sha256File(f) }.getOrNull() ?: continue
            val matched = candidates.firstOrNull { it.sha == digest } ?: continue
            // If an existing verified file matches by digest (e.g., upgraded A8M or A25M), adopt it.
            result.putIfAbsent(matched.sha, f)
        }
        return result
    }

    /** Compute full package size, verified available bytes, remaining transfer, and temporary free-space need. */
    fun storageBreakdown(mode: ModeId, verifiedShas: Set<String>): ModeStorageBreakdown {
        val list = mode.manifest()
        val full = list.sumOf { it.bytes }
        val verified = list.filter { it.sha in verifiedShas }.sumOf { it.bytes }
        val remaining = (full - verified).coerceAtLeast(0L)
        val tempNeed = if (remaining > 0L) remaining + 16_000_000L else 0L
        return ModeStorageBreakdown(
            fullPackageBytes = full,
            verifiedAvailableBytes = verified,
            remainingTransferBytes = remaining,
            tempFreeSpaceRequiredBytes = tempNeed,
        )
    }

    /** Find retired/unused files in [installedDir] (such as old EmbeddingGemma, mmproj, or DevQuasar Qwen) for user-confirmed cleanup. */
    fun retiredFiles(installedDir: File, legacyE5Dir: File? = null): List<File> {
        val out = mutableListOf<File>()
        if (installedDir.isDirectory) {
            val verified = verifiedDigests(installedDir)
            val verifiedPaths = verified.values.mapTo(hashSetOf()) { it.absolutePath }
            for (f in installedDir.listFiles().orEmpty()) {
                if (!f.isFile) continue
                if (f.absolutePath !in verifiedPaths) {
                    out.add(f)
                }
            }
        }
        if (legacyE5Dir != null && legacyE5Dir.exists()) {
            legacyE5Dir.walkTopDown().filter { it.isFile }.forEach(out::add)
        }
        return out
    }
}

/** Process-local owner. A partial directory is never an inference source. Shared assets use reference-aware removal. */
internal class ModelFiles(private val app: Context, private val scope: CoroutineScope) {
    private val root by lazy { File(app.noBackupFilesDir, "rivu-bekko") }
    val installed by lazy { File(root, REVISION) }
    private val previous by lazy { File(root, "$REVISION.previous") }
    private val partial by lazy { File(root, "$REVISION.part") }
    private val legacyE5 by lazy { File(app.noBackupFilesDir, "rivu-e5") }
    private val http by lazy {
        OkHttpClient.Builder().followSslRedirects(false)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    private val mutex = Mutex()
    val state = MutableStateFlow(Transfer())
    val readyModes = MutableStateFlow<Set<ModeId>>(emptySet())
    val verifiedShas = MutableStateFlow<Set<String>>(emptySet())
    private var job: Job? = null
    @Volatile private var call: okhttp3.Call? = null
    @Volatile var wifiOnly = true
    @Volatile var beforeRemove: (suspend () -> Unit)? = null
    @Volatile var mode = ModeId.AI
        private set

    private val required get() = mode.manifest()
    private val modeTotalBytes get() = required.sumOf { it.bytes }

    private fun size(dir: File) = required.sumOf {
        val instLen = if (it.sha in verifiedShas.value) it.bytes else 0L
        maxOf(it.file(dir).length(), instLen).coerceAtMost(it.bytes)
    }

    private fun availableBytes(): Long {
        val storage = app.getSystemService(StorageManager::class.java)
        return runCatching { storage.getAllocatableBytes(storage.getUuidForPath(root)) }
            .getOrElse { root.usableSpace }
    }

    fun isAbiSupported(
        target: ModeId = mode,
        abis: Array<String> = runCatching { Build.SUPPORTED_ABIS }.getOrElse { arrayOf("arm64-v8a", "x86_64") },
    ): Boolean {
        val needsLlama = target.manifest().any { it.backend == RuntimeBackend.LLAMA_CPP }
        val needsOnnx = target.manifest().any { it.backend == RuntimeBackend.ONNX }
        if (needsLlama && !AI_SUPPORTED) return false
        if (needsOnnx && !ONNX_SUPPORTED) return false
        return target.manifest().all { it.compatibleWith(abis) }
    }

    fun verifyReadySync(target: ModeId): Boolean =
        isAbiSupported(target) && runCatching { target.manifest().all { it.valid(installed) } }.getOrDefault(false)

    /** Refresh verified asset digests on disk (never trusts displayed file size alone). */
    fun refreshInventorySync() {
        if (!installed.exists() && previous.isDirectory) previous.renameTo(installed)
        val verified = AssetInventory.verifiedDigests(installed)
        verifiedShas.value = verified.keys
        readyModes.value = ModeId.entries.filter { m ->
            isAbiSupported(m) && m.manifest().all { it.sha in verified }
        }.toSet()
    }

    fun storageBreakdown(target: ModeId): ModeStorageBreakdown =
        AssetInventory.storageBreakdown(target, verifiedShas.value)

    /** Other installed modes that share at least one asset digest with [target]. */
    fun sharedWithOtherModes(target: ModeId): List<ModeId> {
        val targetShas = target.manifest().mapTo(hashSetOf()) { it.sha }
        return ModeId.entries.filter { other ->
            other != target && other in readyModes.value && other.manifest().any { it.sha in targetShas }
        }
    }

    /** Bytes that would be reclaimed if removing [target] (excluding shared assets unless [includeShared] is true). */
    fun removableBytes(target: ModeId, includeShared: Boolean = false): Long {
        val protected = if (includeShared) emptySet() else {
            ModeId.entries.filter { it != target && it in readyModes.value }
                .flatMap { it.manifest() }.mapTo(hashSetOf()) { it.sha }
        }
        return target.manifest()
            .filter { it.sha !in protected }
            .sumOf { asset ->
                val inst = asset.file(installed).takeIf(File::isFile)?.length() ?: 0L
                val part = asset.file(partial).takeIf(File::isFile)?.length() ?: 0L
                inst + part
            }
    }

    /** Extra bytes still needed to install [target], accounting for verified assets already on disk. */
    fun missingBytes(target: ModeId): Long = storageBreakdown(target).remainingTransferBytes

    /** Bytes occupied by retired/legacy models (e.g. old EmbeddingGemma, mmproj, DevQuasar Qwen, E5). */
    val retiredBytes: Long
        get() = AssetInventory.retiredFiles(installed, legacyE5).sumOf { it.length() }

    val legacyBytes: Long get() = retiredBytes

    /** User-confirmed cleanup of retired/unused weights only — keeps all verified V2 assets intact. */
    fun cleanRetiredAssets() {
        job?.cancel()
        call?.cancel()
        job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                AssetInventory.retiredFiles(installed, legacyE5).forEach { it.delete() }
                if (legacyE5.exists()) legacyE5.deleteRecursively()
                File(app.cacheDir, "embeddings-761b726dd34fb83930e26aab4e9ac3899aa1fa78").deleteRecursively()
                File(app.cacheDir, "embeddings-$REVISION-p2").deleteRecursively()
                refreshInventorySync()
                val curReady = mode in readyModes.value
                state.value = if (curReady) {
                    Transfer("Verified · installed", modeTotalBytes, ready = true)
                } else {
                    Transfer("Cleaned unused files", size(installed))
                }
            }
        }
    }

    init { select(ModeId.AI) }

    fun select(next: ModeId) {
        job?.cancel()
        call?.cancel()
        mode = next
        state.value = Transfer()
        job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                refreshInventorySync()
                if (!isAbiSupported(next)) {
                    state.value = Transfer("Unavailable on this device ABI", 0, ready = false)
                    return@withLock
                }
                val ready = next.manifest().all { it.valid(installed) }
                ensureActive()
                if (ready) readyModes.value = readyModes.value + next else readyModes.value = readyModes.value - next
                val breakdown = storageBreakdown(next)
                state.value = when {
                    ready -> Transfer("Verified · both models ready", breakdown.fullPackageBytes, ready = true)
                    size(partial) > breakdown.verifiedAvailableBytes -> Transfer("Incomplete · resume", size(partial))
                    breakdown.verifiedAvailableBytes > 0L -> Transfer("Partial · remaining download needed", breakdown.verifiedAvailableBytes)
                    else -> Transfer("Models needed", 0L)
                }
            }
        }
    }

    private fun wifi(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val (vpnActive, vpnWifiConfirmed, directWifi) = cm.probeNetworkState(cm.activeNetwork)
        return if (vpnActive) vpnWifiConfirmed else directWifi
    }

    /** Reference-aware removal of a single mode's assets. */
    fun removeMode(target: ModeId, includeShared: Boolean = false) {
        state.value = Transfer("Removing ${target.label}")
        job?.cancel()
        call?.cancel()
        job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                runCatching { beforeRemove?.invoke() }
                val protectedShas = if (includeShared) emptySet() else {
                    ModeId.entries.filter { it != target && it in readyModes.value }
                        .flatMap { it.manifest() }.mapTo(hashSetOf()) { it.sha }
                }
                target.manifest().filter { it.sha !in protectedShas }.forEach { asset ->
                    asset.file(installed).delete()
                    asset.file(partial).delete()
                }
                refreshInventorySync()
                val curReady = mode in readyModes.value
                state.value = if (curReady) Transfer("Verified · both models ready", modeTotalBytes, ready = true)
                else Transfer("Removed ${target.label}", size(installed))
            }
        }
    }

    fun stop(remove: Boolean = false) {
        if (!remove && state.value.ready) return
        if (remove) state.value = Transfer("Removing")
        job?.cancel()
        call?.cancel()
        job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (remove) {
                    runCatching { beforeRemove?.invoke() }
                    root.deleteRecursively()
                    legacyE5.deleteRecursively()
                    File(app.cacheDir, "embeddings-761b726dd34fb83930e26aab4e9ac3899aa1fa78").deleteRecursively()
                    File(app.cacheDir, "embeddings-$REVISION-p2").deleteRecursively()
                    verifiedShas.value = emptySet()
                    readyModes.value = emptySet()
                    state.value = Transfer(if (root.exists()) "Could not delete all files" else "Deleted")
                } else state.value = Transfer("Paused", size(partial))
            }
        }
    }

    fun start() {
        if (state.value.running || state.value.ready) return
        if (!isAbiSupported(mode)) {
            state.value = Transfer("Unavailable on this device ABI")
            return
        }
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    partial.mkdirs()
                    installed.mkdirs()
                    refreshInventorySync()
                    val manifest = required
                    state.value = Transfer(
                        status = "Checking files",
                        bytes = size(partial),
                        running = true,
                        fileCount = manifest.size,
                    )
                    for ((idx, asset) in manifest.withIndex()) {
                        if (asset.valid(installed)) continue
                        ensureActive()
                        val file = asset.file(partial)
                        if (asset.valid(partial)) {
                            check(file.renameTo(asset.file(installed)))
                            refreshInventorySync()
                            continue
                        }
                        if (file.length() >= asset.bytes) check(file.delete())
                        val remainingAll = (modeTotalBytes - size(partial)).coerceAtLeast(0L)
                        check(availableBytes() > remainingAll + 16_000_000L) { "Insufficient storage" }
                        var attempts = 0
                        while (true) {
                            try {
                                fetch(asset, file, idx + 1, manifest.size)
                                break
                            } catch (e: java.io.IOException) {
                                if (++attempts >= 3) throw e
                                delay(1500L * attempts)
                            }
                        }
                        state.value = Transfer(
                            status = "Verifying ${asset.localName}",
                            bytes = size(partial),
                            running = true,
                            currentFile = asset.localName,
                            fileIndex = idx + 1,
                            fileCount = manifest.size,
                            fileBytes = asset.bytes,
                            fileTotalBytes = asset.bytes,
                        )
                        if (!asset.valid(partial)) {
                            file.delete()
                            error("Integrity check failed")
                        }
                        ensureActive()
                        val dest = asset.file(installed)
                        if (dest.exists()) dest.delete()
                        check(file.renameTo(dest))
                        refreshInventorySync()
                    }
                    ensureActive()
                    refreshInventorySync()
                    // Verify BOTH encoder and reranker (plus required tokenizers) before reporting active!
                    check(manifest.all { it.valid(installed) }) { "Verification incomplete" }
                    state.value = Transfer(
                        status = "Verified · both models ready",
                        bytes = modeTotalBytes,
                        ready = true,
                        fileIndex = manifest.size,
                        fileCount = manifest.size,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state.value = Transfer(
                        (if (e is IllegalStateException) e.message else null)?.take(60) ?: "Download interrupted · retry",
                        size(partial),
                    )
                } finally {
                    call = null
                }
            }
        }
    }

    internal suspend fun fetch(asset: Asset, file: File, fileIndex: Int = 1, fileCount: Int = 1) {
        if (!request(asset, file, file.length(), fileIndex, fileCount)) {
            check(file.delete())
            check(request(asset, file, 0, fileIndex, fileCount))
        }
    }

    private suspend fun request(asset: Asset, file: File, offset: Long, fileIndex: Int, fileCount: Int): Boolean {
        check(!wifiOnly || wifi()) { "Paused · Wi-Fi required" }
        val request = Request.Builder()
            .url(asset.url())
            .header("Accept-Encoding", "identity")
        if (offset > 0) request.header("Range", "bytes=$offset-")
        val bound = if (wifiOnly) {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val network = checkNotNull(cm.activeNetwork)
            val (vpnActive, vpnWifiConfirmed, directWifi) = cm.probeNetworkState(network)
            check(if (vpnActive) vpnWifiConfirmed else directWifi) { "Paused · Wi-Fi required" }
            if (vpnActive) http else http.newBuilder().socketFactory(network.socketFactory).dns(object : okhttp3.Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            }).build()
        } else http
        val active = bound.newCall(request.build())
        call = active
        currentCoroutineContext().ensureActive()
        active.execute().use { response ->
            if (offset > 0 && response.code in listOf(416, 403)) return false
            check(response.code == 200 || response.code == 206) { "HTTP ${response.code} · retry" }
            val append = response.code == 206
            if (append) check(response.header("Content-Range")?.startsWith("bytes $offset-") == true)
            val start = if (append) offset else 0L
            val base = size(partial) - offset + start
            var count = 0L
            val began = SystemClock.elapsedRealtime()
            var last = 0L
            val stream = requireNotNull(response.body).byteStream()
            java.io.FileOutputStream(file, append).use { output ->
                val buf = ByteArray(65536)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= 250) {
                        check(!wifiOnly || wifi()) { "Paused · Wi-Fi required" }
                        state.value = Transfer(
                            status = "Downloading ($fileIndex/$fileCount) ${asset.localName}",
                            bytes = base + count,
                            speed = count * 1000 / (now - began).coerceAtLeast(1),
                            running = true,
                            currentFile = asset.localName,
                            fileIndex = fileIndex,
                            fileCount = fileCount,
                            fileBytes = start + count,
                            fileTotalBytes = asset.bytes,
                        )
                        last = now
                    }
                    val n = stream.read(buf)
                    if (n < 0) break
                    count += n
                    check(start + count <= asset.bytes) { "Unexpected file size" }
                    output.write(buf, 0, n)
                }
                output.fd.sync()
            }
            check(start + count == asset.bytes) { "Interrupted · resume" }
        }
        return true
    }
}
