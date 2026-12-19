package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class MusicPolicyTest {
    private val now = 1_800_000_000_000L
    private val tenYearsAgo = now - 10L * 365 * 24 * HOUR
    private val twoHoursAgo = now - 2 * HOUR
    private fun ch(letter: Char) = "https://www.youtube.com/channel/UC" + letter.toString().repeat(22)

    private fun track(
        id: String,
        title: String,
        author: String,
        channel: Char,
        uploadedAt: Long,
        duration: Long = 240,
        language: String = "",
        details: String = "Music official track",
        liveNow: Boolean = false,
        uploaded: String = "",
    ) = Video(
        url = "https://www.youtube.com/watch?v=" + id.padEnd(11, '0'),
        title = title,
        author = author,
        authorUrl = ch(channel),
        duration = duration,
        uploaded = uploaded,
        uploadedAt = uploadedAt,
        liveNow = liveNow,
        details = details,
        language = language,
        observed = now,
    )

    @Test fun musicShortsAndUpNextCanUseOlderVideos() {
        assertEquals(AgePolicy.ALL_ERAS, Route.music().destination.agePolicy())
        assertEquals(AgePolicy.RECENT_ONLY, Route.home().destination.agePolicy())
        assertEquals(AgePolicy.RECENT_ONLY, Route.subs().destination.agePolicy())
        assertEquals(AgePolicy.RECENT_ONLY, Route.podcasts().destination.agePolicy())
        assertEquals(AgePolicy.ALL_ERAS, Route.upNext().destination.agePolicy())
        assertEquals(AgePolicy.ALL_ERAS, Route(RouteKind.SHORTS).destination.agePolicy())
        assertEquals(AgePolicy.LIVE_ONLY, Route.live().destination.agePolicy())
        // A custom tab named "My Music" or even "Music" MUST stay RECENT_ONLY!
        val customMusic = UserFeed(id = "c1", name = "My Music", topic = "music", origin = "user")
        assertEquals(DestinationId.CUSTOM_FEED, customMusic.route().destination)
        assertEquals(AgePolicy.RECENT_ONLY, customMusic.route().destination.agePolicy())
        // A plain HOME route with title "Music" (without typed DestinationId.MUSIC) MUST stay RECENT_ONLY!
        val fakeTitleRoute = Route(RouteKind.HOME, "some query", "Music")
        assertEquals(DestinationId.HOME, fakeTitleRoute.destination)
        assertEquals(AgePolicy.RECENT_ONLY, fakeTitleRoute.destination.agePolicy())
    }

    @Test fun tenYearOldLikedAndReplayedTrackWinsMusicWithoutLeakingToOtherSurfaces() {
        val oldHit = track("oldHit1", "Fairuz - Kifak Inta (Official Audio)", "Fairuz - Topic", 'A', tenYearsAgo)
        val freshFromSameArtist = track("newHit1", "Fairuz - New Tribute Live Session", "Fairuz - Topic", 'A', twoHoursAgo)
        val freshOtherSong = track("newOth1", "Random Artist - New Pop Single (Official Music Video)", "PopVEVO", 'B', twoHoursAgo)
        val customMyMusic = UserFeed(id = "cm1", name = "My Music", topic = "Fairuz", origin = "user")

        val data = LibraryData(
            subscriptions = listOf(Subscription(ch('A'), "Fairuz - Topic", "")),
            liked = listOf(oldHit),
            history = listOf(oldHit),
            custom = listOf(customMyMusic),
            signals = listOf(
                ViewSignal(
                    url = oldHit.url,
                    watchedMs = 720_000L,
                    updatedAt = now - 24 * HOUR,
                    title = oldHit.title,
                    authorUrl = oldHit.authorUrl,
                    short = false,
                    effectiveMs = 720_000L,
                    coverageMs = 240_000L, // 100% completed!
                    replays = 3,
                )
            ),
        )

        val pool = listOf(freshOtherSong, freshFromSameArtist, oldHit)

        // 1. Built-in Music: 10-year-old liked+replayed track is eligible and ranks #1 (not suppressed by completion!)
        val musicFiltered = FeedPolicy(data, Route.music(), now).filter(pool)
        assertTrue(oldHit in musicFiltered)
        val musicRanked = HybridRanker.rank(musicFiltered, data, Route.music(), now)
        assertEquals(oldHit.url, musicRanked.first().video.url)

        // 2. Home, Subs, Podcasts and custom feeds keep the configured freshness window.
        val homeFiltered = FeedPolicy(data, Route.home(), now).filter(pool)
        assertFalse(homeFiltered.any { it.url == oldHit.url })
        assertTrue(homeFiltered.any { it.url == freshFromSameArtist.url })

        val subsFiltered = FeedPolicy(data, Route.subs(), now).filter(pool)
        assertFalse(subsFiltered.any { it.url == oldHit.url })
        assertEquals(listOf(freshFromSameArtist), subsFiltered)

        val customFiltered = FeedPolicy(data, customMyMusic.route(), now).filter(pool)
        assertFalse(customFiltered.any { it.url == oldHit.url })
        assertEquals(listOf(freshFromSameArtist), customFiltered)

        val upNextFiltered = FeedPolicy(data, Route.upNext(), now).filter(pool)
        assertTrue(upNextFiltered.any { it.url == oldHit.url })

        val shortsFiltered = FeedPolicy(data, Route(RouteKind.SHORTS), now).filter(pool)
        assertFalse(shortsFiltered.any { it.url == oldHit.url })

        // 3. Explicit search STILL finds the 10-year-old track regardless of age!
        val searchFiltered = FeedPolicy(data, Route(RouteKind.SEARCH, "Fairuz Kifak Inta"), now).filter(pool)
        assertTrue(searchFiltered.any { it.url == oldHit.url })
    }

    @Test fun musicRankingIsStrictlyAgeNeutralAndAllowsUnknownDate() {
        val song2012 = track("songA", "Artist Alpha - Midnight Echo (Official Audio)", "Alpha - Topic", 'A', now - 14L * 365 * 24 * HOUR)
        val songToday = track("songB", "Artist Beta - Morning Echo (Official Audio)", "Beta - Topic", 'B', twoHoursAgo)
        val unknownDateSong = track("songC", "Artist Gamma - Unknown Era Waltz (Official Audio)", "Gamma - Topic", 'C', 0L)

        // Unknown release date is eligible in Music, rejected on Home!
        val data = LibraryData()
        assertTrue(unknownDateSong in FeedPolicy(data, Route.music(), now).filter(listOf(unknownDateSong)))
        assertTrue(FeedPolicy(data, Route.home(), now).filter(listOf(unknownDateSong)).isEmpty())

        // Changing ONLY release year with identical taste signals MUST NOT change Music score or order!
        val orderOriginal = HybridRanker.rank(listOf(song2012, songToday), data, Route.music(), now)
        val song2012AsToday = song2012.copy(uploadedAt = twoHoursAgo)
        val songTodayAs2012 = songToday.copy(uploadedAt = now - 14L * 365 * 24 * HOUR)
        val orderSwappedYears = HybridRanker.rank(listOf(song2012AsToday, songTodayAs2012), data, Route.music(), now)

        assertEquals(orderOriginal.map { it.video.url }, orderSwappedYears.map { it.video.url })
        assertEquals(orderOriginal[0].score, orderSwappedYears[0].score, 1e-9)
        assertEquals(orderOriginal[1].score, orderSwappedYears[1].score, 1e-9)

        // Future upload & scheduled premiere MUST still be rejected in Music!
        val futureSong = songToday.copy(url = "https://www.youtube.com/watch?v=future00001", uploadedAt = now + HOUR)
        val premiereSong = songToday.copy(url = "https://www.youtube.com/watch?v=prem0000001", uploaded = "Premieres tomorrow")
        assertTrue(FeedPolicy(data, Route.music(), now).filter(listOf(futureSong, premiereSong)).isEmpty())
    }

    @Test fun overnightClockAdvanceHidesTrackFromHomeAndSubsWhileKeepingItInMusic() {
        val trackAtDay6 = track("edgeTrack", "Oud Master - Andalusia (Official Audio)", "Oud Master - Topic", 'A', now - 160 * HOUR)
        val data = LibraryData(
            subscriptions = listOf(Subscription(ch('A'), "Oud Master - Topic", "")),
            liked = listOf(trackAtDay6),
        )
        // Both cache orders: Music then Home, AND Home then Music
        assertEquals(listOf(trackAtDay6), FeedPolicy(data, Route.music(), now).publish(listOf(trackAtDay6)))
        assertEquals(listOf(trackAtDay6), FeedPolicy(data, Route.home(), now).publish(listOf(trackAtDay6)))
        assertEquals(listOf(trackAtDay6), FeedPolicy(data, Route.subs(), now).publish(listOf(trackAtDay6)))

        // Advance clock by 12 hours overnight -> crosses 7-day (168h) cutoff!
        val nextMorning = now + 12 * HOUR
        assertTrue(FeedPolicy(data, Route.home(), nextMorning).publish(listOf(trackAtDay6)).isEmpty())
        assertTrue(FeedPolicy(data, Route.subs(), nextMorning).publish(listOf(trackAtDay6)).isEmpty())
        // Music STILL keeps it!
        assertEquals(listOf(trackAtDay6), FeedPolicy(data, Route.music(), nextMorning).publish(listOf(trackAtDay6)))
        // Destination cache keys are completely isolated
        assertNotEquals(data.cacheKey(DestinationId.HOME), data.cacheKey(DestinationId.MUSIC))
        // Changing freshness window (24h vs 7d) invalidates Home cache key but does NOT alter Music cache key
        val data24h = data.copy(prefs = data.prefs.copy(hours = 24))
        assertNotEquals(data.cacheKey(DestinationId.HOME), data24h.cacheKey(DestinationId.HOME))
        assertEquals(data.cacheKey(DestinationId.MUSIC), data24h.cacheKey(DestinationId.MUSIC))
    }

    @Test fun credibleMusicEvidenceInstrumentalsAndVariantPreservingDeduplication() {
        val data = LibraryData(prefs = Preferences(languages = listOf("ar"), excludedLanguages = setOf("fr")))
        val realSong = track("s1", "Artist X - Desert Moon (Official Music Video)", "Artist X VEVO", 'A', tenYearsAgo)
        val duplicateReupload = track("s2", "Artist X - Desert Moon [HD 4K Official Video]", "Artist X - Topic", 'B', tenYearsAgo + HOUR)
        val liveVersion = track("s3", "Artist X - Desert Moon (Live Concert Session)", "Artist X VEVO", 'C', tenYearsAgo + 2 * HOUR)
        val coverVersion = track("s4", "Artist X - Desert Moon (Acoustic Cover)", "Indie Singer", 'D', tenYearsAgo + 3 * HOUR)
        val remixVersion = track("s5", "Artist X - Desert Moon (Club Remix)", "DJ Night", 'E', tenYearsAgo + 4 * HOUR)
        val instrumental = track("s6", "Chopin Nocturne Op. 9 No. 2 Piano Instrumental", "Classical Piano - Topic", 'F', tenYearsAgo, language = "")
        val interview = track("bad1", "Artist X Full Interview about Music Album", "Talk Show", 'G', twoHoursAgo, details = "Entertainment")
        val review = track("bad2", "Desert Moon Album Review & Reaction", "Music Critic", 'H', twoHoursAgo, details = "Music review")

        val filtered = FeedPolicy(data, Route.music(), now).filter(
            listOf(realSong, duplicateReupload, liveVersion, coverVersion, remixVersion, instrumental, interview, review)
        )
        // Interviews and reviews rejected; real songs + instrumental accepted (no penalty for missing language!)
        assertFalse(filtered.any { it.url == interview.url || it.url == review.url })
        assertTrue(filtered.any { it.url == instrumental.url })

        // Deduplication collapses studio duplicate while preserving live, cover, and remix!
        val ranked = HybridRanker.rank(filtered, data, Route.music(), now, mixCreators = false)
        val urls = ranked.map { it.video.url }.toSet()
        assertEquals(1, listOf(realSong.url, duplicateReupload.url).count { it in urls })
        assertTrue("Live version must be preserved", liveVersion.url in urls)
        assertTrue("Cover version must be preserved", coverVersion.url in urls)
        assertTrue("Remix version must be preserved", remixVersion.url in urls)
    }

    @Test fun shortTermRepetitionFatigueRotatesWithoutPermanentSuppression() {
        val favA = track("favA", "Fairuz - Track A (Official Audio)", "Fairuz - Topic", 'A', tenYearsAgo)
        val favB = track("favB", "Umm Kulthum - Track B (Official Audio)", "Umm Kulthum - Topic", 'B', tenYearsAgo)
        // Both equally liked and replayed, except favA was played 5 minutes ago & shown 4 times
        val data = LibraryData(
            liked = listOf(favA, favB),
            signals = listOf(
                ViewSignal(favA.url, 240_000, now - 5 * 60_000L, title = favA.title, authorUrl = favA.authorUrl, short = false, effectiveMs = 240_000, coverageMs = 240_000, replays = 2),
                ViewSignal(favB.url, 240_000, now - 48 * HOUR, title = favB.title, authorUrl = favB.authorUrl, short = false, effectiveMs = 240_000, coverageMs = 240_000, replays = 2),
            ),
            prefs = Preferences(impressions = mapOf(favA.url to 4, favB.url to 0)),
        )
        val ranked = HybridRanker.rank(listOf(favA, favB), data, Route.music(), now)
        assertEquals(2, ranked.size) // favA is NOT suppressed, only gently rotated behind favB
        assertEquals(favB.url, ranked.first().video.url)
    }
}
