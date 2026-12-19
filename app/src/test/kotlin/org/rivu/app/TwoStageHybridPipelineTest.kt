package org.rivu.app

import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class TwoStageHybridPipelineTest {
    private val now = 1_800_000_000_000L

    private fun ch(tag: Char) = "https://www.youtube.com/channel/UC${tag.toString().repeat(22)}"
    private fun vid(
        suffix: String,
        title: String,
        author: String,
        tag: Char,
        ageHours: Long,
        lang: String = "en",
        duration: Long = 600L,
        details: String = "",
    ) = Video(
        url = "https://www.youtube.com/watch?v=${suffix.padEnd(11, '0').take(11)}",
        title = title,
        author = author,
        authorUrl = ch(tag),
        duration = duration,
        uploadedAt = if (ageHours < 0L) 0L else now - ageHours * HOUR,
        language = lang,
        details = details,
        observed = now,
    )

    private fun unitVec(a: Float, b: Float, c: Float, d: Float): FloatArray {
        val norm = sqrt((a * a + b * b + c * c + d * d).toDouble()).toFloat().coerceAtLeast(1e-6f)
        return floatArrayOf(a / norm, b / norm, c / norm, d / norm)
    }

    @Test
    fun allFourModesRunStage1ThenUnloadBeforeStage2AndCacheWarmResults() = runBlocking {
        val candidates = listOf(
            vid("gerA1ar", "تعلم اللغة الألمانية A1 للمبتدئين شرح بالعربية", "Deutsch Arabisch", 'A', 2, "ar"),
            vid("gerDecy", "German A1 prank fail funny compilation", "Random Clips", 'B', 1, "en"),
            vid("gerA1de", "Deutsch lernen A1 Dialoge für Anfänger", "Hallo Deutsch", 'C', 3, "de"),
            vid("footbl1", "Champions League Football Goals Highlights", "Sports Daily", 'D', 2, "en"),
            vid("cookin1", "Easy Sourdough Bread Baking Recipe", "Home Kitchen", 'E', 4, "en"),
        )
        val home = Route.home()

        for (mode in ModeId.entries) {
            val cacheDir = Files.createTempDirectory("rivu-sem-${mode.name}").toFile()
            val events = mutableListOf<String>()
            var activeEncoders = 0
            var activeRerankers = 0
            var simultaneousDetected = false

            fun makeFakeEncoder(tag: String): Encoder {
                activeEncoders++
                if (activeRerankers > 0) simultaneousDetected = true
                events += "open_enc:$tag"
                return object : Encoder {
                    override fun encode(text: List<String>): List<FloatArray> {
                        events += "run_enc:$tag:${text.size}"
                        return text.map { t ->
                            when {
                                t.contains("explained in Arabic", true) -> unitVec(1.0f, 0.0f, 0.0f, 0.0f) // Query vector
                                t.contains("prank", true) -> unitVec(0.99f, 0.14f, 0.0f, 0.0f) // Decoy scores highest in Stage 1 (dot=0.99)
                                t.contains("الألمانية") || t.contains("Deutsch", true) -> unitVec(0.80f, 0.60f, 0.0f, 0.0f) // True matches (dot=0.80)
                                t.contains("Football", true) -> unitVec(0.10f, 0.10f, 0.98f, 0.0f)
                                else -> unitVec(0.05f, 0.05f, 0.05f, 0.99f)
                            }
                        }
                    }
                    override fun close() {
                        activeEncoders--
                        events += "close_enc:$tag"
                    }
                }
            }

            fun makeFakeGgufOrReranker(file: File): Encoder {
                val isQwen = file.name.contains("Qwen3-Reranker")
                if (!isQwen) return makeFakeEncoder(file.name)
                activeRerankers++
                if (activeEncoders > 0) simultaneousDetected = true
                events += "open_rr:${file.name}"
                return object : Encoder {
                    override fun encode(text: List<String>): List<FloatArray> {
                        events += "run_rr:${file.name}"
                        return text.map { prompt ->
                            val score = when {
                                prompt.contains("الألمانية") -> 0.98f
                                prompt.contains("Deutsch") -> 0.91f
                                prompt.contains("prank", true) -> 0.12f // Stage 2 demotes prank decoy!
                                prompt.contains("Football", true) -> 0.03f
                                else -> 0.02f
                            }
                            floatArrayOf(score)
                        }
                    }
                    override fun close() {
                        activeRerankers--
                        events += "close_rr:${file.name}"
                    }
                }
            }

            fun makeFakeOnnxReranker(model: File, tok: File, maxLen: Int): PairReranker {
                activeRerankers++
                if (activeEncoders > 0) simultaneousDetected = true
                events += "open_rr:${model.name}"
                return object : PairReranker {
                    override fun score(query: String, document: String): Double {
                        events += "run_rr:${model.name}"
                        return when {
                            document.contains("الألمانية") -> 0.97
                            document.contains("Deutsch") -> 0.89
                            document.contains("prank", true) -> 0.11
                            document.contains("Football", true) -> 0.04
                            else -> 0.02
                        }
                    }
                    override fun close() {
                        activeRerankers--
                        events += "close_rr:${model.name}"
                    }
                }
            }

            try {
                val engine = SemanticEngine(
                    app = null,
                    files = null,
                    ggufEncoderFactory = ::makeFakeGgufOrReranker,
                    onnxEncoderFactory = { m, _ -> makeFakeEncoder(m.name) },
                    onnxRerankerFactory = ::makeFakeOnnxReranker,
                    cacheRoot = cacheDir,
                    isConstrained = { _, _ -> false },
                    isModelReady = { _, _ -> true },
                    isAbiReady = { true },
                    isPlaybackStarting = { false },
                    assetFile = { File(cacheDir, it.localName) },
                )
                engine.active = true
                val prof = LibraryData(prefs = Preferences(ai = true, mode = mode, topics = listOf("German A1 lessons explained in Arabic")))

                // Full two-stage run
                val sem = engine.prepare(prof, home, null, candidates, background = false, charging = true)
                assertNotNull("Expected two-stage result for ${mode.label}", sem)
                assertFalse("Encoder and reranker must NEVER be resident simultaneously in ${mode.label}", simultaneousDetected)

                val openEncIdx = events.indexOfFirst { it.startsWith("open_enc:") }
                val closeEncIdx = events.indexOfFirst { it.startsWith("close_enc:") }
                val openRrIdx = events.indexOfFirst { it.startsWith("open_rr:") }
                assertTrue("Stage 1 encoder must open in ${mode.label}", openEncIdx >= 0)
                assertTrue("Stage 1 encoder must close before Stage 2 reranker opens in ${mode.label}", closeEncIdx in (openEncIdx + 1) until openRrIdx)

                val tel = requireNotNull(engine.lastTelemetry.value)
                assertEquals(mode, tel.mode)
                assertEquals(DestinationId.HOME, tel.destination)
                assertEquals(mode.encoderAsset().localName, tel.encoderAsset)
                assertEquals(mode.rerankerAsset().localName, tel.rerankerAsset)
                assertEquals(5, tel.encodedCount)
                assertEquals(5, tel.shortlistSize)
                assertEquals(5, tel.rerankedPairs)
                assertEquals(0L, tel.imageBytesSeen)
                assertTrue("Stage 2 reranker must reorder prank decoy below real Arabic lesson in ${mode.label}", tel.positionChanges > 0)
                assertEquals(canonicalVideoUrl(candidates[1].url), tel.stage1Order.first())
                assertEquals(canonicalVideoUrl(candidates[0].url), tel.stage2Order.first())

                // Stage-1-only ablation comparison
                val stage1Only = engine.prepare(prof, home, null, candidates, background = false, charging = true, skipRerankForAblation = true)
                assertNotNull(stage1Only)
                val abTel = requireNotNull(engine.lastTelemetry.value)
                assertEquals(0, abTel.rerankedPairs)
                assertEquals("ablation_stage1_only", abTel.rerankSkippedReason)
                assertTrue("Stage 2 must separate real lesson from decoy far better than Stage 1 alone",
                    sem!!.similarity(candidates[0])!! - sem.similarity(candidates[1])!! >
                        stage1Only!!.similarity(candidates[0])!! - stage1Only.similarity(candidates[1])!!)

                // Warm cached run should make ZERO new model open calls
                val eventsBeforeWarm = events.size
                val warm = engine.prepare(prof, home, null, candidates, background = false, charging = true)
                assertNotNull(warm)
                assertEquals("Warm cache should require zero new opens or inference calls", eventsBeforeWarm, events.size)
                assertEquals(sem.similarity(candidates[0])!!, warm!!.similarity(candidates[0])!!, 1e-9)

                engine.releaseAndClear(clear = true)
            } finally {
                cacheDir.deleteRecursively()
            }
        }
    }

    @Test
    fun degenerateAndInvalidRerankerOutputsFallBackSafelyWithoutWeakeningFeedPolicy() = runBlocking {
        val candidates = listOf(
            vid("valid1", "German A1 Arabic lesson", "Teacher A", 'A', 2, "ar"),
            vid("valid2", "Kotlin Android tutorial", "Teacher B", 'B', 3, "en"),
            vid("valid3", "Football match goals", "Sports C", 'C', 4, "en"),
        )
        val stale = vid("stale9", "German A1 Arabic 2019", "Teacher A", 'A', 24 * 30, "ar")
        val home = Route.home()
        val prof = LibraryData(prefs = Preferences(ai = true, mode = ModeId.AI, topics = listOf("German A1")))

        for (badScore in listOf(0.5, Double.NaN, 1.5)) {
            val cacheDir = Files.createTempDirectory("rivu-bad-rr").toFile()
            try {
                val engine = SemanticEngine(
                    app = null,
                    files = null,
                    onnxEncoderFactory = { _, _ ->
                        object : Encoder {
                            override fun encode(text: List<String>) = text.map { unitVec(1f, 0f, 0f, 0f) }
                            override fun close() {}
                        }
                    },
                    onnxRerankerFactory = { _, _, _ ->
                        object : PairReranker {
                            override fun score(query: String, document: String) = badScore
                            override fun close() {}
                        }
                    },
                    cacheRoot = cacheDir,
                    isConstrained = { _, _ -> false },
                    isModelReady = { _, _ -> true },
                    isAbiReady = { true },
                    isPlaybackStarting = { false },
                    assetFile = { File(cacheDir, it.localName) },
                )
                engine.active = true
                val sem = engine.prepare(prof, home, null, candidates)
                assertNull("Degenerate/invalid reranker ($badScore) must fall back to null", sem)
                assertTrue(engine.message.value.startsWith("Fallback"))

                // Deterministic FeedPolicy + fallback ranker still rejects stale items strictly
                val published = FeedPolicy(prof, home, now).publish(candidates + stale)
                assertFalse(published.any { it.url == stale.url })
                val ranked = HybridRanker.rank(published, prof, home, now, semantic = sem)
                assertEquals(3, ranked.size)
            } finally {
                cacheDir.deleteRecursively()
            }
        }
    }

    @Test
    fun backgroundChargingGateAllowsSmallAiBatchAndSkipsHeavyRerankersOnBattery() = runBlocking {
        val candidates = List(12) { i ->
            vid("cand${i.toString().padStart(2, '0')}", "German A1 topic $i", "Author $i", ('A' + i), 2, "ar")
        }
        val home = Route.home()
        for (mode in ModeId.entries) {
            val cacheDir = Files.createTempDirectory("rivu-bg-${mode.name}").toFile()
            var rerankCalls = 0
            try {
                val engine = SemanticEngine(
                    app = null,
                    files = null,
                    ggufEncoderFactory = { file ->
                        val isRr = file.name.contains("Qwen3-Reranker")
                        object : Encoder {
                            override fun encode(text: List<String>) = if (isRr) {
                                rerankCalls += text.size
                                text.mapIndexed { idx, _ -> floatArrayOf(0.2f + idx * 0.1f) }
                            } else {
                                text.map { unitVec(1f, 0f, 0f, 0f) }
                            }
                            override fun close() {}
                        }
                    },
                    onnxEncoderFactory = { _, _ ->
                        object : Encoder {
                            override fun encode(text: List<String>) = text.map { unitVec(1f, 0f, 0f, 0f) }
                            override fun close() {}
                        }
                    },
                    onnxRerankerFactory = { _, _, _ ->
                        object : PairReranker {
                            override fun score(query: String, document: String): Double {
                                rerankCalls++
                                return 0.2 + (rerankCalls % 8) * 0.08
                            }
                            override fun close() {}
                        }
                    },
                    cacheRoot = cacheDir,
                    isConstrained = { _, _ -> false },
                    isModelReady = { _, _ -> true },
                    isAbiReady = { true },
                    isPlaybackStarting = { false },
                    assetFile = { File(cacheDir, it.localName) },
                )
                engine.active = true
                val prof = LibraryData(prefs = Preferences(ai = true, mode = mode, topics = listOf("German A1")))
                val sem = engine.prepare(prof, home, null, candidates, background = true, charging = false)
                assertNotNull(sem)
                val tel = requireNotNull(engine.lastTelemetry.value)
                if (mode == ModeId.AI) {
                    assertTrue("AI should run small bounded rerank batch on battery", tel.rerankedPairs in 1..8)
                    assertEquals(tel.rerankedPairs, rerankCalls)
                } else {
                    assertEquals("${mode.label} must skip heavy reranker on battery in background", 0, tel.rerankedPairs)
                    assertEquals("charging_required_background", tel.rerankSkippedReason)
                    assertEquals(0, rerankCalls)
                }
            } finally {
                cacheDir.deleteRecursively()
            }
        }
    }

    @Test
    fun musicAndHomeIsolationHoldsInBothVisitOrdersOvernightAndAcrossWindowsAndModes() {
        val tenYearsHours = 10L * 365 * 24
        val oldMusic = vid("oldMus2012", "Fairuz - Kifak Inta (Official Audio)", "Fairuz - Topic", 'M', tenYearsHours, "ar", 240, "Music Classic")
        val aged20h = vid("fresh20h00", "German A1 Lesson Today", "Teacher A", 'A', 20, "ar")
        val aged50h = vid("fresh50h00", "German A1 Grammar 2d ago", "Teacher B", 'B', 50, "ar")
        val aged120h = vid("fresh120h0", "German A1 Dialog 5d ago", "Teacher C", 'C', 120, "ar")
        val pool = listOf(oldMusic, aged20h, aged50h, aged120h)

        val home = Route.home()
        val music = Route.music()
        val customNamedMusic = UserFeed(id = "u1", name = "My Music", topic = "Fairuz", origin = "user")
        val upNext = Route.upNext()

        // Test every Fresh uploads window (24h / 3d / 7d) across all 4 modes + fallback
        for (hours in listOf(24, 72, 168)) {
            for (mode in ModeId.entries) {
                val data = LibraryData(
                    liked = listOf(oldMusic),
                    custom = listOf(customNamedMusic),
                    prefs = Preferences(ai = true, mode = mode, hours = hours, topics = listOf("German A1")),
                )
                // Distinct cache keys regardless of visit order
                assertNotEquals(data.cacheKey(DestinationId.MUSIC), data.cacheKey(DestinationId.HOME))
                assertNotEquals(data.cacheKey(DestinationId.MUSIC), data.cacheKey(DestinationId.CUSTOM_FEED))

                // Visit order 1: Music -> Home -> Custom("My Music") -> Up Next
                val m1 = FeedPolicy(data, music, now).publish(pool)
                val h1 = FeedPolicy(data, home, now).publish(pool)
                val c1 = FeedPolicy(data, customNamedMusic.route(), now).publish(pool)
                val u1 = FeedPolicy(data, upNext, now).publish(pool)
                assertTrue(m1.any { it.url == oldMusic.url })
                assertFalse(h1.any { it.url == oldMusic.url })
                assertFalse(c1.any { it.url == oldMusic.url })
                assertTrue(u1.any { it.url == oldMusic.url })

                // Visit order 2: Home -> Music (identical results, zero cache bleed)
                val h2 = FeedPolicy(data, home, now).publish(pool)
                val m2 = FeedPolicy(data, music, now).publish(pool)
                assertEquals(h1.map { it.url }, h2.map { it.url })
                assertEquals(m1.map { it.url }, m2.map { it.url })

                // Exact window enforcement on Home
                assertEquals(hours >= 24, h1.any { it.url == aged20h.url })
                assertEquals(hours >= 72, h1.any { it.url == aged50h.url })
                assertEquals(hours >= 168, h1.any { it.url == aged120h.url })

                // Clock advances overnight (+10 hours): 20h video crosses 24h cutoff -> disappears from 24h Home, oldMusic remains in Music!
                val overnight = now + 10 * HOUR
                val hAfter = FeedPolicy(data, home, overnight).publish(pool)
                val mAfter = FeedPolicy(data, music, overnight).publish(pool)
                if (hours == 24) {
                    assertFalse("20h video + 10h overnight must expire from 24h Home", hAfter.any { it.url == aged20h.url })
                }
                assertTrue("10-year-old music track stays eligible in Music overnight", mAfter.any { it.url == oldMusic.url })
            }
        }
    }

    @Test
    fun realMode1AiEndToEndOnnxTwoStagePipelineOnJvm() = runBlocking {
        val modelPath = System.getenv("RIVU_HOST_MODELS").orEmpty()
        assumeTrue("Set RIVU_HOST_MODELS to run real model inference", ONNX_SUPPORTED && modelPath.isNotBlank())
        val modelDir = File(modelPath)
        assumeTrue("AI model assets are not available", ModeId.AI.manifest().all { it.valid(modelDir) })

        val candidates = listOf(
            vid("gerA1ar", "تعلم اللغة الألمانية A1 للمبتدئين شرح بالعربية", "Deutsch Arabisch", 'A', 2, "ar"),
            vid("gerA1de", "Deutsch lernen A1 Dialoge für Anfänger", "Hallo Deutsch", 'B', 3, "de"),
            vid("andKot1", "Android Kotlin Jetpack Compose Tutorial", "Dev Academy", 'C', 4, "en"),
            vid("footbl1", "Champions League Football Goals Highlights", "Sports Daily", 'D', 1, "en"),
            vid("cookin1", "Easy Sourdough Bread Baking Recipe", "Home Kitchen", 'E', 1, "en"),
            vid("gaming1", "Top 10 Open World RPG Gameplay Clips", "Game Zone", 'F', 1, "en"),
        )
        val cacheDir = Files.createTempDirectory("rivu-real-ai-e2e").toFile()
        try {
            val engine = SemanticEngine(
                app = null,
                files = null,
                onnxEncoderFactory = ::openOnnxEncoder,
                onnxRerankerFactory = ::openOnnxReranker,
                cacheRoot = cacheDir,
                isConstrained = { _, _ -> false },
                isModelReady = { _, _ -> true },
                isAbiReady = { true },
                isPlaybackStarting = { false },
                assetFile = { it.file(modelDir) },
            )
            engine.active = true
            val home = Route.home()
            val prof = LibraryData(prefs = Preferences(ai = true, mode = ModeId.AI, topics = listOf("German A1 lessons explained in Arabic")))

            val baseline = HybridRanker.rank(candidates, prof, home, now)
            val semStage1 = engine.prepare(prof, home, null, candidates, skipRerankForAblation = true)
            assertNotNull(semStage1)
            val stage1Ranked = HybridRanker.rank(candidates, prof, home, now, semantic = semStage1)

            val semFull = engine.prepare(prof, home, null, candidates, skipRerankForAblation = false)
            assertNotNull(semFull)
            val fullRanked = HybridRanker.rank(candidates, prof, home, now, semantic = semFull)

            val tel = requireNotNull(engine.lastTelemetry.value)
            assertEquals(6, tel.encodedCount)
            assertEquals(6, tel.rerankedPairs)
            assertEquals(0L, tel.imageBytesSeen)

            // Real AI two-stage must rank Arabic German A1 clearly above Football
            assertEquals(candidates[0].url, fullRanked.first().video.url)
            assertTrue(semFull!!.similarity(candidates[0])!! > 0.70)
            assertTrue(semFull.similarity(candidates[3])!! < 0.10)
            println(
                "REAL_AI_JVM_E2E baselineTop=${baseline.first().video.url.takeLast(11)} " +
                    "stage1Top=${stage1Ranked.first().video.url.takeLast(11)} " +
                    "fullTop=${fullRanked.first().video.url.takeLast(11)} " +
                    "arSim=${"%.4f".format(semFull.similarity(candidates[0]))} " +
                    "footSim=${"%.4f".format(semFull.similarity(candidates[3]))} " +
                    "encLoadMs=${"%.1f".format(tel.encoderLoadMs)} encRunMs=${"%.1f".format(tel.encoderRunMs)} " +
                    "rrLoadMs=${"%.1f".format(tel.rerankerLoadMs)} rrRunMs=${"%.1f".format(tel.rerankerRunMs)} " +
                    "moved=${tel.positionChanges} imgBytes=${tel.imageBytesSeen}",
            )
            engine.releaseAndClear(clear = true)
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
