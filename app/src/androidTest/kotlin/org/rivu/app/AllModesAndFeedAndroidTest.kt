package org.rivu.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Debug
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

class AllModesAndFeedAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()

    @Test fun populatedLegacyLibraryUpgradesCleanlyWithoutDataLoss() {
        val prefs = context.getSharedPreferences("rivu_library", 0)
        val backupLib = prefs.getString("library", null)
        val backupPos = prefs.getLong("position:https://www.youtube.com/watch?v=aqz-KE-bpKQ", -1L)
        val store = LibraryStore(context)
        try {
            val legacyJson = """
                {
                  "schemaVersion": 4,
                  "theme": "dark",
                  "country": "MA",
                  "autoplay": true,
                  "searches": ["German A1", "best"],
                  "history": [{"url":"https://youtu.be/aqz-KE-bpKQ","title":"German A1 Lesson 1","author":"Teacher","authorUrl":"https://www.youtube.com/channel/UC${"A".repeat(22)}","duration":600,"uploadedAt":1799990000000}],
                  "liked": [{"url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","title":"German A1 Lesson 1","author":"Teacher","authorUrl":"https://www.youtube.com/channel/UC${"A".repeat(22)}","duration":600}],
                  "saved": [{"url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","title":"German A1 Lesson 1","author":"Teacher","authorUrl":"https://www.youtube.com/channel/UC${"A".repeat(22)}","duration":600}],
                  "subscriptions": [{"url":"https://www.youtube.com/channel/UC${"A".repeat(22)}","name":"Teacher","avatar":""}],
                  "playlists": [{"id":"pl-1","name":"Study","videos":[{"url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","title":"German A1 Lesson 1"}]}],
                  "downloads": [{"id":42,"video":{"url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","title":"German A1 Lesson 1"}}],
                  "customFeeds": [
                    {"id":"gen-1","name":"Funniest ever","topic":"Funniest ever"},
                    {"id":"usr-1","name":"My German","topic":"German A1","language":"ar","under":900,"origin":"user"}
                  ]
                }
            """.trimIndent()
            prefs.edit()
                .putString("library", legacyJson)
                .putLong("position:https://www.youtube.com/watch?v=aqz-KE-bpKQ", 45_000L)
                .commit()

            val upgraded = store.read()
            assertEquals("dark", upgraded.theme)
            assertEquals("MA", upgraded.country)
            assertTrue(upgraded.autoplay)
            assertEquals(1, upgraded.history.size)
            assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", upgraded.history.single().url)
            assertEquals(1, upgraded.liked.size)
            assertEquals(1, upgraded.saved.size)
            assertEquals(1, upgraded.subscriptions.size)
            assertEquals("Study", upgraded.playlists.single().name)
            assertEquals(42L, upgraded.downloads.single().id)
            assertEquals(45_000L, store.position("https://www.youtube.com/watch?v=aqz-KE-bpKQ"))
            // Unknown-origin generated chip is hidden from tabs, retained for recovery; user feed preserved
            assertEquals(listOf("My German"), upgraded.tabs.map { it.name })
            assertEquals(listOf("Funniest ever"), upgraded.recoverableFeeds.map { it.name })
            // Round-trip export/write preserves everything
            val exported = store.export(upgraded)
            assertTrue(exported.contains("\"schemaVersion\": 6"))
            store.write(upgraded)
            assertEquals(upgraded, store.read())
        } finally {
            prefs.edit().apply {
                if (backupLib == null) remove("library") else putString("library", backupLib)
                if (backupPos < 0L) remove("position:https://www.youtube.com/watch?v=aqz-KE-bpKQ")
                else putLong("position:https://www.youtube.com/watch?v=aqz-KE-bpKQ", backupPos)
            }.commit()
        }
    }

    @Test fun ownedCategoryBarAndCreateFeedLifecycle() {
        val store = LibraryStore(context)
        val previous = store.read()
        try {
            store.write(previous.copy(custom = emptyList(), searches = listOf("best", "Funniest ever")))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: RivuViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
                compose.waitUntil(30_000) { vm.libraryReady }

                // Exactly the 5 fixed tabs + leading + button; zero generated chips
                compose.onNodeWithContentDescription("Create a feed").assertExists()
                fixedTabs.forEach { tab ->
                    compose.onNodeWithTag("feed-tabs").performScrollToNode(hasText(tab))
                    compose.onAllNodesWithText(tab).onFirst().assertExists()
                }
                compose.onNodeWithText("Funniest ever").assertDoesNotExist()
                compose.onNodeWithText("best").assertDoesNotExist()

                // Open Create a feed sheet, enter structured natural language, then Cancel -> no tab added
                compose.onNodeWithContentDescription("Create a feed").performClick()
                compose.onNodeWithTag("feed-editor-sheet").assertExists()
                compose.onNodeWithTag("feed-description-input")
                    .performTextInput("German A1 lessons explained in Arabic under 15 minutes")
                compose.onNodeWithTag("feed-topic-input").performScrollTo().assertTextContains("German A1")
                compose.onNodeWithTag("feed-duration-input").performScrollTo().assertTextContains("900")
                compose.onNodeWithText("Cancel").performScrollTo().performClick()
                compose.waitForIdle()
                assertTrue(vm.library.tabs.isEmpty())

                // Create and save custom feed -> appears after Podcasts
                compose.onNodeWithContentDescription("Create a feed").performClick()
                compose.onNodeWithTag("feed-description-input")
                    .performTextInput("German A1 lessons explained in Arabic under 15 minutes")
                compose.onNodeWithTag("feed-name-input").performScrollTo().performTextClearance()
                compose.onNodeWithTag("feed-name-input").performScrollTo().performTextInput("Deutsch AR")
                compose.onNodeWithTag("feed-save-button").performScrollTo().performClick()
                compose.waitUntil(10_000) { vm.library.tabs.any { it.name == "Deutsch AR" } }
                compose.onNodeWithTag("feed-tabs").performScrollToNode(hasText("Deutsch AR"))
                compose.onNodeWithText("Deutsch AR").assertExists()

                // Deleting active custom feed returns to Home and offers Undo
                scenario.onActivity { vm.deleteFeed(vm.library.tabs.first { it.name == "Deutsch AR" }) }
                compose.waitUntil(10_000) { vm.route == Route(RouteKind.HOME) }
                assertTrue(vm.library.tabs.isEmpty())
                assertNotNull(vm.undo)
            }
        } finally {
            runBlocking { store.awaitWrites() }
            store.write(previous)
        }
    }

    @Test fun cachedHomeStartupAndRankingPerformanceAndWorkManagerRevocation() = runBlocking {
        val now = System.currentTimeMillis()
        val pool = List(100) { i ->
            Video(
                url = "https://www.youtube.com/watch?v=vid${i.toString().padStart(8, '0')}",
                title = listOf("German A1 Arabic lesson $i", "Kotlin Android guide $i", "Football tactics $i", "Science space $i", "Cooking recipe $i")[i % 5],
                author = "Creator ${i % 20}",
                authorUrl = "https://www.youtube.com/channel/UC" + ('A' + (i % 20)).toString().repeat(22),
                duration = 480,
                uploadedAt = now - (i + 1) * 30 * 60_000L,
                language = if (i % 5 == 0) "ar" else "en",
                observed = now,
            )
        }
        val profile = LibraryData(prefs = Preferences(topics = listOf("German A1", "Android"), languages = listOf("ar", "en")))
        val home = Route(RouteKind.HOME)
        val store = LibraryStore(context)
        val oldData = store.read()
        val discovery = Discovery.get(context)
        val oldOpts = discovery.options.value
        try {
            store.homePreview(profile.cacheKey(), pool)
            val cacheTimes = List(15) {
                val t0 = System.nanoTime()
                val loaded = store.homePreview(profile.cacheKey())
                val validated = FeedPolicy(profile, home, now).publish(loaded)
                assertTrue(validated.isNotEmpty())
                (System.nanoTime() - t0) / 1e6
            }.drop(3).sorted()
            val rankTimes = List(25) {
                val t0 = System.nanoTime()
                val ranked = HybridRanker.rank(pool, profile, home, now)
                assertEquals(100, ranked.size)
                assertTrue(ranked.zipWithNext().none { (a, b) -> a.video.creator() == b.video.creator() })
                (System.nanoTime() - t0) / 1e6
            }.drop(5).sorted()
            Log.i(
                "RivuBench",
                "cachedHomeMs p50=${"%.2f".format(cacheTimes[cacheTimes.size / 2])} p95=${"%.2f".format(cacheTimes.last())} " +
                    "rank100Ms p50=${"%.2f".format(rankTimes[rankTimes.size / 2])} p95=${"%.2f".format(rankTimes.last())}",
            )

            // WorkManager scheduling & immediate revocation
            val wm = WorkManager.getInstance(context)
            discovery.configure(DiscoveryOptions(enabled = true, intervalHours = 3, approvedTopics = setOf("German A1")), profile)
            val scheduled = wm.getWorkInfosForUniqueWork(Discovery.PERIODIC).get()
            assertTrue("Expected scheduled periodic work", scheduled.any { !it.state.isFinished })

            discovery.configure(DiscoveryOptions(enabled = false), profile)
            val afterRevoke = wm.getWorkInfosForUniqueWork(Discovery.PERIODIC).get()
            assertTrue("Expected cancelled periodic work", afterRevoke.all { it.state == WorkInfo.State.CANCELLED || it.state.isFinished })
            // Zero feedback loop: library snapshot untouched
            assertEquals(oldData.searches, store.read().searches)
        } finally {
            discovery.configure(oldOpts, oldData)
            store.write(oldData)
        }
    }

    @Test fun allFourAiModesRealInferenceAndMusicIsolation() = runBlocking {
        assumeTrue("Pass -e allModes true with all 11 V2 assets staged", args.getString("allModes") == "true")
        assumeTrue(AI_SUPPORTED && ONNX_SUPPORTED)
        val files = ModelFiles(context, this)
        val dir = files.installed
        for (mode in ModeId.entries) {
            assertTrue("Missing or corrupt V2 assets for ${mode.label} in $dir", mode.manifest().all { it.valid(dir) })
        }

        val now = System.currentTimeMillis()
        val tenYearsAgo = now - 10L * 365 * 24 * HOUR
        val candidates = listOf(
            Video("https://www.youtube.com/watch?v=gerA1ar0001", "تعلم اللغة الألمانية A1 للمبتدئين شرح بالعربية", "Deutsch Arabisch", "https://www.youtube.com/channel/UC" + "A".repeat(22), duration = 600, uploadedAt = now - 2 * HOUR, language = "ar", observed = now),
            Video("https://www.youtube.com/watch?v=gerA1de0002", "Deutsch lernen A1 Dialoge für Anfänger", "Hallo Deutsch", "https://www.youtube.com/channel/UC" + "B".repeat(22), duration = 540, uploadedAt = now - 3 * HOUR, language = "de", observed = now),
            Video("https://www.youtube.com/watch?v=andKot00003", "Android Kotlin Jetpack Compose Tutorial", "Dev Academy", "https://www.youtube.com/channel/UC" + "C".repeat(22), duration = 900, uploadedAt = now - 4 * HOUR, language = "en", observed = now),
            Video("https://www.youtube.com/watch?v=footbl00004", "Champions League Football Goals Highlights", "Sports Daily", "https://www.youtube.com/channel/UC" + "D".repeat(22), duration = 420, uploadedAt = now - HOUR, language = "en", observed = now),
            Video("https://www.youtube.com/watch?v=cookin00005", "Easy Sourdough Bread Baking Recipe", "Home Kitchen", "https://www.youtube.com/channel/UC" + "E".repeat(22), duration = 720, uploadedAt = now - HOUR, language = "en", observed = now),
            Video("https://www.youtube.com/watch?v=gaming00006", "Top 10 Open World RPG Gameplay Clips", "Game Zone", "https://www.youtube.com/channel/UC" + "F".repeat(22), duration = 660, uploadedAt = now - HOUR, language = "en", observed = now),
        )
        val oldMusicHit = Video(
            url = "https://www.youtube.com/watch?v=oldMus20120",
            title = "Fairuz - Kifak Inta (Official Audio)",
            author = "Fairuz - Topic",
            authorUrl = "https://www.youtube.com/channel/UC" + "M".repeat(22),
            duration = 240,
            uploadedAt = tenYearsAgo,
            details = "Music Arabic Classic",
            observed = now,
        )
        val freshMusicOther = Video(
            url = "https://www.youtube.com/watch?v=newMus20260",
            title = "Modern Synth - Neon Lights (Official Music Video)",
            author = "SynthVEVO",
            authorUrl = "https://www.youtube.com/channel/UC" + "N".repeat(22),
            duration = 210,
            uploadedAt = now - HOUR,
            details = "Music Electronic",
            observed = now,
        )
        val home = Route.home()
        val music = Route.music()
        val baseProfile = LibraryData(
            subscriptions = listOf(Subscription(oldMusicHit.authorUrl, oldMusicHit.author, "")),
            liked = listOf(oldMusicHit),
            history = listOf(oldMusicHit),
            signals = listOf(ViewSignal(oldMusicHit.url, 480_000, now - 24 * HOUR, title = oldMusicHit.title, authorUrl = oldMusicHit.authorUrl, short = false, effectiveMs = 480_000, coverageMs = 240_000, replays = 2)),
            prefs = Preferences(ai = true, topics = listOf("German A1 lessons explained in Arabic"), languages = listOf("ar", "de")),
        )

        val baselineOrder = HybridRanker.rank(candidates, baseProfile, home, now)
        Log.i("RivuBench", "mode=Baseline top=${baselineOrder.first().video.url.takeLast(11)} score=${"%.3f".format(baselineOrder.first().score)} pssKiB=${Debug.getPss()}")

        val engine = SemanticEngine(context, files)
        engine.active = true
        try {
            // Test all 4 V2 text-only hybrid modes (Stage 1 encoder + Stage 2 dedicated reranker)
            for (mode in ModeId.entries) {
                files.select(mode)
                withTimeout(30_000) { files.state.first { it.ready } }
                val prof = baseProfile.copy(prefs = baseProfile.prefs.copy(mode = mode))

                // Background non-charging check: AI runs small batch on battery; AI Pro/Super/Ultra skip heavy reranking
                if (mode != ModeId.AI) {
                    val bgNoCharge = engine.prepare(prof, home, null, candidates, background = true, charging = false, maxRerankOverride = 6)
                    assertNotNull("Stage 1 retrieval still available for ${mode.label}", bgNoCharge)
                    val bgTel = engine.lastTelemetry.value
                    assertNotNull(bgTel)
                    assertEquals(0, bgTel!!.rerankedPairs)
                    assertEquals("charging_required_background", bgTel.rerankSkippedReason)
                    assertEquals(0L, bgTel.imageBytesSeen)
                }

                // Clear caches so cold run measures real Stage 1 + Stage 2 execution cleanly
                engine.releaseAndClear(clear = true)
                engine.active = true

                // Stage-1-only ablation on identical candidates
                val tS1 = System.nanoTime()
                val semStage1 = engine.prepare(prof, home, null, candidates, background = false, charging = true, maxRerankOverride = 6, skipRerankForAblation = true)
                val s1Ms = (System.nanoTime() - tS1) / 1e6
                assertNotNull("Expected Stage 1 scorer for ${mode.label}", semStage1)
                val s1Tel = requireNotNull(engine.lastTelemetry.value)
                assertEquals(0, s1Tel.rerankedPairs)
                val s1Ranked = HybridRanker.rank(candidates, prof, home, now, semantic = semStage1)
                val s1Germ = semStage1!!.similarity(candidates[0]) ?: 0.0
                val s1Foot = semStage1.similarity(candidates[3]) ?: 0.0

                // Clear caches again so full cold two-stage run measures real Stage 1 + Stage 2 from cold state
                engine.releaseAndClear(clear = true)
                engine.active = true

                // Cold/uncached two-stage run (charging = true)
                val tCold = System.nanoTime()
                val sem = engine.prepare(prof, home, null, candidates, background = false, charging = true, maxRerankOverride = 6)
                val coldMs = (System.nanoTime() - tCold) / 1e6
                assertNotNull("Expected two-stage semantic scorer for ${mode.label}: ${engine.message.value}", sem)

                val tel = engine.lastTelemetry.value
                assertNotNull("Expected telemetry for ${mode.label}", tel)
                assertEquals(6, tel!!.encodedCount)
                assertEquals(6, tel.shortlistSize)
                assertEquals(6, tel.rerankedPairs)
                assertEquals(0L, tel.imageBytesSeen) // Strictly ZERO thumbnail bytes ever touched!

                val ranked = HybridRanker.rank(candidates, prof, home, now, semantic = sem)
                val topId = ranked.first().video.url.takeLast(11)
                val germSim = sem!!.similarity(candidates[0])
                val footSim = sem.similarity(candidates[3])
                assertNotNull(germSim)
                assertNotNull(footSim)
                assertTrue("${mode.label}: expected Arabic German A1 ($germSim) > Football ($footSim)", germSim!! > footSim!!)

                // Warm cached run
                val tWarm = System.nanoTime()
                val semCached = engine.prepare(prof, home, null, candidates, background = false, charging = true, maxRerankOverride = 6)
                val warmMs = (System.nanoTime() - tWarm) / 1e6
                assertNotNull(semCached)

                // Verify Music all-era exception & Home strict isolation under this mode (both cache orders!)
                val musicPool = FeedPolicy(prof, music, now).filter(listOf(freshMusicOther, oldMusicHit))
                assertTrue("${mode.label}: 10-year-old favorite must pass Music policy", musicPool.any { it.url == oldMusicHit.url })
                val homePool = FeedPolicy(prof, home, now).filter(candidates + oldMusicHit)
                assertFalse("${mode.label}: 10-year-old favorite must NEVER enter Home", homePool.any { it.url == oldMusicHit.url })
                val musicSem = engine.prepare(prof, music, null, musicPool, background = false, charging = true, maxRerankOverride = 2)
                assertNotNull(musicSem)
                val musicRanked = HybridRanker.rank(musicPool, prof, music, now, semantic = musicSem)
                assertEquals("${mode.label}: 10-year-old liked/replayed favorite must rank #1 in Music", oldMusicHit.url, musicRanked.first().video.url)

                Log.i(
                    "RivuBench",
                    "mode=${mode.label} s1OnlyMs=${"%.1f".format(s1Ms)} s1Top=${s1Ranked.first().video.url.takeLast(11)} s1Germ=${"%.3f".format(s1Germ)} s1Foot=${"%.3f".format(s1Foot)} " +
                        "coldMs=${"%.1f".format(coldMs)} warmMs=${"%.1f".format(warmMs)} " +
                        "encLoadMs=${"%.1f".format(tel.encoderLoadMs)} encRunMs=${"%.1f".format(tel.encoderRunMs)} " +
                        "rrLoadMs=${"%.1f".format(tel.rerankerLoadMs)} rrRunMs=${"%.1f".format(tel.rerankerRunMs)} " +
                        "encoded=${tel.encodedCount} reranked=${tel.rerankedPairs} moved=${tel.positionChanges} imgBytes=${tel.imageBytesSeen} " +
                        "germSim=${"%.3f".format(germSim)} footSim=${"%.3f".format(footSim)} top=$topId " +
                        "musicTop=${musicRanked.first().video.url.takeLast(11)} pssKiB=${Debug.getPss()}",
                )
            }

            // Verify retired legacy asset detection + user-confirmed cleanup preserves verified V2 assets
            val fakeLegacy = File(dir, "mmproj-Q8_0.gguf").apply { writeText("legacy-projector-placeholder") }
            assertTrue(files.retiredBytes >= fakeLegacy.length())
            files.cleanRetiredAssets()
            withTimeout(15_000) {
                while (fakeLegacy.exists()) kotlinx.coroutines.delay(50)
            }
            assertEquals(0L, files.retiredBytes)
            assertTrue(ModeId.entries.all { m -> m.manifest().all { it.valid(dir) } })

            // Verify storage breakdown and distinct Qwen3 Q4 vs Q6 files (never shared as one asset!)
            assertTrue(files.sharedWithOtherModes(ModeId.SUPER).isEmpty())
            assertTrue(files.sharedWithOtherModes(ModeId.ULTRA).isEmpty())
            assertEquals(ModeId.SUPER.manifest().sumOf { it.bytes }, files.removableBytes(ModeId.SUPER, includeShared = false))
            assertEquals(ModeId.ULTRA.manifest().sumOf { it.bytes }, files.removableBytes(ModeId.ULTRA, includeShared = false))
        } finally {
            engine.releaseAndClear(clear = false)
        }
    }
}
