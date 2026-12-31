package org.rivu.app

import android.app.Application
import android.content.Context
import android.net.*
import android.os.*
import androidx.core.content.edit
import androidx.work.*
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.*
import org.json.JSONArray
import org.json.JSONObject

internal val backgroundClient = ThreadLocal<OkHttpClient?>()

internal fun ConnectivityManager.validatedWifi(network: Network?): Boolean {
    val caps = getNetworkCapabilities(network) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
}

internal fun ConnectivityManager.probeNetworkState(network: Network?): Triple<Boolean, Boolean, Boolean> {
    // Returns Triple(vpnActive, vpnWifiConfirmed, directValidatedUnmeteredWifi)
    val caps = getNetworkCapabilities(network) ?: return Triple(false, false, false)
    val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    if (!isVpn) {
        val okWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        return Triple(false, true, okWifi)
    }
    // VPN active: never bypass VPN by binding to an underlying non-VPN network; only confirm
    // whether an underlying validated, unmetered Wi-Fi network without captive portal exists.
    val vpnHasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
    val underlyingWifi = if (vpnHasWifi) true else {
        @Suppress("DEPRECATION")
        allNetworks.any { other -> other != network && validatedWifi(other) }
    }
    return Triple(true, underlyingWifi, underlyingWifi)
}

internal data class Prepared(val items: List<Video> = emptyList(), val reasons: Map<String, String> = emptyMap())

internal data class DiscoveryRunSummary(
    val executed: Boolean,
    val status: String,
    val matchCount: Int = 0,
    val actualMode: String = "",
    val deferredReason: String = "",
    val eligibleAfterMs: Long = 0L,
)

/** The worker never writes a library snapshot. One atomic generation contains all ranked rows. */
internal class Discovery private constructor(
    private val app: Application,
    private val clock: DiscoveryClock = SystemDiscoveryClock,
    internal val config: DiscoveryPolicyConfig = DiscoveryPolicyConfig(),
) {
    companion object {
        internal const val PERIODIC = "rivu.discovery"
        internal const val AFTER_CLOSE = "rivu.discovery.afterClose"
        internal const val MANUAL = "rivu.refresh"
        internal const val AI_PERIODIC = "rivu.ai.prepare"
        internal const val AI_SOON = "rivu.ai.prepare.soon"
        @Volatile private var instance: Discovery? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Discovery(context.applicationContext as Application).also { instance = it }
        }
    }

    private val prefs = app.getSharedPreferences("discovery_v1", 0)
    private val quota = app.getSharedPreferences("discovery_usage_v1", 0)
    private val store = LibraryStore(app)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val battery = app.getSystemService(BatteryManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val work get() = WorkManager.getInstance(app)
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val ledger = RollingBudgetLedger(quota.getString("ledger", "[]").orEmpty())

    val images = DiscoveryImages(app)
    val models = ModelFiles(app, scope)
    val semantic = SemanticEngine(app, models)

    init {
        models.beforeRemove = { semantic.releaseAndClear(clear = true) }
        scope.launch { images.refreshEmptyState() }
    }

    private fun readOptions(): DiscoveryOptions = DiscoveryOptions(
        enabled = prefs.getBoolean("enabled", false),
        wifi = prefs.getBoolean("wifi", true),
        charging = prefs.getBoolean("charging", false),
        calls = prefs.getInt("calls", config.maxRequestsPer24h),
        megabytes = prefs.getInt("mb", (config.maxBytesPer24h / 1_000_000L).toInt()),
        cacheMb = prefs.getInt("cache", (config.maxCacheBytes / 1_000_000L).toInt()),
        excluded = prefs.getStringSet("excluded", emptySet()).orEmpty().toSet(),
        refreshSubscriptions = prefs.getBoolean("refreshSubs", true),
        searchTopics = prefs.getBoolean("searchTopics", true),
        discoverCreators = prefs.getBoolean("discoverCreators", true),
        publicFeeds = prefs.getBoolean("publicFeeds", false),
        intervalHours = prefs.getInt("intervalHours", config.defaultIntervalHours),
        quietEnabled = prefs.getBoolean("quietEnabled", false),
        quietStartMinutes = prefs.getInt("quietStart", 22 * 60),
        quietEndMinutes = prefs.getInt("quietEnd", 7 * 60),
        pausedUntilMs = prefs.getLong("pausedUntil", 0L),
        approvedTopics = prefs.getStringSet("approvedTopics", emptySet()).orEmpty().toSet(),
        excludedChannels = prefs.getStringSet("excludedChannels", emptySet()).orEmpty().toSet(),
        enabledCustomFeeds = prefs.getStringSet("enabledCustomFeeds", emptySet()).orEmpty().toSet(),
    )

    val options = MutableStateFlow(readOptions())
    val status = MutableStateFlow(prefs.getString("status", "Idle").orEmpty())
    val last = MutableStateFlow(prefs.getLong("last", 0L))
    val lastAttempt = MutableStateFlow(prefs.getLong("lastAttempt", 0L))
    val eligibleAfter = MutableStateFlow(prefs.getLong("eligibleAfter", 0L))
    val deferredReason = MutableStateFlow(prefs.getString("deferredReason", "").orEmpty())
    val actualMode = MutableStateFlow(prefs.getString("actualMode", "").orEmpty())
    val matchCount = MutableStateFlow(prefs.getInt("matchCount", 0))
    val bytes = MutableStateFlow(prefs.getLong("size", 0L))
    val rollingRequests = MutableStateFlow(ledger.rollingRequests(clock.wallMs()))
    val rollingBytes = MutableStateFlow(ledger.rollingBytes(clock.wallMs()))

    @Volatile var foregroundBrowsing: Boolean = false
    private val epoch get() = prefs.getLong("epoch", 0L)
    private val now get() = clock.wallMs()
    @Volatile private var running: Job? = null
    @Volatile private var activeClient: OkHttpClient? = null

    fun recordUserActivity() {
        prefs.edit { putLong("lastUserActive", now) }
    }

    private fun constraints(o: DiscoveryOptions): Constraints = Constraints.Builder()
        .setRequiredNetworkType(if (o.wifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .setRequiresCharging(o.charging)
        .build()

    @Synchronized fun schedule(data: LibraryData, replace: Boolean = false) {
        val o = options.value
        val activeNow = o.enabled && data.prefs.enabled && !data.prefs.privateMode
        if (activeNow && o.intervalHours > 0) {
            val hours = o.intervalHours.coerceIn(1, 24).toLong()
            val request = PeriodicWorkRequestBuilder<DiscoveryWorker>(hours, TimeUnit.HOURS)
                .setConstraints(constraints(o))
                .build()
            work.enqueueUniquePeriodicWork(
                PERIODIC,
                if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        } else {
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(AFTER_CLOSE)
            if (!activeNow) work.cancelUniqueWork(MANUAL)
        }
    }

    // A periodic run can land while the user is browsing. Catch up after leaving,
    // without bypassing the normal cadence, quiet hours or network restrictions.
    @Synchronized fun scheduleAfterClose(data: LibraryData): Boolean {
        val o = options.value
        if (!o.allowed(data, now) || o.intervalHours <= 0 ||
            (last.value > 0L && now - last.value < o.intervalHours * HOUR - 60_000L)) return false
        work.enqueueUniqueWork(AFTER_CLOSE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DiscoveryWorker>().setInitialDelay(10, TimeUnit.SECONDS)
                .setConstraints(constraints(o)).build())
        return true
    }

    fun scheduleAiPreparation(data: LibraryData, checkSoon: Boolean = false) {
        if (!data.prefs.ai || !data.prefs.enabled || data.prefs.privateMode || !models.isAbiSupported(data.prefs.mode)) {
            work.cancelUniqueWork(AI_PERIODIC)
            work.cancelUniqueWork(AI_SOON)
            return
        }
        val limits = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build()
        work.enqueueUniquePeriodicWork(AI_PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AiPreparationWorker>(30, TimeUnit.MINUTES).setConstraints(limits).build())
        if (checkSoon) work.enqueueUniqueWork(AI_SOON, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AiPreparationWorker>().setInitialDelay(10, TimeUnit.SECONDS).setConstraints(limits).build())
    }

    /** Warm only new cached candidates; never publish over a changed profile or a foreground feed. */
    suspend fun prepareCachedAi() {
        if (!lock.tryLock()) return
        var activated = false
        try {
            store.awaitWrites()
            val data = store.read()
            if (!canPrepareAi(data, probeEnvironment(cm.activeNetwork))) return
            // Score one bounded batch per wakeup. Live expires too quickly for
            // a cached pass, and subscription uploads are chronological.
            val routes = listOf(Route.home(), Route.music(), Route.podcasts())
            val cursor = prefs.getLong("aiCursor", 0L)
            val (route, original) = routes.rotateBy(cursor).firstNotNullOfOrNull { candidate ->
                val key = data.previewKey(candidate.destination)
                val processed = prefs.getStringSet("aiPrepared:${data.prefs.mode.name}:$key", emptySet()).orEmpty()
                val preview = store.feedPreview(candidate.destination, key)
                if (preview.any { canonicalVideoUrl(it.url) !in processed }) candidate to preview else null
            } ?: return
            prefs.edit { putLong("aiCursor", (routes.indexOf(route) + 1).toLong()) }
            val key = data.previewKey(route.destination)
            val cached = FeedPolicy(data, route).filter(original)
            val processedKey = "aiPrepared:${data.prefs.mode.name}:$key"
            val processed = prefs.getStringSet(processedKey, emptySet()).orEmpty().toSet()
            val fresh = cached.filter { canonicalVideoUrl(it.url) !in processed }.take(36)
            if (fresh.isEmpty()) return
            semantic.active = true
            activated = true
            val job = currentCoroutineContext().job
            val sem = coroutineScope {
                val monitor = launch {
                    while (isActive) {
                        delay(1_000L)
                        if (!canPrepareAi(store.read(), probeEnvironment(cm.activeNetwork))) {
                            job.cancel(CancellationException("AI preparation conditions changed"))
                        }
                    }
                }
                try {
                    withTimeoutOrNull(75_000L) {
                        semantic.prepare(data.profile(), route, null, fresh, background = true,
                            charging = probeEnvironment(cm.activeNetwork).charging)
                    }
                } finally { monitor.cancel() }
            } ?: return
            currentCoroutineContext().ensureActive()
            store.awaitWrites()
            val latest = store.read()
            if (!canPrepareAi(latest, probeEnvironment(cm.activeNetwork)) || latest.cacheKey(route.destination) != data.cacheKey(route.destination)) return
            val current = store.feedPreview(route.destination, key)
            if (current.map { canonicalVideoUrl(it.url) } != original.map { canonicalVideoUrl(it.url) }) return
            val ranked = HybridRanker.rank(cached, latest.profile(), route, semantic = sem).map { it.video }
            val ids = fresh.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
            store.feedPreview(route.destination, key, FeedPolicy(latest, route).publish(mergeVideos(ranked, current)))
            prefs.edit { putStringSet(processedKey, (processed + ids).toList().takeLast(500).toSet()) }
        } finally {
            if (activated) withContext(NonCancellable) {
                semantic.releaseAndClear(clear = false)
                val latest = store.read().prefs
                semantic.active = latest.ai && latest.enabled && !latest.privateMode
            }
            lock.unlock()
        }
    }

    /** Revocation persists synchronously BEFORE cancelling scheduled/active jobs, HTTP calls, scoring, or writes. */
    @Synchronized fun configure(o: DiscoveryOptions, data: LibraryData, clearPrevious: Boolean = false) {
        options.value = o
        val revoking = !o.enabled || o.pausedUntilMs > now
        val nextEpoch = epoch + 1
        // Persist synchronously FIRST so any running worker immediately sees revoked consent / new epoch.
        prefs.edit(commit = true) {
            putBoolean("enabled", o.enabled)
            putBoolean("wifi", o.wifi)
            putBoolean("charging", o.charging)
            putInt("calls", o.calls)
            putInt("mb", o.megabytes)
            putInt("cache", o.cacheMb)
            putStringSet("excluded", o.excluded)
            putBoolean("refreshSubs", o.refreshSubscriptions)
            putBoolean("searchTopics", o.searchTopics)
            putBoolean("discoverCreators", o.discoverCreators)
            putBoolean("publicFeeds", o.publicFeeds)
            putInt("intervalHours", o.intervalHours)
            putBoolean("quietEnabled", o.quietEnabled)
            putInt("quietStart", o.quietStartMinutes)
            putInt("quietEnd", o.quietEndMinutes)
            putLong("pausedUntil", o.pausedUntilMs)
            putStringSet("approvedTopics", o.approvedTopics)
            putStringSet("excludedChannels", o.excludedChannels)
            putStringSet("enabledCustomFeeds", o.enabledCustomFeeds)
            putLong("epoch", nextEpoch)
            if (revoking) {
                putString("deferredReason", if (!o.enabled) "Smart Discovery is off" else "Paused for 24 hours")
                putLong("eligibleAfter", if (o.pausedUntilMs > now) o.pausedUntilMs else 0L)
            }
        }
        invalidate(clear = revoking || clearPrevious)
        semantic.active = data.prefs.ai && data.prefs.enabled && !data.prefs.privateMode
        schedule(data, replace = true)
    }

    fun pauseFor24Hours(data: LibraryData) {
        val until = now + 24 * HOUR
        configure(options.value.copy(pausedUntilMs = until), data)
        report("Paused for 24 hours", deferred = "Paused for 24 hours", nextEligible = until)
    }

    fun resumeFromPause(data: LibraryData) {
        configure(options.value.copy(pausedUntilMs = 0L), data)
        report("Waiting for eligible refresh")
    }

    @Synchronized fun invalidate(clear: Boolean, profileUpdate: Boolean = false) {
        // Watch progress and ordinary library changes do not revoke consent.
        // apply() advances the process-local epoch immediately, without waiting
        // for disk on the player/UI thread. configure() still commits consent first.
        val worker = running
        if (profileUpdate && !clear && worker == null && !options.value.enabled) return
        worker?.cancel()
        activeClient?.dispatcher?.cancelAll()
        if (worker != null || !profileUpdate) semantic.close(clear = false)
        prefs.edit(commit = !profileUpdate) {
            putLong("epoch", epoch + 1)
            remove("leaseOwner")
            remove("leaseExpires")
            if (clear) {
                remove("feed").remove("feedBytes").remove("last").remove("channels")
                    .remove("size").remove("matchCount").remove("sourceStamps").remove("sourceCursor").remove("aiCursor")
                prefs.all.keys.filter { it.startsWith("aiPrepared:") }.forEach(::remove)
            }
        }
        if (clear) {
            bytes.value = 0L
            last.value = 0L
            matchCount.value = 0
            scope.launch { images.clear() }
        }
        work.cancelUniqueWork(MANUAL)
        if (!profileUpdate || clear) work.cancelUniqueWork(AFTER_CLOSE)
        if (!options.value.enabled) work.cancelUniqueWork(PERIODIC)
        report(if (options.value.enabled) "Waiting for eligible refresh" else "Off")
    }

    fun refresh(data: LibraryData) {
        val o = options.value
        if (!o.allowed(data, now)) return
        report("Queued · waiting for network and power")
        work.enqueueUniqueWork(
            MANUAL,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DiscoveryWorker>()
                .setConstraints(constraints(o))
                .setInputData(workDataOf("manual" to true))
                .build(),
        )
    }

    private fun overhead(): Long = semantic.disk.sizeBytes() + 65_536L

    private fun report(
        s: String,
        deferred: String = "",
        nextEligible: Long = eligibleAfter.value,
        modeLabel: String? = null,
        matches: Int? = null,
    ) {
        status.value = s
        deferredReason.value = deferred
        eligibleAfter.value = nextEligible
        if (modeLabel != null) actualMode.value = modeLabel
        if (matches != null) matchCount.value = matches
        rollingRequests.value = ledger.rollingRequests(now)
        rollingBytes.value = ledger.rollingBytes(now)
        prefs.edit {
            putString("status", s)
            putString("deferredReason", deferred)
            putLong("eligibleAfter", nextEligible)
            if (modeLabel != null) putString("actualMode", modeLabel)
            if (matches != null) putInt("matchCount", matches)
        }
    }

    fun read(data: LibraryData, route: Route = Route.home()): Prepared = runCatching {
        val stamp = now
        if (!options.value.allowed(data, stamp) || stamp - last.value !in 0..(7 * 24 * HOUR)) return Prepared()
        if (route.isLiveDiscovery() && stamp - last.value >= LIVE_TTL_MS) return Prepared()
        val doc = JSONObject(prefs.getString("feed", null) ?: return Prepared())
        if (doc.getString("country") != data.country || doc.optInt("schema") != 4) return Prepared()
        val section = doc.optJSONObject(route.destination.name) ?: return Prepared()
        if (section.optString("key") != data.cacheKey(route.destination)) return Prepared()
        val rows = section.getJSONArray("rows")
        val reasons = mutableMapOf<String, String>()
        val videos = List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            store.video(row).also { reasons[it.url] = row.optString("reason") }
        }
        Prepared(FeedPolicy(data, route, stamp).publish(videos), reasons)
    }.getOrDefault(Prepared())

    private fun probeEnvironment(network: Network?): DeviceEnvironment {
        val active = network ?: cm.activeNetwork
        val caps = active?.let(cm::getNetworkCapabilities)
        val (vpnActive, vpnWifiConfirmed, directWifi) = cm.probeNetworkState(active)
        val freeSpace = runCatching { app.cacheDir.usableSpace }.getOrDefault(500_000_000L)
        val batPct = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).let {
            if (it in 0..100) it else 0
        }
        return DeviceEnvironment(
            hasNetwork = active != null && caps != null,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            wifi = if (vpnActive) vpnWifiConfirmed else directWifi,
            unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
            captivePortal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            vpnActive = vpnActive,
            vpnWifiConfirmed = vpnWifiConfirmed,
            batteryPercent = batPct,
            batteryLow = batPct < config.minBatteryPercent,
            storageLow = freeSpace < config.minFreeStorageBytes,
            freeStorageBytes = freeSpace,
            powerSaveMode = power.isPowerSaveMode,
            thermalModerateOrHigher = Build.VERSION.SDK_INT >= 29 && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE,
            charging = battery.isCharging,
            playbackActive = PlaybackService.playing.value || PlaybackService.starting.value,
            foregroundBrowsing = foregroundBrowsing,
        )
    }

    private fun stopUntil(until: Long, consecutiveFailures: Int = 1) {
        prefs.edit(commit = true) {
            putLong("backoff", until)
            putInt("failures", consecutiveFailures)
        }
    }

    @Synchronized private fun acquireLease(ownerId: String): Boolean {
        val currentOwner = prefs.getString("leaseOwner", null)
        val expires = prefs.getLong("leaseExpires", 0L)
        if (currentOwner != null && currentOwner != ownerId && now < expires) return false
        return prefs.edit().putString("leaseOwner", ownerId).putLong("leaseExpires", now + config.leaseDurationMs).commit()
    }

    @Synchronized private fun releaseLease(ownerId: String) {
        if (prefs.getString("leaseOwner", null) == ownerId) {
            prefs.edit(commit = true) { remove("leaseOwner").remove("leaseExpires") }
        }
    }

    private fun persistLedger() {
        val encoded = ledger.encode(now)
        quota.edit {
            putString("ledger", encoded)
            putInt("used", ledger.rollingRequests(now))
            putLong("received", ledger.rollingBytes(now))
        }
        rollingRequests.value = ledger.rollingRequests(now)
        rollingBytes.value = ledger.rollingBytes(now)
    }

    private fun client(
        n: Network,
        o: DiscoveryOptions,
        g: Long,
        runStartElapsed: Long,
        runRequests: AtomicInteger,
        runBytes: AtomicLong,
        vpnActive: Boolean,
    ): OkHttpClient {
        val max24hReq = o.calls.coerceAtLeast(1)
        val max24hBytes = o.megabytes.coerceAtLeast(1) * 1_000_000L
        val maxRunReq = minOf(config.maxRequestsPerRun, max24hReq)
        val maxRunBytes = minOf(config.maxBytesPerRun, max24hBytes)
        val builder = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .callTimeout(18, TimeUnit.SECONDS)
        // Bind sockets/DNS to the verified Wi-Fi network when no VPN is active to prevent cellular fallback.
        // When VPN is active, keep the active VPN route intact without bypassing the VPN.
        if (!vpnActive) {
            builder.socketFactory(n.socketFactory).dns(object : okhttp3.Dns {
                override fun lookup(hostname: String) = n.getAllByName(hostname).toList()
            })
        }
        return builder.addNetworkInterceptor { chain ->
            if (epoch != g || clock.elapsedMs() - runStartElapsed >= config.maxRunDurationMs) {
                throw IOException("Discovery stopped")
            }
            val env = probeEnvironment(cm.activeNetwork)
            if (!vpnActive && cm.activeNetwork != n) throw IOException("Network changed")
            if (!eligible(o.wifi, env.validated, env.wifi, env.unmetered, env.batteryPercent, env.thermalModerateOrHigher, env.playbackActive, o.charging, env.charging, env.powerSaveMode, env.captivePortal, env.storageLow, env.vpnActive, env.vpnWifiConfirmed)) {
                throw IOException("Discovery deferred")
            }
            if (now < prefs.getLong("backoff", 0L)) throw IOException("Provider backoff")
            val entry = ledger.reserveRequest(
                nowMs = now,
                runRequestsUsed = runRequests.get(),
                runBytesUsed = runBytes.get(),
                maxRunRequests = maxRunReq,
                maxRunBytes = maxRunBytes,
                max24hRequests = max24hReq,
                max24hBytes = max24hBytes,
            ) ?: throw IOException("Discovery budget reached")
            runRequests.incrementAndGet()
            persistLedger()

            val response = chain.proceed(chain.request())
            if (response.code == 429 || response.code == 503) {
                val fails = prefs.getInt("failures", 0) + 1
                val delayMs = computeBackoffMs(fails, response.header("Retry-After"), now)
                stopUntil(now + delayMs, fails)
                response.close()
                throw IOException("Provider backoff (${response.code})")
            }
            if (response.code == 403 || response.code == 401) {
                val fails = prefs.getInt("failures", 0) + 1
                if (fails >= 3) stopUntil(now + 6 * HOUR, fails)
                response.close()
                throw IOException("Provider denied (${response.code})")
            }
            val body = response.body ?: return@addNetworkInterceptor response
            val allowedBytes = ledger.remainingBytes(now, runBytes.get(), maxRunBytes, max24hBytes)
            val source = object : ForwardingSource(body.source()) {
                var remaining = allowedBytes
                var unflushed = 0L
                private fun flushQuota() {
                    if (unflushed > 0L) {
                        ledger.recordBytes(entry, unflushed)
                        runBytes.addAndGet(unflushed)
                        unflushed = 0L
                        persistLedger()
                    }
                }
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (remaining <= 0L || epoch != g || clock.elapsedMs() - runStartElapsed >= config.maxRunDurationMs) {
                        flushQuota()
                        throw IOException("Discovery byte or time limit reached")
                    }
                    val count = super.read(sink, minOf(byteCount, remaining))
                    if (count > 0L) {
                        remaining -= count
                        unflushed += count
                        if (unflushed >= 32_768L) flushQuota()
                    } else if (count == -1L) {
                        flushQuota()
                    }
                    return count
                }
                override fun close() {
                    flushQuota()
                    super.close()
                }
            }
            response.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
    }

    suspend fun run(manual: Boolean): DiscoveryRunSummary {
        if (!lock.tryLock()) return DiscoveryRunSummary(false, "Already running")
        val leaseOwner = UUID.randomUUID().toString()
        if (!acquireLease(leaseOwner)) {
            lock.unlock()
            return DiscoveryRunSummary(false, "Another run holds lease")
        }
        try {
            running = currentCoroutineContext().job
            val g = epoch
            val attemptTs = now
            lastAttempt.value = attemptTs
            prefs.edit { putLong("lastAttempt", attemptTs) }

            store.awaitWrites()
            val data = store.read()
            val o = options.value
            val activeNet = cm.activeNetwork
            val env = probeEnvironment(activeNet)

            // Daily maintenance when charging (folded into an eligible run)
            if (o.allowed(data, now) && now - prefs.getLong("cleanup", 0L) >= config.deepMaintenanceHours * HOUR && env.charging) {
                val prunedVectors = semantic.disk.prune()
                val feedSize = prefs.getLong("feedBytes", 0L)
                val usedImages = images.prune((o.cacheMb * 1_000_000L - prunedVectors - 65_536L - feedSize).coerceAtLeast(0L))
                synchronized(this) {
                    if (g != epoch) return DiscoveryRunSummary(false, "Invalidated")
                    prefs.edit {
                        if (now - last.value > 7 * 24 * HOUR) { remove("feed"); remove("feedBytes") }
                        val totalSize = usedImages + prunedVectors + 65_536L + prefs.getLong("feedBytes", 0L)
                        bytes.value = totalSize
                        putLong("cleanup", now).putLong("size", totalSize)
                    }
                }
            }

            val gate = evaluateDiscoveryGate(
                options = o,
                data = data,
                env = env,
                nowMs = now,
                zone = clock.zoneId(),
                lastSuccessMs = last.value,
                lastUserActiveMs = prefs.getLong("lastUserActive", 0L),
                backoffUntilMs = prefs.getLong("backoff", 0L),
                manual = manual,
                config = config,
            )
            if (!gate.allowed || activeNet == null || g != epoch) {
                val reason = gate.reason.ifBlank { "Deferred" }
                report(reason, deferred = reason, nextEligible = gate.eligibleAfterMs)
                return DiscoveryRunSummary(false, reason, deferredReason = reason, eligibleAfterMs = gate.eligibleAfterMs)
            }

            val runStartElapsed = clock.elapsedMs()
            val runRequests = AtomicInteger(0)
            val runBytes = AtomicLong(0L)
            val http = client(activeNet, o, g, runStartElapsed, runRequests, runBytes, env.vpnActive)
            activeClient = http
            report("Refreshing")
            val repo = ExtractorRepository(data.country)

            val runJob = currentCoroutineContext().job
            val netCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    if (network == activeNet || !probeEnvironment(cm.activeNetwork).wifi) {
                        http.dispatcher.cancelAll()
                        runJob.cancel(CancellationException("Network lost"))
                    }
                }
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val cur = probeEnvironment(cm.activeNetwork)
                    if (o.wifi && (!cur.wifi || !cur.unmetered || !cur.validated || cur.captivePortal)) {
                        http.dispatcher.cancelAll()
                        runJob.cancel(CancellationException("Network no longer eligible"))
                    }
                }
            }
            val callbackRegistered = runCatching {
                cm.registerDefaultNetworkCallback(netCallback)
                true
            }.getOrDefault(false)

            try {
                var summary = DiscoveryRunSummary(false, "Deferred")
                withTimeout(config.maxRunDurationMs) {
                    val monitor = launch {
                        while (isActive) {
                            delay(500)
                            val curEnv = probeEnvironment(cm.activeNetwork)
                            if (g != epoch || curEnv.playbackActive || (!manual && curEnv.foregroundBrowsing) ||
                                curEnv.powerSaveMode || curEnv.thermalModerateOrHigher ||
                                (o.charging && !curEnv.charging)
                            ) {
                                http.dispatcher.cancelAll()
                                runJob.cancel(CancellationException("Policy changed"))
                            }
                        }
                    }
                    try {
                        withContext(backgroundClient.asContextElement(http)) {
                            summary = collect(repo, data, o, g, env.charging)
                            if (summary.executed) {
                                withTimeoutOrNull(15_000L) {
                                    // Reserve requests for later searches instead of spending the day’s quota on images.
                                    val thumbnails = if (o.intervalHours == 1) emptyList() else read(data).items.take(3)
                                    images.warm(http, thumbnails) {
                                        epoch == g && probeEnvironment(cm.activeNetwork).let { cur ->
                                            cur.validated && (!o.wifi || (cur.wifi && cur.unmetered && !cur.captivePortal)) &&
                                                !cur.playbackActive && now >= prefs.getLong("backoff", 0L)
                                        }
                                    }
                                }
                                val fixed = overhead() + prefs.getLong("feedBytes", 0L)
                                val size = images.prune((o.cacheMb * 1_000_000L - fixed).coerceAtLeast(0L)) + fixed
                                synchronized(this@Discovery) {
                                    if (g == epoch) {
                                        bytes.value = size
                                        prefs.edit { putLong("size", size) }
                                        val nextDue = if (o.intervalHours > 0) now + o.intervalHours * HOUR else 0L
                                        report(
                                            s = "Ready · ${summary.matchCount} matches · 24h ${ledger.rollingRequests(now)} req · ${ledger.rollingBytes(now) / 1_000} kB",
                                            deferred = "",
                                            nextEligible = nextDue,
                                            modeLabel = summary.actualMode,
                                            matches = summary.matchCount,
                                        )
                                    }
                                }
                            }
                        }
                    } finally {
                        monitor.cancel()
                    }
                }
                return summary
            } finally {
                if (callbackRegistered) runCatching { cm.unregisterNetworkCallback(netCallback) }
                http.dispatcher.cancelAll()
                http.connectionPool.evictAll()
                repo.close()
                // Never leave native sessions loaded between background jobs.
                withContext(NonCancellable) {
                    semantic.releaseAndClear(clear = false)
                    store.awaitWrites()
                    val latest = store.read().prefs
                    semantic.active = latest.ai && latest.enabled && !latest.privateMode
                }
            }
        } catch (e: CancellationException) {
            val reason = e.message?.takeIf { it.isNotBlank() } ?: "Deferred · previous results kept"
            report(reason, deferred = reason)
            currentCoroutineContext().ensureActive()
            return DiscoveryRunSummary(false, reason, deferredReason = reason)
        } catch (e: Exception) {
            val reason = if (now < prefs.getLong("backoff", 0L)) "Provider backoff" else "Refresh failed · previous results kept"
            report(reason, deferred = reason)
            return DiscoveryRunSummary(false, reason, deferredReason = reason)
        } finally {
            activeClient = null
            running = null
            releaseLease(leaseOwner)
            lock.unlock()
        }
    }

    private suspend fun collect(
        repo: ExtractorRepository,
        data: LibraryData,
        o: DiscoveryOptions,
        g: Long,
        charging: Boolean,
    ): DiscoveryRunSummary {
        val cursorIndex = prefs.getLong("sourceCursor", 0L)
        val channelDue = now - prefs.getLong("channels", 0L) >= config.newChannelEvalHours * HOUR
        val planned = DiscoveryTopics.planBackgroundSources(data, o, cursorIndex, channelDue, config)
        if (planned.isEmpty()) {
            report("No approved discovery sources", deferred = "No approved sources")
            return DiscoveryRunSummary(false, "No approved discovery sources", deferredReason = "No approved sources")
        }

        val sourceStamps = runCatching { JSONObject(prefs.getString("sourceStamps", "{}") ?: "{}") }.getOrElse { JSONObject() }
        val dueSources = planned.filter { src ->
            val lastFetched = sourceStamps.optLong(src.sourceId, 0L)
            now - lastFetched >= minOf(config.sourceFreshnessMs, o.intervalHours.coerceAtLeast(1) * HOUR - 60_000L)
        }
        val sourcesToFetch = if (dueSources.isEmpty()) planned.take(1) else dueSources

        val candidates = linkedMapOf<String, Video>()
        val provenance = mutableMapOf<String, String>()
        val channels = hashSetOf<String>()
        val httpPermits = kotlinx.coroutines.sync.Semaphore(config.maxConcurrentHttpCalls)
        var completedSources = 0

        for (batch in sourcesToFetch.chunked(config.maxConcurrentHttpCalls)) {
            currentCoroutineContext().ensureActive()
            val results = supervisorScope {
                batch.map { src ->
                    async {
                        src to cancellableResult { httpPermits.withPermit { repo.first(src.route) } }
                    }
                }.awaitAll()
            }
            for ((src, res) in results) {
                res.onSuccess { page ->
                    completedSources++
                    sourceStamps.put(src.sourceId, now)
                    page.state.items.filter { it.kind == ItemKind.VIDEO && !it.short }.take(60).forEach { v ->
                        if (candidates.size >= config.maxCandidates) return@forEach
                        val id = canonicalVideoUrl(v.url)
                        val cid = channelId(v.authorUrl) ?: v.creator()
                        if (channels.size >= config.maxChannels && cid !in channels) return@forEach
                        val prior = candidates[id]
                        if (prior == null || v.observed > prior.observed ||
                            (v.observed == prior.observed && prior.liveNow && !v.liveNow)) {
                            candidates[id] = v
                            channels.add(cid)
                            provenance[id] = src.label
                        }
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    // Stop cleanly on budget/backoff without advancing cursor past unprocessed sources.
                    if (now < prefs.getLong("backoff", 0L)) throw err
                }
            }
        }

        if (completedSources == 0) {
            if (ledger.rollingRequests(now) >= o.calls || ledger.rollingBytes(now) >= o.megabytes * 1_000_000L) {
                report("Daily discovery limit reached", deferred = "Daily discovery limit reached")
                return DiscoveryRunSummary(false, "Daily discovery limit reached")
            }
            report("Provider unreachable", deferred = "Provider unreachable")
            val fails = prefs.getInt("failures", 0) + 1
            if (epoch == g && now >= prefs.getLong("backoff", 0L)) stopUntil(now + computeBackoffMs(fails, null, now), fails)
            return DiscoveryRunSummary(false, "Provider unreachable", deferredReason = "Provider unreachable")
        }

        val profile = data.profile()
        semantic.active = profile.prefs.ai
        var effectiveModeLabel = "Local · lexical + behavior"
        val batch = semantic.BackgroundBatch(profile.prefs.mode)
        val feeds = prepareBackgroundFeeds(data, candidates.values.toList(), now, config.maxPreparedResults) { route, videos ->
            // Leave time to publish the local ranking even if a model is unavailable or slow.
            withTimeoutOrNull(12_000L) {
                semantic.prepare(profile, route, null, videos, background = true, charging = charging,
                    maxRerankOverride = if (charging) 3 else 1, batch = batch)
            }?.also { effectiveModeLabel = semantic.message.value.ifBlank { profile.prefs.mode.label } }
        }
        val count = feeds.values.sumOf { it.size }
        if (count == 0) {
            synchronized(this) {
                if (epoch != g) return DiscoveryRunSummary(false, "Invalidated")
                prefs.edit {
                    putString("sourceStamps", sourceStamps.toString())
                    putLong("sourceCursor", cursorIndex + 1)
                }
                report("No new verified matches", deferred = "No recent uploads", nextEligible = if (o.intervalHours > 0) now + o.intervalHours * HOUR else 0L, matches = 0)
            }
            return DiscoveryRunSummary(false, "No new verified matches")
        }

        val snapshot = JSONObject().put("schema", 4).put("country", data.country)
        for ((destination, ranked) in feeds) {
            val rows = JSONArray()
            for (row in ranked) {
                val src = provenance[canonicalVideoUrl(row.video.url)]
                val reason = if (src.isNullOrBlank()) row.reason else "${row.reason} · $src"
                rows.put(store.json(row.video).put("reason", reason))
            }
            snapshot.put(destination.name, JSONObject().put("key", data.cacheKey(destination)).put("rows", rows))
        }
        val doc = snapshot.toString()
        val size = doc.toByteArray().size.toLong()
        if (size > o.cacheMb * 1_000_000L) {
            report("Cache limit reached", deferred = "Cache limit reached")
            return DiscoveryRunSummary(false, "Cache limit reached", deferredReason = "Cache limit reached")
        }

        currentCoroutineContext().ensureActive()
        // Re-read authoritative library snapshot right before publishing so user resets, blocks,
        // unsubscribes, feed edits, or consent revocation ALWAYS win over an older background job!
        store.awaitWrites()
        val latestData = store.read()
        synchronized(this) {
            if (g != epoch || options.value != o || !o.allowed(latestData, now) ||
                latestData.cacheKey(DestinationId.MUSIC) != data.cacheKey(DestinationId.MUSIC) ||
                now < prefs.getLong("backoff", 0L)
            ) {
                return DiscoveryRunSummary(false, "Discarded · profile or consent changed")
            }
            val stamp = now
            val edit = prefs.edit()
                .putString("feed", doc)
                .putLong("last", stamp)
                .putLong("size", size)
                .putLong("feedBytes", size)
                .putInt("matchCount", count)
                .putString("actualMode", effectiveModeLabel)
                .putInt("failures", 0)
                .putString("sourceStamps", sourceStamps.toString())
            edit.putLong("sourceCursor", cursorIndex + 1)
            if (channelDue) edit.putLong("channels", stamp)
            if (edit.commit()) {
                last.value = stamp
                bytes.value = size
                actualMode.value = effectiveModeLabel
                matchCount.value = count
                return DiscoveryRunSummary(true, "Ready", matchCount = count, actualMode = effectiveModeLabel)
            }
            return DiscoveryRunSummary(false, "Failed to persist snapshot")
        }
    }
}

class DiscoveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val manual = inputData.getBoolean("manual", false)
        val summary = Discovery.get(applicationContext).run(manual)
        if (!manual && runAttemptCount < 2 && summary.status in setOf("Already running", "Another run holds lease",
                "Deferred · playback active", "Deferred · foreground browsing active", "Deferred · waiting for validated network"))
            Result.retry() else Result.success()
    }
}

class AiPreparationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Discovery.get(applicationContext).prepareCachedAi()
        Result.success()
    }
}
