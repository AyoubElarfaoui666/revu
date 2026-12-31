@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.compose.runtime.*
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException
import java.util.UUID

class RivuViewModel(application: Application) : AndroidViewModel(application) {
    val store = LibraryStore(application)
    var uploadNotificationsEnabled by mutableStateOf(UploadNotifications.enabled(application)); private set
    var requestUploadNotificationPermission by mutableStateOf(false)
    fun uploadNotifications(enabled: Boolean) {
        uploadNotificationsEnabled = enabled
        UploadNotifications.setEnabled(getApplication(), enabled, library)
    }
    var library by mutableStateOf(LibraryData()); private set
    var likedIdSet by mutableStateOf<Set<String>>(emptySet()); private set
    var savedIdSet by mutableStateOf<Set<String>>(emptySet()); private set
    var subscribedIdSet by mutableStateOf<Set<String>>(emptySet()); private set
    private fun syncLibraryIndexSets(data: LibraryData) {
        likedIdSet = data.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        savedIdSet = data.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        subscribedIdSet = data.subscriptions.mapTo(hashSetOf()) { channelId(it.url) ?: canonicalChannelUrl(it.url) }
    }
    var libraryReady by mutableStateOf(false); private set
    private val ready = CompletableDeferred<Unit>()
    val repository = ExtractorRepository(library.country)
    val routes = mutableStateListOf(Route(RouteKind.HOME))
    val route: Route get() = routes.last()
    val feeds = mutableStateMapOf<String, FeedState>()
    var refreshingFeeds by mutableStateOf(emptySet<String>()); private set
    var liveSubscribedChannels by mutableStateOf<Map<String, Video>>(emptyMap()); private set
    var liveChannelLookupKeys by mutableStateOf<Set<String>>(emptySet()); private set
    private var livePollJob: Job? = null
    private var lastLiveSweepAt = 0L
    private var liveSweepCursor = 0
    private val cursors = mutableMapOf<String, FeedCursor?>()
    private val subscriptionCursors = mutableMapOf<String, FeedCursor>()
    private val subscriptionPendingUrls = ArrayDeque<String>()
    private val channelPermits = Semaphore(5)
    private val jobs = mutableMapOf<String, Job>()
    var searchOpen by mutableStateOf(false)
    var query by mutableStateOf("")
    private val searchRefinements = mutableStateMapOf<String, SearchRefinements>()
    var suggestions by mutableStateOf(emptyList<String>()); private set
    var selected by mutableStateOf<Video?>(null); private set
    var streamInfo by mutableStateOf<StreamInfo?>(null); private set
    var watchExpanded by mutableStateOf(false)
    var miniPlayerVisible by mutableStateOf(false); private set
    var streamLoading by mutableStateOf(false); private set
    var streamError by mutableStateOf<String?>(null); private set
    var holdingLastFrame by mutableStateOf(false); private set
    var comments by mutableStateOf(CommentsState()); private set
    private var commentPage: Page? = null
    private var commentJob: Job? = null
    val commentReplies = mutableStateMapOf<String, RepliesState>()
    private val replyPages = mutableMapOf<String, Page?>()
    private val replyJobs = mutableMapOf<String, Job>()
    private var streamJob: Job? = null
    private var streamRequest = 0L
    private var prefetchJob: Job? = null
    private var prefetchUrl: String? = null
    private var upNextJob: Job? = null
    private var upNextCursor: FeedCursor? = null
    private var upNextStarted = false
    private var upNextExhausted by mutableStateOf(false)
    private var additionalUpNext by mutableStateOf(emptyList<Video>())
    var upNextLoading by mutableStateOf(false); private set
    var upNextError by mutableStateOf<String?>(null); private set
    var quality by mutableStateOf("Auto"); private set
    var qualityMode by mutableStateOf(QualityMode.AUTO); private set
    var audioTrackId by mutableStateOf<String?>(null); private set
    var notice by mutableStateOf<String?>(null)
    var downloadOptions by mutableStateOf<List<DownloadOption>?>(null)
    var downloadVideo by mutableStateOf<Video?>(null)
    var menuVideo by mutableStateOf<Video?>(null)
    var menuDownloadEntry by mutableStateOf<DownloadEntry?>(null)
    var playlistVideo by mutableStateOf<Video?>(null)
    var playlistQueue by mutableStateOf(emptyList<Video>()); private set
    private var downloadedPlaylistQueue: List<DownloadEntry> = emptyList()
    var playlistPosition by mutableIntStateOf(-1); private set
    private var playlistRoute: Route? = null
    private var waitingForPlaylistPage = false
    private var emptyPlaylistPages = 0
    private var recommendationJob: Job? = null
    private var sampleAt = android.os.SystemClock.elapsedRealtime()
    private var samplingPlayback = false
    private var sessionWatched = 0L
    private var uncommittedWatch = 0L
    private var activeCoverage: Coverage? = null
    private var trackedMediaId: String? = null
    private var trackedPositionMs = 0L
    private var replayedInSession = false
    private var sessionReplays = 0
    private var sessionPlayCounted = false
    private var attachedPlayer: androidx.media3.exoplayer.ExoPlayer? = null
    private val coverageListener = object : androidx.media3.common.Player.Listener {
        override fun onPositionDiscontinuity(
            oldPosition: androidx.media3.common.Player.PositionInfo,
            newPosition: androidx.media3.common.Player.PositionInfo,
            reason: Int,
        ) {
            val player = attachedPlayer ?: return
            val video = selected ?: return
            if (trackedMediaId != video.url) {
                resetCoverageAnchor(video, newPosition.positionMs)
                return
            }
            val now = android.os.SystemClock.elapsedRealtime()
            val elapsed = (now - sampleAt).coerceIn(0, 5500)
            if (samplingPlayback && oldPosition.positionMs > trackedPositionMs && elapsed > 0) {
                val cov = activeCoverage ?: Coverage("", video.duration.coerceAtLeast(0) * 1000L).also { activeCoverage = it }
                val gained = cov.sample(trackedPositionMs, oldPosition.positionMs, elapsed, player.playbackParameters.speed)
                if (gained > 0 && library.prefs.learning && !privatePlayback && !library.prefs.privateMode) {
                    sessionWatched += gained
                    uncommittedWatch += gained
                }
            }
            // Deliberate seek back to beginning after high coverage counts as a distinct replay.
            val durMs = video.duration * 1000L
            if (durMs > 15_000L && newPosition.positionMs < 15_000L && (activeCoverage?.total ?: 0L) >= durMs * 80 / 100 && !replayedInSession) {
                replayedInSession = true
                sessionReplays++
            }
            // Discontinuity resets anchor so skipped spans NEVER earn watch time or coverage.
            trackedPositionMs = newPosition.positionMs.coerceAtLeast(0L)
            sampleAt = now
        }
    }
    private fun resetCoverageAnchor(video: Video?, posMs: Long) {
        val id = video?.url
        if (id == null) {
            trackedMediaId = null
            activeCoverage = null
            trackedPositionMs = 0L
            replayedInSession = false
            sessionReplays = 0
            sessionPlayCounted = false
            return
        }
        val canon = canonicalVideoUrl(id)
        if (trackedMediaId != id) {
            val existing = library.signals.firstOrNull { canonicalVideoUrl(it.url) == canon }
            activeCoverage = Coverage(existing?.ranges.orEmpty(), video.duration.coerceAtLeast(0) * 1000L)
            trackedMediaId = id
            replayedInSession = false
            sessionReplays = 0
            sessionPlayCounted = false
            // Re-opening a previously completed video counts as a deliberate replay once actual playback progresses.
            if (video.duration > 0 && (existing?.coverageMs ?: 0L) >= video.duration * 900L && posMs < 15_000L) {
                replayedInSession = true
                sessionReplays = 1
            }
        }
        trackedPositionMs = posMs.coerceAtLeast(0L)
        sampleAt = android.os.SystemClock.elapsedRealtime()
    }
    private var relatedLoaded = mutableSetOf<String>()

    private val relatedCandidates by derivedStateOf {
        streamInfo?.relatedItems.orEmpty().mapNotNull(ExtractorRepository::mapItem)
    }
    internal val discovery=Discovery.get(application)
    internal val models=discovery.models
    internal val semantic=discovery.semantic
    private val originals=mutableStateMapOf<String,List<Video>>()
    var providerOrder by mutableStateOf(false)
    var homeScrolling=false
    private var homeLockedCount = 0
    private var homeDiscoveryPage = 0
    private val refreshNonces = mutableMapOf<String, Long>()
    private val homeSourceCursors = mutableMapOf<String, FeedCursor>()
    private val homeExhaustedSources = mutableSetOf<String>()
    private val musicSourceCursors = mutableMapOf<String, FeedCursor>()
    private val musicExhaustedSources = mutableSetOf<String>()
    private val shortsVisitedChannels = mutableSetOf<String>()
    private fun discoverySlot(target: Route): Long = (System.currentTimeMillis() / (3 * HOUR)) + (refreshNonces[target.key] ?: 0L)
    var prepared by mutableStateOf(emptyList<Video>()); private set
    var continueWatching by mutableStateOf<Pair<Video, Long>?>(null); private set
    private var dismissedContinueUrl: String? = null
    var undo by mutableStateOf<(() -> Unit)?>(null); private set
    fun expireUndo(action:(() -> Unit)?) { if(undo===action) undo=null }
    fun original(key:String)=originals[key]
    fun markHomeSeen(lastVisibleCardIndex: Int) {
        if (lastVisibleCardIndex >= 0) {
            homeLockedCount = maxOf(homeLockedCount, lastVisibleCardIndex + 1)
        }
    }
    fun dismissContinueWatching() {
        dismissedContinueUrl = continueWatching?.first?.url?.let(::canonicalVideoUrl)
        continueWatching = null
    }
    fun dismissPrepared() { prepared = emptyList() }
    private fun computeContinueWatching(data: LibraryData): Pair<Video, Long>? {
        if (data.prefs.privateMode || data.history.isEmpty()) return null
        return data.history.take(20).firstNotNullOfOrNull { v ->
            val id = canonicalVideoUrl(v.url)
            if (v.short || v.liveNow || v.duration <= 15 || id == dismissedContinueUrl) null
            else {
                val pos = store.position(v.url)
                if (pos in 5000 until v.duration * 1000 - 5000) v to pos else null
            }
        }
    }
    var editing by mutableStateOf<UserFeed?>(null)
    private val deferred=mutableMapOf<String,List<Video>>()
    fun hasDeferredVideos(key: String): Boolean = deferred[key].orEmpty().isNotEmpty()
    private val generations=mutableMapOf<String,Long>()
    private val birth=android.os.SystemClock.elapsedRealtime()
    var metrics by mutableStateOf("");private set
    private var firstUseful=0L
    private var attempts=0
    private var empty=0
    private var scrolled=false
    fun lockViewport() { scrolled=true }
    fun saveFeed(f:UserFeed) {
        if(!validName(f.name,library.tabs.filterNot{it.id==f.id}) || f.topic.isBlank()) return
        val saved=f.copy(id=f.id.ifBlank{UUID.randomUUID().toString()},name=f.name.trim(),origin="user")
        val list=library.custom.toMutableList()
        val index=list.indexOfFirst{it.id==saved.id}
        if(index<0) list.add(saved) else list[index]=saved
        invalidate(saved.route())
        change(library.copy(custom=list))
        editing=null
        navigate(saved.route(),true)
    }
    fun recoverFeed(f: UserFeed) {
        val candidateName = f.name.ifBlank { f.topic }.trim().take(50)
        val safeName = if (validName(candidateName, library.tabs)) candidateName else "${candidateName.take(40)} (recovered)"
        if (!validName(safeName, library.tabs) || f.topic.isBlank()) {
            editing = f.copy(name = "", origin = "user")
            return
        }
        val restored = f.copy(id = f.id.ifBlank { UUID.randomUUID().toString() }, name = safeName, origin = "user")
        val list = library.custom.map { if (it == f) restored else it }
        change(library.copy(custom = list))
        notice = "Recovered feed “$safeName”"
    }
    fun discardRecoverableFeed(f: UserFeed) {
        change(library.copy(custom = library.custom - f))
        notice = "Discarded hidden feed"
    }
    fun moveFeed(f:UserFeed,by:Int) {
        val list=library.custom.toMutableList()
        val other=library.tabs.getOrNull(library.tabs.indexOf(f)+by)?:return
        java.util.Collections.swap(list,list.indexOf(f),list.indexOf(other))
        change(library.copy(custom=list))
    }
    fun deleteFeed(f:UserFeed) {
        val index=library.custom.indexOf(f)
        if(index<0) return
        invalidate(f.route())
        if(route.key==f.route().key) navigate(Route(RouteKind.HOME),true)
        routes.removeAll{it.key==f.route().key}
        change(library.copy(custom=library.custom-f))
        editing=null
        undo={
            if(validName(f.name,library.tabs)) change(library.copy(custom=library.custom.toMutableList().apply{add(index.coerceAtMost(size),f)}))
            undo=null
        }
        notice="Feed deleted"
    }
    private fun invalidate(r:Route) {
        generations[r.key]=(generations[r.key]?:0)+1
        jobs.remove(r.key)?.cancel()
        rankingJobs.remove(r.key)?.cancel()
        feeds.remove(r.key);targets.remove(r.key);cursors.remove(r.key);deferred.remove(r.key)
        refreshingFeeds=refreshingFeeds-r.key
    }
    private fun publish(r:Route,videos:List<Video>)=FeedPolicy(library,r).publish(videos)
    private fun shortSourceKey(url: String) = channelId(url) ?: canonicalChannelUrl(url)
    private fun availableShortSources(): List<String> = (
        library.profile().subscriptions.map { it.url } +
            feeds[Route.home().key]?.items.orEmpty().map { it.authorUrl } +
            feeds[Route(RouteKind.SHORTS).key]?.items.orEmpty().map { it.authorUrl }
        ).filter { it.startsWith("https://") && shortSourceKey(it) !in shortsVisitedChannels }
        .distinctBy(::shortSourceKey).take(3)

    private fun refineSuggestedCandidates(target: Route, generation: Long, fresh: List<Video>) {
        if (!library.prefs.ai || !models.state.value.ready || !semantic.active || fresh.isEmpty()) return
        if (target.kind == RouteKind.SUBSCRIPTIONS || target.kind == RouteKind.SHORTS) return
        val isMainHome = target == Route.home()
        rankingJobs.remove(target.key)?.cancel()
        rankingJobs[target.key] = viewModelScope.launch {
            val profile = withContext(Dispatchers.Default) { library.profile() }
            val sem = semantic.prepare(profile, target, null, fresh.take(36)) ?: return@launch
            if (generation != generations[target.key]) return@launch
            val state = feeds[target.key] ?: return@launch
            if (isMainHome) {
                if (homeScrolling) return@launch
                val lockCount = if (scrolled) homeLockedCount.coerceAtMost(state.items.size) else 0
                val locked = state.items.take(lockCount).filter(::allowed)
                val lockedIds = locked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                val freshUnseen = fresh.filter { canonicalVideoUrl(it.url) !in lockedIds }
                if (freshUnseen.isEmpty()) return@launch
                val reranked = rank(target, freshUnseen, sem = sem, priorTail = locked.takeLast(4), allowAi = false)
                if (generation != generations[target.key] || homeScrolling) return@launch
                val latestState = feeds[target.key] ?: return@launch
                val freshIds = freshUnseen.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                val rest = latestState.items.drop(lockCount).filterNot { canonicalVideoUrl(it.url) in freshIds }
                val updated = FeedPolicy(library, target).filter(mergeVideos(locked, mergeVideos(reranked, rest)))
                feeds[target.key] = latestState.copy(items = updated)
                if (library.prefs.learning) {
                    val key = library.previewKey(DestinationId.HOME)
                    withContext(Dispatchers.IO) { store.feedPreview(DestinationId.HOME, key, updated) }
                }
            } else {
                val reranked = rank(target, fresh, sem = sem, allowAi = false)
                if (generation != generations[target.key]) return@launch
                val latestState = feeds[target.key] ?: return@launch
                val freshIds = fresh.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                val rest = latestState.items.filterNot { canonicalVideoUrl(it.url) in freshIds }
                val updated = publish(target, mergeVideos(reranked, rest))
                feeds[target.key] = latestState.copy(items = updated)
                persistFeedPreview(target, updated)
            }
        }
    }
    private suspend fun persistFeedPreview(target: Route, items: List<Video>) {
        if (items.isEmpty() || library.prefs.privateMode) return
        val dest = target.destination
        if (dest == DestinationId.HOME && !library.prefs.learning) return
        if (dest !in setOf(DestinationId.HOME, DestinationId.MUSIC, DestinationId.SUBS, DestinationId.PODCASTS, DestinationId.CUSTOM_FEED)) return
        val subKey = if (dest == DestinationId.CUSTOM_FEED) target.value else ""
        val key = library.previewKey(dest)
        withContext(Dispatchers.IO) { store.feedPreview(dest, key, items, subKey = subKey) }
    }
    private fun rebuildLiveLookupKeys(liveMap: Map<String, Video>, subs: List<Subscription>) {
        if (liveMap.isEmpty() || subs.isEmpty()) {
            liveChannelLookupKeys = emptySet()
            return
        }
        val subByKey = subs.associateBy { channelId(it.url) ?: canonicalChannelUrl(it.url) }
        val keys = HashSet<String>(liveMap.size * 4)
        for ((k, liveVideo) in liveMap) {
            val sub = subByKey[k] ?: continue
            keys.addAll(channelIdentityKeys(sub.url, sub.name))
            keys.addAll(channelIdentityKeys(liveVideo.authorUrl, liveVideo.author))
        }
        liveChannelLookupKeys = keys
    }

    fun isSubscribedChannelLive(url: String, name: String = ""): Boolean =
        isChannelInKeySet(liveChannelLookupKeys, url, name)

    fun liveVideoForSubscribedChannel(url: String, name: String = ""): Video? {
        if (liveSubscribedChannels.isEmpty()) return null
        val targetKeys = channelIdentityKeys(url, name).toSet()
        if (targetKeys.isEmpty()) return null
        for ((subKey, liveVideo) in liveSubscribedChannels) {
            val sub = library.subscriptions.firstOrNull { (channelId(it.url) ?: canonicalChannelUrl(it.url)) == subKey } ?: continue
            val candidateKeys = channelIdentityKeys(sub.url, sub.name) + channelIdentityKeys(liveVideo.authorUrl, liveVideo.author)
            if (candidateKeys.any { it in targetKeys }) return liveVideo
        }
        return null
    }

    internal fun updateSubscribedChannelLive(channelUrl: String, channelName: String = "", liveVideo: Video?) {
        if (library.prefs.privateMode) return
        val targetKeys = channelIdentityKeys(channelUrl, channelName).toSet()
        val matchedSub = library.subscriptions.firstOrNull { sub ->
            channelIdentityKeys(sub.url, sub.name).any { it in targetKeys }
        } ?: return
        val subKey = channelId(matchedSub.url) ?: canonicalChannelUrl(matchedSub.url)
        val now = System.currentTimeMillis()
        // A cached result is not a new observation. Do not renew an expired badge.
        val validLive = liveVideo?.takeIf { it.isFreshBroadcast(now) }
        if (liveVideo != null) {
            val reported = channelId(liveVideo.authorUrl)
            val expected = channelId(matchedSub.url)
            if (reported != null && expected != null && reported != expected) return
            if (liveVideo.observed < (liveSubscribedChannels[subKey]?.observed ?: 0L)) return
        }
        val current = liveSubscribedChannels
        if (validLive != null) {
            val stamped = validLive.copy(
                author = validLive.author.ifBlank { matchedSub.name },
                authorUrl = if (channelId(validLive.authorUrl) == null && channelId(matchedSub.url) != null) matchedSub.url else validLive.authorUrl.ifBlank { matchedSub.url },
                avatar = validLive.avatar.ifBlank { matchedSub.avatar },
            )
            val prev = current[subKey]
            if (prev != null && prev.observed > stamped.observed) return
            val next = current + (subKey to stamped)
            liveSubscribedChannels = next
            rebuildLiveLookupKeys(next, library.subscriptions)
            val live = Route.live()
            feeds[live.key]?.let { state ->
                val updated = publish(live, state.items + stamped)
                if (updated != state.items) feeds[live.key] = state.copy(items = updated)
            }
            if (prev == null || canonicalVideoUrl(prev.url) != canonicalVideoUrl(stamped.url)) {
                viewModelScope.launch(Dispatchers.IO) {
                    store.awaitWrites()
                    UploadNotifications.notifyIfNewLive(getApplication(), matchedSub, stamped, library)
                }
            }
        } else if (subKey in current) {
            val ended = current.getValue(subKey)
            val liveKey = Route.live().key
            feeds[liveKey]?.let { state ->
                feeds[liveKey] = state.copy(items = state.items.filterNot { canonicalVideoUrl(it.url) == canonicalVideoUrl(ended.url) })
            }
            val next = current - subKey
            liveSubscribedChannels = next
            rebuildLiveLookupKeys(next, library.subscriptions)
        }
    }

    internal fun pruneExpiredLives(now: Long = System.currentTimeMillis()) {
        if (liveSubscribedChannels.isEmpty()) return
        val subscribedKeys = library.subscriptions.mapTo(hashSetOf()) { channelId(it.url) ?: canonicalChannelUrl(it.url) }
        val filtered = liveSubscribedChannels.filter { (key, video) ->
            key in subscribedKeys &&
                video.isFreshBroadcast(now)
        }
        if (filtered.size != liveSubscribedChannels.size) {
            liveSubscribedChannels = filtered
            rebuildLiveLookupKeys(filtered, library.subscriptions)
        }
    }

    fun checkSingleSubscribedChannelLive(channelUrl: String, channelName: String = "") {
        if (!libraryReady || library.prefs.privateMode || library.subscriptions.isEmpty()) return
        val targetKeys = channelIdentityKeys(channelUrl, channelName).toSet()
        val sub = library.subscriptions.firstOrNull { s ->
            channelIdentityKeys(s.url, s.name).any { it in targetKeys }
        } ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                cancellableResult {
                    channelPermits.withPermit {
                        val r = Route(RouteKind.CHANNEL, canonicalChannelUrl(sub.url), filter = "livestreams")
                        repository.invalidatePage(r)
                        val res = repository.first(r)
                        res.state.items.firstOrNull { it.isActiveRealTimeLive() }
                    }
                }
            }
            if (result.isSuccess) {
                updateSubscribedChannelLive(sub.url, sub.name, result.getOrNull())
            }
        }
    }

    fun refreshSubscribedLiveStatus(force: Boolean = false) {
        if (!libraryReady || library.prefs.privateMode || library.subscriptions.isEmpty()) {
            if (liveSubscribedChannels.isNotEmpty()) {
                liveSubscribedChannels = emptyMap()
                liveChannelLookupKeys = emptySet()
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && (livePollJob?.isActive == true || now - lastLiveSweepAt < 60_000L)) return
        lastLiveSweepAt = now
        livePollJob?.cancel()
        livePollJob = viewModelScope.launch {
            val subs = withContext(Dispatchers.Default) { RecommendationEngine.prioritizedSubscriptions(library) }
            if (subs.isEmpty()) return@launch
            val batchSize = 12
            val batch = if (subs.size <= batchSize) subs else {
                val start = Math.floorMod(liveSweepCursor, subs.size)
                liveSweepCursor = (start + batchSize) % subs.size
                (subs.drop(start) + subs.take(start)).take(batchSize)
            }
            val checks = supervisorScope {
                batch.map { sub ->
                    async {
                        val res = cancellableResult {
                            channelPermits.withPermit {
                                val r = Route(RouteKind.CHANNEL, canonicalChannelUrl(sub.url), filter = "livestreams")
                                repository.invalidatePage(r)
                                val page = repository.first(r)
                                page.state.items.firstOrNull { it.isActiveRealTimeLive() }
                            }
                        }
                        sub to res
                    }
                }.awaitAll()
            }
            ensureActive()
            for ((sub, result) in checks) {
                if (result.isSuccess) {
                    updateSubscribedChannelLive(sub.url, sub.name, result.getOrNull())
                }
            }
            pruneExpiredLives()
        }
    }

    fun recheck() {
        if (!libraryReady) return
        val now = System.currentTimeMillis()
        pruneExpiredLives(now)
        for (r in targets.values.toList().filter { it.suggested }) {
            val state = feeds[r.key] ?: continue
            if (state.items.isEmpty()) continue
            val policy = FeedPolicy(library, r, now)
            if (state.items.any { policy.rejection(it) != null }) {
                val items = policy.publish(state.items)
                if (items != state.items) feeds[r.key] = state.copy(items = items)
            }
        }
        if (upNext.isNotEmpty()) {
            val upPolicy = FeedPolicy(library, Route.upNext(), now)
            if (upNext.any { upPolicy.rejection(it) != null }) upNext = upPolicy.publish(upNext)
        }
        if (prepared.isNotEmpty()) {
            val homePolicy = FeedPolicy(library, Route.home(), now)
            if (prepared.any { homePolicy.rejection(it) != null }) prepared = homePolicy.publish(prepared)
        }
    }
    suspend fun preview(f: UserFeed): List<Video> {
        val draft = f.copy(id = "preview", name = "Preview")
        val data = library.copy(custom = listOf(draft))
        val profile = withContext(Dispatchers.Default) { data.profile() }
        return FeedPolicy(data, draft.route()).publish(customItems(draft, profile, null).state.items).take(4)
    }
    private suspend fun topicItems(
        target: Route,
        feed: UserFeed?,
        profile: LibraryData,
        cursor: FeedCursor?,
        refresh: Boolean = false,
        slot: Long = 0L,
    ): FeedResult {
        val batches: List<Pair<FeedCursor?, Result<FeedResult>>> = supervisorScope {
            if (cursor == null) {
                withContext(Dispatchers.Default) { topicDiscoveryQueries(target, feed, profile, slot) }.map { query -> async {
                    val search = discoverySearch(target, query, profile.prefs)
                    null to cancellableResult {
                        channelPermits.withPermit {
                            if (refresh) repository.invalidatePage(search)
                            repository.first(search)
                        }
                    }
                } }.awaitAll()
            } else {
                cursor.topicSources.map { source -> async {
                    source to cancellableResult { channelPermits.withPermit { repository.more(source) } }
                } }.awaitAll()
            }
        }
        val started = if (target.isPodcastsDestination() && cursor == null) {
            withContext(Dispatchers.Default) { startedEpisodes(profile) }
        } else emptyList()
        val successes = batches.mapNotNull { it.second.getOrNull() }
        if (batches.isNotEmpty() && successes.isEmpty() && started.isEmpty()) throw IOException("Provider unavailable")
        val next = batches.mapNotNull { (previous, result) ->
            if (result.isFailure) previous
            else result.getOrNull()?.let { page -> page.cursor?.takeIf { page.state.hasMore && Page.isValid(it.page) } }
        }
        val rawItems = mergeVideos(started, successes.flatMap { it.state.items })
        val items = enrichTopicCreators(rawItems, library.prefs) { video ->
            channelPermits.withPermit { ExtractorRepository.video(repository.stream(video.url, priority = false)) }
        }
        return FeedResult(FeedState(items = items, hasMore = next.isNotEmpty()), next.takeIf { it.isNotEmpty() }?.let { FeedCursor(null, topicSources = it) })
    }
    private suspend fun liveItems(
        profile: LibraryData,
        cursor: FeedCursor?,
        refresh: Boolean = false,
        slot: Long = 0L,
    ): FeedResult {
        val checkedSubLives = mutableListOf<Pair<String, Video?>>()
        val batches: List<Pair<FeedCursor?, Result<FeedResult>>> = supervisorScope {
            if (cursor == null) {
                val (queries, channels) = withContext(Dispatchers.Default) {
                    topicDiscoveryQueries(Route.live(), null, profile, slot) to
                        RecommendationEngine.liveSubscriptionChannels(profile, slot, limit = 12)
                }
                val searchJobs = queries.map { query ->
                    async {
                        val search = Route(RouteKind.HOME, query, "Live", "videos", DestinationId.LIVE)
                        null to cancellableResult {
                            channelPermits.withPermit {
                                if (refresh) repository.invalidatePage(search)
                                repository.first(search)
                            }
                        }
                    }
                }
                val subChannelJobs = channels.map { channelUrl ->
                    async {
                        val channelLive = Route(RouteKind.CHANNEL, channelUrl, filter = "livestreams")
                        null to cancellableResult {
                            channelPermits.withPermit {
                                if (refresh) repository.invalidatePage(channelLive)
                                val res = repository.first(channelLive)
                                val active = currentBroadcasts(res.state.items)
                                synchronized(checkedSubLives) { checkedSubLives.add(channelUrl to active.firstOrNull()) }
                                res.copy(cursor = null)
                            }
                        }
                    }
                }
                (searchJobs + subChannelJobs).awaitAll()
            } else {
                cursor.topicSources.map { source ->
                    async {
                        source to cancellableResult { channelPermits.withPermit { repository.more(source) } }
                    }
                }.awaitAll()
            }
        }
        // Sync verified real-time live status (adding active lives & clearing stopped lives immediately).
        if (checkedSubLives.isNotEmpty()) {
            withContext(Dispatchers.Main.immediate) {
                checkedSubLives.forEach { (url, activeLive) ->
                    updateSubscribedChannelLive(url, activeLive?.author.orEmpty(), activeLive)
                }
            }
        }
        val knownActiveSubLives = if (cursor == null) currentBroadcasts(liveSubscribedChannels.values.toList()) else emptyList()
        val successes = batches.mapNotNull { it.second.getOrNull() }
        if (batches.isNotEmpty() && successes.isEmpty() && knownActiveSubLives.isEmpty()) throw IOException("Provider unavailable")
        val next = batches.mapNotNull { (previous, result) ->
            if (result.isFailure) previous
            else result.getOrNull()?.let { page -> page.cursor?.takeIf { page.state.hasMore && Page.isValid(it.page) } }
        }
        val rawItems = currentBroadcasts(knownActiveSubLives + successes.flatMap { it.state.items })
        val items = enrichTopicCreators(rawItems, library.prefs) { video ->
            channelPermits.withPermit { ExtractorRepository.video(repository.stream(video.url, priority = false)) }
        }
        return FeedResult(FeedState(items = items, hasMore = next.isNotEmpty()), next.takeIf { it.isNotEmpty() }?.let { FeedCursor(null, topicSources = it) })
    }
    private suspend fun customItems(f: UserFeed, profile: LibraryData, cursor: FeedCursor?, refresh: Boolean = false, slot: Long = 0L): FeedResult {
        val result = topicItems(f.route(), f, profile, cursor, refresh, slot)
        val verified = enrichCustomFeedLanguage(result.state.items, f, library.prefs) { video ->
            channelPermits.withPermit { ExtractorRepository.video(repository.stream(video.url, priority = false)) }
        }
        return result.copy(state = result.state.copy(items = verified))
    }
    fun showPrepared() {
        val key=Route(RouteKind.HOME).key
        val state=feeds[key] ?: FeedState()
        homeLockedCount = 0
        scrolled=false
        feeds[key]=state.copy(items=publish(Route(RouteKind.HOME),mergeVideos(prepared,state.items)))
        prepared=emptyList()
    }
    internal fun configureDiscovery(o:DiscoveryOptions) {
        discovery.configure(o,library)
        prepared=emptyList()
    }
    private val explanations=android.util.LruCache<String,String>(500)
    private val rankingJobs=mutableMapOf<String,Job>()
    private val targets=mutableMapOf<String,Route>()
    private var automatic=false
    private var privatePlayback=PlaybackService.privateSession
    private var relatedClick=false
    private val lastSeen=mutableMapOf<String,Long>()
    var upNext by mutableStateOf(emptyList<Video>()); private set
    private var nextJob:Job?=null
    private fun updateNext() {
        nextJob?.cancel()
        val v=selected
        if((privatePlayback && !library.prefs.privateMode) || v==null || streamInfo==null || v.short) {upNext=emptyList();return}
        val pool=mergeVideos(relatedCandidates,additionalUpNext)
        val fallback=feeds[Route(RouteKind.HOME).key]?.items.orEmpty()
        val data=library
        nextJob=viewModelScope.launch {
            val profile=withContext(Dispatchers.Default){data.profile()}
            val r=Route.upNext()
            val related = rank(r,pool,v)
            val nearby = if (related.size < 12) withContext(Dispatchers.Default) {
                RecommendationEngine.upNext(v,emptyList(),profile,fallback)
            } else emptyList()
            val eligible = mergeVideos(related, nearby)
            upNext=publish(r,eligible)
            prefetch(upNext.firstOrNull())
            val sem=semantic.prepare(profile,r,v,upNext) ?: return@launch
            upNext=publish(r,rank(r,eligible,v,sem))
        }
    }
    private suspend fun rank(r:Route,items:List<Video>,context:Video?=null,sem:Semantics?=null,priorTail:List<Video> = emptyList(), allowAi: Boolean = true):List<Video> {
        if(r.kind !in listOf(RouteKind.SEARCH,RouteKind.HOME,RouteKind.SHORTS,RouteKind.SUBSCRIPTIONS)) return items
        val data=library
        val provider=if(r.kind==RouteKind.SEARCH) originals[r.key] else null
        val result=withContext(Dispatchers.Default) {
            val input=if(provider==null) items else {
                val ids=items.mapTo(hashSetOf()){it.url}
                provider.filter{it.url in ids}
            }
            val policy=FeedPolicy(data,r)
            val eligible=policy.filter(input)
            if(r.kind==RouteKind.SUBSCRIPTIONS) return@withContext eligible.map { Ranked(it,0.0,"Subscribed channel · latest uploads") }
            val profile=data.profile()
            val started=System.nanoTime()
            // Use the same creator and near-duplicate spacing as the offline
            // ranker. Applying a second score sort would undo its decisions.
            val first = HybridRanker.rank(eligible, profile, r, context = context, semantic = sem, priorTail = priorTail)
            val inferred = if (allowAi && sem == null && r.suggested && context == null && first.isNotEmpty() && profile.prefs.ai)
                semantic.prepare(profile, r, null, first.take(36).map { it.video }) else null
            val rows = if (inferred == null) first else
                HybridRanker.rank(eligible, profile, r, context = context, semantic = inferred, priorTail = priorTail)
            if(BuildConfig.DEBUG && r.suggested && !data.prefs.privateMode) {
                val ms=(System.nanoTime()-started)/1000000
                val now=System.currentTimeMillis()
                val rejected=input.mapNotNull{policy.rejection(it)}.groupingBy{it}.eachCount()
                val duplicates=input.size-input.distinctBy{canonicalVideoUrl(it.url)}.size
                val adjacent=rows.zipWithNext().count{it.first.video.creator()==it.second.video.creator()}
                val deferredCount = eligible.size - rows.size
                withContext(Dispatchers.Main.immediate) {
                    attempts++
                    if(rows.isEmpty()) empty++ else if(firstUseful==0L) firstUseful=android.os.SystemClock.elapsedRealtime()-birth
                    metrics="First result "+firstUseful+" ms · score "+ms+" ms · empty $empty/$attempts · duplicate $duplicates/"+input.size+
                        " · creators "+rows.take(10).distinctBy{it.video.creator()}.size+" · adjacent $adjacent · deferred $deferredCount · expired "+
                        rows.count{policy.rejection(it.video)!=null}+" · "+rejected+" · "+(if(inferred!=null || sem!=null) data.prefs.mode.label else "fallback")+
                        rows.take(10).joinToString(""){"\n"+((now-it.video.uploadedAt)/60000)+"m · "+("%.3f".format(it.score))+" · "+it.breakdown+" · "+it.reason}
                }
            }
            rows
        }
        result.forEach { explanations.put(it.video.url, it.reason) }
        val ranked = result.map { it.video }
        // Recheck against the latest preferences, even if the profile changed
        // during inference. Keep large music and feed scans off the UI thread.
        val snapshot = library
        val visible = withContext(Dispatchers.Default) { FeedPolicy(snapshot, r).publish(ranked) }
        return (if (library === snapshot) visible else publish(r, ranked)).filter(::allowed)
    }
    private suspend fun fetchHomePersonalCandidates(
        profile: LibraryData,
        page: Int,
        onEarlyBatch: (suspend (List<Video>) -> Unit)? = null,
    ): List<Video> {
        val effectivePage = page + (refreshNonces[Route.home().key]?.toInt() ?: 0)
        val personalPlan = withContext(Dispatchers.Default) { RecommendationEngine.homeDiscoveryPlan(profile, effectivePage) }
        fun key(source: RecommendationEngine.HomeSource): String = when (source) {
            is RecommendationEngine.HomeSource.Search -> "search:${source.query}"
            is RecommendationEngine.HomeSource.Channel -> "channel:${canonicalChannelUrl(source.url)}"
            is RecommendationEngine.HomeSource.Related -> "related:${canonicalVideoUrl(source.seed.url)}"
        }
        val available = personalPlan.distinctBy(::key).filterNot { key(it) in homeExhaustedSources }
            .filterNot { it is RecommendationEngine.HomeSource.Related && PlaybackService.playing.value }
        val coldNeeded = maxOf(3 - available.size, if (profile.prefs.discovery >= 25) 1 else 0)
        val usedKeys = homeExhaustedSources.toSet() + available.map(::key)
        val plan = available + if (coldNeeded == 0) emptyList() else withContext(Dispatchers.Default) {
            availableHomeSearches(profile, effectivePage, coldNeeded, usedKeys)
        }
        if (plan.isEmpty()) return emptyList()
        data class SourceBatch(val sourceKey: String, val items: List<Video>, val reason: String, val cursor: FeedCursor?)
        val cursorsBySource = homeSourceCursors.toMap()
        val earlyPool = mutableListOf<Video>()
        var earlyCompleted = 0
        val batches = supervisorScope {
            plan.map { source ->
                async {
                    cancellableResult {
                        channelPermits.withPermit {
                            val sourceKey = key(source)
                            val cursor = cursorsBySource[sourceKey]
                            when (source) {
                                is RecommendationEngine.HomeSource.Search -> {
                                    val query = discoverySearch(Route.home(), source.query, profile.prefs)
                                    if (page == 0) repository.invalidatePage(query)
                                    val res = if (cursor != null) repository.more(cursor) else repository.first(query)
                                    SourceBatch(sourceKey, res.state.items.filter { it.kind == ItemKind.VIDEO && !it.short },
                                        if (source in personalPlan) "Matches your interest · ${source.label}" else "Fresh topic · ${source.label}",
                                        res.cursor.takeIf { res.state.hasMore })
                                }
                                is RecommendationEngine.HomeSource.Channel -> {
                                    val channel = Route(RouteKind.CHANNEL, source.url)
                                    if (page == 0) repository.invalidatePage(channel)
                                    val res = if (cursor != null) repository.more(cursor) else repository.first(channel)
                                    SourceBatch(sourceKey, res.state.items.filter { it.kind == ItemKind.VIDEO && !it.short },
                                        if ((channelId(source.url) ?: source.url) in subscribedIdSet) "From a channel you follow"
                                        else "From a channel you’ve watched or saved", res.cursor.takeIf { res.state.hasMore })
                                }
                                is RecommendationEngine.HomeSource.Related -> {
                                    val info = repository.stream(source.seed.url, priority = false)
                                    SourceBatch(sourceKey, info.relatedItems.orEmpty().mapNotNull(ExtractorRepository::mapItem)
                                        .filter { it.kind == ItemKind.VIDEO && !it.short }, "Because you watched · ${source.seed.title}", null)
                                }
                            }
                        }
                    }.getOrNull()?.also { batch ->
                        if (onEarlyBatch != null && batch.items.isNotEmpty()) {
                            val snapshot = synchronized(earlyPool) {
                                earlyPool.addAll(batch.items)
                                earlyCompleted++
                                if ((earlyCompleted == 1 && earlyPool.size >= 6) || earlyCompleted == 2) earlyPool.toList() else null
                            }
                            if (snapshot != null) onEarlyBatch(snapshot)
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (batches.isEmpty()) throw IOException("Provider unavailable")
        for (batch in batches) {
            if (batch.cursor != null) homeSourceCursors[batch.sourceKey] = batch.cursor
            else { homeSourceCursors.remove(batch.sourceKey); homeExhaustedSources.add(batch.sourceKey) }
        }
        return mixHomeSources(batches.map { it.items }, ::allowed) { video, index ->
            explanations.put(video.url, batches[index].reason)
        }
    }
    private suspend fun fetchMusicCandidates(profile: LibraryData, page: Int): List<Video> {
        // Seed local liked/saved/playlist/history music BEFORE any recent-only filter (Section 4).
        val effectivePage = page + (refreshNonces[Route.music().key]?.toInt() ?: 0)
        val exhausted = musicExhaustedSources.toSet()
        val (localMusic, queries) = withContext(Dispatchers.Default) {
            val tracks = if (page == 0) MusicPolicy.localLibraryTracks(profile) else emptyList()
            tracks to MusicPolicy.discoveryQueries(profile, effectivePage, exhausted = exhausted)
        }
        val cursorsByQuery = musicSourceCursors.toMap()
        val batches = supervisorScope {
            queries.map { q ->
                async {
                    cancellableResult {
                        channelPermits.withPermit {
                            val searchRoute = Route(RouteKind.SEARCH, q, q, "videos")
                            if (page == 0) repository.invalidatePage(searchRoute)
                            val cursor = cursorsByQuery[q]
                            val res = if (cursor != null) repository.more(cursor) else repository.first(searchRoute)
                            q to res
                        }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }
        val remoteMusic = batches.flatMap { (q, result) ->
            val cursor = result.cursor.takeIf { result.state.hasMore }
            if (cursor != null) musicSourceCursors[q] = cursor else { musicSourceCursors.remove(q); musicExhaustedSources.add(q) }
            result.state.items.filter { it.kind == ItemKind.VIDEO && !it.short && !it.liveNow }
        }
        if (queries.isNotEmpty() && batches.isEmpty() && localMusic.isEmpty()) throw IOException("Provider unavailable")
        return mergeVideos(localMusic, remoteMusic).filter(::allowed)
    }
    private var musicDiscoveryPage = 0
    /** Bounded metadata enrichment for unknown-date candidates when eligible supply is low (Section 3). */
    private suspend fun enrichUnknownDates(pool: List<Video>, limit: Int = 3, allowWhilePlaying: Boolean = false): List<Video> {
        if (!allowWhilePlaying && PlaybackService.playing.value) return pool
        val unknown = pool.filter { it.kind == ItemKind.VIDEO && !it.liveNow && it.uploadedAt <= 0L }.take(limit)
        if (unknown.isEmpty()) return pool
        val resolved = supervisorScope {
            unknown.map { v ->
                async {
                    cancellableResult {
                        channelPermits.withPermit { ExtractorRepository.video(repository.stream(v.url, priority = false)) }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull().associateBy { canonicalVideoUrl(it.url) }
        }
        if (resolved.isEmpty()) return pool
        return pool.map { resolved[canonicalVideoUrl(it.url)] ?: it }
    }
    private fun allowed(v:Video):Boolean {
        val p=library.prefs
        return v.creator() !in p.blocked && v.url !in p.blocked && canonicalVideoUrl(v.url) !in p.hidden
    }
    private fun refine(r:Route,rerank:Boolean=false) {
        if(r.kind==RouteKind.SUBSCRIPTIONS || (r.suggested && !rerank)) return
        val items=feeds[r.key]?.items ?: return
        if(items.isEmpty()) return
        rankingJobs.remove(r.key)?.cancel()
        rankingJobs[r.key]=viewModelScope.launch {
            var base=items
            suspend fun apply(sem:Semantics?) {
                val isMainHome = r == Route(RouteKind.HOME)
                if (isMainHome) {
                    // Never reorder or insert above already-displayed/seen Home cards; only refine the unseen tail below.
                    val lockCount = if(scrolled) homeLockedCount.coerceAtMost(base.size) else 0
                    val locked = base.take(lockCount).filter(::allowed)
                    val unseen = base.drop(lockCount)
                    if (unseen.isEmpty()) return
                    val rankedTail = rank(r, unseen, sem = sem, priorTail = locked.takeLast(4), allowAi = sem != null)
                    val state = feeds[r.key] ?: return
                    if (state.items !== base || homeScrolling) return
                    val merged = publish(r,mergeVideos(locked, rankedTail))
                    feeds[r.key] = state.copy(items = merged)
                    base = merged
                    return
                }
                val ranked=rank(r,base,sem=sem, allowAi = sem != null)
                val state=feeds[r.key] ?: return
                if(state.items!==base || r.kind==RouteKind.HOME && homeScrolling) return
                val current=selected
                base=if(r.kind==RouteKind.SHORTS && current?.short==true) {
                    val n=base.indexOfFirst{it.url==current.url}+1
                    mergeVideos(base.take(n).filter(::allowed),ranked)
                } else ranked
                feeds[r.key]=state.copy(items=publish(r,base))
                base=feeds[r.key]?.items ?: return
            }
            if(rerank) apply(null)
            if(r.suggested) return@launch
            if(!library.prefs.ai || !models.state.value.ready || !semantic.active) return@launch
            if(r.key!=route.key && r.kind!=RouteKind.HOME) return@launch
            val data=library
            val profile=withContext(Dispatchers.Default){data.profile()}
            val targetSlice = if (r == Route(RouteKind.HOME)) {
                val lockCount = if(scrolled) homeLockedCount.coerceAtMost(base.size) else 0
                base.drop(lockCount)
            } else base
            if (targetSlice.isEmpty()) return@launch
            val sem=semantic.prepare(profile,r,null,targetSlice) ?: return@launch
            apply(sem)
        }
    }
    fun why(v:Video) {notice=explanations.get(v.url) ?: "No ranking details for this item"}
    fun impression(url: String) = impressions(listOf(url))

    internal fun impressions(urls: List<String>) {
        val p = library.prefs
        if (!p.learning || urls.isEmpty()) return
        val now = System.currentTimeMillis()
        val fresh = urls.map(::canonicalVideoUrl).distinct().filter { id ->
            val elapsed = now - (lastSeen[id] ?: 0L)
            elapsed !in 0 until 30 * 60_000L
        }
        if (fresh.isEmpty()) return
        val counts = LinkedHashMap(p.impressions)
        for (id in fresh) {
            if (lastSeen.size >= 600) lastSeen.remove(lastSeen.keys.first())
            lastSeen[id] = now
            counts[id] = ((counts.remove(id) ?: 0) + 1).coerceAtMost(8)
        }
        while (counts.size > 500) counts.remove(counts.keys.first())
        change(library.copy(prefs = p.copy(impressions = counts)))
    }
    fun feedback(v:Video,action:String) {
        val p=library.prefs
        if(p.privateMode) { notice="Private browsing · feedback is off";return }
        val id=canonicalVideoUrl(v.url)
        val next=when(action) {
            "more" -> p.copy(boosts=(p.boosts+("${if (route.destination == DestinationId.MUSIC) "music" else v.short.toString()}:$id" to v.title)).toList().takeLast(40).toMap())
            "mute" -> p.copy(muted=p.muted+listOfNotNull(channelId(v.authorUrl) ?: providerChannelHandle(v.authorUrl)))
            "block" -> p.copy(blocked=p.blocked+v.creator())
            else -> p.copy(hidden=(p.hidden+id).toList().takeLast(1000).toSet())
        }
        val oldSignal=library.signals.firstOrNull{canonicalVideoUrl(it.url)==id}
        val oldFeeds=feeds.toMap()
        undo={
            val current=library.prefs
            val restored=when(action) {
                "mute" -> current.copy(muted=p.muted)
                "block" -> current.copy(blocked=current.blocked-v.creator())
                "more" -> current.copy(boosts=p.boosts)
                else -> current.copy(hidden=current.hidden-id)
            }
            val signals=if(action=="negative") listOfNotNull(oldSignal)+library.signals.filterNot{canonicalVideoUrl(it.url)==id} else library.signals
            change(library.copy(prefs=restored,signals=signals))
            oldFeeds.forEach { (key,old) ->
                feeds[key]?.let { state ->
                    targets[key]?.let { r -> feeds[key]=state.copy(items=publish(r,mergeVideos(old.items.filter{allowed(it)},state.items))) }
                }
            }
            refreshHomeRanking(false);updateNext()
            undo=null
        }
        change(library.copy(prefs=next))
        if(action=="negative" && p.learning) dismissRecommendation(v)
        feeds.keys.toList().forEach { key ->
            if(targets[key]?.kind in listOf(RouteKind.HOME,RouteKind.SEARCH,RouteKind.SUBSCRIPTIONS,RouteKind.SHORTS))
                feeds[key]?.let { feeds[key]=it.copy(items=it.items.filter(::allowed)) }
        }
        upNext=upNext.filter(::allowed)
        recheck()
        refreshHomeRanking(false)
        updateNext()
        notice="Recommendation preference saved"
    }
    fun preferences(p:Preferences) {
        val old=library.prefs
        val boundary=old.privateMode!=p.privateMode || old.enabled!=p.enabled
        if(boundary || old.paused!=p.paused) {
            savePosition();recordViewing()
            sessionWatched=0;uncommittedWatch=0
            sampleAt=android.os.SystemClock.elapsedRealtime()
        }
        if(old!=p) undo=null
        change(library.copy(prefs=p))
        discovery.scheduleAiPreparation(library)
        if(old.mode!=p.mode) {semantic.close();models.select(p.mode)}
        models.wifiOnly=p.wifi
        if(!p.ai || p.privateMode || !p.enabled) semantic.close() else semantic.active=true
        if(old.ai && !p.ai && models.state.value.running) models.stop()
        if(old.topics!=p.topics && !boundary && p.enabled && !p.privateMode) enrichHome(Route(RouteKind.HOME))
        if (old.discovery != p.discovery || old.mode != p.mode || old.hours != p.hours || old.topics != p.topics || old.musicSeeds != p.musicSeeds || old.languages != p.languages || old.excludedLanguages != p.excludedLanguages) {
            resetDiscoveryPages()
            prepared=emptyList();store.clearPreview()
            targets.values.toList().filter{it.suggested}.forEach(::invalidate)
            if(!boundary) { load(Route(RouteKind.HOME),true,true); if(route.suggested) load(route) }
        }
        if(boundary) {
            livePollJob?.cancel()
            liveSubscribedChannels = emptyMap()
            liveChannelLookupKeys = emptySet()
            resetDiscoveryPages()
            deferred.clear()
            if (!p.privateMode) refreshSubscribedLiveStatus(force = true)
            originals.clear();undo=null;prepared=emptyList();homeLockedCount=0;homeDiscoveryPage=0;prefetch(null)
            if(p.privateMode) {privatePlayback=true;PlaybackService.privateSession=true;continueWatching=null}
            else if (old.privateMode) {
                val snapshot = library
                viewModelScope.launch { continueWatching = withContext(Dispatchers.IO) { computeContinueWatching(snapshot) } }
            }
            query=""; suggestions=emptyList();searchRefinements.clear()
            jobs.values.forEach{it.cancel()};rankingJobs.values.forEach{it.cancel()}
            recommendationJob?.cancel()
            feeds.clear();cursors.clear();targets.clear();refreshingFeeds = emptySet()
            explanations.evictAll();lastSeen.clear()
            routes.removeAll{it.kind==RouteKind.SEARCH}
            if(routes.isEmpty()) routes.add(Route(RouteKind.HOME))
            load(Route(RouteKind.HOME),true, userRefresh = true)
        } else refreshHomeRanking(false)
        updateNext()
    }
    fun clearRecommendations(reset:Boolean) {
        recommendationJob?.cancel()
        rankingJobs.values.forEach{it.cancel()};nextJob?.cancel()
        resetDiscoveryPages();deferred.clear()
        jobs.values.forEach{it.cancel()};feeds.clear();cursors.clear();refreshingFeeds = emptySet()
        discovery.invalidate(true);prepared=emptyList();homeLockedCount=0;homeDiscoveryPage=0;undo=null;originals.clear();store.clearPreview();semantic.close(true);explanations.evictAll();lastSeen.clear()
        if (reset) {
            sessionWatched = 0; uncommittedWatch = 0
            val p = library.prefs
            change(
                library.copy(
                    signals = emptyList(),
                    prefs = Preferences(
                        enabled = p.enabled,
                        ai = p.ai,
                        wifi = p.wifi,
                        mode = p.mode,
                        hours = p.hours,
                        muted = p.muted,
                        paused = p.paused,
                        privateMode = p.privateMode,
                        blocked = p.blocked,
                        excludedLanguages = p.excludedLanguages,
                        actions = emptySet(),
                        queries = emptyList(),
                        profileVersion = p.profileVersion + 1,
                    ),
                ),
            )
        }
        semantic.active=library.prefs.ai && library.prefs.enabled && !library.prefs.privateMode
        upNext=emptyList()
        notice=if(reset) "Profile reset · library retained" else "Recommendation cache cleared"
    }
    private fun change(data: LibraryData, resolvingSubscriptions: Boolean = false) {
        if (restoring) return
        val p = data.prefs
        val before = library
        val actionChanged = data.playlists !== before.playlists || data.liked !== before.liked || data.saved !== before.saved || data.subscriptions !== before.subscriptions
        val withActions = if (actionChanged && !resolvingSubscriptions) {
            val prior = before.actionIds()
            val current = data.actionIds()
            val ids = (p.actions ?: prior).intersect(current) + (if (p.learning) current - prior else emptySet())
            data.copy(prefs = p.copy(actions = ids))
        } else data
        val profileMutated = before.prefs.copy(impressions = withActions.prefs.impressions) != withActions.prefs ||
            before.country != withActions.country ||
            before.subscriptions != withActions.subscriptions ||
            before.custom != withActions.custom || before.playlists != withActions.playlists ||
            before.signals.size != withActions.signals.size
        val updated = if (profileMutated && withActions.prefs.profileVersion == before.prefs.profileVersion) {
            withActions.copy(prefs = withActions.prefs.copy(profileVersion = before.prefs.profileVersion + 1))
        } else withActions
        library = updated
        if (before.liked !== updated.liked || before.saved !== updated.saved || before.subscriptions !== updated.subscriptions) {
            syncLibraryIndexSets(updated)
        }
        // Ordinary progress does not change eligibility until completion.
        val signalRequiresRecheck = before.signals !== updated.signals &&
            requiresFeedRecheck(before.signals, updated.signals, selected)
        if (signalRequiresRecheck || before.prefs.hidden != p.hidden || before.prefs.muted != p.muted || before.prefs.blocked != p.blocked || before.subscriptions != updated.subscriptions || before.prefs.excludedLanguages != p.excludedLanguages) recheck()
        store.writeAsync(updated)
        if (before.subscriptions != updated.subscriptions || before.prefs.privateMode != updated.prefs.privateMode) {
            UploadNotifications.schedule(getApplication(), updated, checkSoon = true)
        }
        val a = before.prefs
        val b = updated.prefs
        if (a.copy(impressions = b.impressions) != b || before.country != updated.country ||
            before.signals != updated.signals || before.history != updated.history ||
            before.subscriptions != updated.subscriptions || before.custom != updated.custom || before.playlists != updated.playlists
        ) {
            val clear = before.country != updated.country || a.blocked != b.blocked || a.hidden != b.hidden ||
                a.muted != b.muted || a.topics != b.topics || a.languages != b.languages ||
                a.excludedLanguages != b.excludedLanguages || a.enabled != b.enabled ||
                before.subscriptions != updated.subscriptions || before.custom != updated.custom ||
                before.signals.size > updated.signals.size
            val privacyBoundary = a.privateMode != b.privateMode || a.enabled != b.enabled || a.paused != b.paused
            discovery.invalidate(clear || privacyBoundary, profileUpdate = !privacyBoundary)
            semantic.active = b.ai && b.enabled && !b.privateMode
            prepared = emptyList()
            if (a.enabled != b.enabled || a.privateMode != b.privateMode) discovery.schedule(updated)
        }
    }
    val upNextHasMore: Boolean get() = selected?.short == false && streamInfo != null && !upNextExhausted

    init {
        PlaybackService.nowPlaying.value?.let { info -> streamInfo = info; selected = ExtractorRepository.video(info).copy(short = PlaybackService.nowShort.value) }
        viewModelScope.launch {
            val initial = withContext(Dispatchers.IO) {
                store.awaitWrites()
                val data = store.read()
                val cache=discovery.read(data)
                val preview=if(data.prefs.privateMode || !data.prefs.enabled) emptyList() else
                    store.homePreview(data.previewKey()).ifEmpty { store.homePreview(data.cacheKey()) }
                val resume = computeContinueWatching(data)
                cache.reasons.forEach { (url,why)->explanations.put(url,why) }
                Triple(data, mergeVideos(cache.items,preview).take(100), resume)
            }
            library = initial.first
            syncLibraryIndexSets(initial.first)
            continueWatching = initial.third
            UploadNotifications.schedule(getApplication(), library)
            discovery.scheduleAiPreparation(library)
            if(discovery.options.value.enabled) discovery.schedule(library)
            launch {
                val initialStamp=discovery.last.value
                discovery.last.collectLatest { stamp ->
                    if(stamp>initialStamp && !library.prefs.privateMode) {
                        val data=library
                        val routes = listOf(Route.home(), Route.subs(), Route.music(), Route.live(), Route.podcasts())
                        for (target in routes) {
                            val state = feeds[target.key]
                            if (target != Route.home() && (state == null || state.loading)) continue
                            val cache = withContext(Dispatchers.IO) { discovery.read(data, target) }
                            if (data !== library || stamp != discovery.last.value) break
                            if (cache.items.isEmpty()) continue
                            cache.reasons.forEach { (key, value) -> explanations.put(key, value) }
                            if (target == Route.home()) {
                                prepared = cache.items
                            } else if (state != null && state === feeds[target.key]) {
                                // Keep a reader’s position when the app is already open.
                                val combined = if (route == target && !target.isLiveDiscovery())
                                    state.items + cache.items else cache.items + state.items
                                feeds[target.key] = state.copy(items = publish(target, combined), error = null)
                            }
                        }
                    }
                }
            }
            models.select(library.prefs.mode)
            models.wifiOnly=library.prefs.wifi
            semantic.active=library.prefs.ai && library.prefs.enabled && !library.prefs.privateMode
            val home=Route(RouteKind.HOME)
            if(initial.second.isNotEmpty()) {
                val rejected=library.signals.filter{it.skipped || it.dismissed}.mapTo(hashSetOf()){it.url}
                val visible = publish(home,initial.second.filter{allowed(it) && it.url !in rejected})
                feeds[home.key]=FeedState(items=visible, hasMore = true)
                targets[home.key]=home
            }
            updateNext()
            launch { models.state.collectLatest { if(it.ready && library.prefs.ai) {refreshHomeRanking(false);updateNext()} } }
            repository.country(library.country)
            libraryReady = true
            ready.complete(Unit)
            load(route, refresh = true, userRefresh = false)
            refreshSubscribedLiveStatus(force = true)
        }
        viewModelScope.launch {
            PlaybackService.player.collect { player ->
                if (attachedPlayer !== player) {
                    attachedPlayer?.removeListener(coverageListener)
                    attachedPlayer = player
                    player?.addListener(coverageListener)
                }
            }
        }
        viewModelScope.launch {
            PlaybackService.playing.collectLatest { playing ->
                if (samplingPlayback && !playing) savePosition(includeStoppedInterval = true)
                samplingPlayback = playing
                sampleAt = android.os.SystemClock.elapsedRealtime()
                val actual = selected
                val player = PlaybackService.player.value
                if (playing && actual != null && canonicalVideoUrl(player?.currentMediaItem?.mediaId.orEmpty()) == canonicalVideoUrl(actual.url)) {
                    resetCoverageAnchor(actual, player?.currentPosition ?: 0L)
                    if (!privatePlayback && !library.prefs.privateMode) {
                        val audioLang = PlaybackService.activeAudioLanguage.value
                        val enriched = if (audioLang.isNotBlank() && actual.language != audioLang) actual.copy(language = audioLang) else actual
                        if (enriched !== actual) selected = enriched
                        change(library.copy(history = (listOf(enriched) + library.history.filterNot { canonicalVideoUrl(it.url) == canonicalVideoUrl(enriched.url) }).take(500)))
                    }
                }
                if (playing) while (isActive) { delay(2000); savePosition() }
            }
        }
        viewModelScope.launch {
            PlaybackService.activeAudioLanguage.collect { language ->
                val actual = selected ?: return@collect
                val player = PlaybackService.player.value ?: return@collect
                val actualCanon = canonicalVideoUrl(actual.url)
                if (language.isBlank() || actual.language == language || canonicalVideoUrl(player.currentMediaItem?.mediaId.orEmpty()) != actualCanon || canonicalVideoUrl(PlaybackService.nowPlaying.value?.url.orEmpty()) != actualCanon) return@collect
                val enriched = actual.copy(language = language)
                selected = enriched
                if (!privatePlayback && !library.prefs.privateMode) {
                    val history = library.history.map { if (canonicalVideoUrl(it.url) == actualCanon) it.copy(language = language) else it }
                    if (history != library.history) change(library.copy(history = history))
                }
            }
        }
        viewModelScope.launch {
            PlaybackService.ended.collect { ended ->
                if (ended && streamInfo != null && PlaybackService.nowPlaying.value === streamInfo && selected?.short != true) {
                    val finished = selected
                    if (finished?.liveNow == true && finished.authorUrl.isNotBlank()) {
                        updateSubscribedChannelLive(finished.authorUrl, finished.author, null)
                    }
                    recordViewing()
                    if (!advancePlaylist() && library.autoplay) upNext.firstOrNull()?.let { openVideoInternal(it,true,false,auto=true) }
                }
            }
        }
        viewModelScope.launch {
            PlaybackService.firstFrame.collect { frame ->
                if (holdingLastFrame && frame?.url == streamInfo?.url?.let(::canonicalVideoUrl)) holdingLastFrame = false
            }
        }
        viewModelScope.launch {
            MediaDownloader.progress.collect { progressMap ->
                if (!libraryReady || progressMap.isEmpty()) return@collect
                var changed = false
                val updated = library.downloads.map { entry ->
                    val p = progressMap[entry.id] ?: return@map entry
                    val nextUri = p.fileUri?.takeIf { it.isNotBlank() } ?: entry.fileUri
                    if (entry.state != p.state || entry.fileUri != nextUri) {
                        changed = true
                        entry.copy(state = p.state, fileUri = nextUri)
                    } else entry
                }
                if (changed) library = library.copy(downloads = updated)
            }
        }
    }

    fun openLinkWhenReady(link: String) { viewModelScope.launch { ready.await(); search(link) } }
    fun prefetch(video: Video?) {
        if (video != null && prefetchUrl == video.url && prefetchJob?.isCancelled == false) return
        prefetchJob?.cancel()
        prefetchUrl = null
        if (video == null || video.url == selected?.url || library.prefs.privateMode) return
        prefetchUrl = video.url
        prefetchJob = viewModelScope.launch {
            try {
                delay(150)
                val info = repository.stream(video.url, priority = false)
                if (selected?.url != video.url) PlaybackService.preload(getApplication(), info)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (prefetchUrl == video.url) prefetchUrl = null }
        }
    }
    private val recoverExpired:(PlaybackRequest)->Unit = recover@{ request ->
        val id=selected?.url
        if(id==null || streamInfo!==request.info) {
            PlaybackService.starting.value=false
            PlaybackService.playbackError.value="Playback expired. Tap Retry."
            return@recover
        }
        val generation=streamRequest
        prefetchJob?.cancel()
        repository.invalidateStream(id)
        PlaybackService.dropPreload(id)
        streamJob=viewModelScope.launch {
            try {
                val info=repository.stream(id)
                ensureActive()
                if(generation!=streamRequest || streamInfo!==request.info) return@launch
                streamInfo=info
                val resume=request.playWhenReady && PlaybackService.player.value?.playWhenReady!=false
                val audio = request.audioTrackId?.takeIf { wanted -> PlaybackSources(info).audioChoices.any { it.id == wanted } }
                if (request.audioTrackId != null && audio == null) {
                    audioTrackId = null
                    notice = "That audio track is no longer available. Playing the default audio."
                }
                PlaybackService.resumeFresh(getApplication(),request.copy(info=info,playWhenReady=resume,audioTrackId=audio))
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {
                PlaybackService.starting.value=false
                PlaybackService.playbackError.value="Stream refresh failed. Tap Retry."
            }
        }
    }
    init { PlaybackService.refreshHandler=recoverExpired }
    override fun onCleared() {
        attachedPlayer?.removeListener(coverageListener)
        attachedPlayer = null
        if (PlaybackService.refreshHandler === recoverExpired) PlaybackService.refreshHandler = null
        semantic.close()
        repository.close()
        super.onCleared()
    }
    fun navigate(next: Route, root: Boolean = false) {
        val enteringLive = next.isLiveDiscovery() && route.key != next.key
        if (next.kind != RouteKind.SHORTS && selected?.short == true) closePlayer()
        if (next.kind == RouteKind.SHORTS && selected?.short != true) { savePosition(); PlaybackService.player.value?.pause() }
        searchOpen = false
        if (root) routes.clear()
        if (routes.lastOrNull()?.key != next.key) routes.add(next)
        load(next, refresh = enteringLive)
        if(next.kind in listOf(RouteKind.SEARCH,RouteKind.SHORTS,RouteKind.SUBSCRIPTIONS)) refine(next)
    }
    fun back(): Boolean = when {
        watchExpanded -> { minimizePlayer(); true }
        searchOpen -> { searchOpen = false; true }
        routes.size > 1 -> {
            val leaving = routes.removeAt(routes.lastIndex)
            if (leaving.kind == RouteKind.SHORTS && selected?.short == true) closePlayer()
            true
        }
        route.kind != RouteKind.HOME -> { navigate(Route(RouteKind.HOME), true); true }
        else -> false
    }
    fun search(term: String = query, filter: String = "all") {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        val uri = runCatching { trimmed.toUri() }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        val host = uri?.host?.lowercase()
        if ((scheme == "https" || scheme == "http") && host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")) {
            val normalizedUrl = if (scheme == "http") trimmed.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://") else trimmed
            val path = uri.path.orEmpty()
            if (path.startsWith("/@") || path.startsWith("/channel/") || path.startsWith("/c/") || path.startsWith("/user/")) {
                navigate(Route(RouteKind.CHANNEL, normalizedUrl))
            } else if (path == "/playlist" && uri.getQueryParameter("v").isNullOrBlank()) {
                navigate(Route(RouteKind.PLAYLIST, normalizedUrl))
            } else {
                searchOpen = false
                val video = Video(canonicalVideoUrl(normalizedUrl), "Loading video…", short = path.startsWith("/shorts/"))
                if (video.short) open(video) else openVideo(video)
            }
            return
        }
        if (filter in setOf("channels", "playlists", "live")) searchRefinements[trimmed] = SearchRefinements()
        if(!library.prefs.privateMode) {
            val p=library.prefs
            val previous=p.queries?:library.searches
            change(library.copy(searches=(listOf(trimmed)+library.searches).distinct().take(30),
                prefs=p.copy(queries=if(p.learning) (listOf(trimmed.take(200))+previous).distinct().take(30) else previous)))
        }
        navigate(Route(RouteKind.SEARCH, trimmed, trimmed, filter))
    }
    fun searchFilters(term: String): SearchRefinements = searchRefinements[term] ?: SearchRefinements()
    fun applySearchFilters(term: String, type: String, filters: SearchRefinements) {
        searchRefinements[term] = filters
        if (route.kind == RouteKind.SEARCH && route.value == term) selectSearchType(type)
    }
    fun selectSearchType(type: String) {
        val current = route
        if (current.kind != RouteKind.SEARCH || current.filter == type) return
        if (type in setOf("channels", "playlists", "live")) searchRefinements[current.value] = SearchRefinements()
        val next = current.copy(filter = type)
        routes[routes.lastIndex] = next
        load(next)
    }
    fun removeSearch(term: String) { change(library.copy(searches = library.searches - term,prefs=library.prefs.copy(queries=library.prefs.queries?.minus(term)))) }
    fun clearSuggestions() { suggestions = emptyList() }
    suspend fun suggest(value: String) {
        suggestions = if (value.isBlank()) emptyList() else try { repository.suggestions(value) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    fun load(target: Route, refresh: Boolean = false, userRefresh: Boolean = false) {
        if (target.kind in setOf(RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.DOWNLOADS, RouteKind.TOP_SONGS, RouteKind.LOCAL_PLAYLIST, RouteKind.SETTINGS)) return
        if (!libraryReady) return
        if (userRefresh) {
            refreshNonces[target.key] = (refreshNonces[target.key] ?: 0L) + 1L
        }
        if (refresh && target == Route(RouteKind.HOME)) {
            recommendationJob?.cancel()
            homeSourceCursors.clear()
            homeExhaustedSources.clear()
            homeDiscoveryPage = 0
            if (userRefresh) {
                scrolled=false
                homeLockedCount = 0
                homeDiscoveryPage = 0
                prepared = emptyList()
            }
        }
        if(target.value.startsWith("feed/") && target.kind==RouteKind.HOME && library.tabs.none{it.route()==target}) return
        targets[target.key]=target
        val isMusicLoad = target.destination == DestinationId.MUSIC
        if (refresh && isMusicLoad) {
            musicDiscoveryPage = 0
            musicSourceCursors.clear()
            musicExhaustedSources.clear()
        }
        if (refresh && target.kind == RouteKind.SHORTS) shortsVisitedChannels.clear()
        val existing = feeds[target.key]
        if (!refresh && existing != null && (existing.loading || existing.error == null || existing.items.isNotEmpty())) return
        // Retain root screens and a bounded number of visited searches/channels.
        if (feeds.size >= 18+library.tabs.size && target.key !in feeds) {
            feeds.keys.firstOrNull { key -> key != route.key && !key.startsWith("HOME:") && key !in setOf(Route(RouteKind.HOME).key, Route(RouteKind.SHORTS).key, Route(RouteKind.SUBSCRIPTIONS).key) }?.let { key ->
                originals.remove(key);targets.remove(key);rankingJobs.remove(key)?.cancel();jobs.remove(key)?.cancel(); cursors.remove(key); feeds.remove(key); refreshingFeeds = refreshingFeeds - key
            }
        }
        jobs[target.key]?.cancel()
        rankingJobs.remove(target.key)?.cancel()
        val generation=(generations[target.key]?:0)+1
        generations[target.key]=generation
        deferred.remove(target.key)
        if(refresh) repository.invalidatePage(target)
        val showRefreshIndicator = if (target == Route(RouteKind.HOME) || target.isLiveDiscovery()) userRefresh else refresh
        if (showRefreshIndicator) refreshingFeeds = refreshingFeeds + target.key
        feeds[target.key] = (feeds[target.key] ?: FeedState()).copy(loading = true, error = null)
        jobs[target.key] = viewModelScope.launch {
            try {
                if (target.kind == RouteKind.SUBSCRIPTIONS) {
                    if (feeds[target.key]?.items.isNullOrEmpty() && !library.prefs.privateMode) {
                        val cachedSubs = withContext(Dispatchers.IO) {
                            val data = library
                            mergeVideos(discovery.read(data, target).items,
                                store.feedPreview(DestinationId.SUBS, data.previewKey(DestinationId.SUBS)))
                        }
                        val validSubs = publish(target, cachedSubs)
                        if (validSubs.isNotEmpty() && generations[target.key] == generation) {
                            feeds[target.key] = FeedState(items = validSubs, loading = true)
                        }
                    }
                    subscriptionCursors.clear()
                    subscriptionPendingUrls.clear()
                    val previousSubs = feeds[target.key]?.items.orEmpty()
                    val rotation = discoverySlot(target)
                    val allSubs = withContext(Dispatchers.Default) { RecommendationEngine.subscriptionOrder(library, rotation) }
                    val initialBatch = allSubs.take(16)
                    allSubs.drop(16).forEach { subscriptionPendingUrls.addLast(it.url) }
                    val now = System.currentTimeMillis()
                    val cutoffMs = now - library.prefs.hours * HOUR
                    val results = supervisorScope {
                        initialBatch.map { sub -> async {
                            val source = Route(RouteKind.CHANNEL, sub.url)
                            if (refresh) repository.invalidatePage(source)
                            val result = cancellableResult { channelPermits.withPermit { repository.first(source) } }
                            ensureActive()
                            result.getOrNull()?.let { page ->
                                // An incomplete batch must never replace a populated
                                // offline preview or shuffle the list 16 times in a row.
                                if (generations[target.key] == generation && feeds[target.key]?.items.isNullOrEmpty()) {
                                    val first = publish(target, page.state.items)
                                    if (first.isNotEmpty()) feeds[target.key] = FeedState(items = first, loading = true)
                                }
                            }
                            sub.url to result
                        } }.awaitAll()
                    }
                    ensureActive()
                    if (generations[target.key] != generation) return@launch
                    resolveSubscriptions(results)
                    // Defer failed sources behind untried channels instead of losing
                    // their uploads until the next manual refresh.
                    results.filter { it.second.isFailure }.forEach { subscriptionPendingUrls.addLast(it.first) }
                    subscriptionCursors.clear()
                    results.forEach { (url, result) ->
                        val page = result.getOrNull() ?: return@forEach
                        val cursor = page.cursor?.takeIf { Page.isValid(it.page) } ?: return@forEach
                        val oldestOnPage = page.state.items.filter { !it.short && it.uploadedAt > 0L }.minOfOrNull { it.uploadedAt }
                        if (oldestOnPage == null || oldestOnPage >= cutoffMs) {
                            subscriptionCursors[page.state.channelUrl.ifBlank { url }] = cursor
                        }
                    }
                    val successes = results.mapNotNull { it.second.getOrNull() }
                    val failures = results.count { it.second.isFailure }
                    val refreshed = refreshedChannels(results)
                    val publishedSubs = subscriptionPage(library, previousSubs, successes.flatMap { it.state.items }, refreshed)
                    val hardError = if (failures > 0 && successes.isEmpty()) "Couldn’t refresh your subscriptions. Tap Retry." else null
                    if (failures > 0 && successes.isNotEmpty() && userRefresh) {
                        notice = "Couldn’t refresh $failures channel(s)"
                    }
                    feeds[target.key] = FeedState(
                        items = publishedSubs,
                        hasMore = subscriptionCursors.isNotEmpty() || subscriptionPendingUrls.isNotEmpty(),
                        error = hardError,
                    )
                    persistFeedPreview(target, publishedSubs)
                } else {
                    val profile = withContext(Dispatchers.Default) { library.profile() }
                    val preferredChannels = if (target.kind != RouteKind.SHORTS) emptyList() else (withContext(Dispatchers.Default) { RecommendationEngine.seeds(profile, true) }.map { it.authorUrl } +
                        profile.subscriptions.map { it.url } + feeds[Route(RouteKind.HOME).key]?.items.orEmpty().map { it.authorUrl })
                        .filter { it.isNotBlank() }.distinct().take(3)
                    val request = if (target.kind == RouteKind.SHORTS) {
                        val language = withContext(Dispatchers.Default) { profile.discoveryCodes().firstOrNull() }
                        target.copy(value = preferredChannels.joinToString("|"), filter = language ?: target.filter)
                    } else target
                    if (target.kind == RouteKind.SHORTS) preferredChannels.mapTo(shortsVisitedChannels, ::shortSourceKey)

                    val isMainHome = target == Route(RouteKind.HOME)
                    val isMusic = target.destination == DestinationId.MUSIC
                    val isLive = target.isLiveDiscovery()
                    val custom = if (target.destination == DestinationId.CUSTOM_FEED) library.tabs.find { it.route() == target } else null
                    val slot = discoverySlot(target)
                    var discovered = emptyList<Video>()
                    if (feeds[target.key]?.items.isNullOrEmpty() && !library.prefs.privateMode &&
                        target.destination in setOf(DestinationId.MUSIC, DestinationId.LIVE, DestinationId.PODCASTS, DestinationId.CUSTOM_FEED)) {
                        val data = library
                        val subLives = if (isLive) liveSubscribedChannels.values.toList() else emptyList()
                        val (cache, preview) = withContext(Dispatchers.IO) {
                            val cache = if (custom != null) Prepared() else discovery.read(data, target)
                            val prior = if (isLive) subLives else store.feedPreview(target.destination,
                                data.previewKey(target.destination), maxAgeMs = (if (isMusic) 30L else 7L) * 24 * HOUR,
                                subKey = if (custom != null) target.value else "")
                            cache to FeedPolicy(data, target).publish(cache.items + prior)
                        }
                        if (data === library && generations[target.key] == generation) {
                            discovered = cache.items
                            cache.reasons.forEach { (url, reason) -> explanations.put(url, reason) }
                            if (preview.isNotEmpty()) feeds[target.key] = FeedState(items = preview, loading = true)
                        }
                    }
                    val result = when {
                        isMainHome -> {
                            val hadItems = !feeds[target.key]?.items.isNullOrEmpty()
                            val remote = fetchHomePersonalCandidates(profile, 0, onEarlyBatch = if (!hadItems) { early ->
                                val earlyRanked = rank(target, early, allowAi = false)
                                withContext(Dispatchers.Main.immediate) {
                                    if (generations[target.key] == generation && feeds[target.key]?.items.isNullOrEmpty() && earlyRanked.isNotEmpty()) {
                                        feeds[target.key] = FeedState(items = earlyRanked, loading = true, hasMore = true)
                                    }
                                }
                            } else null)
                            val local = if (profile.prefs.enabled) profile.liked.take(15) + profile.saved.take(15) + relatedCandidates.take(15).filter { !privatePlayback } else emptyList()
                            FeedResult(FeedState(items = mergeVideos(remote, local)), null)
                        }
                        isMusic -> {
                            musicDiscoveryPage = 0
                            FeedResult(FeedState(items = fetchMusicCandidates(profile, 0)), null)
                        }
                        isLive -> liveItems(profile, null, refresh, slot)
                        custom != null -> customItems(custom, profile, null, refresh, slot)
                        target.isPodcastsDestination() -> topicItems(target, null, profile, null, refresh, slot)
                        target.kind == RouteKind.SHORTS -> repository.first(request) { batch ->
                            withContext(Dispatchers.Main.immediate) {
                                if (generations[target.key] == generation) {
                                    val current = feeds[target.key] ?: FeedState(loading = true)
                                    feeds[target.key] = current.copy(items = publish(target, mergeVideos(current.items, batch)), loading = true)
                                }
                            }
                        }
                        else -> repository.first(request)
                    }
                    if (target.kind == RouteKind.CHANNEL) {
                        val resolvedChUrl = result.state.channelUrl.ifBlank { canonicalChannelUrl(target.value) }
                        if (result.state.channelUrl.isNotBlank() && channelId(result.state.channelUrl) != null) {
                            val updated = library.resolveSubscriptions(mapOf(canonicalChannelUrl(target.value) to result.state))
                            if (updated !== library) change(updated, resolvingSubscriptions = true)
                        }
                        if (target.filter == "livestreams") {
                            updateSubscribedChannelLive(resolvedChUrl, result.state.title, result.state.items.firstOrNull { it.isActiveRealTimeLive() })
                        } else if ("livestreams" in result.state.channelTabs) {
                            checkSingleSubscribedChannelLive(resolvedChUrl, result.state.title)
                        } else {
                            updateSubscribedChannelLive(resolvedChUrl, result.state.title, null)
                        }
                    }
                    // Always let a fresh Live check supersede the short-lived preview.
                    var pool = if (discovered.isNotEmpty() && !isLive && !userRefresh && !library.prefs.privateMode)
                        mergeVideos(result.state.items, discovered) else result.state.items
                    var cursor = result.cursor
                    var hasMore = result.state.hasMore
                    if (target.suggested) {
                        val snapshot = library
                        val policy = FeedPolicy(snapshot, target)
                        suspend fun eligible() = withContext(Dispatchers.Default) { policy.filter(pool) }
                        var matches = eligible()
                        if (!isMusic && !isLive && matches.size < 4) {
                            pool = enrichUnknownDates(pool, limit = if (custom != null || target.isPodcastsDestination()) 6 else 3,
                                allowWhilePlaying = custom != null || target.isPodcastsDestination())
                            matches = eligible()
                        }
                        var tries = 0
                        while (matches.distinctBy { it.creator() }.size < 2 && tries++ < 2) {
                            val next = when {
                                isMainHome -> {
                                    val extra = cancellableResult { fetchHomePersonalCandidates(profile, ++homeDiscoveryPage) }.getOrNull().orEmpty()
                                    if (extra.isEmpty()) break
                                    FeedResult(FeedState(items = extra), null)
                                }
                                isMusic -> {
                                    val extra = cancellableResult { fetchMusicCandidates(profile, ++musicDiscoveryPage) }.getOrNull().orEmpty()
                                    if (extra.isEmpty()) break
                                    FeedResult(FeedState(items = extra), null)
                                }
                                !hasMore || cursor == null -> break
                                isLive -> liveItems(profile, cursor, slot = slot)
                                custom != null -> customItems(custom, profile, cursor, slot = slot)
                                target.isPodcastsDestination() -> topicItems(target, null, profile, cursor, slot = slot)
                                else -> repository.more(cursor)
                            }
                            pool = mergeVideos(pool, next.state.items)
                            cursor = next.cursor; hasMore = next.state.hasMore
                            matches = eligible()
                        }
                    }
                    if(target.kind==RouteKind.SEARCH) originals[target.key]=pool
                    val currentBeforeRanking = feeds[target.key]?.items.orEmpty()
                    val cachedIds = if (isMainHome && !userRefresh) currentBeforeRanking.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) } else emptySet()
                    val newPool = if (cachedIds.isEmpty()) pool else pool.filter { canonicalVideoUrl(it.url) !in cachedIds }
                    // Always paint fast Lite-ranked results first across all suggested feeds;
                    // local AI models refine asynchronously right after without blocking first paint.
                    val ranked = rank(target, newPool, allowAi = !target.suggested)
                    val sorted = if (userRefresh && isMainHome) rotateHomeResults(ranked, currentBeforeRanking) else ranked
                    ensureActive()
                    if(generations[target.key]!=generation) return@launch
                    val current=feeds[target.key]?.items.orEmpty()
                    val items=if(isMainHome && !userRefresh && current.isNotEmpty()) {
                        if (scrolled) {
                            if(sorted.isNotEmpty()) prepared=sorted
                            FeedPolicy(library, target).filter(mergeVideos(current,sorted))
                        } else FeedPolicy(library, target).filter(mergeVideos(sorted,current))
                    } else if(target.kind==RouteKind.SHORTS && selected?.short==true) publish(target,mergeVideos(current,sorted))
                    else sorted
                    if(target.suggested) {
                        val shown=items.mapTo(hashSetOf()){canonicalVideoUrl(it.url)}
                        deferred[target.key]=FeedPolicy(library,target).filter(pool).filter{canonicalVideoUrl(it.url) !in shown}
                    }
                    if (target.kind == RouteKind.SHORTS) pool.mapNotNullTo(shortsVisitedChannels) { it.authorUrl.takeIf(String::isNotBlank)?.let(::shortSourceKey) }
                    feeds[target.key] = result.state.copy(items = items, hasMore = when {
                        isMainHome || isMusic -> true
                        target.kind == RouteKind.SHORTS -> hasMore || availableShortSources().isNotEmpty()
                        else -> hasMore
                    })
                    cursors[target.key]=cursor.takeIf { hasMore }
                    persistFeedPreview(target, items)
                    if (target.suggested && sorted.isNotEmpty()) refineSuggestedCandidates(target, generation, sorted)
                }
                refine(target)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val cached=when {
                    target.destination == DestinationId.MUSIC && !library.prefs.privateMode -> {
                        val stored = withContext(Dispatchers.IO) {
                            store.feedPreview(DestinationId.MUSIC, library.previewKey(DestinationId.MUSIC), maxAgeMs = 30L * 24 * HOUR)
                        }
                        val localTracks = withContext(Dispatchers.Default) { MusicPolicy.localLibraryTracks(library.profile()) }
                        val combined = publish(target, mergeVideos(feeds[target.key]?.items.orEmpty(), mergeVideos(stored, localTracks)))
                        if (combined.isNotEmpty()) rank(target, combined) else emptyList()
                    }
                    target.kind==RouteKind.SEARCH && !library.prefs.privateMode -> {
                        val words=Terms.words(target.value)
                        mergeVideos(feeds[Route(RouteKind.HOME).key]?.items.orEmpty(),library.saved+library.history)
                            .filter { v->words.isNotEmpty() && Terms.words(v.document()).containsAll(words) && allowed(v) }
                    }
                    else -> emptyList()
                }
                val state=feeds[target.key] ?: FeedState()
                feeds[target.key]=if(cached.isNotEmpty()) FeedState(items=cached,error=if (target.destination == DestinationId.MUSIC) null else "Offline · cached Home and library only")
                    else state.copy(loading=false,error=friendlyError(e))
            }
            finally { if (currentCoroutineContext().isActive) refreshingFeeds = refreshingFeeds - target.key }
        }
    }
    fun more(target: Route = route) {
        val state = feeds[target.key] ?: return
        if (state.loading || !state.hasMore || state.error != null) return
        if (target.kind == RouteKind.SUBSCRIPTIONS) { moreSubscriptions(target, state); return }
        val isMainHome = target == Route(RouteKind.HOME)
        val isMusic = target.destination == DestinationId.MUSIC
        val isLive = target.isLiveDiscovery()
        val isTopic = target.destination == DestinationId.CUSTOM_FEED || target.isPodcastsDestination() || isLive
        val cursor = cursors[target.key]
        val nextShortSources = if (target.kind == RouteKind.SHORTS && cursor == null) availableShortSources() else emptyList()
        if (cursor == null && !isMainHome && !isMusic && nextShortSources.isEmpty()) {
            feeds[target.key] = state.copy(hasMore = false)
            return
        }
        feeds[target.key] = state.copy(loading = true)
        jobs[target.key] = viewModelScope.launch {
            try {
                val profile = withContext(Dispatchers.Default) { library.profile() }
                val currentItems = feeds[target.key]?.items ?: state.items
                val existingIds = currentItems.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                val priorRecordings = if (isMusic) withContext(Dispatchers.Default) {
                    currentItems.mapTo(hashSetOf(), MusicPolicy::recordingKey)
                } else emptySet()
                var result: FeedResult? = null
                var strictlyNew = emptyList<Video>()
                var candidates = emptyList<Video>()
                var attempts = 0
                var nextCursor = cursor
                val slot = discoverySlot(target)
                do {
                    var incomingRaw = when {
                        isMainHome -> fetchHomePersonalCandidates(profile, ++homeDiscoveryPage)
                        isMusic -> fetchMusicCandidates(profile, ++musicDiscoveryPage)
                        nextCursor != null -> {
                            val pageCursor = nextCursor!!
                            result = when {
                                isLive -> liveItems(profile, pageCursor, slot = slot)
                                target.isPodcastsDestination() -> topicItems(target, null, profile, pageCursor, slot = slot)
                                else -> library.tabs.find { it.route() == target }?.let { customItems(it, profile, pageCursor, slot = slot) } ?: repository.more(pageCursor)
                            }
                            nextCursor = result!!.cursor.takeIf { result!!.state.hasMore }
                            result!!.state.items
                        }
                        else -> {
                            nextShortSources.mapTo(shortsVisitedChannels, ::shortSourceKey)
                            result = repository.first(target.copy(value = nextShortSources.joinToString("|")))
                            result!!.state.items
                        }
                    }
                    ensureActive()
                    if (isTopic && !isLive && incomingRaw.isNotEmpty()) {
                        incomingRaw = enrichUnknownDates(incomingRaw, limit = 6, allowWhilePlaying = true)
                    }
                    if (target.kind == RouteKind.SEARCH) originals[target.key] = mergeVideos(originals[target.key].orEmpty(), incomingRaw)
                    val incoming = incomingRaw + deferred[target.key].orEmpty()
                    strictlyNew = withContext(Dispatchers.Default) {
                        incoming.filter { canonicalVideoUrl(it.url) !in existingIds &&
                            (!isMusic || MusicPolicy.recordingKey(it) !in priorRecordings) }
                    }
                    candidates = rank(target, strictlyNew, priorTail = currentItems.takeLast(4), allowAi = false)
                    attempts++
                } while ((isMainHome || isMusic || isTopic && nextCursor != null) && candidates.isEmpty() && attempts < 3)
                // Keep the existing viewport stable as new pages are appended.
                val combined = mergeVideos(currentItems, candidates)
                val merged = if (isLive) publish(target, combined) else FeedPolicy(library, target).filter(combined)
                if(target.suggested) {
                    val shown=merged.mapTo(hashSetOf()){canonicalVideoUrl(it.url)}
                    deferred[target.key]=FeedPolicy(library,target).filter(strictlyNew).filter{canonicalVideoUrl(it.url) !in shown}.take(100)
                }
                val nextHasMore = when {
                    isMainHome || isMusic -> true
                    target.kind == RouteKind.SHORTS -> result?.state?.hasMore == true || availableShortSources().isNotEmpty()
                    else -> result?.state?.hasMore == true
                }
                val noNewResults = (isMainHome || isMusic || isTopic) && candidates.isEmpty()
                feeds[target.key] = state.copy(items = merged, loading = false, hasMore = nextHasMore,
                    error = if (noNewResults) "No new matches right now. Tap Retry to search more sources." else null)
                if (result != null) cursors[target.key] = result!!.cursor.takeIf { result!!.state.hasMore }
                persistFeedPreview(target, merged)

                if (playlistRoute?.key == target.key) {
                    val oldSize = playlistQueue.size
                    playlistQueue = mergeVideos(playlistQueue, candidates.filter { it.kind == ItemKind.VIDEO && !it.short })
                    emptyPlaylistPages = if (playlistQueue.size == oldSize) emptyPlaylistPages + 1 else 0
                    if (waitingForPlaylistPage) {
                        waitingForPlaylistPage = false
                        if (emptyPlaylistPages >= 3) { clearPlaylistQueue(); notice = "No more playable playlist items were found." }
                        else advancePlaylist()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                feeds[target.key] = (feeds[target.key] ?: state).copy(loading=false,error = friendlyError(e))
                if (playlistRoute?.key == target.key && waitingForPlaylistPage) { waitingForPlaylistPage = false; notice = "Couldn’t load the next playlist page. Retry from the playlist." }
            }
        }
    }
    private fun resolveSubscriptions(results: List<Pair<String, Result<FeedResult>>>) {
        val pages = results.mapNotNull { (url, result) ->
            result.getOrNull()?.let { canonicalChannelUrl(url) to it.state }
        }.toMap()
        val updated = library.resolveSubscriptions(pages)
        if (updated !== library) change(updated, resolvingSubscriptions = true)
    }

    private fun refreshedChannels(results: List<Pair<String, Result<FeedResult>>>) =
        results.flatMap { (url, result) ->
            result.getOrNull()?.let { listOf(url, it.state.channelUrl.ifBlank { url }) }.orEmpty()
        }

    private fun moreSubscriptions(target: Route, state: FeedState) {
        val generation = generations[target.key] ?: 0L
        feeds[target.key] = state.copy(loading = true)
        jobs[target.key] = viewModelScope.launch {
            val pendingLimit = if (subscriptionCursors.isEmpty()) 12 else 9
            val nextPending = buildList { while (size < pendingLimit && subscriptionPendingUrls.isNotEmpty()) add(subscriptionPendingUrls.removeFirst()) }
            // Bound the entire page to twelve requests. Give unvisited channels
            // priority over additional pages of high-volume channels.
            val cursors = subscriptionCursors.entries.take(12 - nextPending.size).associate { it.toPair() }
            val (pendingResults, moreResults) = supervisorScope {
                val pending = nextPending.map { url ->
                    async { url to cancellableResult { channelPermits.withPermit { repository.first(Route(RouteKind.CHANNEL, url)) } } }
                }
                val continued = cursors.entries.map { (url, cursor) ->
                    async { url to cancellableResult { channelPermits.withPermit { repository.more(cursor) } } }
                }
                pending.awaitAll() to continued.awaitAll()
            }
            ensureActive()
            if (generations[target.key] != generation) return@launch
            resolveSubscriptions(pendingResults)
            // Rotate continued and failed cursors to the back of the queue.
            cursors.forEach { (url, cursor) ->
                subscriptionCursors.remove(url)
                subscriptionCursors[url] = cursor
            }
            val combined = pendingResults + moreResults
            val newItems = combined.flatMap { it.second.getOrNull()?.state?.items.orEmpty() }.filterNot { it.short }
            val cutoffMs = System.currentTimeMillis() - library.prefs.hours * HOUR
            combined.forEach { (url, result) ->
                if (result.isFailure && url in nextPending) subscriptionPendingUrls.addLast(url)
                result.getOrNull()?.let { page ->
                    val oldest = page.state.items.filter { !it.short && it.uploadedAt > 0L }.minOfOrNull { it.uploadedAt }
                    if (Page.isValid(page.cursor?.page) && (oldest == null || oldest >= cutoffMs)) {
                        subscriptionCursors[page.state.channelUrl.ifBlank { url }] = page.cursor!!
                    } else {
                        subscriptionCursors.remove(url)
                    }
                }
            }
            val refreshed = refreshedChannels(pendingResults)
            val publishedSubs = subscriptionPage(library, state.items, newItems, refreshed)
            feeds[target.key] = state.copy(
                items = publishedSubs,
                loading = false,
                hasMore = subscriptionCursors.isNotEmpty() || subscriptionPendingUrls.isNotEmpty(),
                error = if (combined.isNotEmpty() && combined.all { it.second.isFailure }) SUBS_PAGE_ERROR else null,
            )
            persistFeedPreview(target, publishedSubs)
        }
    }
    fun retryFeed() {
        val state = feeds[route.key]
        if (route.kind == RouteKind.SUBSCRIPTIONS) {
            if (state?.error == SUBS_PAGE_ERROR && state.hasMore) {
                feeds[route.key] = state.copy(error = null)
                more()
            } else load(route, true)
        } else if (state != null && state.items.isNotEmpty() && state.hasMore) {
            if (state.error?.startsWith("No new matches") == true) {
                if (route == Route.home()) { homeSourceCursors.clear(); homeExhaustedSources.clear(); homeDiscoveryPage = -1 }
                if (route.destination == DestinationId.MUSIC) { musicSourceCursors.clear(); musicExhaustedSources.clear(); musicDiscoveryPage = -1 }
            }
            feeds[route.key] = state.copy(error = null); more()
        } else load(route, true, userRefresh = true)
    }
    fun open(item: Video, contextShorts: List<Video> = emptyList()) = when (item.kind) {
        ItemKind.VIDEO -> if (item.short) {
            val shorts = Route(RouteKind.SHORTS)
            val normalized = item.copy(url = canonicalVideoUrl(item.url))
            val seeded = if (contextShorts.isNotEmpty()) {
                val normalizedContext = contextShorts.filter { it.kind == ItemKind.VIDEO && it.short }
                    .map { it.copy(url = canonicalVideoUrl(it.url)) }
                if (normalizedContext.any { it.url == normalized.url }) normalizedContext
                else mergeVideos(listOf(normalized), normalizedContext)
            } else {
                listOf(normalized)
            }
            val state = feeds[shorts.key] ?: FeedState(loading = false)
            val freshItems = when {
                contextShorts.isNotEmpty() -> seeded
                route.kind != RouteKind.SHORTS -> seeded
                else -> mergeVideos(seeded, state.items)
            }
            feeds[shorts.key] = state.copy(
                items = freshItems,
                loading = false,
                error = null,
                hasMore = state.hasMore || availableShortSources().isNotEmpty(),
            )
            targets[shorts.key] = shorts
            navigate(shorts, root = false)
            openVideo(normalized, false)
        } else openVideo(item)
        ItemKind.CHANNEL -> navigate(Route(RouteKind.CHANNEL, item.url, item.title))
        ItemKind.PLAYLIST -> navigate(Route(RouteKind.PLAYLIST, item.url, item.title))
    }
    fun openVideo(requested: Video, expanded: Boolean = true) = openVideoInternal(requested, expanded, fromPlaylist = false)
    private fun openVideoInternal(requested: Video, expanded: Boolean, fromPlaylist: Boolean, refresh: Boolean = false, auto:Boolean=false) {
        if (!fromPlaylist) clearPlaylistQueue()
        val item = requested.copy(url = canonicalVideoUrl(requested.url))
        searchOpen = false
        val sameVideo = selected?.url == item.url
        if (!refresh && sameVideo && (streamInfo != null || streamLoading) && !(fromPlaylist && selected?.short == true)) {
            watchExpanded = expanded
            if (expanded) miniPlayerVisible = false
            return
        }
        val previousInfo = streamInfo
        val retainFrame = refresh && sameVideo && previousInfo != null && PlaybackService.player.value != null &&
            PlaybackService.nowPlaying.value?.url == previousInfo.url &&
            (holdingLastFrame || PlaybackService.firstFrame.value?.url == previousInfo.url)
        val priorPlayer=PlaybackService.player.value
        val retryPosition=if(refresh && sameVideo && priorPlayer?.currentMediaItem?.mediaId==item.url) priorPlayer.currentPosition else null
        val retryIntent=if(retryPosition!=null && priorPlayer?.playerError==null) priorPlayer?.playWhenReady ?: true else true
        val request = ++streamRequest
        PlaybackService.markRequest()
        savePosition()
        recordViewing(final = !refresh && !sameVideo && !auto && PlaybackService.playing.value && PlaybackService.playbackError.value==null && streamError==null)
        resetCoverageAnchor(null, 0L)
        relatedClick=!auto && upNext.any{it.url==item.url}
        upNext=emptyList();nextJob?.cancel()
        automatic=auto || (refresh && automatic)
        privatePlayback=library.prefs.privateMode || (refresh && privatePlayback)
        PlaybackService.privateSession=privatePlayback
        sessionWatched = 0; uncommittedWatch = 0
        sampleAt = android.os.SystemClock.elapsedRealtime()
        streamJob?.cancel(); commentJob?.cancel(); upNextJob?.cancel(); clearReplies()
        if (prefetchUrl != item.url) { prefetchJob?.cancel(); prefetchUrl = null }
        upNextCursor = null; upNextStarted = false; upNextExhausted = false
        additionalUpNext = emptyList(); upNextLoading = false; upNextError = null
        PlaybackService.player.value?.pause()
        selected = item
        if (item.short && route.kind == RouteKind.SHORTS) {
            val key = Route(RouteKind.SHORTS).key
            val state = feeds[key] ?: FeedState(loading = true)
            if (state.items.none { it.url == item.url }) feeds[key] = state.copy(items = mergeVideos(listOf(item), state.items))
        }
        val remainMini = !expanded && !item.short && miniPlayerVisible
        watchExpanded = expanded
        miniPlayerVisible = remainMini
        holdingLastFrame = retainFrame
        streamInfo = if (retainFrame) previousInfo else null
        streamError = null
        streamLoading = true
        comments = CommentsState(); commentPage = null
        if (!refresh || !sameVideo) { quality = "Auto"; qualityMode = QualityMode.AUTO; audioTrackId = null }
        streamJob = viewModelScope.launch {
            try {
                val extractionStarted = android.os.SystemClock.elapsedRealtime()
                val info = repository.stream(item.url)
                android.util.Log.i("RivuPlayback", "Stream details ready: ${android.os.SystemClock.elapsedRealtime() - extractionStarted}ms")
                ensureActive()
                if (request != streamRequest) return@launch
                streamInfo = info
                if (audioTrackId != null && PlaybackSources(info).audioChoices.none { it.id == audioTrackId }) {
                    audioTrackId = null
                    notice = "That audio track is no longer available. Playing the default audio."
                }
                val actual = ExtractorRepository.video(info).copy(short = item.short || info.isShortFormContent)
                if (actual.authorUrl.isNotBlank()) {
                    if (actual.isActiveRealTimeLive()) {
                        updateSubscribedChannelLive(actual.authorUrl, actual.author, actual)
                    } else if (item.liveNow) {
                        updateSubscribedChannelLive(actual.authorUrl, actual.author, null)
                    }
                }
                if (actual.short && fromPlaylist) clearPlaylistQueue()
                selected = actual
                if (actual.short) {
                    val key = Route(RouteKind.SHORTS).key
                    feeds[key]?.let { state -> feeds[key] = state.copy(items = state.items.map { if (it.url == actual.url) actual else it }) }
                }
                if (actual.short && expanded) {
                    watchExpanded = false
                    val shorts = Route(RouteKind.SHORTS)
                    if (routes.lastOrNull()?.key != shorts.key) routes.add(shorts)
                    targets[shorts.key] = shorts
                    val state = feeds[shorts.key] ?: FeedState()
                    feeds[shorts.key] = state.copy(items = mergeVideos(listOf(actual), state.items), loading = false, error = null)
                }

                val resume = (if (actual.short || privatePlayback || library.prefs.privateMode) 0 else store.position(actual.url)).takeIf { it < (info.duration * 1000 - 5000) } ?: 0
                PlaybackService.play(getApplication(), info, retryPosition ?: resume, quality = quality, short = actual.short, playWhenReady = retryIntent, audioTrackId = audioTrackId)
                updateNext()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { PlaybackService.starting.value=false; android.util.Log.w("RivuPlayback","stage=extraction type="+e.javaClass.simpleName); streamError = friendlyError(e) }
            finally { if (request == streamRequest) streamLoading = false }
        }
    }
    fun minimizePlayer() {
        if (selected == null || selected?.short == true || !watchExpanded) return
        savePosition(); recordViewing()
        refreshHomeRanking()
        watchExpanded = false
        miniPlayerVisible = true
    }
    fun expandPlayer() {
        if (selected == null || !miniPlayerVisible) return
        miniPlayerVisible = false
        watchExpanded = true
    }
    fun openChannel(url: String, title: String) {
        if (watchExpanded) minimizePlayer()
        navigate(Route(RouteKind.CHANNEL, url, title))
    }
    fun selectChannelTab(filter: String) {
        val current = route
        if (current.kind != RouteKind.CHANNEL || current.filter == filter) return
        val next = current.copy(filter = filter)
        if (feeds[next.key] == null) feeds[current.key]?.let { previous ->
            feeds[next.key] = previous.copy(items = emptyList(), loading = false, error = null, hasMore = false)
        }
        routes[routes.lastIndex] = next
        load(next, refresh = feeds[next.key]?.items.isNullOrEmpty())
    }
    fun playPlaylist(videos: List<Video>, start: Int = 0) {
        val chosen = videos.getOrNull(start)?.takeIf { it.kind == ItemKind.VIDEO } ?: return
        if (chosen.short) { open(chosen, videos.filter { it.kind == ItemKind.VIDEO && it.short }); return }
        playlistQueue = videos.filter { it.kind == ItemKind.VIDEO && !it.short }.distinctBy { canonicalVideoUrl(it.url) }
        playlistPosition = playlistQueue.indexOfFirst { canonicalVideoUrl(it.url) == canonicalVideoUrl(chosen.url) }
        playlistRoute = route.takeIf { it.kind == RouteKind.PLAYLIST || it.kind == RouteKind.LOCAL_PLAYLIST }
        waitingForPlaylistPage = false; emptyPlaylistPages = 0
        openVideoInternal(chosen, expanded = true, fromPlaylist = true)
    }
    private fun clearPlaylistQueue() {
        playlistQueue = emptyList(); downloadedPlaylistQueue = emptyList(); playlistPosition = -1; playlistRoute = null
        waitingForPlaylistPage = false; emptyPlaylistPages = 0
    }
    private fun advancePlaylist(): Boolean {
        if (playlistPosition < 0) return false
        if (downloadedPlaylistQueue.isNotEmpty()) {
            if (playlistPosition + 1 < downloadedPlaylistQueue.size) {
                playlistPosition++
                openDownloaded(downloadedPlaylistQueue[playlistPosition], fromPlaylist = true)
                return true
            }
            clearPlaylistQueue()
            return false
        }
        if (playlistPosition + 1 < playlistQueue.size) {
            playlistPosition++
            openVideoInternal(playlistQueue[playlistPosition], expanded = watchExpanded, fromPlaylist = true)
            return true
        }
        val target = playlistRoute
        if (target != null && feeds[target.key]?.hasMore == true && feeds[target.key]?.error == null && emptyPlaylistPages < 3) {
            waitingForPlaylistPage = true
            more(target)
            return true
        }
        clearPlaylistQueue()
        return false
    }
    fun playPreviousVideo() {
        if (playlistPosition <= 0) return
        playlistPosition--
        if (downloadedPlaylistQueue.isNotEmpty() && playlistPosition in downloadedPlaylistQueue.indices) {
            openDownloaded(downloadedPlaylistQueue[playlistPosition], fromPlaylist = true)
            return
        }
        openVideoInternal(playlistQueue[playlistPosition], expanded = watchExpanded, fromPlaylist = true)
    }
    fun playNextVideo() {
        if (advancePlaylist()) return
        upNext.firstOrNull { it.kind == ItemKind.VIDEO && !it.short }?.let { openVideo(it) }
    }
    fun moreUpNext(retry: Boolean = false) {
        val current = selected ?: return
        if (current.short || streamInfo == null || upNextLoading || upNextExhausted || (upNextError != null && !retry)) return
        upNextLoading = true
        upNextError = null
        val videoUrl = current.url
        upNextJob = viewModelScope.launch {
            try {
                var attempts = 0
                var added = false
                var exhausted = false
                while (attempts++ < 3 && !exhausted && !added) {
                    val result = if (!upNextStarted) {
                        val rawQuery = current.title.take(100).ifBlank { current.author }
                        val first = repository.first(Route(RouteKind.SEARCH, rawQuery))
                        val firstMatches = first.state.items.count { it.kind == ItemKind.VIDEO && !it.short && canonicalVideoUrl(it.url) != canonicalVideoUrl(videoUrl) }
                        if (firstMatches >= 4) first else {
                            val fallbackQuery = Terms.words(current.title).take(5).joinToString(" ").ifBlank { current.author }
                            if (fallbackQuery.isNotBlank() && fallbackQuery != rawQuery) repository.first(Route(RouteKind.SEARCH, fallbackQuery)) else first
                        }
                    } else {
                        val cursor = upNextCursor ?: break
                        repository.more(cursor)
                    }
                    ensureActive()
                    if (selected?.url != videoUrl) return@launch
                    upNextStarted = true
                    upNextCursor = result.cursor
                    exhausted = !result.state.hasMore || result.cursor == null
                    val existing = upNext.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                    val candidates = rank(Route.upNext(), result.state.items, current, priorTail = upNext.takeLast(4), allowAi = false)
                        .filter { canonicalVideoUrl(it.url) !in existing }
                    if (candidates.isNotEmpty()) {
                        additionalUpNext = mergeVideos(additionalUpNext, candidates)
                        upNext = publish(Route.upNext(), mergeVideos(upNext, candidates))
                        added = true
                    }
                }
                upNextExhausted = exhausted || (!added && attempts > 3)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (selected?.url == videoUrl) upNextError = friendlyError(e) }
            finally { if (selected?.url == videoUrl) upNextLoading = false }
        }
    }
    fun retryVideo() {
        if (downloadedPlaylistQueue.isNotEmpty() && playlistPosition in downloadedPlaylistQueue.indices) {
            openDownloaded(downloadedPlaylistQueue[playlistPosition], fromPlaylist = true)
            return
        }
        val video = selected ?: return
        repository.invalidateStream(video.url)
        PlaybackService.dropPreload(video.url)
        streamLoading = false
        openVideoInternal(video, watchExpanded, fromPlaylist = playlistPosition >= 0, refresh = true)
    }
    fun closePlayer() {
        ++streamRequest
        PlaybackService.cancelRequest()
        savePosition(); recordViewing();nextJob?.cancel();upNext=emptyList()
        refreshHomeRanking()
        sessionWatched = 0; uncommittedWatch = 0
        streamJob?.cancel(); prefetchJob?.cancel(); commentJob?.cancel(); upNextJob?.cancel(); clearReplies()
        prefetchUrl = null; additionalUpNext = emptyList(); upNextCursor = null
        upNextStarted = false; upNextExhausted = false; upNextLoading = false; upNextError = null
        PlaybackService.player.value?.stop()
        getApplication<Application>().stopService(android.content.Intent(getApplication(), PlaybackService::class.java))
        selected = null; streamInfo = null; watchExpanded = false; miniPlayerVisible = false; streamLoading = false; holdingLastFrame = false
        clearPlaylistQueue()
    }
    fun savePosition(includeStoppedInterval: Boolean = false) {
        val now = android.os.SystemClock.elapsedRealtime()
        val player = PlaybackService.player.value
        selected?.let { video ->
            if (!privatePlayback && !library.prefs.privateMode && player != null && canonicalVideoUrl(player.currentMediaItem?.mediaId.orEmpty()) == canonicalVideoUrl(video.url)) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                store.position(video.url, pos)
                val id = canonicalVideoUrl(video.url)
                if (!video.short && !video.liveNow && video.duration > 15) {
                    if (pos in 5000 until video.duration * 1000 - 5000) {
                        if (dismissedContinueUrl != id) continueWatching = video to pos
                    } else if (continueWatching?.first?.url?.let(::canonicalVideoUrl) == id) {
                        continueWatching = null
                    }
                }
                val isReadyPlaying = player.playbackState == androidx.media3.common.Player.STATE_READY &&
                    player.playerError == null &&
                    (player.isPlaying || includeStoppedInterval)
                if (library.prefs.learning && isReadyPlaying) {
                    val elapsed = (now - sampleAt).coerceIn(0, 5500)
                    if (trackedMediaId != video.url) {
                        resetCoverageAnchor(video, pos)
                    } else if (elapsed > 0L) {
                        val cov = activeCoverage ?: Coverage("", video.duration.coerceAtLeast(0) * 1000L).also { activeCoverage = it }
                        val gained = cov.sample(trackedPositionMs, pos, elapsed, player.playbackParameters.speed)
                        if (gained > 0L) {
                            sessionWatched += gained
                            uncommittedWatch += gained
                        }
                        trackedPositionMs = pos
                        if (uncommittedWatch >= 12_000L) recordViewing()
                    }
                } else {
                    trackedPositionMs = pos
                }
            }
        }
        sampleAt = now
    }
    private fun recordViewing(final: Boolean = false) {
        val video = selected ?: return
        if (uncommittedWatch <= 0L || !library.prefs.learning || privatePlayback) return
        val canonId = canonicalVideoUrl(video.url)
        val old = library.signals.firstOrNull { canonicalVideoUrl(it.url) == canonId }
        val weighted = when {
            automatic -> uncommittedWatch / 2
            relatedClick -> uncommittedWatch * 11 / 10
            else -> uncommittedWatch
        }
        val cov = activeCoverage ?: Coverage(old?.ranges.orEmpty(), video.duration.coerceAtLeast(0) * 1000L)
        val newRanges = cov.encode()
        val newCoverageMs = maxOf(old?.coverageMs ?: 0L, cov.total)
        val earnedReplays = sessionReplays
        val totalReplays = (old?.replays ?: 0) + earnedReplays
        sessionReplays = 0
        val qualifiesListen = !sessionPlayCounted && (
            sessionWatched >= 20_000L ||
                (video.duration > 0L && cov.total >= video.duration * 350L)
            )
        val addedListens = (if (qualifiesListen) 1 else 0) + (if (sessionPlayCounted) earnedReplays else 0)
        if (qualifiesListen) sessionPlayCounted = true
        val prevCount = old?.playCount?.takeIf { it > 0 } ?: MusicPolicy.effectiveListenCount(old)
        val totalPlayCount = prevCount + addedListens
        val signal = recordWatchSignal(video, old, uncommittedWatch, sessionWatched, final && !automatic, System.currentTimeMillis())
            .copy(
                effectiveMs = (old?.effectiveMs ?: 0L) + weighted,
                ranges = newRanges,
                coverageMs = newCoverageMs,
                replays = totalReplays,
                playCount = totalPlayCount,
                abandoned = final && !automatic && !video.short && video.duration > 120 && sessionWatched in 2000..8000 && (old?.watchedMs ?: 0) < 8000,
            )
        change(library.copy(signals = (listOf(signal) + library.signals.filterNot { canonicalVideoUrl(it.url) == canonId }).take(500)))
        uncommittedWatch = 0L
    }
    // Network discovery is owned exclusively by WorkManager. A foreground view
    // may reuse already-opened related metadata without issuing generated searches.
    private fun enrichHome(target:Route) {
        if(privatePlayback || !library.prefs.learning) return
        val related=relatedCandidates.filter{allowed(it) && !it.short}
        if(related.isEmpty()) return
        recommendationJob?.cancel()
        recommendationJob=viewModelScope.launch {
            val ranked=rank(target,related)
            val current=feeds[target.key] ?: return@launch
            feeds[target.key]=current.copy(items=publish(target,mergeVideos(current.items,ranked)))
        }
    }
    private fun refreshHomeRanking(enrich: Boolean = true) {
        targets.values.toList().filter { it.kind in listOf(RouteKind.HOME,RouteKind.SUBSCRIPTIONS,RouteKind.SEARCH,RouteKind.SHORTS) }.forEach { refine(it,true) }
        if (enrich && feeds[Route(RouteKind.HOME).key]?.items?.isNotEmpty() == true) enrichHome(Route(RouteKind.HOME))
    }
    fun chooseQuality(value: String, mode: QualityMode) {
        val info = streamInfo ?: return
        if (PlaybackService.starting.value) return
        val unchanged = value == quality && mode == qualityMode
        qualityMode = mode
        if (unchanged) return
        val sameStream = value == quality
        quality = value
        if (sameStream) return
        val player = PlaybackService.player.value
        PlaybackService.play(getApplication(), info, player?.currentPosition ?: 0, value,
            short = selected?.short == true, playWhenReady = player?.playWhenReady ?: true, audioTrackId = audioTrackId)
    }
    fun chooseAudioTrack(id: String) {
        val info = streamInfo ?: return
        if (PlaybackService.starting.value) return
        val player = PlaybackService.player.value
        player?.let {
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_AUDIO)
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, false).build()
        }
        audioTrackId = id
        PlaybackService.play(getApplication(), info, player?.currentPosition ?: 0, quality,
            short = selected?.short == true, playWhenReady = player?.playWhenReady ?: true, audioTrackId = id)
    }
    fun dismissRecommendation(video: Video) {
        val id = canonicalVideoUrl(video.url)
        val old = library.signals.firstOrNull { canonicalVideoUrl(it.url) == id }
        change(library.copy(signals = (listOf(ViewSignal(id, old?.watchedMs ?: 0, System.currentTimeMillis(), true,
            video.title, video.authorUrl, video.short, dismissed = true)) + library.signals.filterNot { canonicalVideoUrl(it.url) == id }).take(500)))
        feeds.keys.filter { it.startsWith("HOME:") || it.startsWith("SHORTS:") }.forEach { key -> feeds[key]?.let { feeds[key] = it.copy(items = it.items.filterNot { item -> canonicalVideoUrl(item.url) == id }) } }
        refreshHomeRanking(enrich = false)
        if (selected?.short == true && selected?.url == video.url) {
            savePosition()
            PlaybackService.player.value?.pause()
            if (feeds[Route(RouteKind.SHORTS).key]?.items.isNullOrEmpty()) closePlayer()
        }
        notice = "Removed from recommendations on this device"
    }
    fun toggleSave(video: Video) {
        val id = canonicalVideoUrl(video.url)
        val exists = library.saved.any { canonicalVideoUrl(it.url) == id }
        change(library.copy(saved = if (exists) library.saved.filterNot { canonicalVideoUrl(it.url) == id } else listOf(video) + library.saved))
        refreshHomeRanking(enrich = false)
        notice = if (exists) "Removed from Watch later" else "Saved to Watch later"
    }
    fun toggleLike(video: Video) {
        val id = canonicalVideoUrl(video.url)
        val exists = library.liked.any { canonicalVideoUrl(it.url) == id }
        change(library.copy(liked = if (exists) library.liked.filterNot { canonicalVideoUrl(it.url) == id } else listOf(video) + library.liked))
        refreshHomeRanking(enrich = false)
        notice = if (exists) "Removed from Liked videos" else "Saved to Liked videos on this device"
    }
    fun subscribe(sub: Subscription) {
        val normalized = sub.copy(url = canonicalChannelUrl(sub.url))
        fun same(other: Subscription) = (channelId(other.url) ?: canonicalChannelUrl(other.url)) == (channelId(normalized.url) ?: normalized.url)
        val exists = library.subscriptions.any(::same)
        change(library.copy(subscriptions = if (exists) library.subscriptions.filterNot(::same) else library.subscriptions + normalized))
        if (exists) {
            pruneExpiredLives()
            val subKey = channelId(normalized.url) ?: normalized.url
            if (subKey in liveSubscribedChannels) {
                val next = liveSubscribedChannels - subKey
                liveSubscribedChannels = next
                rebuildLiveLookupKeys(next, library.subscriptions)
            }
        } else {
            checkSingleSubscribedChannelLive(normalized.url, normalized.name)
            if (uploadNotificationsEnabled && !UploadNotifications.permissionGranted(getApplication())) {
                requestUploadNotificationPermission = true
            }
        }
        invalidate(Route(RouteKind.SUBSCRIPTIONS))
        if (route.kind == RouteKind.SUBSCRIPTIONS) load(route, true)
        refreshHomeRanking()
        val liveRoute = Route.live()
        invalidate(liveRoute)
        if (route.key == liveRoute.key) load(liveRoute, true)
        notice = if (exists) "Unsubscribed on this device" else "Subscribed on this device"
    }
    fun addPlaylist(name: String, video: Video?) {
        if (name.trim().isBlank()) return
        change(library.copy(playlists = library.playlists + SavedPlaylist(UUID.randomUUID().toString(), name.trim(), listOfNotNull(video))))
        playlistVideo = null; notice = "Playlist created"
    }
    fun addToPlaylist(id: String, video: Video) {
        change(library.copy(playlists = library.playlists.map { if (it.id == id) it.copy(videos = playlistWithVideo(it.videos, video, true)) else it }))
        playlistVideo = null; notice = "Added to playlist"
    }
    fun setPlaylistMembership(id: String, video: Video, included: Boolean) {
        if (library.playlists.none { it.id == id }) return
        change(library.copy(playlists = library.playlists.map { if (it.id == id) it.copy(videos = playlistWithVideo(it.videos, video, included)) else it }))
        notice = if (included) "Added to playlist" else "Removed from playlist"
    }
    fun renamePlaylist(id: String, name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        change(library.copy(playlists = library.playlists.map { if (it.id == id) it.copy(name = clean) else it }))
        if (route.kind == RouteKind.LOCAL_PLAYLIST && route.value == id) routes[routes.lastIndex] = route.copy(title = clean)
        notice = "Playlist renamed"
    }
    fun movePlaylistVideo(video: Video, direction: Int) {
        if (route.kind != RouteKind.LOCAL_PLAYLIST || direction !in setOf(-1, 1)) return
        val id = route.value
        change(library.copy(playlists = library.playlists.map { playlist ->
            if (playlist.id != id) playlist else {
                val items = playlist.videos.toMutableList()
                val index = items.indexOfFirst { canonicalVideoUrl(it.url) == canonicalVideoUrl(video.url) }
                val next = index + direction
                if (index >= 0 && next in items.indices) { val item = items.removeAt(index); items.add(next, item) }
                playlist.copy(videos = items)
            }
        }))
    }
    fun removeLocal(video: Video) {
        val id = canonicalVideoUrl(video.url)
        change(when (route.kind) {
            RouteKind.HISTORY -> {
                viewModelScope.launch(Dispatchers.IO) { store.forgetPositions(video.url); if (id != video.url) store.forgetPositions(id) }
                if(selected?.url?.let(::canonicalVideoUrl) == id) {privatePlayback=true;PlaybackService.privateSession=true}
                if (continueWatching?.first?.url?.let(::canonicalVideoUrl) == id) continueWatching = null
                store.clearPreview();discovery.invalidate(true);semantic.close(true)
                library.copy(history=library.history.filterNot{canonicalVideoUrl(it.url)==id},signals=library.signals.filterNot{canonicalVideoUrl(it.url)==id})
            }
            RouteKind.SAVED -> library.copy(saved = library.saved.filterNot { canonicalVideoUrl(it.url) == id })
            RouteKind.LIKED -> library.copy(liked = library.liked.filterNot { canonicalVideoUrl(it.url) == id })
            RouteKind.DOWNLOADS -> {
                val entry = menuDownloadEntry ?: library.downloads.firstOrNull { canonicalVideoUrl(it.video.url) == id }
                if (entry != null) {
                    removeDownload(entry)
                    return
                }
                library
            }
            RouteKind.LOCAL_PLAYLIST -> library.copy(playlists = library.playlists.map { if (it.id == route.value) it.copy(videos = it.videos.filterNot { v -> canonicalVideoUrl(v.url) == id }) else it })
            else -> library
        })
        notice = "Removed from this list"
    }
    fun clearHistory() {
        sessionWatched = 0; uncommittedWatch = 0
        recommendationJob?.cancel()
        if(selected!=null) {privatePlayback=true;PlaybackService.privateSession=true}
        clearRecommendations(false)
        continueWatching = null
        dismissedContinueUrl = null
        viewModelScope.launch(Dispatchers.IO) { store.forgetPositions() }
        change(library.copy(history = emptyList(), signals = emptyList(),prefs=library.prefs.copy(impressions=emptyMap())))
        refreshHomeRanking(enrich = false)
        notice = "Watch history cleared"
    }
    internal var transferBusy by mutableStateOf(false)
        private set
    internal var pendingProfile by mutableStateOf<ProfileTransfer?>(null)
        private set
    private var restoring = false

    internal fun exportProfile(uri: android.net.Uri) {
        if (transferBusy) return
        savePosition()
        recordViewing()
        val data = library
        val options = discovery.options.value
        val alerts = uploadNotificationsEnabled
        val app = getApplication<Application>()
        transferBusy = true
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { cancellableResult {
                    val bytes = store.exportProfile(data, options, alerts)
                    requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                } }
                notice = app.getString(if (result.isSuccess) R.string.profile_exported else R.string.profile_export_error)
            } finally { transferBusy = false }
        }
    }

    internal fun previewProfile(uri: android.net.Uri) {
        if (transferBusy) return
        val app = getApplication<Application>()
        pendingProfile = null
        transferBusy = true
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { cancellableResult {
                    requireNotNull(app.contentResolver.openInputStream(uri)).use(store::readProfile)
                } }
                pendingProfile = result.getOrNull()
                if (result.isFailure) notice = app.getString(R.string.profile_invalid)
            } finally { transferBusy = false }
        }
    }

    internal fun cancelRestore() { pendingProfile = null }

    internal fun confirmRestore(background: Boolean) {
        val transfer = pendingProfile ?: return
        if (transferBusy) return
        pendingProfile = null
        if (selected != null) closePlayer()
        transferBusy = true
        restoring = true
        jobs.values.forEach(Job::cancel)
        rankingJobs.values.forEach(Job::cancel)
        livePollJob?.cancel()
        recommendationJob?.cancel()
        nextJob?.cancel()
        prefetch(null)
        val downloads = library.downloads
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val restored = withContext(Dispatchers.IO) { cancellableResult {
                    val data = transfer.withLocalDownloads(downloads)
                    store.replaceProfile(data, transfer.positions)
                    data
                } }.getOrElse {
                    notice = app.getString(R.string.profile_restore_error)
                    return@launch
                }
                // Do not use change(): its action migration would learn old likes
                // again, including those deliberately excluded by a profile reset.
                library = restored
                syncLibraryIndexSets(restored)
                resetDiscoveryPages()
                feeds.clear()
                cursors.clear()
                subscriptionCursors.clear()
                subscriptionPendingUrls.clear()
                shortsVisitedChannels.clear()
                targets.clear()
                originals.clear()
                refreshNonces.clear()
                deferred.clear()
                jobs.clear()
                rankingJobs.clear()
                explanations.evictAll()
                lastSeen.clear()
                prepared = emptyList()
                refreshingFeeds = emptySet()
                homeLockedCount = 0
                musicDiscoveryPage = 0
                scrolled = false
                undo = null
                query = ""
                clearSuggestions()
                searchRefinements.clear()
                liveSubscribedChannels = emptyMap()
                liveChannelLookupKeys = emptySet()
                liveSweepCursor = 0
                dismissedContinueUrl = null
                continueWatching = computeContinueWatching(restored)
                repository.country(restored.country)
                val options = transfer.discovery ?: DiscoveryOptions()
                val alerts = background && transfer.notifications == true
                uploadNotificationsEnabled = alerts
                val configured = withContext(Dispatchers.IO) { cancellableResult {
                    discovery.configure(options.copy(enabled = background && options.enabled), restored, clearPrevious = true)
                    discovery.scheduleAiPreparation(restored)
                    UploadNotifications.setEnabled(app, alerts, restored)
                    semantic.releaseAndClear(clear = true)
                } }
                models.select(restored.prefs.mode)
                models.wifiOnly = restored.prefs.wifi
                semantic.active = configured.isSuccess && restored.prefs.ai && restored.prefs.enabled && !restored.prefs.privateMode
                navigate(Route.home(), root = true)
                refreshSubscribedLiveStatus(force = true)
                notice = app.getString(if (configured.isSuccess) R.string.profile_restored else R.string.profile_partial)
            } finally {
                restoring = false
                transferBusy = false
            }
        }
    }

    fun importSubscriptions(text: String) {
        viewModelScope.launch {
        val result = withContext(Dispatchers.Default) { cancellableResult {
            require(text.length <= 2_000_000)
            val array = org.json.JSONObject(text).getJSONArray("subscriptions")
            require(array.length() <= 2000)
            (0 until array.length()).mapNotNull { index ->
                val item = array.getJSONObject(index)
                val url = item.getString("url")
                val uri = url.toUri()
                if (item.optInt("service_id", 0) != 0 || uri.scheme?.lowercase() != "https" || uri.host?.lowercase() !in setOf("www.youtube.com", "youtube.com", "m.youtube.com")) null
                else Subscription(canonicalChannelUrl(url.take(2048)), item.optString("name", "Channel").take(200), "")
            }
        } }
        result.onSuccess { imported ->
            val all = (library.subscriptions + imported).distinctBy { channelId(it.url)?:it.url }
            val count = all.size - library.subscriptions.size
            change(library.copy(subscriptions = all))
            invalidate(Route(RouteKind.SUBSCRIPTIONS))
        if(route.kind==RouteKind.SUBSCRIPTIONS) load(route,true)
            notice = "Imported $count YouTube subscriptions"
        }.onFailure { notice = "Couldn’t read subscriptions. Choose a NewPipe subscriptions JSON export (up to 2 MB)." }
        }
    }
    fun deletePlaylist(id: String) { change(library.copy(playlists = library.playlists.filterNot { it.id == id })); back() }
    fun theme(value: String) { change(library.copy(theme = value)) }
    fun autoplay(value: Boolean) { change(library.copy(autoplay = value)) }
    fun feedPreview(value: FeedPreviewMode) { change(library.copy(feedPreview = value)) }
    private fun resetDiscoveryPages() {
        homeSourceCursors.clear()
        homeExhaustedSources.clear()
        musicSourceCursors.clear()
        musicExhaustedSources.clear()
        musicDiscoveryPage = 0
        homeDiscoveryPage = 0
    }

    fun country(value: String) {
        if (library.country == value || value !in countryCodes) return
        clearSuggestions()
        resetDiscoveryPages()
        jobs.values.forEach(Job::cancel); jobs.clear(); recommendationJob?.cancel()
        originals.clear();undo=null;homeLockedCount=0;homeDiscoveryPage=0;prepared=emptyList();store.clearPreview();change(library.copy(country = value)); repository.country(value)
        feeds.clear(); cursors.clear(); subscriptionCursors.clear(); refreshingFeeds = emptySet()
        navigate(Route(RouteKind.HOME), true)
    }
    fun loadComments(more: Boolean = false) {
        if (comments.loading || (more && !comments.hasMore) || (!more && comments.items.isNotEmpty() && comments.error == null)) return
        val url = selected?.url ?: return
        comments = comments.copy(loading = true, error = null)
        commentJob = viewModelScope.launch {
            try {
                val (items, page) = repository.comments(url, if (more) commentPage else null)
                comments = CommentsState(((if (more) comments.items else emptyList()) + items).distinctBy { it.id }, hasMore = Page.isValid(page))
                commentPage = page
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { comments = comments.copy(loading = false, error = friendlyError(e)) }
        }
    }
    private fun clearReplies() {
        replyJobs.values.forEach(Job::cancel)
        replyJobs.clear(); replyPages.clear(); commentReplies.clear()
    }
    fun toggleReplies(comment: Comment) {
        val current = commentReplies[comment.id] ?: RepliesState()
        commentReplies[comment.id] = current.copy(expanded = !current.expanded)
        if (!current.expanded && current.items.isEmpty() && !current.loading) loadReplies(comment)
    }
    fun loadReplies(comment: Comment, more: Boolean = false) {
        val current = commentReplies[comment.id] ?: RepliesState(expanded = true)
        if (current.loading || (more && !current.hasMore)) return
        val page = if (more) replyPages[comment.id] else comment.repliesPage
        if (!Page.isValid(page)) return
        val url = selected?.url ?: return
        commentReplies[comment.id] = current.copy(loading = true, error = null)
        replyJobs[comment.id]?.cancel()
        replyJobs[comment.id] = viewModelScope.launch {
            try {
                val (items, next) = repository.comments(url, page)
                if (selected?.url != url) return@launch
                val latest = commentReplies[comment.id] ?: return@launch
                replyPages[comment.id] = next
                commentReplies[comment.id] = latest.copy(items = ((if (more) latest.items else emptyList()) + items).distinctBy { it.id },
                    loading = false, hasMore = Page.isValid(next), error = null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (selected?.url == url) commentReplies[comment.id]?.let { commentReplies[comment.id] = it.copy(loading = false, error = friendlyError(e)) }
            }
        }
    }
    fun prepareDownload(video: Video) {
        notice = "Checking available downloads…"
        viewModelScope.launch {
            try {
                val targetId = canonicalVideoUrl(video.url)
                val info = streamInfo?.takeIf { canonicalVideoUrl(it.url) == targetId } ?: repository.stream(video.url)
                val preferredAudio = if (canonicalVideoUrl(selected?.url.orEmpty()) == targetId) audioTrackId else null
                downloadOptions = buildDownloadOptions(info, preferredAudioTrackId = preferredAudio)
                downloadVideo = video
            } catch (e: CancellationException) { throw e } catch (e: Exception) { notice = friendlyError(e) }
        }
    }
    fun download(option: DownloadOption) {
        val video = downloadVideo ?: return
        try {
            val entry = MediaDownloader.enqueue(getApplication(), video, option)
            change(library.copy(downloads = listOf(entry) + library.downloads.filterNot {
                it.id == entry.id || (it.state == DownloadState.TRANSFERRED &&
                    it.video.url == video.url && it.isAudioOnly == entry.isAudioOnly)
            }))
            notice = "Download started (${option.label}). Track it in Library → Downloads."
        } catch (e: Exception) {
            notice = "Couldn’t start the download. Check available storage and try again."
        }
        downloadOptions = null; downloadVideo = null
    }
    fun removeDownload(entry: DownloadEntry) {
        if (entry.state == DownloadState.LEGACY) {
            runCatching {
                val manager = getApplication<Application>().getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.remove(entry.id)
            }
        } else if (entry.state != DownloadState.TRANSFERRED) {
            MediaDownloader.cancel(getApplication(), entry.id)
        }
        change(library.copy(downloads = library.downloads.filterNot { it.id == entry.id }))
        notice = "Removed from downloads"
    }
    fun playDownloadedPlaylist(entries: List<DownloadEntry>, start: Int = 0): Boolean {
        val playable = entries.filter { it.state == DownloadState.COMPLETED && it.fileUri.isNotBlank() }
        if (playable.isEmpty()) return false
        val target = entries.getOrNull(start)?.takeIf { it.state == DownloadState.COMPLETED && it.fileUri.isNotBlank() }
            ?: playable.first()
        val idx = playable.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
        downloadedPlaylistQueue = playable
        playlistQueue = playable.map { it.video }
        playlistPosition = idx
        playlistRoute = null
        waitingForPlaylistPage = false
        emptyPlaylistPages = 0
        return openDownloaded(playable[idx], fromPlaylist = true)
    }
    fun openDownloaded(entry: DownloadEntry, fromPlaylist: Boolean = false): Boolean {
        val uri = entry.fileUri.takeIf { it.isNotBlank() } ?: return false
        if (!fromPlaylist) clearPlaylistQueue()
        val type = if (entry.isAudioOnly) org.schabi.newpipe.extractor.stream.StreamType.AUDIO_STREAM
        else org.schabi.newpipe.extractor.stream.StreamType.VIDEO_STREAM
        val info = StreamInfo(0, canonicalVideoUrl(entry.video.url), canonicalVideoUrl(entry.video.url), type, entry.video.url, entry.video.title, 0).apply {
            uploaderName = entry.video.author
            uploaderUrl = entry.video.authorUrl
            duration = entry.video.duration
            viewCount = entry.video.views
            if (entry.isAudioOnly) {
                val fmt = if (entry.mime.contains("webm", true)) org.schabi.newpipe.extractor.MediaFormat.WEBMA else org.schabi.newpipe.extractor.MediaFormat.M4A
                audioStreams = listOf(
                    org.schabi.newpipe.extractor.stream.AudioStream.Builder()
                        .setId("local-audio").setContent(uri, true).setMediaFormat(fmt).setAverageBitrate(128).build()
                )
            } else {
                val fmt = if (entry.mime.contains("webm", true)) org.schabi.newpipe.extractor.MediaFormat.WEBM else org.schabi.newpipe.extractor.MediaFormat.MPEG_4
                videoStreams = listOf(
                    org.schabi.newpipe.extractor.stream.VideoStream.Builder()
                        .setId("local-video").setContent(uri, true).setMediaFormat(fmt)
                        .setIsVideoOnly(false).setResolution(entry.label.substringAfter("· ", "Local").substringBefore(" ·")).build()
                )
            }
        }
        ++streamRequest
        streamJob?.cancel(); commentJob?.cancel(); upNextJob?.cancel(); clearReplies()
        PlaybackService.markRequest()
        selected = entry.video.copy(url = canonicalVideoUrl(entry.video.url), short = false)
        streamInfo = info
        streamError = null
        streamLoading = false
        watchExpanded = true
        miniPlayerVisible = false
        quality = "Auto"
        qualityMode = QualityMode.AUTO
        audioTrackId = null
        upNext = emptyList()
        PlaybackService.play(getApplication(), info, 0L, quality = "Auto", short = false, playWhenReady = true)
        return true
    }
    fun appendShortRelated() {
        val info = streamInfo ?: return
        if (!relatedLoaded.add(info.url)) return
        if (relatedLoaded.size > 64) relatedLoaded.remove(relatedLoaded.first())
        val key = Route(RouteKind.SHORTS).key
        if(feeds[key]==null) return
        val v=selected ?: return
        viewModelScope.launch {
            val videos=rank(Route(RouteKind.SHORTS),relatedCandidates,v)
            val latest=feeds[key] ?: return@launch
            feeds[key]=latest.copy(items=publish(Route(RouteKind.SHORTS),mergeVideos(latest.items,videos)))
            refine(Route(RouteKind.SHORTS))
        }
    }
    companion object {
        fun friendlyError(e: Exception): String = friendlyExtractionError(e)
    }
}
