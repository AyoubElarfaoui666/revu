@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class PlayerOptionsJourneyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun controlsDoNotDimTheVideoAndHiddenProgressHasNoGrayStrip() {
        val picture = Color(0xFFCCB870)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RivuTheme("dark") {
                Box(Modifier.size(360.dp, 203.dp).background(picture).testTag("video-frame")) {
                    WatchPlayerControls(null, false, false, "fixture", "Title", "Author", false, false,
                        {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        fun pixel(map: androidx.compose.ui.graphics.PixelMap, x: Float, y: Float) =
            map[(map.width * x).toInt().coerceIn(0, map.width - 1), (map.height * y).toInt().coerceIn(0, map.height - 1)]
        val visible = compose.onNodeWithTag("video-frame").captureToImage().toPixelMap()
        assertEquals("Top of the picture must not be darkened", picture, pixel(visible, .50f, .05f))
        assertEquals("Bottom of the picture must not be darkened", picture, pixel(visible, .50f, .85f))
        compose.onNodeWithTag("video-frame").performTouchInput { click(Offset(width * .05f, height * .5f)) }
        compose.mainClock.advanceTimeBy(600)
        val hidden = compose.onNodeWithTag("video-frame").captureToImage().toPixelMap()
        val lineY = (hidden.height - 2 * compose.density.density).roundToInt().coerceIn(0, hidden.height - 1)
        assertEquals("An idle gray progress track must not cover the picture", picture, hidden[(hidden.width * .75f).toInt(), lineY])
    }

    @Test fun pausedFullscreenControlsDisappearAndReturnOnTap() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RivuTheme("dark") {
                Box(Modifier.size(360.dp, 203.dp).testTag("video-frame")) {
                    WatchPlayerControls(null, false, true, "fixture", "Title", "Author", false, false,
                        {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        compose.onNodeWithContentDescription("Player settings").assertExists()
        compose.mainClock.advanceTimeBy(4_500)
        compose.onNodeWithContentDescription("Player settings").assertDoesNotExist()
        compose.onNodeWithContentDescription("Video playback position").assertDoesNotExist()
        compose.onNodeWithTag("video-frame").performTouchInput { click(Offset(width * .05f, height * .5f)) }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithContentDescription("Player settings").assertExists()
        compose.onNodeWithContentDescription("Video playback position").assertExists()
    }

    @Test fun audioChoiceAndScreenLockDispatchTheChosenActions() {
        var selected = ""
        var locked = false
        compose.setContent {
            RivuTheme("dark") {
                PlayerSettingsSheet("Auto", QualityMode.AUTO, emptyList(), null, { _, _ -> }, {},
                    audioChoices = listOf(AudioChoice("en", "English", "en"), AudioChoice("ar", "Arabic", "ar")),
                    onAudio = { selected = it }, onLock = { locked = true })
            }
        }
        compose.onNodeWithText("Audio track").performClick()
        compose.onNodeWithText("Arabic").performClick()
        compose.runOnIdle { assertEquals("ar", selected) }
        compose.onNodeWithContentDescription("Back to playback settings").performClick()
        compose.onNodeWithText("Lock screen").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(locked) }
    }

    @Test fun onTheGoDisablesVideoAndRestoresItWhenClosed() {
        lateinit var player: ExoPlayer
        compose.runOnUiThread { player = ExoPlayer.Builder(InstrumentationRegistry.getInstrumentation().targetContext).build() }
        try {
            compose.setContent {
                var shown by remember { mutableStateOf(true) }
                RivuTheme("dark") { if (shown) OnTheGoScreen(Video("fixture", "Fixture"), player, {}, { shown = false }) }
            }
            compose.runOnIdle { assertTrue(player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)) }
            compose.onNodeWithText("Back to video").performClick()
            compose.runOnIdle { assertFalse(player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)) }
        } finally { compose.runOnUiThread { player.release() } }
    }

    @Test fun captionsSheetSelectsTheRequestedLanguage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "options-video.mp4")
        val en = File(context.cacheDir, "options-en.vtt")
        val fr = File(context.cacheDir, "options-fr.vtt")
        instrumentation.context.assets.open("playback-fixture.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
        en.writeText("WEBVTT\n\n00:00:00.000 --> 00:00:10.000\nEnglish fixture.\n")
        fr.writeText("WEBVTT\n\n00:00:00.000 --> 00:00:10.000\nFrench fixture.\n")
        lateinit var player: ExoPlayer
        compose.runOnUiThread {
            fun subtitle(file: File, language: String, label: String) = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(MimeTypes.TEXT_VTT).setLanguage(language).setLabel(label).build()
            player = ExoPlayer.Builder(context).build().apply {
                setCaptionsEnabled(this, false)
                setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(video)).setSubtitleConfigurations(listOf(subtitle(en, "en", "English fixture"), subtitle(fr, "fr", "French fixture"))).build())
                prepare()
            }
        }
        try {
            compose.waitUntil(15_000) {
                var ready = false
                compose.runOnUiThread { ready = player.currentTracks.isTypeSupported(C.TRACK_TYPE_TEXT) }
                ready
            }
            compose.setContent { RivuTheme("dark") { PlayerSettingsSheet("Auto", QualityMode.AUTO, emptyList(), player, { _, _ -> }, {}) } }
            compose.onNodeWithText("Captions").performClick()
            compose.onNodeWithText("French fixture").performClick()
            compose.waitUntil(10_000) {
                var selected = false
                compose.runOnUiThread {
                    selected = player.currentTracks.groups.any { group -> group.type == C.TRACK_TYPE_TEXT &&
                        (0 until group.length).any { group.isTrackSelected(it) && group.getTrackFormat(it).language == "fr" } }
                }
                selected
            }
        } finally {
            compose.runOnUiThread { player.release() }
            video.delete(); en.delete(); fr.delete()
        }
    }
}
