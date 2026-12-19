package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class FeedContractTest {
    private val now = 1_800_000_000_000L
    private val home = Route(RouteKind.HOME)
    private val subs = Route(RouteKind.SUBSCRIPTIONS)
    private val music = Route.music()
    private val live = Route(RouteKind.HOME, "live now", "Live")
    private val podcasts = Route(RouteKind.HOME, "podcast full episode", "Podcasts")

    private fun ch(letter: Char) = "https://www.youtube.com/channel/UC" + letter.toString().repeat(22)
    private fun v(
        id: String,
        t: Long = now - HOUR,
        channel: Char = id.first(),
        title: String = id,
        duration: Long = 300,
        language: String = "",
        details: String = "",
        author: String = "Creator $channel",
        liveNow: Boolean = false,
        observed: Long = now,
        uncertainty: Long = 0L,
        uploaded: String = "",
    ) = Video(
        url = "https://youtu.be/" + id.padEnd(11, '_'),
        title = title,
        author = author,
        authorUrl = ch(channel),
        duration = duration,
        uploaded = uploaded,
        uploadedAt = t,
        liveNow = liveNow,
        details = details,
        language = language,
        observed = observed,
        uncertainty = uncertainty,
    )

    private val a = v("A1", now - 1000)
    private val b = v("B1", now - 2000)
    private val data = LibraryData(subscriptions = listOf(a, b).map { Subscription(it.authorUrl, it.title, "") })

    private fun order(vararg pairs: Pair<String, Double>): List<String> =
        mix(pairs.map { (id, score) -> Ranked(v(id), score, "") }).map { it.video.title }

    @Test fun homePinFirstAndMixCreatorsAcrossPages() {
        // Section 12 Table Row 1: A1=.99, A2=.98, B1=.90, C1=.89 -> A1, B1, A2, C1 (and page size 2 matches)
        val pool1 = listOf(
            Ranked(v("A1"), 0.99, ""),
            Ranked(v("A2"), 0.98, ""),
            Ranked(v("B1"), 0.90, ""),
            Ranked(v("C1"), 0.89, ""),
        )
        val full1 = mix(pool1).map { it.video.title }
        assertEquals(listOf("A1", "B1", "A2", "C1"), full1)
        val p1 = mix(pool1).take(2)
        val p2 = mix(pool1, p1.map { it.video }).take(2)
        assertEquals(full1, (p1 + p2).map { it.video.title })

        // Section 12 Table Row 2: A1=.99, B1=.98, B2=.97, C1=.96 -> Page 1: A1, B1; Page 2: C1, B2
        val pool2 = listOf(
            Ranked(v("A1"), 0.99, ""),
            Ranked(v("B1"), 0.98, ""),
            Ranked(v("B2"), 0.97, ""),
            Ranked(v("C1"), 0.96, ""),
        )
        val page1 = mix(pool2).take(2)
        assertEquals(listOf("A1", "B1"), page1.map { it.video.title })
        val page2 = mix(pool2, page1.map { it.video }).take(2)
        assertEquals(listOf("C1", "B2"), page2.map { it.video.title })

        // Keep useful results even when a single creator is all that remains.
        assertEquals(listOf("A1", "A2", "A3"), order("A1" to 0.99, "A2" to 0.98, "A3" to 0.97))

        // Randomized ordering & pagination invariants across multiple page sizes
        val rng = Random(81)
        repeat(100) {
            val pool = List(35) { Ranked(v(('A' + rng.nextInt(6)).toString() + it), rng.nextDouble(), "") }
            val all = mix(pool)
            assertEquals(pool.maxBy { it.score }, all.first())
            all.zipWithNext().forEachIndexed { index, (x, y) ->
                if (x.video.authorUrl == y.video.authorUrl) {
                    assertTrue(all.drop(index + 1).all { it.video.authorUrl == x.video.authorUrl })
                }
            }
            for (n in listOf(1, 2, 3, 5, 11)) {
                val shown = mutableListOf<Ranked>()
                while (true) {
                    val page = mix(pool, shown.map { it.video }).take(n)
                    if (page.isEmpty()) break
                    shown.addAll(page)
                }
                assertEquals(all, shown)
            }
        }
    }

    @Test fun freshnessCutoffsApproximateDatesPremieresAndOfflineStartup() {
        val cutoff = now - 168 * HOUR
        val edge = v("A1", cutoff)
        val threeYearsOld = v("G1", now - 1095L * 24 * HOUR)
        val oneSecPast = v("D1", cutoff - 1000L)
        val unknownDate = v("E1", 0L)
        val future = v("F1", now + 1000L)
        val premiere = v("P1", now - 1000L, uploaded = "Premieres in 2 hours")
        val missingChannel = v("H1", now - 1000L).copy(authorUrl = "")
        val handleOnlyChannel = v("I1", now - 1000L).copy(authorUrl = "https://www.youtube.com/@unverified")
        val duplicateUrl = b.copy(url = canonicalVideoUrl(b.url))

        val pool = listOf(threeYearsOld, edge, b, oneSecPast, unknownDate, future, premiere, missingChannel, handleOnlyChannel, duplicateUrl)
        // Only exact cutoff + fresh B qualify; 3-year-old, 1s beyond cutoff, unknown date, future, premiere, unverified creators, duplicates all excluded
        assertEquals(listOf(edge, b), FeedPolicy(data, home, now).filter(pool))
        // Clock advances by 1 second during caching -> edge expires cleanly!
        assertEquals(listOf(b), FeedPolicy(data, home, now + 1000L).filter(listOf(edge, b)))
        // 24-hour user window rejects 7-day-old edge
        assertTrue(FeedPolicy(data.copy(prefs = Preferences(hours = 24)), home, now).filter(listOf(edge)).isEmpty())
        // 3-day window accepts 2-day-old and rejects 4-day-old
        val twoDays = v("T2", now - 48 * HOUR)
        val fourDays = v("T4", now - 96 * HOUR)
        assertEquals(listOf(twoDays), FeedPolicy(data.copy(prefs = Preferences(hours = 72)), home, now).filter(listOf(twoDays, fourDays)))
        // Relative approximate date uncertainty: "1 day ago" observed 23h ago cannot verify 24h window
        val approx = v("AP1", t = now - 23 * HOUR, uncertainty = 24 * HOUR)
        assertTrue(FeedPolicy(data.copy(prefs = Preferences(hours = 24)), home, now).filter(listOf(approx)).isEmpty())
        assertEquals(listOf(approx), FeedPolicy(data.copy(prefs = Preferences(hours = 72)), home, now).filter(listOf(approx)))
        // Direct search remains accessible regardless of age
        assertEquals(pool, FeedPolicy(data, Route(RouteKind.SEARCH, "ChatGPT"), now).filter(pool))
    }

    @Test fun upNextAndShortsAcceptProviderHandlesButRespectBlocks() {
        val handle = "https://www.youtube.com/@creator"
        val video = v("H1").copy(authorUrl = handle)
        assertTrue(video in FeedPolicy(data, Route.upNext(), now).filter(listOf(video)))
        assertTrue(video.copy(short = true) in FeedPolicy(data, Route(RouteKind.SHORTS), now).filter(listOf(video.copy(short = true))))
        assertTrue(FeedPolicy(data, Route.home(), now).filter(listOf(video)).isEmpty())
        assertTrue(FeedPolicy(data.copy(prefs = Preferences(blocked = setOf(handle))), Route.upNext(), now).filter(listOf(video)).isEmpty())
        assertTrue(FeedPolicy(data, Route.upNext(), now).filter(listOf(video.copy(authorUrl = "https://example.com/@creator"))).isEmpty())
    }

    @Test fun subsHardAllowlistGroupingAcrossPagesAndLateUnsubscribe() {
        val aNewest = v("A1", now - 500)
        val aSecond = v("A2", now - 1000)
        val bUpload = v("B1", now - 2000)
        val nonSubHighScore = v("C1", now - 100)
        val pool = listOf(nonSubHighScore, bUpload, aSecond, aNewest)

        val filtered = FeedPolicy(data, subs, now).filter(pool)
        // C never appears; A1, A2 grouped together then B1
        assertEquals(listOf(aNewest, aSecond, bUpload), filtered)
        val grouped = groups(filtered)
        assertEquals(listOf(2, 1), grouped.map { it.size })
        assertEquals(aNewest, grouped[0].first())

        // Cross-page merge: another upload from A arrives on page 2 with timestamp right after A2
        val aThird = v("A3", now - 1500)
        val merged = groups(FeedPolicy(data, subs, now).filter(filtered + aThird))
        assertEquals(listOf(3, 1), merged.map { it.size })

        // Unsubscribing A removes A even if a late fetch delivers A's videos
        val unsubscribedA = data.copy(subscriptions = data.subscriptions.drop(1))
        assertEquals(listOf(bUpload), FeedPolicy(unsubscribedA, subs, now).filter(pool))

        // No subscriptions -> empty (never inserts non-subscribed recommendations)
        assertTrue(FeedPolicy(LibraryData(), subs, now).filter(pool).isEmpty())

        // Single subscription with multiple uploads -> grouped chronologically for deliberate expansion
        val singleSub = LibraryData(subscriptions = listOf(Subscription(ch('A'), "Channel A", "")))
        val singleGroups = groups(FeedPolicy(singleSub, subs, now).filter(listOf(aNewest, aSecond, aThird, nonSubHighScore)))
        assertEquals(1, singleGroups.size)
        assertEquals(3, singleGroups.first().size)
    }

    @Test fun recommendationMuteDoesNotUnsubscribeOrHideFromSubs() {
        val mutedData = data.copy(prefs = Preferences(muted = setOf(channelId(ch('A'))!!)))
        assertTrue(FeedPolicy(mutedData, home, now).filter(listOf(a)).isEmpty())
        assertEquals(listOf(a), FeedPolicy(mutedData, subs, now).filter(listOf(a)))
        // Global block removes from BOTH Home and Subs
        val blockedData = data.copy(prefs = Preferences(blocked = setOf(ch('A'))))
        assertTrue(FeedPolicy(blockedData, home, now).filter(listOf(a)).isEmpty())
        assertTrue(FeedPolicy(blockedData, subs, now).filter(listOf(a)).isEmpty())
    }

    @Test fun customFeedStrictFiltersUnsupportedConstraintsAndOwnedTabs() {
        val parsed = parseFeedDetailed("German A1 lessons explained in Arabic under 15 minutes")
        val f = parsed.feed.copy(name = "German Arabic", id = "feed-1", origin = "user")
        assertEquals("German A1", f.topic)
        assertEquals("ar", f.language)
        assertEquals(900, f.under)
        assertTrue(parsed.unsupportedNotes.isEmpty())

        val ok = v("A1", title = "German A1 beginner dialogue", language = "ar", duration = 899)
        assertTrue(f.matches(ok))
        // 900s fails strictly-under-900, unknown duration (0) fails, unverified language fails, wrong topic fails
        for (bad in listOf(
            ok.copy(duration = 900),
            ok.copy(duration = 0),
            ok.copy(language = ""),
            ok.copy(language = "de"),
            ok.copy(title = "German football highlights"),
        )) {
            assertFalse("Expected rejection for $bad", f.matches(bad))
        }

        // Unsupported constraints explicitly reported with structured choices (never falsely applied)
        val unsupported = parseFeedDetailed("German A1 over 20 minutes from 2024 without ads")
        assertTrue(unsupported.unsupportedNotes.size >= 3)
        assertTrue(unsupported.suggestedChoices.isNotEmpty())

        // Reserved & duplicate names rejected after case, whitespace, NFKC normalization
        assertFalse(validName("", listOf(f)))
        assertFalse(validName("   ", listOf(f)))
        assertFalse(validName("  hOME ", listOf(f)))
        assertFalse(validName("SUBS", listOf(f)))
        assertFalse(validName("+", listOf(f)))
        assertFalse(validName("german   arabic", listOf(f)))
        assertTrue(validName("Deutsch A1", listOf(f)))

        // Fixed tabs invariant across locale/mode/search changes; unknown-origin legacy feeds stay hidden & recoverable
        val legacyGenerated = UserFeed(id = "old1", name = "Funniest ever", topic = "Funniest ever", origin = "unknown")
        val withLegacy = LibraryData(
            searches = listOf("best", "popular videos"),
            custom = listOf(legacyGenerated, f),
            prefs = Preferences(mode = ModeId.ULTRA),
        )
        assertEquals(listOf("Home", "Subs", "Music", "Live", "Podcasts"), fixedTabs)
        assertEquals(listOf(f), withLegacy.tabs)
        assertEquals(listOf(legacyGenerated), withLegacy.recoverableFeeds)

        // Unsaved/cancelled feed has no matching saved tab in FeedPolicy
        assertTrue(FeedPolicy(data, f.route(), now).filter(listOf(ok)).isEmpty())
        assertEquals(listOf(ok), FeedPolicy(withLegacy, f.route(), now).filter(listOf(ok)))
    }

    @Test fun arabicGermanA1LearningRisesAboveAdvancedAndFootballWhileExplicitSearchStillWorks() {
        val watched1 = v("W1", now - 2 * HOUR, 'A', "تعلم اللغة الألمانية A1 للمبتدئين شرح بالعربية", duration = 600, language = "ar")
        val watched2 = v("W2", now - HOUR, 'B', "German A1 beginner dialogue tutorial explained in Arabic", duration = 540, language = "ar")
        val skippedAdv = v("S1", now - HOUR, 'C', "Advanced German C2 philosophy lecture", duration = 1800, language = "de")
        val profile = LibraryData(
            history = listOf(watched1, watched2, skippedAdv),
            liked = listOf(watched2),
            signals = listOf(
                ViewSignal(watched1.url, 420_000, now - 2 * HOUR, title = watched1.title, authorUrl = watched1.authorUrl, short = false, effectiveMs = 420_000, coverageMs = 420_000),
                ViewSignal(watched2.url, 400_000, now - HOUR, title = watched2.title, authorUrl = watched2.authorUrl, short = false, effectiveMs = 400_000, coverageMs = 400_000),
                ViewSignal(skippedAdv.url, 4_000, now - HOUR, skipped = true, dismissed = true, title = skippedAdv.title, authorUrl = skippedAdv.authorUrl, short = false),
            ),
        )
        val candBeginnerAr = v("N1", now - 30 * 60_000L, 'D', "دروس الألمانية A1 للمبتدئين شرح بالعربية", duration = 500, language = "ar")
        val candAdvancedDe = v("N2", now - 30 * 60_000L, 'E', "Advanced German C2 grammar analysis", duration = 1500, language = "de")
        val candFootball = v("N3", now - 30 * 60_000L, 'F', "German Bundesliga football goals highlights", duration = 480, language = "en")

        val homeOrder = HybridRanker.rank(listOf(candFootball, candAdvancedDe, candBeginnerAr), profile, home, now)
        assertEquals(candBeginnerAr.url, homeOrder.first().video.url)

        // Explicit football search still returns football first!
        val searchOrder = HybridRanker.rank(listOf(candFootball, candBeginnerAr), profile, Route(RouteKind.SEARCH, "football"), now)
        assertEquals(candFootball.url, searchOrder.first().video.url)
    }

    @Test fun seekToEndDoesNotInflateCoverageAndFailedPlaybackIsNotCompleted() {
        val durationSec = 1200L // 20 minutes
        val coverage = Coverage("", durationSec * 1000L)
        // Normal playback for 5 seconds
        assertEquals(5000L, coverage.sample(0, 5000, 5000, 1f))
        // Seek from 5s directly to 20:00 (1,200,000ms) in 200ms wall time -> rejected!
        assertEquals(0L, coverage.sample(5000, 1_200_000, 200, 1f))
        // Overlapping replay at 2x speed over the same [0..5000] does not double-count unique coverage
        assertEquals(2500L, coverage.sample(0, 5000, 2500, 2f))
        assertEquals(5000L, coverage.total)
        assertTrue(coverage.fraction(durationSec) < 0.01)

        // Cap coverage at 100% of duration
        val shortCov = Coverage("", 10_000L)
        shortCov.sample(0, 5000, 5000, 1f)
        shortCov.sample(5000, 10_000, 5000, 1f)
        assertEquals(10_000L, shortCov.total)
        assertEquals(1.0, shortCov.fraction(10L), 1e-6)

        // Completed video (>= 95% coverage) is suppressed on Home; failed playback (0 coverage) is NOT suppressed
        val completedVid = v("V1", duration = 100)
        val failedVid = v("V2", duration = 100)
        val withSignals = data.copy(
            signals = listOf(
                ViewSignal(completedVid.url, 96_000, now - 1000, coverageMs = 96_000),
                ViewSignal(failedVid.url, 0, now - 1000, coverageMs = 0),
            ),
        )
        assertEquals(listOf(failedVid), FeedPolicy(withSignals, home, now).filter(listOf(completedVid, failedVid)))
    }

    @Test fun categoryEvidenceAndLiveRevalidationPreventLeakage() {
        val realMusic = v("M1", title = "Artist Name - Official Music Video", author = "Artist - Topic")
        val fakeMusic = v("M2", title = "Best comedy prank ever", author = "Random Vlogs")
        assertEquals(listOf(realMusic), FeedPolicy(data, music, now).filter(listOf(realMusic, fakeMusic)))

        val realPodcast = v("P1", title = "Science Podcast Episode 42", duration = 2400)
        val shortFakePodcast = v("P2", title = "Podcast clip", duration = 120)
        val unrelatedLong = v("P3", title = "Full football match", duration = 5400)
        assertEquals(listOf(realPodcast), FeedPolicy(data, podcasts, now).filter(listOf(realPodcast, shortFakePodcast, unrelatedLong)))

        val activeLive = v("L1", liveNow = true, duration = -1, observed = now - 30_000L)
        val staleLive = v("L2", liveNow = true, duration = -1, observed = now - 10 * 60_000L)
        val endedVod = v("L3", liveNow = false, duration = 1800, observed = now)
        assertEquals(listOf(activeLive), FeedPolicy(data, live, now).filter(listOf(activeLive, staleLive, endedVod)))
    }

    @Test fun excludedSpokenLanguageIsFilteredOut() {
        val frVid = v("F1", title = "Cours de physique", language = "fr")
        val arVid = v("A1", title = "درس فيزياء", language = "ar")
        val withExcl = data.copy(prefs = Preferences(excludedLanguages = setOf("fr")))
        assertEquals(listOf(arVid), FeedPolicy(withExcl, home, now).filter(listOf(frVid, arVid)))
    }

    @Test fun arabicLocaleNeverMutatesFixedNavigationTabs() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals(listOf("Home", "Subs", "Music", "Live", "Podcasts"), fixedTabs)
        } finally {
            Locale.setDefault(prev)
        }
    }
}
