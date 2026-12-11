@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import coil.request.ImageRequest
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

data class DownloadOption(val label: String, val url: String, val extension: String, val mime: String)
class RivuViewModel(application: Application) : AndroidViewModel(application) {
    val store = LibraryStore(application)
    var library by mutableStateOf(LibraryData()); private set
    var libraryReady by mutableStateOf(false); private set
    private val ready = CompletableDeferred<Unit>()
    val repository = ExtractorRepository(library.country)
    val routes = mutableStateListOf(Route(RouteKind.HOME))
    val route: Route get() = routes.last()
    val feeds = mutableStateMapOf<String, FeedState>()
    val refreshingFeeds = mutableStateListOf<String>()
    private val cursors = mutableMapOf<String, FeedCursor?>()
    private val subscriptionCursors = mutableMapOf<String, FeedCursor>()
    private val channelPermits = Semaphore(4)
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
    var notice by mutableStateOf<String?>(null)
    var downloadOptions by mutableStateOf<List<DownloadOption>?>(null)
    var downloadVideo by mutableStateOf<Video?>(null)
    var menuVideo by mutableStateOf<Video?>(null)
    var playlistVideo by mutableStateOf<Video?>(null)
    var playlistQueue by mutableStateOf(emptyList<Video>()); private set
    var playlistPosition by mutableIntStateOf(-1); private set
    private var playlistRoute: Route? = null
    private var waitingForPlaylistPage = false
    private var emptyPlaylistPages = 0
    private var recommendationJob: Job? = null
    private var liveDiscoveryJob: Job? = null
    private var topicDiscoveryJob: Job? = null
    private var imageWarmupJob: Job? = null
    private var sampleAt = android.os.SystemClock.elapsedRealtime()
    private var samplingPlayback = false
    private var sessionWatched = 0L
    private var uncommittedWatch = 0L
    private var relatedLoaded = mutableSetOf<String>()

    private val relatedCandidates by derivedStateOf {
        streamInfo?.relatedItems.orEmpty().mapNotNull(ExtractorRepository::mapItem)
    }
    val upNext by derivedStateOf {
        val current = selected
        if (current == null || streamInfo == null || current.short) emptyList()
        else mergeVideos(RecommendationEngine.upNext(current, relatedCandidates, library,
            feeds[Route(RouteKind.HOME).key]?.items.orEmpty()),
            RecommendationEngine.upNext(current, additionalUpNext, library))
    }
    val upNextHasMore: Boolean get() = selected?.short == false && streamInfo != null && !upNextExhausted

    init {
        PlaybackService.nowPlaying.value?.let { info -> streamInfo = info; selected = ExtractorRepository.video(info).copy(short = PlaybackService.nowShort.value) }
        viewModelScope.launch {
            val initial = withContext(Dispatchers.IO) {
                store.awaitWrites()
                val data = store.read()
                data to store.homePreview(data.country)
            }
            library = initial.first
            if (initial.second.isNotEmpty()) feeds[Route(RouteKind.HOME).key] = FeedState(items = RecommendationEngine.rank(initial.second, library, false))
            repository.country(library.country)
            libraryReady = true
            ready.complete(Unit)
            load(route, refresh = true)
        }
        viewModelScope.launch {
            PlaybackService.playing.collectLatest { playing ->
                if (samplingPlayback && !playing) savePosition(includeStoppedInterval = true)
                samplingPlayback = playing
                sampleAt = android.os.SystemClock.elapsedRealtime()
                if (playing) while (isActive) { delay(4000); savePosition() }
            }
        }
        viewModelScope.launch {
            PlaybackService.ended.collect { ended ->
                if (ended && streamInfo != null && PlaybackService.nowPlaying.value === streamInfo && selected?.short != true) {
                    if (!advancePlaylist() && library.autoplay) upNext.firstOrNull()?.let { openVideo(it) }
                }
            }
        }
        viewModelScope.launch {
            PlaybackService.firstFrame.collect { frame ->
                if (holdingLastFrame && frame?.url == streamInfo?.url) holdingLastFrame = false
            }
        }
    }
    private fun change(data: LibraryData) { library = data; store.writeAsync(data) }
    fun openLinkWhenReady(link: String) { viewModelScope.launch { ready.await(); search(link) } }
    fun prefetch(video: Video?) {
        if (video != null && prefetchUrl == video.url && prefetchJob?.isCancelled == false) return
        prefetchJob?.cancel()
        prefetchUrl = null
        if (video == null || video.url == selected?.url) return
        prefetchUrl = video.url
        prefetchJob = viewModelScope.launch {
            try {
                delay(150)
                val info = repository.stream(video.url)
                if (selected?.url != video.url) PlaybackService.preload(getApplication(), info)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (prefetchUrl == video.url) prefetchUrl = null }
        }
    }
    override fun onCleared() { repository.close(); super.onCleared() }
    fun navigate(next: Route, root: Boolean = false) {
        val enteringLive = next.isLiveDiscovery() && route.key != next.key
        if (route.key != next.key) imageWarmupJob?.cancel()
        if (next.kind != RouteKind.SHORTS && selected?.short == true) closePlayer()
        if (next.kind == RouteKind.SHORTS && selected?.short != true) { savePosition(); PlaybackService.player.value?.pause() }
        searchOpen = false
        if (root) routes.clear()
        if (routes.lastOrNull()?.key != next.key) routes.add(next)
        load(next, refresh = enteringLive)
    }
    fun back(): Boolean = when {
        watchExpanded -> { minimizePlayer(); true }
        searchOpen -> { searchOpen = false; true }
        routes.size > 1 -> { routes.removeAt(routes.lastIndex); true }
        route.kind != RouteKind.HOME -> { navigate(Route(RouteKind.HOME), true); true }
        else -> false
    }
    fun search(term: String = query, filter: String = "all") {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
        if (uri?.scheme == "https" && uri.host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")) {
            if (uri.path?.startsWith("/@") == true || uri.path?.startsWith("/channel/") == true) navigate(Route(RouteKind.CHANNEL, trimmed))
            else if (uri.path == "/playlist") navigate(Route(RouteKind.PLAYLIST, trimmed))
            else {
                searchOpen = false
                val video = Video(trimmed, "Loading video…", short = uri.path?.startsWith("/shorts/") == true)
                if (video.short) open(video) else openVideo(video)
            }
            return
        }
        if (filter in setOf("channels", "playlists", "live")) searchRefinements[trimmed] = SearchRefinements()
        change(library.copy(searches = (listOf(trimmed) + library.searches).distinct().take(30)))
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
    fun removeSearch(term: String) { change(library.copy(searches = library.searches - term)) }
    fun clearSuggestions() { suggestions = emptyList() }
    suspend fun suggest(value: String) {
        suggestions = if (value.isBlank()) emptyList() else try { repository.suggestions(value) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    fun load(target: Route, refresh: Boolean = false) {
        if (target.kind in setOf(RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.DOWNLOADS, RouteKind.LOCAL_PLAYLIST, RouteKind.SETTINGS)) return
        if (!libraryReady) return
        if (refresh && target == Route(RouteKind.HOME)) recommendationJob?.cancel()
        val existing = feeds[target.key]
        if (!refresh && existing != null && (existing.loading || existing.error == null || existing.items.isNotEmpty())) return
        // Retain root screens and a bounded number of visited searches/channels.
        if (feeds.size >= 18 && target.key !in feeds) {
            feeds.keys.firstOrNull { key -> key != route.key && key !in setOf(Route(RouteKind.HOME).key, Route(RouteKind.SHORTS).key, Route(RouteKind.SUBSCRIPTIONS).key) }?.let { key ->
                jobs.remove(key)?.cancel(); cursors.remove(key); feeds.remove(key); refreshingFeeds.remove(key)
            }
        }
        jobs[target.key]?.cancel()
        if (target.isLiveDiscovery()) {
            liveDiscoveryJob?.cancel()
            // A broadcast may have ended since the last visit; refresh from current results.
            if (refresh) feeds[target.key] = FeedState()
        }
        if (refresh && target.key !in refreshingFeeds) refreshingFeeds.add(target.key)
        feeds[target.key] = (feeds[target.key] ?: FeedState()).copy(loading = true, error = null)
        jobs[target.key] = viewModelScope.launch {
            try {
                if (target.kind == RouteKind.SUBSCRIPTIONS) {
                    val loaded = mutableListOf<Video>()
                    val results = supervisorScope {
                        library.subscriptions.map { sub -> async {
                            val result = cancellableResult { channelPermits.withPermit { repository.first(Route(RouteKind.CHANNEL, sub.url)) } }
                            result.getOrNull()?.let { page ->
                                loaded.addAll(page.state.items.filterNot { it.short })
                                feeds[target.key] = FeedState(items = loaded.distinctBy { it.url }.sortedByDescending { it.uploadedAt }, loading = true)
                            }
                            sub.url to result
                        } }.awaitAll()
                    }
                    subscriptionCursors.clear()
                    results.forEach { (url, result) -> result.getOrNull()?.cursor?.takeIf { Page.isValid(it.page) }?.let { subscriptionCursors[url] = it } }
                    val successes = results.mapNotNull { it.second.getOrNull() }
                    val failures = results.count { it.second.isFailure }
                    val items = successes.flatMap { it.state.items }.filterNot { it.short }.distinctBy { it.url }.sortedByDescending { it.uploadedAt }
                    feeds[target.key] = FeedState(items = items.ifEmpty { if (failures > 0) feeds[target.key]?.items.orEmpty() else emptyList() }, hasMore = subscriptionCursors.isNotEmpty(), error = if (failures > 0) "Couldn’t refresh $failures channel(s). Tap Retry to refresh your subscriptions." else null)
                } else {
                    val preferredChannels = (RecommendationEngine.seeds(library, true).map { it.authorUrl } +
                        library.subscriptions.map { it.url } + feeds[Route(RouteKind.HOME).key]?.items.orEmpty().map { it.authorUrl })
                        .filter { it.isNotBlank() }.distinct().take(3)
                    val request = if (target.kind == RouteKind.SHORTS && preferredChannels.isNotEmpty()) target.copy(value = preferredChannels.joinToString("|")) else target
                    if (target.isLiveDiscovery()) enrichLive(target)
                    val result = repository.first(request) { batch ->
                        withContext(Dispatchers.Main.immediate) {
                            // Let the first usable Shorts appear while other creators are still loading.
                            val state = feeds[target.key] ?: return@withContext
                            val early = RecommendationEngine.rank(batch, library, true).take(2)
                            feeds[target.key] = state.copy(items = mergeVideos(state.items, early))
                        }
                    }
                    val seed = if (target.kind == RouteKind.SHORTS) feeds[target.key]?.items.orEmpty().filter { it.short } else emptyList()
                    val items = when (target.kind) {
                        RouteKind.HOME -> RecommendationEngine.rank(
                            if (target.isLiveDiscovery()) mergeVideos(feeds[target.key]?.items.orEmpty().filter { it.isLiveNow() }, result.state.items)
                            else result.state.items, library, false)
                        RouteKind.SHORTS -> mergeVideos(seed, RecommendationEngine.rank(result.state.items, library, true))
                        RouteKind.SUBSCRIPTIONS -> result.state.items.filterNot { it.short }
                        else -> result.state.items
                    }
                    feeds[target.key] = result.state.copy(items = items)
                    cursors[target.key] = result.cursor
                    warmFeedImages(target, items)
                    if (target.kind == RouteKind.HOME && target.value.isBlank()) {
                        val country = library.country
                        withContext(Dispatchers.IO) { store.homePreview(country, items) }
                        enrichHome(target)
                    } else if (target.kind == RouteKind.HOME && !target.isLiveDiscovery()) enrichTopic(target)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { feeds[target.key] = (feeds[target.key] ?: FeedState()).copy(loading = false, error = friendlyError(e)) }
            finally { if (currentCoroutineContext().isActive) refreshingFeeds.remove(target.key) }
        }
    }
    fun more(target: Route = route) {
        val state = feeds[target.key] ?: return
        if (state.loading || !state.hasMore || state.error != null) return
        if (target.kind == RouteKind.SUBSCRIPTIONS) { moreSubscriptions(target, state); return }
        val cursor = cursors[target.key] ?: return
        feeds[target.key] = state.copy(loading = true)
        jobs[target.key] = viewModelScope.launch {
            try {
                val result = repository.more(cursor)
                val candidates = when (target.kind) {
                    RouteKind.HOME, RouteKind.SUBSCRIPTIONS -> RecommendationEngine.rank(result.state.items, library, false)
                    RouteKind.SHORTS -> RecommendationEngine.rank(result.state.items, library, true)
                    else -> result.state.items
                }
                val merged = mergeVideos(feeds[target.key]?.items ?: state.items, candidates)
                feeds[target.key] = state.copy(items = merged, loading = false, hasMore = result.state.hasMore)
                cursors[target.key] = result.cursor
                warmFeedImages(target, candidates)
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
                feeds[target.key] = state.copy(error = friendlyError(e))
                if (playlistRoute?.key == target.key && waitingForPlaylistPage) { waitingForPlaylistPage = false; notice = "Couldn’t load the next playlist page. Retry from the playlist." }
            }
        }
    }
    private fun moreSubscriptions(target: Route, state: FeedState) {
        feeds[target.key] = state.copy(loading = true)
        jobs[target.key] = viewModelScope.launch {
            val cursors = subscriptionCursors.toMap()
            val results = supervisorScope {
                cursors.map { (url, cursor) -> async { url to cancellableResult { channelPermits.withPermit { repository.more(cursor) } } } }.awaitAll()
            }
            val newItems = results.flatMap { it.second.getOrNull()?.state?.items.orEmpty() }.filterNot { it.short }
            results.forEach { (url, result) -> result.getOrNull()?.let {
                if (Page.isValid(it.cursor?.page)) subscriptionCursors[url] = it.cursor!! else subscriptionCursors.remove(url)
            } }
            feeds[target.key] = state.copy(items = (state.items + newItems.sortedByDescending { it.uploadedAt }).distinctBy { it.url }, loading = false,
                hasMore = subscriptionCursors.isNotEmpty(), error = if (results.any { it.second.isFailure }) "Some channels couldn’t load more videos. Please retry." else null)
        }
    }
    fun retryFeed() {
        val state = feeds[route.key]
        if (route.kind == RouteKind.SUBSCRIPTIONS) {
            load(route, true)
        } else if (state != null && state.items.isNotEmpty() && state.hasMore) {
            feeds[route.key] = state.copy(error = null); more()
        } else load(route, true)
    }
    fun open(item: Video) = when (item.kind) {
        ItemKind.VIDEO -> if (item.short) { navigate(Route(RouteKind.SHORTS), true); openVideo(item, false) } else openVideo(item)
        ItemKind.CHANNEL -> navigate(Route(RouteKind.CHANNEL, item.url, item.title))
        ItemKind.PLAYLIST -> navigate(Route(RouteKind.PLAYLIST, item.url, item.title))
    }
    fun openVideo(requested: Video, expanded: Boolean = true) = openVideoInternal(requested, expanded, fromPlaylist = false)
    private fun openVideoInternal(requested: Video, expanded: Boolean, fromPlaylist: Boolean, refresh: Boolean = false) {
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
        val request = ++streamRequest
        PlaybackService.markRequest()
        savePosition()
        recordViewing(final = true)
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
        val remainMini = !expanded && miniPlayerVisible
        watchExpanded = expanded
        miniPlayerVisible = remainMini
        holdingLastFrame = retainFrame
        streamInfo = if (retainFrame) previousInfo else null
        streamError = null
        streamLoading = true
        comments = CommentsState(); commentPage = null; quality = "Auto"; qualityMode = QualityMode.AUTO
        streamJob = viewModelScope.launch {
            try {
                val extractionStarted = android.os.SystemClock.elapsedRealtime()
                val info = repository.stream(item.url)
                android.util.Log.i("RivuPlayback", "Stream details ready: ${android.os.SystemClock.elapsedRealtime() - extractionStarted}ms")
                ensureActive()
                if (request != streamRequest) return@launch
                streamInfo = info
                val actual = ExtractorRepository.video(info).copy(short = item.short || info.isShortFormContent)
                if (actual.short && fromPlaylist) clearPlaylistQueue()
                selected = actual
                if (actual.short) {
                    val key = Route(RouteKind.SHORTS).key
                    feeds[key]?.let { state -> feeds[key] = state.copy(items = state.items.map { if (it.url == actual.url) actual else it }) }
                }
                if (actual.short && expanded) {
                    watchExpanded = false
                    val shorts = Route(RouteKind.SHORTS)
                    routes.clear(); routes.add(shorts)
                    val state = feeds[shorts.key] ?: FeedState()
                    feeds[shorts.key] = state.copy(items = mergeVideos(listOf(actual), state.items))
                    load(shorts, true)
                }
                change(library.copy(history = (listOf(actual) + library.history.filterNot { it.url == actual.url }).take(500)))
                val resume = (if (actual.short) 0 else store.position(actual.url)).takeIf { it < (info.duration * 1000 - 5000) } ?: 0
                PlaybackService.play(getApplication(), info, resume, short = actual.short)
                if (!actual.short) prefetch(upNext.firstOrNull())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { streamError = friendlyError(e) }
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
        if (chosen.short) { open(chosen); return }
        playlistQueue = videos.filter { it.kind == ItemKind.VIDEO && !it.short }.distinctBy { canonicalVideoUrl(it.url) }
        playlistPosition = playlistQueue.indexOfFirst { canonicalVideoUrl(it.url) == canonicalVideoUrl(chosen.url) }
        playlistRoute = route.takeIf { it.kind == RouteKind.PLAYLIST || it.kind == RouteKind.LOCAL_PLAYLIST }
        waitingForPlaylistPage = false; emptyPlaylistPages = 0
        openVideoInternal(chosen, expanded = true, fromPlaylist = true)
    }
    private fun clearPlaylistQueue() {
        playlistQueue = emptyList(); playlistPosition = -1; playlistRoute = null
        waitingForPlaylistPage = false; emptyPlaylistPages = 0
    }
    private fun advancePlaylist(): Boolean {
        if (playlistPosition < 0) return false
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
                while (attempts++ < 3 && !upNextExhausted && !added) {
                    val result = if (!upNextStarted) {
                        val query = current.title.take(100).ifBlank { current.author }
                        repository.first(Route(RouteKind.SEARCH, query))
                    } else {
                        val cursor = upNextCursor ?: break
                        repository.more(cursor)
                    }
                    ensureActive()
                    if (selected?.url != videoUrl) return@launch
                    upNextStarted = true
                    upNextCursor = result.cursor
                    upNextExhausted = !result.state.hasMore || result.cursor == null
                    val existing = upNext.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
                    val candidates = RecommendationEngine.upNext(current, result.state.items, library)
                        .filter { canonicalVideoUrl(it.url) !in existing }
                    if (candidates.isNotEmpty()) {
                        additionalUpNext = mergeVideos(additionalUpNext, candidates)
                        added = true
                    }
                }
                if (!added && attempts > 3) upNextExhausted = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (selected?.url == videoUrl) upNextError = friendlyError(e) }
            finally { if (selected?.url == videoUrl) upNextLoading = false }
        }
    }
    fun retryVideo() {
        val video = selected ?: return
        repository.invalidateStream(video.url)
        PlaybackService.dropPreload(video.url)
        streamLoading = false
        openVideoInternal(video, watchExpanded, fromPlaylist = playlistPosition >= 0, refresh = true)
    }
    fun closePlayer() {
        ++streamRequest
        PlaybackService.cancelRequest()
        savePosition(); recordViewing(final = true)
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
            if (player?.currentMediaItem?.mediaId == video.url) {
                store.position(video.url, player.currentPosition)
                if (player.isPlaying || includeStoppedInterval) {
                    val elapsed = (now - sampleAt).coerceIn(0, 5000)
                    sessionWatched += elapsed; uncommittedWatch += elapsed
                    if (uncommittedWatch >= 15_000) recordViewing()
                }
            }
        }
        sampleAt = now
    }
    private fun recordViewing(final: Boolean = false) {
        val video = selected ?: return
        if (uncommittedWatch <= 0) return
        val old = library.signals.firstOrNull { canonicalVideoUrl(it.url) == canonicalVideoUrl(video.url) }
        val signal = recordWatchSignal(video, old, uncommittedWatch, sessionWatched, final, System.currentTimeMillis())
        change(library.copy(signals = (listOf(signal) + library.signals.filterNot { canonicalVideoUrl(it.url) == canonicalVideoUrl(video.url) }).take(500)))
        uncommittedWatch = 0
    }
    private fun discoveryChannels(profile: LibraryData): List<String> {
        return RecommendationEngine.discoveryChannelUrls(profile)
    }
    private fun appendDiscovery(target: Route, candidates: List<Video>) {
        if (candidates.isEmpty()) return
        val state = feeds[target.key] ?: return
        val eligible = if (target.isLiveDiscovery()) candidates.filter { it.isLiveNow() } else candidates
        val ranked = RecommendationEngine.rank(mergeVideos(state.items, eligible), library, false)
        feeds[target.key] = state.copy(items = ranked)
    }
    private fun enrichHome(target: Route) {
        recommendationJob?.cancel()
        val profile = library
        val seed = RecommendationEngine.seeds(profile, false).firstOrNull()
        val channels = discoveryChannels(profile)
        if (seed == null && channels.isEmpty()) return
        recommendationJob = viewModelScope.launch {
            supervisorScope {
                channels.forEach { channel -> launch {
                    val page = cancellableResult { withTimeoutOrNull(15_000) {
                        channelPermits.withPermit { repository.first(Route(RouteKind.CHANNEL, channel)) }
                    } }.getOrNull()
                    appendDiscovery(target, page?.state?.items.orEmpty())
                } }
                if (seed != null) launch {
                    val related = cancellableResult { withTimeoutOrNull(15_000) {
                        repository.stream(seed.url).relatedItems.mapNotNull(ExtractorRepository::mapItem)
                    } }.getOrNull().orEmpty()
                    appendDiscovery(target, related)
                }
            }
            val items = feeds[target.key]?.items ?: return@launch
            withContext(Dispatchers.IO) { store.homePreview(profile.country, items) }
        }
    }
    private fun enrichLive(target: Route) {
        liveDiscoveryJob?.cancel()
        val channels = discoveryChannels(library)
        if (channels.isEmpty()) return
        liveDiscoveryJob = viewModelScope.launch {
            supervisorScope {
                channels.forEach { channel -> launch {
                    val page = cancellableResult { withTimeoutOrNull(15_000) {
                        channelPermits.withPermit { repository.first(Route(RouteKind.CHANNEL, channel, filter = "livestreams")) }
                    } }.getOrNull()
                    appendDiscovery(target, page?.state?.items.orEmpty())
                } }
            }
        }
    }
    private fun enrichTopic(target: Route) {
        topicDiscoveryJob?.cancel()
        val query = RecommendationEngine.topicQuery(target.title, library) ?: return
        topicDiscoveryJob = viewModelScope.launch {
            val page = cancellableResult { withTimeoutOrNull(15_000) {
                repository.first(Route(RouteKind.SEARCH, query, filter = "videos"))
            } }.getOrNull()
            appendDiscovery(target, page?.state?.items.orEmpty())
        }
    }
    private fun warmFeedImages(target: Route, items: List<Video>) {
        imageWarmupJob?.cancel()
        if (route.key != target.key) return
        val images = items.asSequence().filter { it.kind == ItemKind.VIDEO && it.thumbnail.isNotBlank() }
            .drop(2).take(3).map { sharperYouTubeThumbnail(it.thumbnail) ?: it.thumbnail }.distinct().toList()
        if (images.isEmpty()) return
        imageWarmupJob = viewModelScope.launch {
            // Let the visible cards get network priority, then warm the next few disk cache entries.
            delay(700)
            val context = getApplication<Application>()
            supervisorScope { images.forEach { url -> launch {
                context.imageLoader.execute(ImageRequest.Builder(context).data(url).size(720, 405).build())
            } } }
        }
    }
    private fun refreshHomeRanking(enrich: Boolean = true) {
        feeds.keys.filter { it.startsWith("HOME:") }.toList().forEach { key ->
            feeds[key]?.let { feeds[key] = it.copy(items = RecommendationEngine.rank(it.items, library, false)) }
        }
        if (enrich && feeds[Route(RouteKind.HOME).key]?.items?.isNotEmpty() == true) enrichHome(Route(RouteKind.HOME))
    }
    fun chooseQuality(value: String, mode: QualityMode) {
        val info = streamInfo ?: return
        qualityMode = mode
        if (value == quality) return
        val player = PlaybackService.player.value
        PlaybackService.play(getApplication(), info, player?.currentPosition ?: 0, value,
            short = selected?.short == true, playWhenReady = player?.playWhenReady ?: true)
        quality = value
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
        val exists = library.liked.any { it.url == video.url }
        change(library.copy(liked = if (exists) library.liked.filterNot { it.url == video.url } else listOf(video) + library.liked))
        refreshHomeRanking(enrich = false)
        notice = if (exists) "Removed from Liked videos" else "Saved to Liked videos on this device"
    }
    fun subscribe(sub: Subscription) {
        val exists = library.subscriptions.any { it.url == sub.url }
        change(library.copy(subscriptions = if (exists) library.subscriptions.filterNot { it.url == sub.url } else library.subscriptions + sub))
        feeds.remove(Route(RouteKind.SUBSCRIPTIONS).key)
        refreshHomeRanking()
        val liveRoute = Route(RouteKind.HOME, "live now", "Live")
        liveDiscoveryJob?.cancel()
        feeds.remove(liveRoute.key)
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
        change(when (route.kind) {
            RouteKind.HISTORY -> library.copy(history = library.history.filterNot { it.url == video.url })
            RouteKind.SAVED -> library.copy(saved = library.saved.filterNot { it.url == video.url })
            RouteKind.LIKED -> library.copy(liked = library.liked.filterNot { it.url == video.url })
            RouteKind.LOCAL_PLAYLIST -> library.copy(playlists = library.playlists.map { if (it.id == route.value) it.copy(videos = it.videos.filterNot { v -> v.url == video.url }) else it })
            else -> library
        })
        notice = "Removed from this list"
    }
    fun clearHistory() {
        sessionWatched = 0; uncommittedWatch = 0
        recommendationJob?.cancel(); topicDiscoveryJob?.cancel()
        change(library.copy(history = emptyList(), signals = emptyList()))
        refreshHomeRanking(enrich = false)
        notice = "Watch history cleared"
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
                val uri = Uri.parse(url)
                if (item.optInt("service_id", 0) != 0 || uri.scheme != "https" || uri.host !in setOf("www.youtube.com", "youtube.com", "m.youtube.com")) null
                else Subscription(url.take(2048), item.optString("name", "Channel").take(200), "")
            }
        } }
        result.onSuccess { imported ->
            val all = (library.subscriptions + imported).distinctBy { it.url }
            val count = all.size - library.subscriptions.size
            change(library.copy(subscriptions = all))
            feeds.remove(Route(RouteKind.SUBSCRIPTIONS).key)
            notice = "Imported $count YouTube subscriptions"
        }.onFailure { notice = "Couldn’t read subscriptions. Choose a NewPipe subscriptions JSON export (up to 2 MB)." }
        }
    }
    fun deletePlaylist(id: String) { change(library.copy(playlists = library.playlists.filterNot { it.id == id })); back() }
    fun theme(value: String) { change(library.copy(theme = value)) }
    fun autoplay(value: Boolean) { change(library.copy(autoplay = value)) }
    fun feedPreview(value: FeedPreviewMode) { change(library.copy(feedPreview = value)) }
    fun country(value: String) {
        if (library.country == value) return
        jobs.values.forEach(Job::cancel); jobs.clear(); recommendationJob?.cancel()
        change(library.copy(country = value)); repository.country(value)
        feeds.clear(); cursors.clear(); subscriptionCursors.clear(); refreshingFeeds.clear()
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
                val info = streamInfo?.takeIf { it.url == video.url } ?: repository.stream(video.url)
                val combined = info.videoStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.map {
                    DownloadOption("Video · ${it.getResolution()} · ${it.format?.suffix ?: "mp4"}", it.content, it.format?.suffix ?: "mp4", it.format?.mimeType ?: "video/mp4")
                }
                val audio = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.map {
                    DownloadOption("Audio · ${it.averageBitrate} kbps · ${it.format?.suffix ?: "m4a"}", it.content, it.format?.suffix ?: "m4a", it.format?.mimeType ?: "audio/mp4")
                }
                downloadOptions = (combined + audio).distinctBy { it.label }
                downloadVideo = video
            } catch (e: CancellationException) { throw e } catch (e: Exception) { notice = friendlyError(e) }
        }
    }
    fun download(option: DownloadOption) {
        val video = downloadVideo ?: return
        try {
            val manager = getApplication<Application>().getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val filename = video.title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(100).ifBlank { "Revu video" } + "-${System.currentTimeMillis()}.${option.extension}"
            val request = DownloadManager.Request(Uri.parse(option.url)).setTitle(video.title)
                .setDescription("Revu · ${option.label}").setMimeType(option.mime)
                .addRequestHeader("User-Agent", "Mozilla/5.0").addRequestHeader("Referer", "https://www.youtube.com/")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (android.os.Build.VERSION.SDK_INT >= 29) request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Revu/$filename")
            else request.setDestinationInExternalFilesDir(getApplication(), Environment.DIRECTORY_DOWNLOADS, filename)
            val id = manager.enqueue(request)
            change(library.copy(downloads = listOf(DownloadEntry(id, video)) + library.downloads))
            notice = "Download started. Track it in Library → Downloads."
        } catch (e: Exception) { notice = "Couldn’t start the download. Check available storage and try again." }
        downloadOptions = null; downloadVideo = null
    }
    fun appendShortRelated() {
        val info = streamInfo ?: return
        if (!relatedLoaded.add(info.url)) return
        if (relatedLoaded.size > 64) relatedLoaded.remove(relatedLoaded.first())
        val key = Route(RouteKind.SHORTS).key
        val state = feeds[key] ?: return
        val videos = selected?.let { RecommendationEngine.upNext(it, relatedCandidates, library) }.orEmpty()
        feeds[key] = state.copy(items = (state.items + videos).distinctBy { it.url })
    }
    companion object {
        fun friendlyError(e: Exception): String = when {
            generateSequence<Throwable>(e) { it.cause }.take(10).any {
                it is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
            } -> "YouTube requires sign-in to play this video from this connection. You can open it in YouTube or your browser."
            e is java.net.UnknownHostException || e is java.net.ConnectException -> "You’re offline. Check your connection, or open Downloads in your library."
            e is java.net.SocketTimeoutException -> "The connection timed out. Please try again."
            e is org.schabi.newpipe.extractor.exceptions.ReCaptchaException -> "YouTube is limiting requests from this connection. Please try again later."
            e is IOException -> "Couldn’t reach YouTube. Check your connection and try again."
            else -> "YouTube couldn’t provide this content. It may be restricted, unavailable, or need an extractor update. Please try again."
        }
    }
}
