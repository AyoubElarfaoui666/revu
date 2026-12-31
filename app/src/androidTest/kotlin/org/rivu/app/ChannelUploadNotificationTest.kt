package org.rivu.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChannelUploadNotificationTest {
    @Test fun uploadAlertUsesRivuIconAndOpensTheVideo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        assumeTrue(UploadNotifications.permissionGranted(context))
        val video = Video("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "A new video", author = "Example creator")
        val manager = context.getSystemService(NotificationManager::class.java)
        val id = canonicalVideoUrl(video.url).hashCode() and Int.MAX_VALUE
        try {
            showUpload(context, Subscription("https://www.youtube.com/channel/UC${"A".repeat(22)}", "Example creator", ""), video)
            var alert: Notification? = null
            val deadline = android.os.SystemClock.elapsedRealtime() + 3_000L
            while (alert == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                alert = manager.activeNotifications.firstOrNull { it.id == id }?.notification
                if (alert == null) Thread.sleep(50)
            }
            assertNotNull("An upload notification should be posted", alert)
            assertEquals(R.drawable.ic_rivu_notification, alert!!.smallIcon.resId)
            assertEquals("Example creator", alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertEquals("A new video", alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertNotNull(alert.contentIntent)
        } finally { manager.cancel(id) }
    }

    @Test fun liveAlertUsesRivuIconLivePrefixAndOpensTheStream() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        assumeTrue(UploadNotifications.permissionGranted(context))
        val liveVideo = Video(
            url = "https://www.youtube.com/watch?v=liveNotif01",
            title = "Live Q&A Session",
            author = "Example creator",
            duration = -1,
            liveNow = true,
            observed = System.currentTimeMillis(),
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        val id = (canonicalVideoUrl(liveVideo.url).hashCode() and Int.MAX_VALUE) xor 0x4C4956
        try {
            showLiveNotification(context, Subscription("https://www.youtube.com/channel/UC${"L".repeat(22)}", "Example creator", ""), liveVideo)
            var alert: Notification? = null
            val deadline = android.os.SystemClock.elapsedRealtime() + 3_000L
            while (alert == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                alert = manager.activeNotifications.firstOrNull { it.id == id }?.notification
                if (alert == null) Thread.sleep(50)
            }
            assertNotNull("A live notification should be posted", alert)
            assertEquals(R.drawable.ic_rivu_notification, alert!!.smallIcon.resId)
            assertEquals("LIVE · Example creator", alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertEquals("Live Q&A Session", alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertNotNull(alert.contentIntent)
        } finally { manager.cancel(id) }
    }
}
