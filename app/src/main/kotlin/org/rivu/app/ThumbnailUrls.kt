package org.rivu.app

/** Search and related feeds often contain signed, 168/336-pixel thumbnail variants. */
internal fun sharperYouTubeThumbnail(original: String): String? {
    val uri = runCatching { java.net.URI(original) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host !in setOf("i.ytimg.com", "img.youtube.com")) return null
    val id = Regex("^/(?:vi|vi_webp)/([A-Za-z0-9_-]{11})/[^/]+$").matchEntire(uri.path.orEmpty())?.groupValues?.get(1)
        ?: return null
    val sharper = "https://i.ytimg.com/vi/$id/hq720.jpg"
    return sharper.takeIf { it != original }
}

/** Request a density-appropriate avatar without rewriting unrelated or signed hosts. */
internal fun sharperYouTubeAvatar(original: String, size: Int = 320): String? {
    val uri = runCatching { java.net.URI(original) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host !in setOf("yt3.ggpht.com", "yt3.googleusercontent.com", "lh3.googleusercontent.com")) return null
    val match = Regex("=s(\\d+)(?=[-/?]|$)").find(original) ?: return null
    val current = match.groupValues[1].toIntOrNull() ?: return null
    if (current >= size) return null
    return original.replaceRange(match.range, "=s$size")
}
