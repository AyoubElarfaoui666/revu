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

    private val variantTag = Regex("""[\(\[\{][^)\]\}]*(live|acoustic|cover|remix|instrumental|karaoke|unplugged)[^)\]\}]*[\)\]\}]""")
    private val variantWords = Regex("""\b(live|acoustic|cover|remix|instrumental|karaoke|unplugged)\b""")
    private val punctuation = Regex("""[^\p{L}\p{N}]+""")
    private val topicSuffix = Regex("""\s*-\s*topic$""")
    private val artistSuffix = Regex("""vevo$|official$""")
    private val noiseTagRegex = Regex(
        """(?i)[\(\[\{][^)\]\}]*(official|music\s+video|lyric|audio|video|hd|4k|8k|hq|remaster(?:ed)?|explicit|clean|visualizer|mv|m/v|full\s+song|clip\s+officiel|كليب|رسمي|أغنية|اغنية|19\d\d|20\d\d)[^)\]\}]*[\)\]\}]"""
    )
    private val bareNoiseWords = Regex(
        """(?i)\b(official|music\s+video|lyric\s+video|lyrics|audio|hd|4k|hq|remastered|remaster|visualizer|full\s+song|clip\s+officiel|video\s+clip|mv|explicit|clean)\b|(فيديو\s+كليب|كليب\s+رسمي|أغنية\s+رسمية|اغنية\s+رسمية)"""
    )
    private val unofficialDerivativeRegex = Regex(
        """(?i)\b(sped\s*up|slowed(\s*\+?\s*reverb)?|reverb|nightcore|8d\s+audio|16d\s+audio|bass\s+boosted|1\s*hour|10\s*hours?|hour\s+loop|extended\s+loop|karaoke|ringtone|tiktok\s+version|fan\s+made|fan\s+video|mashup|megamix|playlist\s+mix|full\s+playlist|piano\s+tutorial|guitar\s+lesson|cover\s+by)\b|(مسرع|مبطأ|ساعة\s+كاملة|كاريوكي|كوفر)"""
    )
    private val officialTitleProofRegex = Regex(
        """(?i)\b(official\s+(music\s+|lyric\s+|audio\s+)?(video|audio|visualizer)|clip\s+officiel|offizielles\s+video)\b|(كليب\s+رسمي|فيديو\s+كليب\s+رسمي|أغنية\s+رسمية|اغنية\s+رسمية)"""
    )
    private val unofficialHintRegex = Regex(
        """(?i)\b(lyrics?|lyric\s+video|fan\s+channel|reupload|unofficial|compilation|mix\b|mashup|cover\b|remix\b)\b|(كلمات|مترجمة|مترجم)"""
    )

    data class TopSongEntry(
        val video: Video,
        val listenCount: Int,
        val liked: Boolean,
        val officialAuthority: Int,
        val score: Double,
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

    internal fun availableStyles(prefs: Preferences): List<String> {
        val excluded = prefs.excludedLanguages.mapTo(hashSetOf(), ::languageCode)
        return coldStartChoices.filterNot {
            it == "Arabic Classics" && "ar" in excluded || it == "French Chanson" && "fr" in excluded ||
                it == "Gnawa & Maghreb" && ("ar" in excluded || "ary" in excluded)
        }
    }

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
        val hasDisqualifier = v.hasPodcastEvidence() || nonMusicDisqualifier.containsMatchIn(v.title) ||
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
            .replace(variantTag, " ")
            .replace(variantWords, " ")
            .replace(punctuation, " ")
            .trim()
        val artistNorm = Normalizer.normalize(v.author, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(topicSuffix, "")
            .replace(artistSuffix, "")
            .replace(punctuation, " ")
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
        val signals = RecommendationEngine.signalsByVideo(data)
        val historyMusic = data.history.filter {
            val s = signals[canonicalVideoUrl(it.url)]
            s != null && !s.abandoned && !s.dismissed && !s.skipped &&
                s.effectiveMs >= 5_000L && isCredibleMusic(it, knownMusicCreators = knownArtists)
        }
        return (likedMusic + savedMusic + playlistTracks + historyMusic)
            .distinctBy { canonicalVideoUrl(it.url) }
    }

    fun hasMusicHistory(data: LibraryData): Boolean =
        localLibraryTracks(data).isNotEmpty() ||
            data.prefs.musicSeeds.isNotEmpty()

    /** Multi-era music discovery queries seeded from personal taste, top listened songs, or optional cold-start choices. */
    fun discoveryQueries(
        data: LibraryData, page: Int, now: Long = System.currentTimeMillis(), exhausted: Set<String> = emptySet(),
    ): List<String> {
        val profile = data.profile()
        val topSongs = topLikedSongsPlaylist(profile, maxSize = 25).map { it.video }
        val tracks = (topSongs + localLibraryTracks(profile)).distinctBy { canonicalVideoUrl(it.url) }
        val queries = linkedSetOf<String>()
        fun addQuery(raw: String) {
            DiscoveryTopics.sanitizeOutboundPhrase(raw)?.takeUnless { it in exhausted }?.let(queries::add)
        }
        val slot = (now / (3 * HOUR)) + page.toLong()

        val styles = availableStyles(profile.prefs)
        // 1. User-selected cold-start / taste choices in Music
        if (profile.prefs.musicSeeds.isNotEmpty()) {
            for (seed in profile.prefs.musicSeeds.rotateBy(slot)) {
                if (seed in coldStartChoices && seed !in styles) continue
                addQuery(coldStartQueryMap[seed] ?: "$seed music")
                if (queries.size == 2) break
            }
        }
        // 2. Favorite artists from liked/saved/replayed music
        val artists = tracks.map { it.author.replace(Regex("""(?i)\s*-\s*topic$"""), "").trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val artistBudget = queries.size + 2
        for (artist in artists.rotateBy(slot)) {
            addQuery("$artist official audio")
            if (queries.size == artistBudget) break
        }
        // 3. Similar style from liked/replayed tracks
        val titles = tracks.take(8).mapNotNull { t ->
            val words = Terms.words(t.title).take(4)
            if (words.size >= 2) words.joinToString(" ") + " music" else null
        }.distinct()
        if (queries.size < 3) titles.rotateBy(slot).firstOrNull { it !in exhausted }?.let(::addQuery)
        // 4. Cold-start diverse multi-era music when no music history or seeds exist (never only today's charts)
        if (queries.size < 3) {
            val languages = profile.discoveryCodes()
            for (language in languages.rotateBy(slot)) {
                addQuery(discoveryLanguages.getValue(language).songs)
                if (queries.size >= 3) break
            }
            // Regional styles remain selectable worldwide. Do not assign them to every new listener.
            val starters = styles.filter { label ->
                when (label) {
                    "Arabic Classics" -> "ar" in languages || "ary" in languages
                    "Gnawa & Maghreb" -> "ary" in languages || profile.country == "MA"
                    "French Chanson" -> "fr" in languages
                    else -> true
                }
            }
            for (label in starters.rotateBy(slot * 2)) {
                if (queries.size >= 3) break
                addQuery(coldStartQueryMap.getValue(label))
            }
        }
        return queries.take(4)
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
            if (idx < 0) {
                out.addAll(left)
                break
            }
            val picked = left.removeAt(idx)
            lastArtist = artistKey(picked.video)
            out.add(picked)
        }
        return out
    }

    fun effectiveListenCount(signal: ViewSignal?): Int {
        if (signal == null || signal.dismissed || signal.skipped) return 0
        val inferred = when {
            signal.replays > 0 -> 1 + signal.replays
            signal.effectiveMs >= 20_000L || signal.watchedMs >= 20_000L -> 1
            else -> 0
        }
        return maxOf(signal.playCount, inferred)
    }

    fun officialSongAuthority(v: Video): Int {
        val author = v.author.trim()
        val title = v.title.trim()
        var score = 0
        val isTopic = author.endsWith("- Topic", ignoreCase = true)
        val isVevo = author.contains("vevo", ignoreCase = true)
        if (isTopic) score += 10
        if (isVevo) score += 9
        if (officialTitleProofRegex.containsMatchIn(title)) score += 5
        if (!isTopic && !isVevo && Regex("""(?i)\b(official|records|music)\b""").containsMatchIn(author) && !unofficialHintRegex.containsMatchIn(author)) {
            score += 3
        }
        if (v.details.equals("Music", ignoreCase = true) || v.details.startsWith("Music ", ignoreCase = true) || v.details.contains("category:music", ignoreCase = true)) {
            score += 2
        }
        if (!isTopic && !isVevo && unofficialHintRegex.containsMatchIn(title)) score -= 5
        if (!isTopic && !isVevo && unofficialHintRegex.containsMatchIn(author)) score -= 4
        if (!isTopic && !isVevo && unofficialDerivativeRegex.containsMatchIn("$title $author")) score -= 12
        return score
    }

    fun isOfficialSongForTopPlaylist(v: Video, knownMusicIds: Set<String> = emptySet(), knownMusicCreators: Set<String> = emptySet()): Boolean {
        if (v.kind != ItemKind.VIDEO || v.short || v.liveNow) return false
        if (nonMusicDisqualifier.containsMatchIn(v.title) || nonMusicDisqualifier.containsMatchIn(v.details.take(180))) return false
        val author = v.author.trim()
        val isTopicOrVevo = author.endsWith("- Topic", ignoreCase = true) || author.contains("vevo", ignoreCase = true)
        if (!isTopicOrVevo && unofficialDerivativeRegex.containsMatchIn("${v.title} ${v.author}")) return false
        if (!isTopicOrVevo && (variantCover.containsMatchIn(v.title) || variantRemix.containsMatchIn(v.title)) && !officialTitleProofRegex.containsMatchIn(v.title)) {
            return false
        }
        if (v.duration > 900L && !isTopicOrVevo && !Regex("""(?i)\b(symphony|concerto|sonata|classical|orchestra)\b""").containsMatchIn(v.title)) {
            return false
        }
        return isCredibleMusic(v, knownMusicIds, knownMusicCreators)
    }

    /**
     * Song-level canonical key for the Top 25 official songs playlist: collapses ALL duplicate
     * uploads of the same song (Topic audio, Official MV, lyrics reupload, remaster, live copy)
     * into a single unique identity so the playlist NEVER contains duplicate songs.
     */
    fun canonicalSongIdentity(v: Video): String {
        val hasArtistSeparator = v.title.contains(" - ") || v.title.contains(" – ") || v.title.contains(" — ")
        var cleaned = Normalizer.normalize(v.title, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        cleaned = cleaned.replace(Regex("[\u0640\u064B-\u065F\u0670]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
        cleaned = noiseTagRegex.replace(cleaned, " ")
        cleaned = cleaned
            .replace(Regex("""[\(\[\{][^)\]\}]*(feat\.?|ft\.?|live|acoustic|cover|remix|instrumental|karaoke|unplugged|version|edit|sped\s*up|slowed|reverb|nightcore|lyrics?)[^)\]\}]*[\)\]\}]"""), " ")
            .replace(Regex("""\b(feat\.?|ft\.?)\s+[^-\|•/]+"""), " ")
            .replace(bareNoiseWords, " ")
            .replace(Regex("""\b(live|acoustic|cover|remix|instrumental|karaoke|unplugged|version|official|video|audio)\b"""), " ")
            .replace(punctuation, " ")
            .trim()
        val artistNorm = Normalizer.normalize(v.author, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\u0640\u064B-\u065F\u0670]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
            .replace(topicSuffix, "")
            .replace(Regex("""\b(vevo|official|music|records|channel|lyrics|lyric|fan|hits|mix)\b"""), "")
            .replace(punctuation, " ")
            .trim()
        val base = when {
            cleaned.length < 2 -> canonicalVideoUrl(v.url)
            !hasArtistSeparator && artistNorm.length >= 2 && !cleaned.contains(artistNorm) -> "$artistNorm $cleaned".trim()
            else -> cleaned
        }
        return base.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Build the user's dynamic "Your Top Songs" playlist for the Music tab:
     * - Contains ONLY songs the user genuinely likes or listens to (0..maxSize, e.g. 1 song if only 1 is known).
     * - Strictly capped at [maxSize] (default 25).
     * - Strictly NO duplicate songs: collapses multiple uploads of the same song, aggregates listen counts,
     *   and chooses the highest-authority official version (also upgrading from [catalogCandidates] if available).
     * - Ranked in descending order by listen count (most listened first), then explicit like, watch strength,
     *   official authority, and recency.
     */
    fun topLikedSongsPlaylist(
        data: LibraryData,
        catalogCandidates: List<Video> = emptyList(),
        maxSize: Int = 25,
    ): List<TopSongEntry> {
        if (data.prefs.privateMode || maxSize <= 0) return emptyList()
        val p = data.prefs
        val blockedChannelIds = p.blocked.mapNotNull(::channelId).toSet()
        val mutedChannelIds = p.muted.mapNotNull { channelId(it) ?: providerChannelHandle(it) ?: it.takeIf(String::isNotBlank) }.toSet()
        val signalsById = RecommendationEngine.signalsByVideo(data)

        fun isSuppressed(v: Video): Boolean {
            val id = canonicalVideoUrl(v.url)
            val cid = channelId(v.authorUrl)
            val handle = providerChannelHandle(v.authorUrl)
            val sig = signalsById[id]
            return id in p.hidden ||
                v.url in p.blocked ||
                v.creator() in p.blocked ||
                (cid != null && (cid in blockedChannelIds || cid in mutedChannelIds)) ||
                (handle != null && (handle in p.blocked || handle in mutedChannelIds)) ||
                sig?.dismissed == true ||
                sig?.skipped == true
        }

        val likedIds = data.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val savedIds = data.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val playlistIds = data.playlists.flatMap { it.videos }.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val boostedMusicIds = p.boosts.keys.filter { it.startsWith("music:") }.mapTo(hashSetOf()) { it.removePrefix("music:") }

        val knownArtists = (data.liked + data.saved + data.playlists.flatMap { it.videos })
            .filter { isCredibleMusic(it) }
            .mapNotNullTo(hashSetOf()) { channelId(it.authorUrl) ?: it.creator().takeIf(String::isNotBlank) }

        val explicitVideos = (data.liked + data.saved + data.playlists.flatMap { it.videos })
            .distinctBy { canonicalVideoUrl(it.url) }
            .filter { !isSuppressed(it) && isOfficialSongForTopPlaylist(it, emptySet(), knownArtists) }

        val listenedHistoryVideos = data.history
            .distinctBy { canonicalVideoUrl(it.url) }
            .filter { v ->
                if (isSuppressed(v)) return@filter false
                val id = canonicalVideoUrl(v.url)
                if (id in likedIds || id in savedIds || id in playlistIds || id in boostedMusicIds) {
                    return@filter isOfficialSongForTopPlaylist(v, emptySet(), knownArtists)
                }
                val sig = signalsById[id] ?: return@filter false
                if (sig.abandoned || sig.dismissed || sig.skipped) return@filter false
                val listens = effectiveListenCount(sig)
                val meaningful = listens >= 2 ||
                    sig.replays >= 1 ||
                    (v.duration > 0L && sig.coverageMs >= v.duration * 550L) ||
                    sig.effectiveMs >= 60_000L
                meaningful && isOfficialSongForTopPlaylist(v, emptySet(), knownArtists)
            }

        val personalPool = (explicitVideos + listenedHistoryVideos).distinctBy { canonicalVideoUrl(it.url) }
        if (personalPool.isEmpty()) return emptyList()

        // Index optional official catalog uploads by canonical song identity so we can prefer an official upload if available.
        val officialCatalogBySong = HashMap<String, Video>()
        for (cand in catalogCandidates) {
            if (isSuppressed(cand) || !isOfficialSongForTopPlaylist(cand, emptySet(), knownArtists)) continue
            val auth = officialSongAuthority(cand)
            if (auth < 5) continue
            val songKey = canonicalSongIdentity(cand)
            val prev = officialCatalogBySong[songKey]
            if (prev == null || auth > officialSongAuthority(prev)) {
                officialCatalogBySong[songKey] = cand
            }
        }

        val grouped = LinkedHashMap<String, MutableList<Video>>()
        for (track in personalPool) {
            val songKey = canonicalSongIdentity(track)
            grouped.getOrPut(songKey) { mutableListOf() }.add(track)
        }

        data class RankedSong(
            val entry: TopSongEntry,
            val watchStrength: Double,
            val updatedAt: Long,
        )

        val entries = ArrayList<RankedSong>(grouped.size)
        for ((songKey, group) in grouped) {
            var totalListens = 0
            var anyLiked = false
            var anySavedOrPlaylist = false
            var bestWatchStrength = 0.0
            var latestUpdated = 0L

            for (track in group) {
                val id = canonicalVideoUrl(track.url)
                val sig = signalsById[id]
                totalListens += effectiveListenCount(sig)
                if (id in likedIds || id in boostedMusicIds) anyLiked = true
                if (id in savedIds || id in playlistIds) anySavedOrPlaylist = true
                if (sig != null) {
                    val ws = watchValue(sig.effectiveMs, track, sig.coverageMs, sig.replays)
                    if (ws > bestWatchStrength) bestWatchStrength = ws
                    if (sig.updatedAt > latestUpdated) latestUpdated = sig.updatedAt
                }
            }

            // Pick the most official representative (including upgrading to an official catalog upload if one exists!).
            val candidatesForRep = buildList {
                addAll(group)
                officialCatalogBySong[songKey]?.let(::add)
            }
            val representative = candidatesForRep.maxWith(
                compareBy<Video> { officialSongAuthority(it) }
                    .thenBy { canonicalVideoUrl(it.url) in likedIds }
                    .thenBy { it.views },
            )
            val repAuthority = officialSongAuthority(representative)
            val compositeScore = totalListens * 10.0 +
                (if (anyLiked) 4.0 else 0.0) +
                (if (anySavedOrPlaylist) 1.5 else 0.0) +
                bestWatchStrength * 2.0 +
                repAuthority * 0.1

            entries.add(
                RankedSong(
                    entry = TopSongEntry(
                        video = representative,
                        listenCount = totalListens,
                        liked = anyLiked,
                        officialAuthority = repAuthority,
                        score = compositeScore,
                    ),
                    watchStrength = bestWatchStrength,
                    updatedAt = latestUpdated,
                ),
            )
        }

        return entries
            .sortedWith(
                compareByDescending<RankedSong> { it.entry.listenCount }
                    .thenByDescending { it.entry.liked }
                    .thenByDescending { it.watchStrength }
                    .thenByDescending { it.entry.officialAuthority }
                    .thenByDescending { it.updatedAt }
                    .thenBy { canonicalVideoUrl(it.entry.video.url) },
            )
            .take(maxSize)
            .map { it.entry }
    }
}
