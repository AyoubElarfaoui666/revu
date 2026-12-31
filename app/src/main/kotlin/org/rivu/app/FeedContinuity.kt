package org.rivu.app

/** Local candidates don't depend on the provider rediscovering a started episode.
 * Respect the same time window, feedback and language policy as new episodes. */
internal fun startedEpisodes(data: LibraryData, now: Long = System.currentTimeMillis()): List<Video> {
    if (data.prefs.privateMode || !data.prefs.enabled || data.history.isEmpty()) return emptyList()
    val profile = data.profile()
    val signals = RecommendationEngine.signalsByVideo(profile)
    val policy = FeedPolicy(profile, Route.podcasts(), now)
    return profile.history.asSequence().filter { episode ->
        val signal = signals[canonicalVideoUrl(episode.url)]
        signal != null && !signal.abandoned && signal.coverageMs >= 60_000 && policy.rejection(episode) == null
    }.distinctBy { canonicalVideoUrl(it.url) }
        .sortedByDescending { signals.getValue(canonicalVideoUrl(it.url)).updatedAt }
        .take(3).toList()
}

/** Search, channel tabs and polling may have observed the same stream at
 * different times. A newer end observation takes precedence over older cards. */
internal fun currentBroadcasts(observations: List<Video>, now: Long = System.currentTimeMillis(), ttl: Long = LIVE_TTL_MS): List<Video> {
    val latest = linkedMapOf<String, Video>()
    for (video in observations) {
        if (video.observed !in 1..now) continue
        val key = canonicalVideoUrl(video.url)
        val previous = latest[key]
        if (previous == null || previous.observed < video.observed ||
            (previous.observed == video.observed && !video.liveNow)) latest[key] = video
    }
    return latest.values.filter { it.isActiveRealTimeLive(now) && now - it.observed < ttl }
}

/** Resolve imported handles even for subscriptions reached on a later page.
 * Resolving a handle is metadata maintenance, never a new learning action. */
internal fun LibraryData.resolveSubscriptions(pages: Map<String, FeedState>): LibraryData {
    if (pages.isEmpty()) return this
    val actions = prefs.actions?.toMutableSet()
    val muted = prefs.muted.toMutableSet()
    val blocked = prefs.blocked.toMutableSet()
    val updated = subscriptions.map { sub ->
        val url = canonicalChannelUrl(sub.url)
        val page = pages[url] ?: return@map sub
        val id = channelId(page.channelUrl) ?: return@map sub
        if (channelId(url)?.let { it != id } == true) return@map sub
        val resolved = canonicalChannelUrl(page.channelUrl)
        if (url != resolved) {
            if (actions?.remove("C$url") == true) actions.add("C$resolved")
            val handle = providerChannelHandle(url) ?: url
            if (handle in muted || url in muted) muted.add(id)
            if (handle in blocked || url in blocked) blocked.add(resolved)
        }
        sub.copy(url = resolved, name = page.title.ifBlank { sub.name }, avatar = page.avatar.ifBlank { sub.avatar })
    }.distinctBy { canonicalChannelUrl(it.url) }
    return if (updated == subscriptions) this else copy(subscriptions = updated,
        prefs = prefs.copy(actions = actions, muted = muted, blocked = blocked))
}

internal fun requiresFeedRecheck(before: List<ViewSignal>, after: List<ViewSignal>, current: Video?): Boolean {
    if (after.size < before.size) return true
    val next = after.firstOrNull() ?: return false
    if (next.dismissed || next.skipped) return true
    if (current == null || canonicalVideoUrl(current.url) != canonicalVideoUrl(next.url)) return true
    if (current.duration <= 0 || next.coverageMs < current.duration * 950L) return false
    val previous = before.firstOrNull { canonicalVideoUrl(it.url) == canonicalVideoUrl(next.url) }
    return (previous?.coverageMs ?: 0L) < current.duration * 950L
}
