package org.rivu.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The first successful check establishes a baseline and never alerts for an old upload. */
internal fun newChannelUploads(previousIds: Set<String>?, previousCheck: Long, videos: List<Video>, now: Long): List<Video> {
    if (previousIds == null || previousCheck <= 0L) return emptyList()
    return videos.asSequence()
        .filter { it.kind == ItemKind.VIDEO && !it.liveNow }
        .filter { canonicalVideoUrl(it.url) !in previousIds }
        // Providers may round relative upload dates. The small overlap avoids
        // missing a new video without treating an old reordered row as new.
        .filter { it.uploadedAt in (previousCheck - 2 * HOUR)..now && it.uploadedAt > 0L }
        .distinctBy { canonicalVideoUrl(it.url) }
        .take(3).toList()
}

internal fun newChannelLiveStreams(notifiedLiveIds: Set<String>, videos: List<Video>, now: Long): List<Video> =
    videos.asSequence()
        .filter { it.isActiveRealTimeLive(now) }
        .filter { canonicalVideoUrl(it.url) !in notifiedLiveIds }
        .distinctBy { canonicalVideoUrl(it.url) }
        .take(2)
        .toList()

internal fun uploadNotificationUrl(video: Video): String {
    val canonical = canonicalVideoUrl(video.url)
    val prefix = "https://www.youtube.com/watch?v="
    return if (video.short && canonical.startsWith(prefix)) "https://www.youtube.com/shorts/${canonical.removePrefix(prefix)}" else canonical
}

internal object UploadNotifications {
    private const val PREFS = "channel_upload_alerts"
    private const val PERIODIC = "rivu.channel_uploads"
    private const val INITIAL = "rivu.channel_uploads_now"
    internal const val CHANNEL = "channel_uploads"
    internal const val LIVE_CHANNEL = "channel_live"
    internal val lock = Mutex()
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
    fun asked(context: Context) = prefs(context).getBoolean("asked", false)
    fun markAsked(context: Context) = prefs(context).edit { putBoolean("asked", true) }
    fun permissionGranted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun setEnabled(context: Context, enabled: Boolean, data: LibraryData) {
        prefs(context).edit {
            putBoolean("enabled", enabled)
            if (!enabled) prefs(context).all.keys.filter { it.startsWith("seen:") || it.startsWith("checked:") || it == "live_notified" }.forEach(::remove)
        }
        schedule(context, data, checkSoon = enabled)
    }

    fun schedule(context: Context, data: LibraryData, checkSoon: Boolean = false) {
        val work = WorkManager.getInstance(context)
        val subscribed = data.subscriptions.mapTo(hashSetOf()) { canonicalChannelUrl(it.url) }
        prefs(context).edit {
            prefs(context).all.keys.filter { key ->
                (key.startsWith("seen:") && key.removePrefix("seen:").substringBefore('|') !in subscribed) ||
                    (key.startsWith("checked:") && key.removePrefix("checked:").substringBefore('|') !in subscribed)
            }.forEach(::remove)
        }
        if (!enabled(context) || !permissionGranted(context) || data.subscriptions.isEmpty() || data.prefs.privateMode) {
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(INITIAL)
            return
        }
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true).build()
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ChannelUploadWorker>(15, TimeUnit.MINUTES).setConstraints(constraints).build())
        if (checkSoon) work.enqueueUniqueWork(INITIAL, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ChannelUploadWorker>().setConstraints(constraints).build())
    }

    internal fun storage(context: Context) = prefs(context)

    /** Alert once for a subscribed channel going live right now (shared between background worker & foreground live tracker). */
    @Synchronized fun notifyIfNewLive(context: Context, subscription: Subscription, liveVideo: Video, data: LibraryData, now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled(context) || !permissionGranted(context) || data.prefs.privateMode) return false
        if (!liveVideo.isFreshBroadcast(now) || RecommendationEngine.suppressedVideo(liveVideo, data.prefs)) return false
        val expected = channelId(subscription.url)
        if (expected != null && channelId(liveVideo.authorUrl)?.let { it != expected } == true) return false
        val subKey = expected ?: canonicalChannelUrl(subscription.url)
        val stillSubscribed = data.subscriptions.any { (channelId(it.url) ?: canonicalChannelUrl(it.url)) == subKey }
        if (!stillSubscribed) return false
        val id = canonicalVideoUrl(liveVideo.url)
        val p = prefs(context)
        val already = p.getStringSet("live_notified", emptySet()).orEmpty()
        if (id in already) return false
        val updated = (already.toList() + id).takeLast(200).toSet()
        p.edit(commit = true) { putStringSet("live_notified", updated) }
        showLiveNotification(context, subscription, liveVideo)
        return true
    }
}

class ChannelUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        UploadNotifications.lock.withLock {
            val context = applicationContext
            if (!UploadNotifications.enabled(context) || !UploadNotifications.permissionGranted(context)) return@withLock Result.success()
            val store = LibraryStore(context)
            store.awaitWrites()
            val data = store.read()
            if (data.prefs.privateMode || data.subscriptions.isEmpty()) return@withLock Result.success()
            val prefs = UploadNotifications.storage(context)
            val subscriptions = data.subscriptions.distinctBy { canonicalChannelUrl(it.url) }
            val start = Math.floorMod(prefs.getInt("cursor", 0), subscriptions.size)
            val batch = (subscriptions.drop(start) + subscriptions.take(start)).take(12)
            val repo = ExtractorRepository(data.country)
            var failures = 0
            val postedIds = hashSetOf<String>()
            try {
                for (subscription in batch) {
                    if (!UploadNotifications.enabled(context) || !UploadNotifications.permissionGranted(context)) break
                    val key = canonicalChannelUrl(subscription.url)
                    val channel = try {
                        repo.first(Route(RouteKind.CHANNEL, key))
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { failures++; continue }
                    val pages = mutableListOf("videos" to channel.state.items)
                    if ("shorts" in channel.state.channelTabs) {
                        val shorts = try { repo.first(Route(RouteKind.CHANNEL, key, filter = "shorts")).state.items }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        if (shorts != null) pages.add("shorts" to shorts)
                    }
                    if ("livestreams" in channel.state.channelTabs) {
                        val liveItems = try { repo.first(Route(RouteKind.CHANNEL, key, filter = "livestreams")).state.items }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        if (liveItems != null) {
                            store.awaitWrites()
                            val latestData = store.read()
                            val notifiedLive = prefs.getStringSet("live_notified", emptySet()).orEmpty()
                            val freshLives = newChannelLiveStreams(notifiedLive, liveItems, System.currentTimeMillis())
                            for (liveVideo in freshLives) {
                                val canonLive = canonicalVideoUrl(liveVideo.url)
                                if (postedIds.add(canonLive)) {
                                    UploadNotifications.notifyIfNewLive(context, subscription, liveVideo, latestData)
                                }
                            }
                        }
                    }
                    for ((format, items) in pages) {
                        val videos = items.filter { it.kind == ItemKind.VIDEO }.take(40)
                        val now = System.currentTimeMillis()
                        val seenKey = "seen:$key|$format"
                        val checkedKey = "checked:$key|$format"
                        val previous = prefs.getStringSet(seenKey, null)?.toSet()
                        val fresh = newChannelUploads(previous, prefs.getLong(checkedKey, 0L), videos, now)
                        // Subscriptions, privacy and permission may change while a channel loads.
                        store.awaitWrites()
                        val latest = store.read()
                        val stillSubscribed = latest.subscriptions.any { canonicalChannelUrl(it.url) == key }
                        if (!stillSubscribed || latest.prefs.privateMode || !UploadNotifications.enabled(context) || !UploadNotifications.permissionGranted(context)) break
                        fresh.forEach { video -> if (postedIds.add(canonicalVideoUrl(video.url))) showUpload(context, subscription, video) }
                        prefs.edit {
                            putStringSet(seenKey, videos.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) })
                            putLong(checkedKey, now)
                        }
                    }
                }
                prefs.edit { putInt("cursor", (start + batch.size) % subscriptions.size) }
            } finally { repo.close() }
            if (failures == batch.size && batch.isNotEmpty()) Result.retry() else Result.success()
        }
    }
}

private val notificationImages = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

private fun notificationThumbnail(url: String): Bitmap? = runCatching {
    val uri = Uri.parse(url)
    val host = uri.host?.lowercase().orEmpty()
    if (uri.scheme != "https" || !(host == "ytimg.com" || host.endsWith(".ytimg.com") || host == "ggpht.com" || host.endsWith(".ggpht.com"))) return null
    notificationImages.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) return null
        val body = response.body ?: return null
        if (body.contentLength() > 2_000_000L) return null
        val bytes = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(16_384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (bytes.size() + count > 2_000_000) return null
                bytes.write(buffer, 0, count)
            }
        }
        BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size(), BitmapFactory.Options().apply { inSampleSize = 2 })
    }
}.getOrNull()

@SuppressLint("MissingPermission")
internal fun showUpload(context: Context, subscription: Subscription, video: Video) {
    if (!UploadNotifications.permissionGranted(context)) return
    val manager = NotificationManagerCompat.from(context)
    manager.createNotificationChannel(NotificationChannel(UploadNotifications.CHANNEL, "Channel uploads", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "New videos from channels you subscribe to"
    })
    val id = canonicalVideoUrl(video.url).hashCode() and Int.MAX_VALUE
    val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
        .setData(Uri.parse(uploadNotificationUrl(video))).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val image = notificationThumbnail(video.thumbnail)
    val builder = NotificationCompat.Builder(context, UploadNotifications.CHANNEL)
        .setSmallIcon(R.drawable.ic_rivu_notification)
        .setColor(android.graphics.Color.rgb(255, 0, 51))
        .setContentTitle(subscription.name.ifBlank { video.author })
        .setContentText(video.title)
        .setContentIntent(open)
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        .addAction(0, "Play", open)
    if (image != null) builder.setLargeIcon(image).setStyle(NotificationCompat.BigPictureStyle().bigPicture(image).bigLargeIcon(null as Bitmap?))
    else builder.setStyle(NotificationCompat.BigTextStyle().bigText(video.title))
    runCatching { manager.notify(id, builder.build()) }
}

@SuppressLint("MissingPermission")
internal fun showLiveNotification(context: Context, subscription: Subscription, video: Video) {
    if (!UploadNotifications.permissionGranted(context)) return
    val manager = NotificationManagerCompat.from(context)
    manager.createNotificationChannel(NotificationChannel(UploadNotifications.LIVE_CHANNEL, "Live channels", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "Real-time alerts when channels you subscribe to go live"
    })
    val id = (canonicalVideoUrl(video.url).hashCode() and Int.MAX_VALUE) xor 0x4C4956
    val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
        .setData(Uri.parse(canonicalVideoUrl(video.url))).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val image = notificationThumbnail(video.thumbnail)
    val channelName = subscription.name.ifBlank { video.author }
    val builder = NotificationCompat.Builder(context, UploadNotifications.LIVE_CHANNEL)
        .setSmallIcon(R.drawable.ic_rivu_notification)
        .setColor(android.graphics.Color.rgb(255, 0, 51))
        .setContentTitle("LIVE · $channelName")
        .setContentText(video.title)
        .setContentIntent(open)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        .addAction(0, "Watch live", open)
    if (image != null) builder.setLargeIcon(image).setStyle(NotificationCompat.BigPictureStyle().bigPicture(image).bigLargeIcon(null as Bitmap?))
    else builder.setStyle(NotificationCompat.BigTextStyle().bigText(video.title))
    runCatching { manager.notify(id, builder.build()) }
}
