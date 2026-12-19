@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.C
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in because it needs a live YouTube connection and public subtitle URLs. */
class LiveCaptionTest {
    @Test fun liveVideoExposesSelectedCaptionCues() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveCaptions") == "true")
        fun <T> onMain(block: () -> T): T {
            var result: Result<T>? = null
            instrumentation.runOnMainSync { result = runCatching(block) }
            return result!!.getOrThrow()
        }
        fun await(timeout: Long, condition: () -> Boolean): Boolean {
            val deadline = android.os.SystemClock.elapsedRealtime() + timeout
            while (!onMain(condition) && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(200)
            return onMain(condition)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            assertTrue("Library should initialize", await(15_000) { model.libraryReady })
            scenario.onActivity { model.openVideo(Video("https://www.youtube.com/watch?v=UF8uR6Z6KLc", "Caption check")) }
            assertTrue("The public video should prepare", await(90_000) {
                model.streamInfo != null && PlaybackService.player.value?.currentTracks?.isTypeSupported(C.TRACK_TYPE_TEXT) == true
            })
            val info = onMain { model.streamInfo!! }
            println("CAPTION_INFO tracks=${info.subtitles.size}, languages=${info.subtitles.take(8).map { it.languageTag }}")
            val player = onMain { PlaybackService.player.value!! }
            onMain {
                println("CAPTION_GROUPS " + player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.take(8).map { group ->
                    "${group.getTrackFormat(0).language}:${group.getTrackFormat(0).sampleMimeType}:${group.isSupported}:${group.isSelected}"
                })
                assertTrue("A subtitle track should be selectable", setCaptionsEnabled(player, true))
                player.seekTo(80_000)
                player.play()
            }
            assertTrue("The subtitle track should become selected", await(15_000) { player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) })
            val rendered = await(25_000) { player.currentCues.cues.isNotEmpty() }
            if (!rendered) {
                val candidate = info.subtitles.firstOrNull { it.isUrl && it.languageTag?.startsWith("en") == true }
                if (candidate != null) runCatching {
                    val connection = java.net.URL(candidate.content).openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 8_000; connection.readTimeout = 8_000
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0")
                    connection.setRequestProperty("Referer", "https://www.youtube.com/")
                    val code = connection.responseCode
                    val bytes = (if (code in 200..299) connection.inputStream else connection.errorStream)?.use { it.readNBytes(64).size } ?: 0
                    println("CAPTION_HTTP code=$code firstBytes=$bytes type=${connection.contentType}")
                    connection.disconnect()
                }.onFailure { println("CAPTION_HTTP ${it.javaClass.simpleName}: ${it.message}") }
            }
            assertTrue("The selected live subtitle track should produce cues", rendered)
            scenario.onActivity { model.closePlayer() }
        }
    }
}
