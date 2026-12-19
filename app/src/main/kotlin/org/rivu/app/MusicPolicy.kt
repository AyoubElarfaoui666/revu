package org.rivu.app

import java.text.Normalizer
import java.util.Locale

/**
 * Built-in Music policy, credible music evidence classification, recording deduplication
 * (preserving live versions, covers, remixes, and instrumentals), and multi-era seeding.
 *
 * Only DestinationId.MUSIC receives AgePolicy.ALL_ERAS.
 */
internal object MusicPolicy {
    private val strongMusicAuthor = Regex("""(?i)(\s-\sTopic$|vevo$|records\b|music\b|orchestra\b|symphony\b|philharmonic\b|quartet\b|ensemble\b|soundtracks?\b)""")
    private val strongTrackTitle = Regex(
        """(?i)\b(official\s+(music\s+|lyric\s+|audio\s+)?(video|audio)|music\s+video|lyric\s+video|lyrics|visualizer|full\s+album|acoustic\s+(session|version)|live\s+session|tiny\s+desk|unplugged|symphony|concerto|sonata|nocturne|prelude|etude|instrumental|remix|cover\s+by|cover\b|soundtrack|ost\b|lofi|lo-fi|beats|feat\.?|ft\.?)\b|(أغنية|اغنية|كليب|موسيقى|أنشودة|انشودة|موال|طرب|عزف|عود|بيانو|ريمكس|حفلة\s+موسيقية|chanson\s+officielle|clip\s+officiel|musikvideo|offizielles\s+video)"""
    )
    private val nonMusicDisqualifier = Regex(
        """(?i)\b(interview|interviews|album\s+review|song\s+review|music\s+review|track\s+review|review\b|reaction|reacts|reacting|podcast|podcasts|explained|breakdown|analysis|documentary|biography|tutorial|lesson|lessons|course|unboxing|prank|pranks|comedy|standup|gameplay|walkthrough|highlights|news|commentary|tier\s+list|ranking\s+every|iceberg|debate|vlog|q&a|drama|gossip)\b|(مقابلة|رياكشن|ردة\s+فعل|مراجعة|تحليل|شرح|درس|دروس|بودكاست|مقلب|اخبار|أخبار|وثائقي|ملخص)"""
    )
    private val instrumentalRegex = Regex(
        """(?i)\b(instrumental|piano|violin|cello|guitar\s+solo|orchestra|symphony|concerto|sonata|nocturne|prelude|etude|lofi|lo-fi|beats|ambient|soundtrack|ost|score|classical|jazz\s+trio|oud|qanun|flute|saxophone|karaoke|no\s+vocals)\b|(عزف|موسيقى\s+بدون\s+كلمات|بيانو|عود|كمان|موسيقى\s+هادئة)"""
    )
    private val variantLive = Regex("""(?i)\b(live|concert|unplugged|tiny\s+desk|live\s+session|live\s+at|live\s+in|tour)\b|(حفل|مباشر|لايف)""")
    private val variantAcoustic = Regex("""(?i)\b(acoustic)\b""")
    private val variantCover = Regex("""(?i)\b(cover|covered\s+by|rendition)\b|(كوفر)""")
    private val variantRemix = Regex("""(?i)\b(remix|rework|vip\s+mix|club\s+mix|extended\s+mix|bootleg|mashup|sped\s+up|slowed)\b|(ريمكس)""")
    private val variantInstrumental = Regex("""(?i)\b(instrumental|karaoke|piano\s+version)\b|(بدون\s+كلمات)""")

    private val noiseTagRegex = Regex(
        """(?i)[\(\[\{][^)\]\}]*(official|music\s+video|lyric|audio|video|hd|4k|8k|hq|remaster(?:ed)?|explicit|clean|visualizer|mv|m/v|full\s+song|19\d\d|20\d\d)[^)\]\}]*[\)\]\}]"""
    )
    private val bareNoiseWords = Regex(
        """(?i)\b(official|music\s+video|lyric\s+video|lyrics|audio|hd|4k|hq|remastered|remaster|visualizer|full\s+song|clip\s+officiel|video\s+clip|mv)\b"""
    )

    val coldStartChoices = listOf(
        "Arabic Classics",
        "Acoustic & Indie",
        "Classical Piano",
        "Jazz & Soul",
        "Rock Classics",
        "Gnawa & Maghreb",
        "Lo-Fi Instrumental",
        "French Chanson",
    )

    private val coldStartQueryMap = mapOf(
        "Arabic Classics" to "أغنية طرب كلاسيك موسيقى",
        "Acoustic & Indie" to "acoustic indie folk session music",
        "Classical Piano" to "classical piano sonata concerto symphony",
        "Jazz & Soul" to "jazz quartet soul classic live session",
        "Rock Classics" to "classic rock official music video",
        "Gnawa & Maghreb" to "gnawa maalem music chaabi maghreb",
        "Lo-Fi Instrumental" to "instrumental guitar piano jazz beats",
        "French Chanson" to "chanson française classique clip officiel",
    )

    fun isInstrumental(v: Video): Boolean =
        instrumentalRegex.containsMatchIn("${v.title} ${v.details}")

    fun isCredibleMusic(
        v: Video,
        knownMusicIds: Set<String> = emptySet(),
        knownMusicCreators: Set<String> = emptySet(),
    ): Boolean {
        if (v.kind != ItemKind.VIDEO || v.short || v.liveNow) return false
        val text = "${v.title} ${v.details}"
        val hasDisqualifier = nonMusicDisqualifier.containsMatchIn(v.title) ||
            nonMusicDisqualifier.containsMatchIn(v.details.take(180))
        val id = canonicalVideoUrl(v.url)
        val creator = channelId(v.authorUrl) ?: v.creator()
        val hasCategoryMusic = v.details.startsWith("Music ", ignoreCase = true) ||
            v.details.contains("category:music", ignoreCase = true)
        val hasTopicAuthor = v.author.trim().endsWith("- Topic", ignoreCase = true)
        val hasMusicAuthor = strongMusicAuthor.containsMatchIn(v.author)
        val hasStrongTrack = strongTrackTitle.containsMatchIn(v.title)
        val hasArtistDashTrack = v.title.contains(" - ") && v.duration in 45L..1200L

        if (hasDisqualifier) {
            // Even on a music channel, interviews, album reviews, and reactions must not leak into Music.
            return false
        }
        // Very long videos (> 25 min) need explicit album/concert/symphony/live-session proof to avoid podcasts.
        if (v.duration > 1500L) {
            val longMusicOk = Regex("""(?i)\b(full\s+album|concert|symphony|concerto|orchestra|live\s+set|live\s+session|soundtrack|ost|classical|piano|lofi|ambient)\b|(حفل|موسيقى)""")
                .containsMatchIn(text)
            if (!longMusicOk && !hasTopicAuthor && !hasCategoryMusic) return false
        }
        return when {
            id in knownMusicIds -> true
            hasCategoryMusic -> true
            hasTopicAuthor -> true
            hasMusicAuthor && (hasStrongTrack || hasArtistDashTrack || v.duration in 60L..900L || v.duration == 0L) -> true
            hasStrongTrack -> true
            creator in knownMusicCreators && (hasArtistDashTrack || v.duration in 60L..900L) -> true
            else -> false
        }
    }

    /**
     * Canonical recording key for deduplicating near-identical reuploads while preserving
     * intentional live performances, acoustic versions, covers, remixes, and instrumentals.
     */
    fun recordingKey(v: Video): String {
        val raw = "${v.title} ${v.details.take(80)}"
        val creator = channelId(v.authorUrl) ?: v.creator()
        val variant = when {
            variantCover.containsMatchIn(raw) -> "cover:$creator"
            variantRemix.containsMatchIn(raw) -> "remix:$creator"
            variantLive.containsMatchIn(raw) -> "live"
            variantAcoustic.containsMatchIn(raw) -> "acoustic"
            variantInstrumental.containsMatchIn(raw) -> "instrumental"
            else -> "studio"
        }
        var cleaned = Normalizer.normalize(v.title, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        cleaned = noiseTagRegex.replace(cleaned, " ")
        cleaned = bareNoiseWords.replace(cleaned, " ")
        cleaned = cleaned
            .replace(Regex("""[\(\[\{][^)\]\}]*(live|acoustic|cover|remix|instrumental|karaoke|unplugged)[^)\]\}]*[\)\]\}]"""), " ")
            .replace(Regex("""\b(live|acoustic|cover|remix|instrumental|karaoke|unplugged)\b"""), " ")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
        val artistNorm = Normalizer.normalize(v.author, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("""\s*-\s*topic$"""), "")
            .replace(Regex("""vevo$|official$"""), "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
        val base = if (artistNorm.isNotBlank() && !cleaned.contains(artistNorm) && cleaned.split(' ').size <= 4) {
            "$artistNorm $cleaned".trim()
        } else {
            cleaned
        }
        return if (base.length < 3) canonicalVideoUrl(v.url) else "$base|$variant"
    }

    /** Deduplicate near-identical studio reuploads while keeping highest-ranked/authoritative copy. */
    fun dedupeRecordings(
        ranked: List<Ranked>,
        likedIds: Set<String> = emptySet(),
        savedIds: Set<String> = emptySet(),
    ): List<Ranked> {
        fun authority(r: Ranked): Int {
            val id = canonicalVideoUrl(r.video.url)
            var a = 0
            if (id in likedIds) a += 4
            if (id in savedIds) a += 2
            if (r.video.author.endsWith("- Topic", ignoreCase = true) || r.video.author.contains("vevo", true)) a += 2
            return a
        }
        val bestByKey = LinkedHashMap<String, Ranked>(ranked.size)
        for (row in ranked) {
            val key = recordingKey(row.video)
            val prev = bestByKey[key]
            if (prev == null) {
                bestByKey[key] = row
            } else {
                val scoreDelta = row.score - prev.score
                if (scoreDelta > 0.02 || (kotlin.math.abs(scoreDelta) <= 0.02 && authority(row) > authority(prev))) {
                    bestByKey[key] = row
                }
            }
        }
        return bestByKey.values.toList()
    }

    /** Collect local music tracks from liked, saved, playlists, and history BEFORE any recency filter. */
    fun localLibraryTracks(data: LibraryData): List<Video> {
        val playlistTracks = data.playlists.flatMap { pl ->
            val musicPlaylist = pl.name.contains("music", true) || pl.name.contains("song", true) ||
                pl.name.contains("موسيقى", true) || pl.name.contains("أغاني", true) || pl.name.contains("اغاني", true) ||
                pl.name.contains("album", true) || pl.name.contains("playlist", true)
            pl.videos.filter { musicPlaylist && !nonMusicDisqualifier.containsMatchIn(it.title) || isCredibleMusic(it) }
        }
        val likedMusic = data.liked.filter { isCredibleMusic(it) }
        val savedMusic = data.saved.filter { isCredibleMusic(it) }
        val knownArtists = (likedMusic + savedMusic + playlistTracks).mapNotNull {
            channelId(it.authorUrl) ?: it.creator().takeIf(String::isNotBlank)
        }.toSet()
        val historyMusic = data.history.filter { isCredibleMusic(it, knownMusicCreators = knownArtists) }
        return (likedMusic + savedMusic + playlistTracks + historyMusic)
            .distinctBy { canonicalVideoUrl(it.url) }
    }

    fun hasMusicHistory(data: LibraryData): Boolean =
        localLibraryTracks(data).isNotEmpty() ||
            data.prefs.musicSeeds.isNotEmpty()

    /** Multi-era music discovery queries seeded from personal taste or optional cold-start choices. */
    fun discoveryQueries(data: LibraryData, page: Int, now: Long = System.currentTimeMillis()): List<String> {
        val profile = data.profile()
        val tracks = localLibraryTracks(profile)
        val queries = mutableListOf<String>()
        val slot = (now / (3 * HOUR)) + page.toLong()

        // 1. User-selected cold-start / taste choices in Music
        if (profile.prefs.musicSeeds.isNotEmpty()) {
            profile.prefs.musicSeeds.rotateBy(slot).take(2).forEach { seed ->
                queries += coldStartQueryMap[seed] ?: "$seed music"
            }
        }
        // 2. Favorite artists from liked/saved/replayed music
        val artists = tracks.map { it.author.replace(Regex("""(?i)\s*-\s*topic$"""), "").trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (artists.isNotEmpty()) {
            artists.rotateBy(slot).take(2).forEach { artist ->
                queries += "$artist official audio"
            }
        }
        // 3. Similar style from liked/replayed tracks
        val titles = tracks.take(8).mapNotNull { t ->
            val words = Terms.words(t.title).take(4)
            if (words.size >= 2) words.joinToString(" ") + " music" else null
        }.distinct()
        if (titles.isNotEmpty() && queries.size < 3) {
            queries += titles.rotateBy(slot).first()
        }
        // 4. Cold-start diverse multi-era music when no music history or seeds exist (never only today's charts)
        if (queries.isEmpty()) {
            val diverse = coldStartChoices.rotateBy(slot * 2).take(3)
            diverse.forEach { label -> queries += coldStartQueryMap[label] ?: "$label music" }
        }
        return queries.distinct().take(4)
    }

    /**
     * Artist-spaced deterministic mixing for Music.
     * Tie-breaker: higher score -> LOWER recent exposure -> stable canonical ID.
     * NEVER breaks ties by uploadedAt / release year!
     */
    fun mixMusic(
        pool: List<Ranked>,
        exposureById: Map<String, Double>,
        prior: List<Video> = emptyList(),
    ): List<Ranked> {
        val seenIds = prior.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val left = pool.sortedWith(
            compareByDescending<Ranked> { it.score }
                .thenBy { exposureById[canonicalVideoUrl(it.video.url)] ?: 0.0 }
                .thenBy { canonicalVideoUrl(it.video.url) }
        ).filter { seenIds.add(canonicalVideoUrl(it.video.url)) }.toMutableList()
        fun artistKey(v: Video) = channelId(v.authorUrl) ?: v.creator()
        val out = ArrayList<Ranked>(left.size)
        var lastArtist = prior.lastOrNull()?.let(::artistKey)
        while (left.isNotEmpty()) {
            val idx = left.indexOfFirst { artistKey(it.video) != lastArtist }
            if (idx < 0) break
            val picked = left.removeAt(idx)
            lastArtist = artistKey(picked.video)
            out.add(picked)
        }
        return out
    }
}
