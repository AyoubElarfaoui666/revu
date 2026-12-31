package org.rivu.app

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.*
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.concurrent.TimeUnit

/** NewPipe's synchronous downloader participates in coroutine cancellation. */
private class ExtractionCalls {
    private val calls = mutableSetOf<okhttp3.Call>()
    private var canceled = false
    @Synchronized fun register(call: okhttp3.Call) { if (canceled) call.cancel() else calls.add(call) }
    @Synchronized fun remove(call: okhttp3.Call) { calls.remove(call) }
    @Synchronized fun cancel() { canceled = true; calls.forEach { it.cancel() }; calls.clear() }
}
private val extractionCalls = ThreadLocal<ExtractionCalls>()
private fun isLiveStream(type: StreamType) = type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM
private suspend fun <T> extract(block: suspend CoroutineScope.() -> T): T = coroutineScope {
    val calls = ExtractionCalls()
    val work = async(Dispatchers.IO + extractionCalls.asContextElement(calls), block = block)
    try { work.await() } finally { calls.cancel() }
}

class ExtractorDownloader : Downloader() {
    companion object { private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build() }
    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
        request.headers().forEach { (key, values) ->
            builder.removeHeader(key)
            values.forEach { builder.addHeader(key, it) }
        }
        val body = request.dataToSend()?.toRequestBody(null)
            ?: if (request.httpMethod() in listOf("POST", "PUT", "PATCH")) byteArrayOf().toRequestBody(null) else null
        val call = (backgroundClient.get() ?: client).newCall(builder.method(request.httpMethod(), body).build())
        val calls = extractionCalls.get()
        calls?.register(call)
        try { call.execute().use { response ->
            if (response.code == 429) throw ReCaptchaException("YouTube is limiting requests. Please try again later.", request.url())
            return Response(response.code, response.message, response.headers.toMultimap(), response.body?.string().orEmpty(), response.request.url.toString())
        } } finally { calls?.remove(call) }
    }
}

data class ShortsCursor(val tab: ListLinkHandler, val page: Page, val creator: Subscription)
data class FeedCursor(val page: Page?, val query: SearchQueryHandler? = null, val tab: ListLinkHandler? = null, val playlistUrl: String? = null, val shortsOnly: Boolean = false, val liveOnly: Boolean = false, val shortsTabs: List<ShortsCursor> = emptyList(), val creator: Subscription? = null, val topicSources: List<FeedCursor> = emptyList())
data class FeedResult(val state: FeedState, val cursor: FeedCursor?)
internal fun searchTermForRoute(route: Route): String {
    val term = route.value
    return term
}
class ExtractorRepository(country: String) {
    private val service = ServiceList.YouTube
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streamPermits = Semaphore(3)
    private val metadataPermits = Semaphore(2)
    @Volatile private var region = country
    // Metadata pages stay valid longer than signed media stream URLs.
    private val pages = ExtractionCache<Pair<String, Route>, FeedResult>(18, 10 * 60_000, scope)
    private val streams = ExtractionCache<String, StreamInfo>(16, 3 * 60_000, scope)
    private val suggestionCache = ExtractionCache<String, List<String>>(32, 2 * 60_000, scope)
    fun close() { scope.cancel() }
    fun invalidateStream(url: String) { streams.invalidate(canonicalVideoUrl(url)) }
    init { initNewPipe(country) }
    fun country(value: String) { region = value; setNewPipeCountry(value) }

    suspend fun first(route: Route, onShortsBatch: suspend (List<Video>) -> Unit = {}): FeedResult {
        if(route.isLiveDiscovery() || route.kind==RouteKind.SHORTS || backgroundClient.get()!=null) return fetch(route,onShortsBatch)
        val key = region to route
        // A channel page can outlive the five-minute broadcast verification window.
        if (route.kind == RouteKind.CHANNEL && route.filter == "livestreams") pages.invalidate(key)
        return pages.get(key) { fetch(route,onShortsBatch) }
    }
    fun invalidatePage(route:Route) { pages.invalidate(region to route) }
    private suspend fun fetch(route:Route,onShortsBatch:suspend (List<Video>)->Unit):FeedResult=extract {
        when (route.kind) {
            RouteKind.SHORTS -> {
                // SearchInfo currently omits YouTube's Shorts shelves. Use the
                // extractor's supported channel Shorts tabs and their real cursors.
                val preferred = route.value.split('|').filter { it.startsWith("https://") }.take(4)
                // A new installation may have no followed or watched channels yet.
                // Find creators from public search before falling back to starter channels.
                val discovered = if (preferred.isEmpty()) cancellableResult {
                    val language = discoveryLanguages[route.filter] ?: discoveryLanguages.getValue(deviceLanguage())
                    val query = service.searchQHFactory.fromQuery(language.shorts, listOf("all"), "")
                    SearchInfo.getInfo(service, query).relatedItems.mapNotNull { item ->
                        when (item) {
                            is StreamInfoItem -> item.uploaderUrl
                            is ChannelInfoItem -> item.url
                            else -> null
                        }
                    }.filter { it.startsWith("https://") }.distinct().take(3)
                }.getOrDefault(emptyList()) else emptyList()
                val starters = listOf(
                    "https://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA",
                    "https://www.youtube.com/channel/UCsooa4yRKGN_zEE8iknghZA",
                )
                val sources = (preferred + discovered + if (preferred.isEmpty()) starters else emptyList()).distinct().take(4)
                if(sources.isEmpty()) throw IOException("No channels with Shorts were found.")
                val results = supervisorScope { sources.map { url -> async {
                    val result = cancellableResult {
                        val channel = ChannelInfo.getInfo(service, url)
                        val tab = channel.tabs.firstOrNull { it.contentFilters.firstOrNull() == "shorts" }
                            ?: throw IOException("This channel has no Shorts tab.")
                        Triple(tab, ChannelTabInfo.getInfo(service, tab), Subscription(channel.url, channel.name, image(channel.avatars, 160)))
                    }
                    result.getOrNull()?.let { (_, info, creator) ->
                        val batch = info.relatedItems.mapNotNull(::mapItem).map { it.withCreatorFallback(creator, fromShortsTab = true) }.filter { it.short }
                        if (batch.isNotEmpty()) onShortsBatch(batch)
                    }
                    result
                } }.awaitAll() }
                val successful = results.mapNotNull { it.getOrNull() }
                if (successful.none{it.second.relatedItems.isNotEmpty()} && route.value.isNotBlank()) return@extract first(route.copy(value = ""), onShortsBatch)
                if (successful.isEmpty()) throw results.firstNotNullOf { it.exceptionOrNull() }
                val items = successful.flatMap { (_, info, creator) ->
                    info.relatedItems.mapNotNull(::mapItem).map { it.withCreatorFallback(creator, fromShortsTab = true) }
                }.filter { it.short }.distinctBy { it.url }
                val tabs = successful.mapNotNull { (tab, info, creator) -> info.nextPage?.takeIf(Page::isValid)?.let { ShortsCursor(tab, it, creator) } }
                FeedResult(FeedState(items = items, hasMore = tabs.isNotEmpty()), FeedCursor(null, shortsTabs = tabs))
            }
            RouteKind.CHANNEL -> {
                val channel = ChannelInfo.getInfo(service, route.value)
                val supported = listOf("videos", "shorts", "livestreams", "playlists")
                val available = supported.filter { name -> channel.tabs.any { it.contentFilters.firstOrNull() == name } }
                val tab = if (route.filter == "about") null else
                    channel.tabs.firstOrNull { it.contentFilters.firstOrNull() == route.filter }
                val videos = tab?.let { ChannelTabInfo.getInfo(service, it) }
                val creator = Subscription(canonicalChannelUrl(channel.url), channel.name, image(channel.avatars, 320))
                FeedResult(FeedState(items = videos?.relatedItems.orEmpty().mapNotNull(::mapItem).map { if (it.kind == ItemKind.VIDEO) it.withCreatorFallback(creator, fromShortsTab = tab?.contentFilters?.firstOrNull() == "shorts") else it }, hasMore = Page.isValid(videos?.nextPage),
                    title = channel.name, description = channel.description, avatar = image(channel.avatars, 320), banner = image(channel.banners), subscribers = channel.subscriberCount,
                    channelTabs = available + "about", channelUrl = creator.url),
                    tab?.let { FeedCursor(videos?.nextPage, tab = it, creator = creator) })
            }
            RouteKind.PLAYLIST -> {
                val info = PlaylistInfo.getInfo(service, route.value)
                FeedResult(FeedState(items = info.relatedItems.mapNotNull(::mapItem), title = info.name, hasMore = Page.isValid(info.nextPage)), FeedCursor(info.nextPage, playlistUrl = route.value))
            }
            else -> {
                val term = searchTermForRoute(route)
                val liveOnly = route.isLiveDiscovery() || (route.kind == RouteKind.SEARCH && route.filter == "live")
                val shortsSearch = route.kind == RouteKind.SEARCH && route.filter == "shorts"
                if (shortsSearch) {
                    val shortsQueryTerm = if (term.contains("short", ignoreCase = true)) term else "$term #shorts"
                    val primaryQuery = service.searchQHFactory.fromQuery(shortsQueryTerm, listOf("all"), "")
                    val channelQuery = service.searchQHFactory.fromQuery(term, listOf("channels"), "")
                    val (primaryInfo, channelInfo) = supervisorScope {
                        val a = async { SearchInfo.getInfo(service, primaryQuery) }
                        val b = async { cancellableResult { SearchInfo.getInfo(service, channelQuery) }.getOrNull() }
                        a.await() to b.await()
                    }
                    val directItems = primaryInfo.relatedItems.mapNotNull(::mapItem).map { item ->
                        if (item.kind == ItemKind.VIDEO && !item.short && item.duration in 1L..61L &&
                            (item.title.contains("#short", ignoreCase = true) || item.title.contains("shorts", ignoreCase = true))
                        ) item.copy(short = true) else item
                    }
                    val directShorts = directItems.filter { it.kind == ItemKind.VIDEO && it.short }
                    // NewPipe SearchInfo omits YouTube's Shorts shelves; pull real Shorts tabs from matching creators too.
                    val creatorUrls = (
                        channelInfo?.relatedItems.orEmpty().filterIsInstance<ChannelInfoItem>().map { it.url } +
                            primaryInfo.relatedItems.mapNotNull { item ->
                                when (item) {
                                    is ChannelInfoItem -> item.url
                                    is StreamInfoItem -> item.uploaderUrl
                                    else -> null
                                }
                            }
                        ).filter { it.startsWith("https://") }.distinct().take(4)
                    val tabResults = supervisorScope {
                        creatorUrls.map { chUrl ->
                            async {
                                cancellableResult {
                                    val channel = ChannelInfo.getInfo(service, chUrl)
                                    val tab = channel.tabs.firstOrNull { it.contentFilters.firstOrNull() == "shorts" }
                                        ?: return@cancellableResult null
                                    val tabInfo = ChannelTabInfo.getInfo(service, tab)
                                    val creator = Subscription(canonicalChannelUrl(channel.url), channel.name, image(channel.avatars, 160))
                                    Triple(tab, tabInfo, creator)
                                }.getOrNull()
                            }
                        }.awaitAll().filterNotNull()
                    }
                    val tabShorts = tabResults.flatMap { (_, tabInfo, creator) ->
                        tabInfo.relatedItems.mapNotNull(::mapItem)
                            .map { it.withCreatorFallback(creator, fromShortsTab = true) }
                            .filter { it.short }
                    }
                    val queryWords = Terms.words(term).toSet()
                    val orderedTabShorts = if (queryWords.isEmpty()) tabShorts else tabShorts.sortedByDescending { v ->
                        val w = Terms.words("${v.title} ${v.author}")
                        w.count { it in queryWords }
                    }
                    val combinedShorts = mergeVideos(directShorts, orderedTabShorts)
                    val shortsTabs = tabResults.mapNotNull { (tab, tabInfo, creator) ->
                        tabInfo.nextPage?.takeIf(Page::isValid)?.let { ShortsCursor(tab, it, creator) }
                    }
                    FeedResult(
                        FeedState(items = combinedShorts, hasMore = shortsTabs.isNotEmpty() || Page.isValid(primaryInfo.nextPage)),
                        if (shortsTabs.isNotEmpty()) FeedCursor(null, shortsTabs = shortsTabs)
                        else FeedCursor(primaryInfo.nextPage, primaryQuery, shortsOnly = true),
                    )
                } else {
                    val searchType = if (route.kind == RouteKind.SEARCH && route.filter == "live") "all" else route.filter
                    val query = service.searchQHFactory.fromQuery(term, listOf(searchType), "")
                    val info = SearchInfo.getInfo(service, query)
                    val items = info.relatedItems.mapNotNull(::mapItem).filter { !liveOnly || it.isLiveNow() }
                    FeedResult(FeedState(items = items, hasMore = Page.isValid(info.nextPage)), FeedCursor(info.nextPage, query, liveOnly = liveOnly))
                }
            }
        }
    }
    suspend fun more(cursor: FeedCursor): FeedResult = extract {
        if (cursor.shortsTabs.isNotEmpty()) {
            val results = supervisorScope { cursor.shortsTabs.map { source -> async {
                source to cancellableResult { ChannelTabInfo.getMoreItems(service, source.tab, source.page) }
            } }.awaitAll() }
            val successful = results.mapNotNull { it.second.getOrNull() }
            if (successful.isEmpty()) throw IOException("Couldn’t load more Shorts.")
            val items = results.flatMap { (source, result) ->
                result.getOrNull()?.items.orEmpty().mapNotNull(::mapItem).map { it.withCreatorFallback(source.creator, fromShortsTab = true) }
            }.filter { it.short }
            val next = results.mapNotNull { (source, result) ->
                if (result.isFailure) source else result.getOrNull()?.nextPage?.takeIf(Page::isValid)?.let { source.copy(page = it) }
            }
            return@extract FeedResult(FeedState(items = items, hasMore = next.isNotEmpty()), FeedCursor(null, shortsTabs = next))
        }
        val page = cursor.page ?: return@extract FeedResult(FeedState(), null)
        val result = when {
            cursor.query != null -> SearchInfo.getMoreItems(service, cursor.query, page)
            cursor.tab != null -> ChannelTabInfo.getMoreItems(service, cursor.tab, page)
            cursor.playlistUrl != null -> PlaylistInfo.getMoreItems(service, cursor.playlistUrl, page)
            else -> throw IOException("This feed has reached its end.")
        }
        val items = result.items.mapNotNull(::mapItem).map { video ->
            if (video.kind == ItemKind.VIDEO && cursor.creator != null) video.withCreatorFallback(cursor.creator, fromShortsTab = cursor.tab?.contentFilters?.firstOrNull() == "shorts") else video
        }.filter { (!cursor.shortsOnly || it.short) && (!cursor.liveOnly || it.isLiveNow()) }
        FeedResult(FeedState(items = items, hasMore = Page.isValid(result.nextPage)), cursor.copy(page = result.nextPage))
    }
    suspend fun suggestions(query: String): List<String> = suggestionCache.get("$region:$query") { extract { service.suggestionExtractor.suggestionList(query) } }
    suspend fun stream(url: String, priority: Boolean = true): StreamInfo {
        val canonical = canonicalVideoUrl(url)
        val permits = if (priority) streamPermits else metadataPermits
        return streams.get(canonical) {
            extract {
                permits.withPermit {
                    try {
                        StreamInfo.getInfo(service, canonical)
                    } catch (e: IOException) {
                        if (!priority || e is ReCaptchaException) throw e
                        delay(350)
                        ensureActive()
                        StreamInfo.getInfo(service, canonical)
                    }
                }
            }
        }
    }
    suspend fun comments(url: String, page: Page?): Pair<List<Comment>, Page?> = extract {
        val result = if (page == null) {
            val info = CommentsInfo.getInfo(service, url)
            info.relatedItems to info.nextPage
        } else {
            val info = CommentsInfo.getMoreItems(service, url, page)
            info.items to info.nextPage
        }
        result.first.map { Comment(it.commentId, it.uploaderName, image(it.uploaderAvatars, 96), it.commentText.content, it.likeCount.toLong(), it.textualUploadDate.orEmpty(), it.replyCount, it.replies) } to result.second
    }
    companion object {
        @Volatile private var newPipeInitialized = false
        @Volatile private var currentCountry: String? = null
        private fun initNewPipe(country: String) {
            if (!newPipeInitialized) {
                synchronized(this) {
                    if (!newPipeInitialized) {
                        NewPipe.init(ExtractorDownloader(), Localization(deviceLanguage(), country), ContentCountry(country))
                        currentCountry = country
                        newPipeInitialized = true
                        return
                    }
                }
            }
            setNewPipeCountry(country)
        }
        private fun setNewPipeCountry(country: String) {
            if (currentCountry != country || NewPipe.getPreferredLocalization().languageCode != deviceLanguage()) {
                synchronized(this) {
                    if (currentCountry != country || NewPipe.getPreferredLocalization().languageCode != deviceLanguage()) {
                        NewPipe.setupLocalization(Localization(deviceLanguage(), country), ContentCountry(country))
                        currentCountry = country
                    }
                }
            }
        }
        fun image(images: List<Image>?, targetHeight: Int = 720): String {
            val candidates = images.orEmpty()
            return (candidates.filter { it.height >= targetHeight }.minByOrNull { it.height }
                ?: candidates.maxByOrNull { it.height })?.url.orEmpty()
        }
        fun mapItem(item: InfoItem): Video? = when (item) {
            is StreamInfoItem -> Video(canonicalVideoUrl(item.url), item.name, item.uploaderName.orEmpty(), item.uploaderUrl.orEmpty(), image(item.thumbnails), image(item.uploaderAvatars, 320), if (isLiveStream(item.streamType)) -1 else item.duration.coerceAtLeast(0), item.viewCount, item.textualUploadDate.orEmpty(), (item.isShortFormContent || item.url.contains("/shorts/")), uploadedAt = item.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0, liveNow = isLiveStream(item.streamType), observed=System.currentTimeMillis(),
                uncertainty=if(item.uploadDate?.isApproximation==true) uncertainty(item.textualUploadDate.orEmpty()) else 0)
            is ChannelInfoItem -> Video(item.url, item.name, thumbnail = image(item.thumbnails), views = item.subscriberCount, kind = ItemKind.CHANNEL)
            is PlaylistInfoItem -> Video(item.url, item.name, item.uploaderName.orEmpty(), thumbnail = image(item.thumbnails), views = item.streamCount, kind = ItemKind.PLAYLIST)
            else -> null
        }
        fun video(info: StreamInfo): Video {
            val audioLang = info.languageInfo?.language?.takeIf { it.isNotBlank() }
                ?: info.audioStreams.sortedByDescending { it.audioTrackType == org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL }
                    .firstNotNullOfOrNull { it.audioLocale?.language?.takeIf(String::isNotBlank) }
                ?: ""
            return Video(
                url = canonicalVideoUrl(info.url),
                title = info.name,
                author = info.uploaderName,
                authorUrl = canonicalChannelUrl(info.uploaderUrl),
                thumbnail = image(info.thumbnails),
                avatar = image(info.uploaderAvatars, 320),
                duration = if (isLiveStream(info.streamType)) -1 else info.duration.coerceAtLeast(0),
                views = info.viewCount,
                uploaded = info.textualUploadDate.orEmpty(),
                short = info.isShortFormContent || info.url.contains("/shorts/"),
                uploadedAt = info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0,
                liveNow = isLiveStream(info.streamType),
                observed = System.currentTimeMillis(),
                uncertainty = if (info.uploadDate?.isApproximation == true) uncertainty(info.textualUploadDate.orEmpty()) else 0,
                details = (info.category.orEmpty() + " " + info.tags.orEmpty().take(8).joinToString(" ") + " " + info.description?.content.orEmpty().take(240)).take(400),
                language = audioLang,
            )
        }
    }
}

internal fun Video.withCreatorFallback(creator: Subscription, fromShortsTab: Boolean = false): Video = copy(
    author = author.ifBlank { creator.name },
    authorUrl = if (channelId(authorUrl) == null && channelId(creator.url) != null) creator.url else authorUrl.ifBlank { creator.url },
    avatar = avatar.ifBlank { creator.avatar },
    short = short || (fromShortsTab && kind == ItemKind.VIDEO),
)

internal inline fun <T> cancellableResult(block: () -> T): Result<T> = try { Result.success(block()) }
catch (e: CancellationException) { throw e }
catch (e: Exception) { Result.failure(e) }

// Relative timestamps refer to the extraction instant. Never rebase a saved label.
private fun uncertainty(label: String): Long = when {
    label.contains("second", true) || label.contains("ثانية") || label.contains("seconde", true) || label.contains("sekunde", true) -> 1_000L
    label.contains("minute", true) || label.contains("دقيقة") || label.contains("دقائق") -> 60_000L
    label.contains("hour", true) || label.contains("ساعة") || label.contains("ساعات") || label.contains("heure", true) || label.contains("stunde", true) -> HOUR
    label.contains("day", true) || label.contains("yesterday", true) || label.contains("يوم") || label.contains("أيام") || label.contains("أمس") || label.contains("jour", true) || label.contains("hier", true) || label.contains("tag", true) || label.contains("gestern", true) -> 24 * HOUR
    else -> 8 * 24 * HOUR
}
