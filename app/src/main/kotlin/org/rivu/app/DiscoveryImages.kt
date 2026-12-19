package org.rivu.app

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Only this directory is subject to the discovery image budget. Enforces byte and decoded-dimension caps. */
internal class DiscoveryImages(context: Context) {
    companion object {
        const val MAX_IMAGE_BYTES = 400_000L
        const val MAX_DIMENSION_PX = 2560
    }

    private val root = File(context.cacheDir, "smart-images")
    private val sha256 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
    private val empty = java.util.concurrent.atomic.AtomicBoolean(false)
    val isEmpty: Boolean get() = empty.get()

    fun refreshEmptyState() {
        val list = root.list()
        empty.set(list == null || list.isEmpty())
    }

    private fun file(url: String): File {
        val digest = sha256.get()!!
        digest.reset()
        return File(root, digest.digest(url.toByteArray()).hex())
    }

    fun cached(url: String): File? {
        if (url.isBlank() || empty.get()) return null
        if (!root.isDirectory) { empty.set(true); return null }
        val f = file(url)
        if (!f.isFile || System.currentTimeMillis() - f.lastModified() > 7 * 24 * HOUR) return null
        f.setLastModified(System.currentTimeMillis())
        return f
    }

    fun clear() {
        root.deleteRecursively()
        empty.set(true)
    }

    fun prune(limit: Long): Long {
        var used = 0L
        var kept = 0
        val now = System.currentTimeMillis()
        root.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach { f ->
            val size = f.length()
            if (f.name.endsWith(".tmp") || now - f.lastModified() > 7 * 24 * HOUR || used + size > limit) f.delete()
            else { used += size; kept++ }
        }
        empty.set(kept == 0)
        return used
    }

    private fun withinDimensionLimit(payload: ByteArray): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(payload, 0, payload.size, opts)
        return opts.outWidth in 1..MAX_DIMENSION_PX && opts.outHeight in 1..MAX_DIMENSION_PX
    }

    suspend fun warm(http: OkHttpClient, items: List<Video>, valid: () -> Boolean) {
        for (video in items.take(30)) {
            currentCoroutineContext().ensureActive()
            if (!valid()) break
            val url = video.thumbnail.toHttpUrlOrNull() ?: continue
            if (!url.isHttps || !url.host.endsWith(".ytimg.com") || cached(video.thumbnail) != null) continue
            val dest = file(video.thumbnail)
            val temp = File(root, dest.name + ".tmp")
            root.mkdirs()
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    val body = response.body ?: return@use
                    val advertised = body.contentLength()
                    if (!response.isSuccessful || body.contentType()?.type != "image" || advertised > MAX_IMAGE_BYTES) return@use
                    val source = body.source()
                    // Bounded streaming even when Content-Length is unknown (-1).
                    if (source.request(MAX_IMAGE_BYTES + 1)) return@use
                    val payload = source.readByteArray()
                    if (payload.isNotEmpty() && payload.size <= MAX_IMAGE_BYTES && withinDimensionLimit(payload) && valid()) {
                        temp.writeBytes(payload)
                        if (valid() && temp.renameTo(dest)) empty.set(false)
                        if (!valid()) dest.delete()
                    }
                }
            } catch (_: java.io.IOException) {
                break
            } finally {
                temp.delete()
            }
        }
    }
}
