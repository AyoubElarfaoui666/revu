package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class HybridTest {
    @Test fun multilingual() {
        assertEquals(listOf("المانيا","كبير","café","lernen"),Terms.words("أَلْمَانِيَا، كبيييير! Café UND LERNEN"))
        val m=TfIdf(listOf(listOf("a","b"),listOf("a")))
        val v=m.vector(listOf("a","b"))
        assertTrue(v.getValue("b")>v.getValue("a"))
        assertEquals(1.0,cosine(v,v),1e-6)
        assertEquals(.5,decay(86400000,1.0),1e-6)
        val c=Clusters()
        c.add(v,1.0); c.add(v,.4); c.add(m.vector(listOf("z")),1.0)
        assertEquals(2,c.size)
        assertTrue(watchValue(10000,Video("a","",duration=10,short=true))>watchValue(10000,Video("b","",duration=500)))
    }
    @Test fun privacyAndRules() {
        val a=Video("a","Learn German",authorUrl="c")
        val b=Video("b","Learn coding",authorUrl="d")
        val l=LibraryData(liked=listOf(a),searches=listOf("test"),prefs=Preferences(privateMode=true,blocked=setOf("c")))
        assertTrue(l.profile().liked.isEmpty() && l.profile().searches.isEmpty())
        assertEquals(listOf(b),RecommendationEngine.rank(listOf(a,b,b),l.profile(),false))
        assertEquals(l.copy(prefs=Preferences()).profile().liked,l.copy(prefs=Preferences(ai=true)).profile().liked)
        assertTrue(l.copy(prefs=Preferences(actions=emptySet())).profile().liked.isEmpty())
        assertFalse(Preferences(paused=true).learning)
    }
    @Test fun accidentalViewDoesNotSeedAndTimeIsNotDoubleCounted() {
        val v=Video("seed","History of astronomy",duration=600)
        val click=recordWatchSignal(v,null,600,600,false,1000)
        val data=LibraryData(history=listOf(v),signals=listOf(click))
        assertTrue(RecommendationEngine.seeds(data,false,1000).isEmpty())
        val next=recordWatchSignal(v,click,9000,9600,false,10000)
        assertEquals(9600L,next.watchedMs)
        assertFalse(next.skipped)
        assertEquals(v,RecommendationEngine.seeds(data.copy(signals=listOf(next)),false,10000).single())
    }
    @Test fun intentAndLanguageBeatUnrelatedAffinity() {
        val preferred=Video("a","Kotlin course",language="de")
        val other=Video("b","Football",language="fr")
        val data=LibraryData(prefs=Preferences(topics=listOf("Football"),languages=listOf("de")))
        assertEquals(preferred,HybridRanker.rank(listOf(other,preferred),data,Route(RouteKind.HOME)).first().video)
        val search=Route(RouteKind.SEARCH,"Kotlin")
        assertEquals(preferred,HybridRanker.rank(listOf(preferred,other),data.copy(prefs=data.prefs.copy(languages=emptyList())),search).first().video)
        val removed=LibraryData(prefs=Preferences(hidden=setOf("a")))
        assertEquals(other,HybridRanker.rank(listOf(preferred,other),removed,search).single().video)
    }
    @Test fun profiles() {
        val topics=listOf("German","Kotlin","football","العربية","cuisine")
        val pool=List(100){Video("id$it","${topics[it%5]} lesson $it",authorUrl="channel${it%17}")}
        val now=1800000000000L
        val old=Video("old","Kotlin",duration=100)
        val recent=Video("new","football",duration=100)
        val cases=listOf(listOf(0),listOf(1),listOf(2),listOf(0,3),listOf(1,2,4),emptyList(),listOf(2))
        cases.forEachIndexed { i,labels ->
            val data=if(i==6) LibraryData(history=listOf(old,recent),signals=listOf(ViewSignal("old",90000,now-180*86400000L),ViewSignal("new",90000,now)))
                else LibraryData(prefs=Preferences(topics=labels.map{topics[it]}))
            val rows=HybridRanker.rank(pool,data,Route(RouteKind.HOME),now)
            val top=rows.take(10)
            assertEquals(100,rows.distinctBy{it.video.url}.size)
            val hits=top.map{topics.indexOf(it.video.title.substringBefore(" ")) in labels}
            val dcg=hits.indices.sumOf{if(hits[it]) 1/kotlin.math.log2(2.0+it) else .0}
            if(labels.isNotEmpty()) assertTrue(hits.count{it}>=7)
            println("profile=$i hits=${hits.count{it}} total=${labels.size*20} ndcg=${dcg/4.543559338} creators=${top.distinctBy{it.video.authorUrl}.size} topics=${top.distinctBy{it.video.title.substringBefore(" ")}.size}")
        }
        val times=List(40){
            val start=System.nanoTime()
            HybridRanker.rank(pool,LibraryData(prefs=Preferences(topics=topics)),Route(RouteKind.HOME),now)
            (System.nanoTime()-start)/1e6
        }.drop(10).sorted()
        println("JVM Lite ms median=${times[15]} p95=${times[28]}")
    }

    @Test fun arabicSpeakerLearningGermanBeatsSpanishAndFrenchDistractors() {
        val profile = LibraryData(prefs = Preferences(topics = listOf("Learn German for Beginners"), languages = listOf("ar", "de", "en")))
        val arabicGerman = Video("ar-de", "تعلم اللغة الألمانية للمبتدئين من الصفر", authorUrl = "c1")
        val darijaGerman = Video("da-de", "كيفاش نتعلم الألمانية بسهولة", authorUrl = "c2")
        val germanA1 = Video("de-a1", "Deutsch lernen A1 für Anfänger", authorUrl = "c3")
        val arabicSpanish = Video("ar-es", "تعلم اللغة الإسبانية للمبتدئين", authorUrl = "c4")
        val englishSpanish = Video("en-es", "Learn Spanish for Beginners", authorUrl = "c5")
        val englishFrench = Video("en-fr", "Learn French for Beginners", authorUrl = "c6")
        val distractors = List(8) { Video("d$it", "Daily vlog episode $it", authorUrl = "v$it") }
        val pool = listOf(englishSpanish, englishFrench, arabicSpanish) + distractors + listOf(germanA1, darijaGerman, arabicGerman)
        val ranked = HybridRanker.rank(pool, profile, Route(RouteKind.HOME))
        val top3Ids = ranked.take(3).map { it.video.url }.toSet()
        assertEquals(setOf("ar-de", "da-de", "de-a1"), top3Ids)
        assertTrue(ranked.first().reason.contains("language", ignoreCase = true))
    }

    @Test fun mixedInterestsResistSingleAccidentalClickAndShiftWithSustainedStudy() {
        val now = 1_800_000_000_000L
        val day = 86_400_000L
        val established = listOf(
            Video("k1", "Kotlin coroutines deep dive", authorUrl = "dev1", duration = 900),
            Video("f1", "Champions League football tactics", authorUrl = "sport1", duration = 600),
            Video("c1", "Moroccan tagine cooking recipe", authorUrl = "cook1", duration = 700),
        )
        val accidental = Video("acc", "Celebrity gossip drama", authorUrl = "gossip", duration = 600)
        val baseSignals = established.map { ViewSignal(it.url, 400_000, now - 2 * day, title = it.title, authorUrl = it.authorUrl, short = false, effectiveMs = 400_000) } +
            ViewSignal(accidental.url, 1_200, now, title = accidental.title, authorUrl = accidental.authorUrl, short = false, effectiveMs = 1_200)
        val library = LibraryData(history = established + accidental, signals = baseSignals)
        val candidates = listOf(
            Video("cand-gossip", "More celebrity gossip drama today", authorUrl = "gossip2"),
            Video("cand-kotlin", "Kotlin flow and coroutines patterns", authorUrl = "dev2"),
            Video("cand-football", "Football pressing tactics breakdown", authorUrl = "sport2"),
            Video("cand-cooking", "Traditional tagine cooking guide", authorUrl = "cook2"),
        )
        val afterClick = HybridRanker.rank(candidates, library, Route(RouteKind.HOME), now)
        assertNotEquals("cand-gossip", afterClick.first().video.url)
        assertEquals("cand-gossip", afterClick.last().video.url)

        val studyVideos = listOf(
            Video("g1", "Deutsch lernen A1 grammar", authorUrl = "lang1", duration = 600),
            Video("g2", "Learn German dialogue A1", authorUrl = "lang2", duration = 600),
        )
        val shiftedSignals = baseSignals.map { it.copy(updatedAt = now - 60 * day) } +
            studyVideos.map { ViewSignal(it.url, 500_000, now - 1_000, title = it.title, authorUrl = it.authorUrl, short = false, effectiveMs = 500_000) }
        val shifted = library.copy(history = studyVideos + established, signals = shiftedSignals)
        val shiftedPool = candidates + Video("cand-german", "Deutsch lernen A1 conversation", authorUrl = "lang3")
        val afterShift = HybridRanker.rank(shiftedPool, shifted, Route(RouteKind.HOME), now)
        assertEquals("cand-german", afterShift.first().video.url)
    }

    @Test fun homeDiscoveryPlanCombinesTopicsChannelsAndSeedsAndRespectsPrivacy() {
        val now = 1_800_000_000_000L
        val seed = Video("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "AI video tools overview", authorUrl = "https://www.youtube.com/@seed", duration = 600)
        val library = LibraryData(
            history = listOf(seed),
            liked = listOf(seed),
            subscriptions = listOf(Subscription("https://www.youtube.com/@sub1", "Sub 1", "")),
            signals = listOf(ViewSignal(seed.url, 240_000, now, title = seed.title, authorUrl = seed.authorUrl, short = false)),
            prefs = Preferences(topics = listOf("Programming", "Ai news", "manhua", "German"), languages = listOf("ar", "en")),
        )
        val page0 = RecommendationEngine.homeDiscoveryPlan(library, page = 0, now = now)
        val page1 = RecommendationEngine.homeDiscoveryPlan(library, page = 1, now = now)
        assertTrue(page0.any { it is RecommendationEngine.HomeSource.Search })
        assertTrue(page0.any { it is RecommendationEngine.HomeSource.Channel })
        assertTrue(page0.any { it is RecommendationEngine.HomeSource.Related })
        assertNotEquals(page0, page1)
        assertTrue(RecommendationEngine.homeDiscoveryPlan(library.copy(prefs = library.prefs.copy(privateMode = true)), page = 0, now = now).isEmpty())
    }

    @Test fun seamAwareTailRankingAvoidsCreatorRepeatAcrossAppendedPages() {
        val prior = listOf(
            Video("p1", "Tech review 1", authorUrl = "creatorA"),
            Video("p2", "Tech review 2", authorUrl = "creatorA"),
        )
        val nextBatch = listOf(
            Video("n1", "Tech review 3", authorUrl = "creatorA"),
            Video("n2", "Tech review 4", authorUrl = "creatorB"),
            Video("n3", "Tech review 5", authorUrl = "creatorC"),
            Video("n4", "Tech review 6", authorUrl = "creatorD"),
        )
        val ranked = HybridRanker.rank(nextBatch, LibraryData(), Route(RouteKind.HOME), priorTail = prior)
        assertEquals(4, ranked.size)
        assertNotEquals("creatorA", ranked.first().video.authorUrl)
    }

    @Test fun shortTopicDisambiguationPreventsHorrorFalseMatches() {
        assertEquals("IT information technology", DiscoveryTopics.expand("IT"))
        assertEquals("IT information technology in English", DiscoveryTopics.query("it", "en"))
        val library = LibraryData(prefs = Preferences(topics = listOf("IT"), languages = listOf("en")))
        val plan = RecommendationEngine.homeDiscoveryPlan(library, page = 0, now = 1_800_000_000_000L)
        val search = plan.filterIsInstance<RecommendationEngine.HomeSource.Search>().first()
        assertTrue(search.query.contains("information technology", ignoreCase = true))
        val candidates = listOf(
            Video("horror", "360 | It", author = "HorrorTV", authorUrl = "c1"),
            Video("tech", "Information Technology Career Roadmap for IT Beginners", author = "TechWorld", authorUrl = "c2"),
        )
        val ranked = HybridRanker.rank(candidates, library, Route(RouteKind.HOME))
        assertEquals("tech", ranked.first().video.url)
    }

    @Test fun customFeedRanksByTopicNotTabNameAndLiveBoostsFollowedChannels() {
        val now = 1_800_000_000_000L
        val custom = UserFeed(id = "study-1", name = "My Tab", topic = "Kotlin", origin = "user")
        val lib = LibraryData(
            subscriptions = listOf(Subscription("https://www.youtube.com/channel/UC" + "A".repeat(22), "Fav Live", "")),
            custom = listOf(custom),
        )
        val kotlinVid = Video("https://www.youtube.com/watch?v=kotlin00001", "Kotlin coroutines deep dive", authorUrl = "https://www.youtube.com/channel/UC" + "K".repeat(22), uploadedAt = now - 2 * HOUR)
        val tabNameVid = Video("https://www.youtube.com/watch?v=mytab000002", "My Tab unboxing review", authorUrl = "https://www.youtube.com/channel/UC" + "M".repeat(22), uploadedAt = now - 2 * HOUR)
        val rankedCustom = HybridRanker.rank(listOf(tabNameVid, kotlinVid), lib, custom.route(), now)
        assertEquals(kotlinVid.url, rankedCustom.first().video.url)

        val followedLive = Video("https://www.youtube.com/watch?v=live0000001", "Live Q&A stream", author = "Fav Live", authorUrl = "https://www.youtube.com/channel/UC" + "A".repeat(22), duration = -1, views = 500, liveNow = true, observed = now)
        val randomLive = Video("https://www.youtube.com/watch?v=live0000002", "Random live stream", author = "Other", authorUrl = "https://www.youtube.com/channel/UC" + "B".repeat(22), duration = -1, views = 5000, liveNow = true, observed = now)
        val rankedLive = HybridRanker.rank(listOf(randomLive, followedLive), lib, Route.live(), now)
        assertEquals(followedLive.url, rankedLive.first().video.url)
        assertTrue(rankedLive.first().reason.contains("Live now", ignoreCase = true))
    }

    @Test fun prioritizedSubscriptionsPutsEngagedChannelsInInitialBatch() {
        val now = 1_800_000_000_000L
        val subs = List(24) { i ->
            Subscription("https://www.youtube.com/channel/UC" + ('A' + i).toString().repeat(22), "Channel $i", "")
        }
        val fav = subs[20]
        val lib = LibraryData(
            subscriptions = subs,
            signals = listOf(ViewSignal("https://www.youtube.com/watch?v=fav00000001", 300_000, now - HOUR, authorUrl = fav.url, effectiveMs = 300_000)),
        )
        val prioritized = RecommendationEngine.prioritizedSubscriptions(lib, now)
        assertEquals(fav.url, prioritized.first().url)
        assertEquals(24, prioritized.size)
    }
}
