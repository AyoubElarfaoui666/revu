@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import java.util.Locale
import kotlin.math.roundToInt

private enum class PlayerSettingsPage { MAIN, QUALITY, ADVANCED, SPEED, CAPTIONS, AUDIO }
private data class AvailableTrack(val group: Tracks.Group, val index: Int) {
    val selected get() = group.isTrackSelected(index)
    val language get() = group.getTrackFormat(index).language
    val label: String get() {
        val format = group.getTrackFormat(index)
        return format.label?.takeIf { it.isNotBlank() }
            ?: format.language?.takeIf { it.isNotBlank() && it != "und" }
                ?.let { Locale.forLanguageTag(it).getDisplayName(Locale.getDefault()).replaceFirstChar(Char::titlecase) }
            ?: "Track ${index + 1}"
    }
}
private fun availableTracks(player: Player?, type: Int): List<AvailableTrack> =
    player?.currentTracks?.groups.orEmpty().filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter(group::isTrackSupported).map { AvailableTrack(group, it) }
    }
private fun selectTrack(player: Player, track: AvailableTrack, type: Int) {
    val builder = player.trackSelectionParameters.buildUpon()
        .clearOverridesOfType(type).setTrackTypeDisabled(type, false)
        .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index))
    if (type == C.TRACK_TYPE_TEXT) builder.setPreferredTextLanguage(track.language)
    if (type == C.TRACK_TYPE_AUDIO) builder.setPreferredAudioLanguage(track.language)
    player.trackSelectionParameters = builder.build()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSettingsSheet(
    quality: String, qualityMode: QualityMode, qualities: List<String>, player: Player?,
    onQuality: (String, QualityMode) -> Unit, dismiss: () -> Unit,
    audioChoices: List<AudioChoice> = emptyList(), selectedAudioId: String? = null,
    onAudio: (String) -> Unit = {}, onLock: () -> Unit = {}, onTheGo: () -> Unit = {},
) {
    var page by remember { mutableStateOf(PlayerSettingsPage.MAIN) }
    var speed by remember(player) { mutableFloatStateOf(player?.playbackParameters?.speed ?: 1f) }
    var revision by remember(player) { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { speed = playbackParameters.speed }
            override fun onEvents(player: Player, events: Player.Events) { revision++ }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    val captions = remember(player, revision) { availableTracks(player, C.TRACK_TYPE_TEXT) }
    val audio = remember(player, revision) { availableTracks(player, C.TRACK_TYPE_AUDIO) }
    val directAudio = audioChoices.takeIf { it.size > 1 }.orEmpty()
    val currentAudioLanguage = audio.firstOrNull { it.selected }?.language
    val activeAudioId = selectedAudioId ?: directAudio.firstOrNull {
        !currentAudioLanguage.isNullOrBlank() && it.language.equals(currentAudioLanguage, ignoreCase = true)
    }?.id ?: directAudio.firstOrNull()?.id
    val title = when (page) {
        PlayerSettingsPage.MAIN -> "Playback settings"
        PlayerSettingsPage.QUALITY -> "Quality for this video"
        PlayerSettingsPage.ADVANCED -> "Choose a resolution"
        PlayerSettingsPage.SPEED -> "Playback speed"
        PlayerSettingsPage.CAPTIONS -> "Captions"
        PlayerSettingsPage.AUDIO -> "Audio track"
    }
    fun goBack() { page = if (page == PlayerSettingsPage.ADVANCED) PlayerSettingsPage.QUALITY else PlayerSettingsPage.MAIN }
    val maxSheetHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * .78f
    ModalBottomSheet(
        onDismissRequest = dismiss,
        modifier = Modifier.padding(horizontal = 8.dp).testTag("player-settings-sheet"),
        sheetMaxWidth = 360.dp,
        shape = RoundedCornerShape(16.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        BackHandler(enabled = page != PlayerSettingsPage.MAIN, onBack = ::goBack)
        Column(Modifier.fillMaxWidth().heightIn(max = (maxSheetHeight - 32.dp).coerceAtLeast(48.dp))
            .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (page != PlayerSettingsPage.MAIN) {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction("Back to playback settings", Icons.AutoMirrored.Outlined.ArrowBack, onClick = ::goBack)
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconAction("Close Playback settings", Icons.Outlined.Close, onClick = dismiss)
                }
            }
            when (page) {
                PlayerSettingsPage.MAIN -> {
                    val qualityLabel = when (qualityMode) {
                        QualityMode.AUTO -> "Auto"
                        QualityMode.HIGHER -> "Higher · $quality"
                        QualityMode.DATA_SAVER -> "Data saver · $quality"
                        QualityMode.ADVANCED -> quality
                    }
                    SettingsRow("Quality", qualityLabel, Icons.Outlined.HighQuality) { page = PlayerSettingsPage.QUALITY }
                    SettingsRow("Playback speed", speedLabel(speed), Icons.Outlined.Speed) { page = PlayerSettingsPage.SPEED }
                    SettingsRow("Captions", captions.firstOrNull { it.selected }?.label ?: if (captions.isEmpty()) "Unavailable" else "Off", RivuIcons.CaptionsOff, enabled = captions.isNotEmpty()) { page = PlayerSettingsPage.CAPTIONS }
                    val audioLabel = directAudio.firstOrNull { it.id == activeAudioId }?.label ?: audio.firstOrNull { it.selected }?.label.orEmpty()
                    if (directAudio.size > 1 || audio.size > 1) {
                        SettingsRow("Audio track", audioLabel, RivuIcons.Headphones) { page = PlayerSettingsPage.AUDIO }
                    }
                    SettingsRow("Lock screen", "", RivuIcons.Lock) { dismiss(); onLock() }
                    SettingsRow("On-the-go", "", RivuIcons.Headphones) { dismiss(); onTheGo() }
                }
                PlayerSettingsPage.QUALITY -> {
                    QualityRow("Auto", "Let the player choose an available stream", qualityMode == QualityMode.AUTO) { onQuality("Auto", QualityMode.AUTO); dismiss() }
                    val highest = qualities.firstOrNull()
                    val saver = qualities.firstOrNull { it.takeWhile(Char::isDigit).toIntOrNull()?.let { height -> height <= 480 } == true } ?: qualities.lastOrNull()
                    if (highest != null) QualityRow("Higher picture quality", "Prefer the highest available: $highest", qualityMode == QualityMode.HIGHER) { onQuality(highest, QualityMode.HIGHER); dismiss() }
                    if (saver != null) QualityRow("Data saver", "Prefer a lower resolution: $saver", qualityMode == QualityMode.DATA_SAVER) { onQuality(saver, QualityMode.DATA_SAVER); dismiss() }
                    if (qualities.isNotEmpty()) SettingsRow("Advanced", if (quality == "Auto") "Choose a resolution" else quality, Icons.Outlined.Settings) { page = PlayerSettingsPage.ADVANCED }
                    else Text("No selectable resolutions are available for this stream.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Applies to this video. Playback may fall back to another available stream if needed.", Modifier.padding(horizontal = 20.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PlayerSettingsPage.ADVANCED -> Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    qualities.forEach { option -> QualityRow(option, "", qualityMode == QualityMode.ADVANCED && quality == option) { onQuality(option, QualityMode.ADVANCED); dismiss() } }
                }
                PlayerSettingsPage.SPEED -> {
                    Text(String.format(Locale.ROOT, "%.2f×", speed), Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { player?.setPlaybackSpeed(((speed * 20).roundToInt() - 1).coerceAtLeast(5) / 20f) }, enabled = player != null && speed > .25f) { Text("−", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall) }
                        Slider(value = speed.coerceIn(.25f, 2f), onValueChange = { player?.setPlaybackSpeed((it * 20).roundToInt() / 20f) }, valueRange = .25f..2f, enabled = player != null, modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = MaterialTheme.colorScheme.onSurface))
                        TextButton(onClick = { player?.setPlaybackSpeed(((speed * 20).roundToInt() + 1).coerceAtMost(40) / 20f) }, enabled = player != null && speed < 2f) { Text("+", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { preset ->
                            FilterChip(selected = kotlin.math.abs(speed - preset) < .01f, onClick = { player?.setPlaybackSpeed(preset) }, enabled = player != null, label = { Text(speedLabel(preset)) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.onSurface, selectedLabelColor = MaterialTheme.colorScheme.surface))
                        }
                    }
                }
                PlayerSettingsPage.CAPTIONS -> Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    QualityRow("Off", "", captions.none { it.selected }) { player?.let { setCaptionsEnabled(it, false) }; dismiss() }
                    captions.forEach { track -> QualityRow(track.label, "", track.selected) { player?.let { selectTrack(it, track, C.TRACK_TYPE_TEXT) }; dismiss() } }
                }
                PlayerSettingsPage.AUDIO -> Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    if (directAudio.isNotEmpty()) directAudio.forEach { track ->
                        QualityRow(track.label, "", track.id == activeAudioId) { onAudio(track.id); dismiss() }
                    } else audio.forEach { track ->
                        QualityRow(track.label, "", track.selected) { player?.let { selectTrack(it, track, C.TRACK_TYPE_AUDIO) }; dismiss() }
                    }
                }
            }
        }
    }
}

private fun speedLabel(speed: Float): String = if (kotlin.math.abs(speed - 1f) < .001f) "Normal" else String.format(Locale.ROOT, "%.2f×", speed).replace("0×", "×")

@Composable
private fun SettingsRow(label: String, value: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else .5f
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        if (value.isNotEmpty()) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (label != "Lock screen" && label != "On-the-go") Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QualityRow(label: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (description.isEmpty()) 48.dp else 68.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { if (selected) Icon(Icons.Outlined.Check, null) }
        Column { Text(label, style = MaterialTheme.typography.bodyLarge); if (description.isNotEmpty()) Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
