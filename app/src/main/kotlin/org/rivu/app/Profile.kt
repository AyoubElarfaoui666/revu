package org.rivu.app

import org.json.JSONArray
import org.json.JSONObject

/** Positive library actions are opt-in by ID after migration. Reset leaves the library intact. */
data class Preferences(
    val enabled: Boolean = true,
    val ai: Boolean = false,
    val wifi: Boolean = true,
    val paused: Boolean = false,
    val privateMode: Boolean = false,
    val discovery: Int = 10,
    val topics: List<String> = emptyList(),
    val musicSeeds: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val excludedLanguages: Set<String> = emptySet(),
    val blocked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val boosts: Map<String, String> = emptyMap(),
    val impressions: Map<String, Int> = emptyMap(),
    val actions: Set<String>? = null,
    val queries: List<String>? = null,
    val onboarded: Boolean = false,
    val mode: ModeId = ModeId.AI,
    val hours: Int = 168,
    val muted: Set<String> = emptySet(),
    val profileVersion: Long = 0L,
) {
    val learning get() = enabled && !paused && !privateMode
    fun encode() = JSONObject()
        .put("enabled", enabled)
        .put("ai", ai)
        .put("wifi", wifi)
        .put("paused", paused)
        .put("private", privateMode)
        .put("discovery", discovery)
        .put("topics", JSONArray(topics))
        .put("musicSeeds", JSONArray(musicSeeds))
        .put("languages", JSONArray(languages))
        .put("excludedLanguages", JSONArray(excludedLanguages))
        .put("blocked", JSONArray(blocked))
        .put("hidden", JSONArray(hidden))
        .put("boosts", JSONObject(boosts))
        .put("impressions", JSONObject(impressions))
        .put("actions", actions?.let { JSONArray(it) })
        .put("queries", queries?.let { JSONArray(it) })
        .put("onboarded", onboarded)
        .put("mode", mode.name)
        .put("hours", hours)
        .put("muted", JSONArray(muted))
        .put("profileVersion", profileVersion)

    companion object {
        fun read(o: JSONObject): Preferences {
            fun list(key: String) = o.optJSONArray(key)?.let { a -> List(a.length()) { a.optString(it) }.filter(String::isNotBlank) }
            fun map(key: String) = o.optJSONObject(key)?.let { a -> a.keys().asSequence().associateWith { a.optString(it) } }.orEmpty()
            return Preferences(
                enabled = o.optBoolean("enabled", true),
                ai = o.optBoolean("ai"),
                wifi = o.optBoolean("wifi", true),
                paused = o.optBoolean("paused"),
                privateMode = o.optBoolean("private"),
                discovery = o.optInt("discovery", 10).coerceIn(0, 40),
                topics = list("topics").orEmpty(),
                musicSeeds = list("musicSeeds").orEmpty(),
                languages = list("languages").orEmpty(),
                excludedLanguages = list("excludedLanguages").orEmpty().toSet(),
                blocked = list("blocked").orEmpty().toSet(),
                hidden = list("hidden").orEmpty().toSet(),
                boosts = map("boosts"),
                impressions = map("impressions").mapValues { it.value.toIntOrNull() ?: 0 },
                actions = list("actions")?.toSet(),
                queries = list("queries"),
                onboarded = o.optBoolean("onboarded"),
                mode = ModeId.entries.find { it.name == o.optString("mode") } ?: ModeId.AI,
                hours = o.optInt("hours").takeIf { it in listOf(24, 72, 168) } ?: 168,
                muted = list("muted").orEmpty().toSet(),
                profileVersion = o.optLong("profileVersion", 0L),
            )
        }
    }
}

fun LibraryData.actionIds() = (
    liked.take(200).map { "L" + canonicalVideoUrl(it.url) } +
        saved.take(200).map { "S" + canonicalVideoUrl(it.url) } +
        subscriptions.take(500).map { "C" + canonicalChannelUrl(it.url) } +
        playlists.asSequence().flatMap { it.videos.asSequence() }.map { "P" + canonicalVideoUrl(it.url) }.distinct().take(500).toList()
    ).toSet()

fun LibraryData.profile(): LibraryData {
    val p = prefs
    if (!p.enabled || p.privateMode) return LibraryData(
        country = country,
        prefs = Preferences(
            enabled = false,
            blocked = p.blocked,
            hidden = p.hidden,
            muted = p.muted,
            languages = p.languages,
            excludedLanguages = p.excludedLanguages,
            privateMode = p.privateMode,
            mode = p.mode,
            hours = p.hours,
            profileVersion = p.profileVersion,
        ),
    )
    fun allowed(key: String, legacyKey: String = key) =
        p.actions == null || key in p.actions || legacyKey in p.actions
    val watched = RecommendationEngine.signalsByVideo(this)
    fun positive(v: Video): Boolean {
        val signal = watched[canonicalVideoUrl(v.url)]
        return signal?.dismissed != true && signal?.skipped != true && !RecommendationEngine.suppressedVideo(v, p)
    }
    return copy(
        liked = liked.take(200).filter { positive(it) && allowed("L" + canonicalVideoUrl(it.url), "L" + it.url) },
        saved = saved.take(200).filter { positive(it) && allowed("S" + canonicalVideoUrl(it.url), "S" + it.url) },
        subscriptions = subscriptions.filter { sub ->
            val canon = canonicalChannelUrl(sub.url)
            allowed("C$canon", "C${sub.url}") && !RecommendationEngine.suppressedChannel(sub.url, p)
        },
        playlists = playlists.mapNotNull { playlist ->
            val tracks = playlist.videos.filter { allowed("P" + canonicalVideoUrl(it.url)) && positive(it) }
            if (tracks.isEmpty()) null else playlist.copy(videos = tracks)
        },
        history = history.filter { canonicalVideoUrl(it.url) in watched && positive(it) },
        signals = watched.values.filter { s ->
            s.dismissed || s.skipped || (canonicalVideoUrl(s.url) !in p.hidden &&
                !RecommendationEngine.suppressedChannel(s.authorUrl, p))
        },
        searches = p.queries ?: searches,
    )
}
