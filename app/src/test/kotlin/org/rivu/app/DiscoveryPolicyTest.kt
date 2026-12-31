package org.rivu.app

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class DiscoveryPolicyTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 14, 14, 0, 0, 0, utc).toInstant().toEpochMilli()

    private fun baseData() = LibraryData(
        subscriptions = listOf(Subscription("https://www.youtube.com/channel/UC" + "A".repeat(22), "Creator A", "")),
        prefs = Preferences(enabled = true, topics = listOf("German A1", "Android"), languages = listOf("ar")),
    )

    private fun baseOptions() = DiscoveryOptions(
        enabled = true,
        wifi = true,
        charging = false,
        approvedTopics = setOf("German A1", "Android"),
    )

    @Test fun policyRejectsCellularEvenWhenUnmetered() {
        fun ok(
            wifi: Boolean = true,
            validated: Boolean = true,
            free: Boolean = true,
            level: Int = 20,
            hot: Boolean = false,
            busy: Boolean = false,
            plugged: Boolean = true,
            powerSave: Boolean = false,
            captive: Boolean = false,
            storageLow: Boolean = false,
            vpn: Boolean = false,
            vpnWifiOk: Boolean = true,
        ) = eligible(true, validated, wifi, free, level, hot, busy, true, plugged, powerSave, captive, storageLow, vpn, vpnWifiOk)

        assertTrue(ok())
        assertFalse(ok(wifi = false))
        assertFalse(ok(validated = false))
        assertFalse(ok(free = false))
        assertFalse(ok(level = 19))
        assertTrue(ok(level = 20))
        assertFalse(ok(hot = true))
        assertFalse(ok(busy = true))
        assertFalse(ok(plugged = false))
        assertFalse(ok(powerSave = true))
        assertFalse(ok(captive = true))
        assertFalse(ok(storageLow = true))
        assertFalse(ok(vpn = true, vpnWifiOk = false))
        assertTrue(ok(vpn = true, vpnWifiOk = true))
    }

    @Test fun gateBlocksEveryRequiredPolicyConditionBeforeNetworkAccess() {
        val data = baseData()
        val opts = baseOptions()
        val env = DeviceEnvironment(batteryPercent = 20)

        fun check(
            o: DiscoveryOptions = opts,
            d: LibraryData = data,
            e: DeviceEnvironment = env,
            ts: Long = now,
            z: ZoneId = utc,
            lastSuccess: Long = 0L,
            lastActive: Long = now - HOUR,
            backoff: Long = 0L,
            manual: Boolean = false,
        ) = evaluateDiscoveryGate(o, d, e, ts, z, lastSuccess, lastActive, backoff, manual)

        // Baseline eligible
        assertTrue(check().allowed)
        // No consent
        assertFalse(check(o = opts.copy(enabled = false)).allowed)
        // Private mode
        assertFalse(check(d = data.copy(prefs = data.prefs.copy(privateMode = true))).allowed)
        // Paused for 24h
        assertFalse(check(o = opts.copy(pausedUntilMs = now + 24 * HOUR)).allowed)
        assertTrue(check(o = opts.copy(pausedUntilMs = now - 1)).allowed)
        // Battery 19% vs 20%
        assertFalse(check(e = env.copy(batteryPercent = 19)).allowed)
        assertTrue(check(e = env.copy(batteryPercent = 20)).allowed)
        // Low storage
        assertFalse(check(e = env.copy(storageLow = true)).allowed)
        assertFalse(check(e = env.copy(freeStorageBytes = 50_000_000L)).allowed)
        // Battery Saver
        assertFalse(check(e = env.copy(powerSaveMode = true)).allowed)
        // Metered Wi-Fi, captive portal, unmetered cellular, unknown VPN route, heat, playback, foreground
        assertFalse(check(e = env.copy(unmetered = false)).allowed)
        assertFalse(check(e = env.copy(captivePortal = true)).allowed)
        assertFalse(check(e = env.copy(wifi = false, unmetered = true)).allowed)
        assertFalse(check(e = env.copy(vpnActive = true, vpnWifiConfirmed = false)).allowed)
        assertTrue(check(e = env.copy(vpnActive = true, vpnWifiConfirmed = true)).allowed)
        assertFalse(check(e = env.copy(thermalModerateOrHigher = true)).allowed)
        assertFalse(check(e = env.copy(playbackActive = true)).allowed)
        assertFalse(check(e = env.copy(foregroundBrowsing = true), manual = false).allowed)
        assertTrue(check(e = env.copy(foregroundBrowsing = true), manual = true).allowed)
        // Charging required
        assertFalse(check(o = opts.copy(charging = true), e = env.copy(charging = false)).allowed)
        assertTrue(check(o = opts.copy(charging = true), e = env.copy(charging = true)).allowed)
        // Manual-only cadence blocks periodic, allows manual
        assertFalse(check(o = opts.copy(intervalHours = 0), manual = false).allowed)
        assertTrue(check(o = opts.copy(intervalHours = 0), manual = true).allowed)
        // Inactivity: 48h slows down to 24h cadence; 7 days suspends periodic until user returns
        assertFalse(check(lastActive = now - 50 * HOUR, lastSuccess = now - 6 * HOUR).allowed)
        assertTrue(check(lastActive = now - 50 * HOUR, lastSuccess = now - 25 * HOUR).allowed)
        assertFalse(check(lastActive = now - 168 * HOUR, lastSuccess = now - 48 * HOUR).allowed)
        assertTrue(check(o = opts.copy(publicFeeds = true), lastActive = now - 180 * HOUR, lastSuccess = now - 25 * HOUR).allowed)
        assertFalse(check(o = opts.copy(publicFeeds = true), lastActive = now - 180 * HOUR, lastSuccess = now - 6 * HOUR).allowed)
        // Backoff honored
        assertFalse(check(backoff = now + 30 * 60_000L).allowed)
    }

    @Test fun quietHoursAcrossMidnightAndTimeZoneChanges() {
        val start = 22 * 60 // 22:00
        val end = 7 * 60 // 07:00
        fun ts(h: Int, m: Int, zone: ZoneId = utc) = ZonedDateTime.of(2026, 12, 14, h, m, 0, 0, zone).toInstant().toEpochMilli()

        assertFalse(isQuietHours(ts(21, 59), utc, start, end))
        assertTrue(isQuietHours(ts(22, 0), utc, start, end))
        assertTrue(isQuietHours(ts(2, 30), utc, start, end))
        assertTrue(isQuietHours(ts(6, 59), utc, start, end))
        assertFalse(isQuietHours(ts(7, 0), utc, start, end))

        // Timezone shift: 04:00 UTC is 23:00 in America/New_York (quiet!) vs 09:30 in Asia/Kolkata (not quiet!)
        val fourUtc = ts(4, 0, utc)
        assertTrue(isQuietHours(fourUtc, ZoneId.of("America/New_York"), start, end))
        assertFalse(isQuietHours(fourUtc, ZoneId.of("Asia/Kolkata"), start, end))

        val endAfter = nextQuietHoursEndMs(ts(23, 0), utc, start, end)
        assertEquals(ZonedDateTime.of(2026, 12, 15, 7, 0, 0, 0, utc).toInstant().toEpochMilli(), endAfter)
    }

    @Test fun explicitPhraseApprovalAndCustomFeedOptIn() {
        val feedOff = UserFeed(id = "f1", name = "German", topic = "German A1", language = "ar", under = 900, origin = "user", discoveryEnabled = false)
        val feedOn = UserFeed(id = "f2", name = "Android", topic = "Kotlin Android", origin = "user", discoveryEnabled = true)
        val data = baseData().copy(custom = listOf(feedOff, feedOn))

        // No approved phrases and refreshSubscriptions=false -> ZERO outbound sources (except opted-in custom feed)
        val noSources = DiscoveryTopics.planBackgroundSources(
            data.copy(custom = listOf(feedOff)),
            DiscoveryOptions(enabled = true, refreshSubscriptions = false, searchTopics = true, approvedTopics = emptySet()),
            slot = 0,
            channelDue = false,
        )
        assertTrue(noSources.isEmpty())

        // No approved phrases with refreshSubscriptions=true -> ONLY subscribed channels, zero topic searches
        val subsOnly = DiscoveryTopics.planBackgroundSources(
            data.copy(custom = listOf(feedOff)),
            DiscoveryOptions(enabled = true, refreshSubscriptions = true, searchTopics = true, approvedTopics = emptySet()),
            slot = 0,
            channelDue = false,
        )
        assertTrue(subsOnly.isNotEmpty())
        assertTrue(subsOnly.all { it.isChannel })

        // Opted-in custom feed joins discovery; non-opted-in custom feed does NOT
        val withCustom = DiscoveryTopics.planBackgroundSources(
            data,
            DiscoveryOptions(enabled = true, refreshSubscriptions = false, searchTopics = false),
            slot = 0,
            channelDue = false,
        )
        assertEquals(1, withCustom.size)
        assertEquals("custom:f2", withCustom.single().sourceId)
    }

    @Test fun rollingBudgetLedgerAndLocalHttpFixtureEnforceLimitsAndRetryAfter() {
        val ledger = RollingBudgetLedger()
        val reqs = AtomicInteger(0)
        val bytes = AtomicLong(0L)

        // Reserve up to per-run cap of 20 requests
        repeat(20) {
            val e = ledger.reserveRequest(now + it * 1000L, reqs.get(), bytes.get(), 20, 5_000_000L, 100, 25_000_000L)
            assertNotNull(e)
            reqs.incrementAndGet()
            ledger.recordBytes(e!!, 100_000L)
            bytes.addAndGet(100_000L)
        }
        // 21st request in same run blocked
        assertNull(ledger.reserveRequest(now + 25_000L, reqs.get(), bytes.get(), 20, 5_000_000L, 100, 25_000_000L))
        // Persisted across restart
        val reloaded = RollingBudgetLedger(ledger.encode(now + 30_000L))
        assertEquals(20, reloaded.rollingRequests(now + 30_000L))
        assertEquals(2_000_000L, reloaded.rollingBytes(now + 30_000L))
        // After 24h + 1 min, old entries roll off (true rolling 24h window!)
        assertEquals(0, reloaded.rollingRequests(now + 24 * HOUR + 60_000L))
        assertEquals(0L, reloaded.rollingBytes(now + 24 * HOUR + 60_000L))

        // HTTP 429 Retry-After honored
        assertEquals(120_000L, computeBackoffMs(1, "120", now))
        assertTrue(computeBackoffMs(1, null, now) >= 15 * 60_000L)

        // Local HTTP fixture server verifying bounded streaming & 429 handling
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val hitCount = AtomicInteger(0)
        server.createContext("/ok") { ex ->
            hitCount.incrementAndGet()
            val payload = ByteArray(1024) { 'x'.code.toByte() }
            ex.sendResponseHeaders(200, 0) // chunked unknown content-length!
            ex.responseBody.use { it.write(payload) }
        }
        server.createContext("/big") { ex ->
            hitCount.incrementAndGet()
            val payload = ByteArray(6000) { 'y'.code.toByte() }
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.createContext("/limit") { ex ->
            hitCount.incrementAndGet()
            ex.responseHeaders.add("Retry-After", "180")
            ex.sendResponseHeaders(429, -1)
            ex.close()
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val testLedger = RollingBudgetLedger()
            val runReq = AtomicInteger(0)
            val runByte = AtomicLong(0L)
            val maxBytes = 2048L
            val client = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                val e = testLedger.reserveRequest(now, runReq.get(), runByte.get(), 2, maxBytes, 10, maxBytes)
                    ?: throw IOException("Budget reached")
                runReq.incrementAndGet()
                val resp = chain.proceed(chain.request())
                val body = resp.body ?: return@addNetworkInterceptor resp
                val left = testLedger.remainingBytes(now, runByte.get(), maxBytes, maxBytes)
                val src = object : ForwardingSource(body.source()) {
                    var rem = left
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (rem <= 0L) throw IOException("Byte cap reached")
                        val n = super.read(sink, minOf(byteCount, rem))
                        if (n > 0) {
                            rem -= n
                            runByte.addAndGet(n)
                            testLedger.recordBytes(e, n)
                        }
                        return n
                    }
                }
                resp.newBuilder().body(src.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
            }.build()

            // Chunked 1024B response succeeds and accounts exact bytes
            client.newCall(Request.Builder().url("$baseUrl/ok").build()).execute().use { r ->
                assertEquals(200, r.code)
                assertEquals(1024, r.body!!.bytes().size)
            }
            assertEquals(1024L, testLedger.rollingBytes(now))

            // Oversized 6000B response aborts cleanly at 2048B ceiling
            var failed = false
            try {
                client.newCall(Request.Builder().url("$baseUrl/big").build()).execute().use { it.body!!.bytes() }
            } catch (_: IOException) {
                failed = true
            }
            assertTrue(failed)
            assertEquals(2048L, testLedger.rollingBytes(now))

            // 3rd call blocked before hitting server
            val hitsBefore = hitCount.get()
            var blocked = false
            try {
                client.newCall(Request.Builder().url("$baseUrl/limit").build()).execute().close()
            } catch (_: IOException) {
                blocked = true
            }
            assertTrue(blocked)
            assertEquals(hitsBefore, hitCount.get())
        } finally {
            server.stop(0)
        }
    }

    @Test fun onlyGenericCategoriesMayLeaveDevice() {
        val p = Preferences(topics = listOf("someone@example.com", "German", "a private diagnosis"))
        val d = LibraryData(prefs = p, searches = listOf("football near me", "football my address", "my name"))
        assertFalse(DiscoveryOptions().allowed(d))
        assertEquals(listOf("german", "football"), DiscoveryTopics.queue(d, emptySet()))
        assertEquals(listOf("football"), DiscoveryTopics.queue(d, setOf("german")))
        assertNull(DiscoveryTopics.sanitizeOutboundPhrase("someone@example.com"))
        assertNull(DiscoveryTopics.sanitizeOutboundPhrase("popular videos"))
        assertNull(DiscoveryTopics.sanitizeOutboundPhrase("best"))
        val private = d.copy(prefs = p.copy(privateMode = true))
        assertTrue(DiscoveryTopics.queue(private, emptySet()).isEmpty())
        assertFalse(DiscoveryOptions(enabled = true).allowed(private))
        assertEquals(listOf(2, 3, 1), listOf(1, 2, 3).rotateBy(4))
        assertEquals("football بالعربية", DiscoveryTopics.query("football", "ar"))
    }

    @Test fun tokensAndIntent() {
        assertEquals(
            listOf("ai", "a1", "c++", "c#", "kifach", "nt3lem", "كيفاش", "français", "deutsch"),
            Terms.words("AI A1 C++ C# kifach nt3lem كِيفاش français Deutsch"),
        )
        val q = "\"German A1\" C++"
        assertEquals(q, searchTermForRoute(Route(RouteKind.SEARCH, q, filter = "live")))
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", canonicalVideoUrl("https://www.youtube.com/live/aqz-KE-bpKQ?t=9"))
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", canonicalVideoUrl("https://music.youtube.com/watch?v=aqz-KE-bpKQ&list=RD1"))
        val a = Video("https://youtu.be/aqz-KE-bpKQ", "a")
        assertEquals(listOf(a), mergeVideos(listOf(a), listOf(a.copy(url = canonicalVideoUrl(a.url)))))
    }

    @Test fun subscriptionsStayChronologicalAndSearchKeepsIntent() {
        val a = Video("1", "football match", uploadedAt = 900)
        val b = Video("2", "German A1", uploadedAt = 100)
        val data = LibraryData(prefs = Preferences(topics = listOf("German A1")))
        assertEquals(a, HybridRanker.rank(listOf(b, a), data, Route(RouteKind.SUBSCRIPTIONS)).first().video)
        assertEquals(a, HybridRanker.rank(listOf(a, b), data, Route(RouteKind.SEARCH, "football")).first().video)
    }

    @Test fun verifiedAssetRefusesTruncationAndBitFlip() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val asset = Asset(
                path = "test.bin",
                localName = "test.bin",
                bytes = 3L,
                sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                repo = "test/repo",
                revision = "0".repeat(40),
                role = AssetRole.ENCODER,
                backend = RuntimeBackend.ONNX,
                license = "MIT",
                runtime = "test",
            )
            val file = asset.file(root)
            assertFalse(asset.valid(root))
            file.writeText("ab"); assertFalse(asset.valid(root))
            file.writeText("abc"); assertTrue(asset.valid(root))
            file.writeText("abd"); assertFalse(asset.valid(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
