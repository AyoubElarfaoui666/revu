@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import java.util.Locale
import kotlin.math.roundToInt

private enum class PlayerSettingsPage { MAIN, QUALITY, ADVANCED, SPEED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettingsSheet(quality: String, qualityMode: QualityMode, qualities: List<String>, player: Player?, onQuality: (String, QualityMode) -> Unit, dismiss: () -> Unit) {
    var page by remember { mutableStateOf(PlayerSettingsPage.MAIN) }
    var speed by remember(player) { mutableFloatStateOf(player?.playbackParameters?.speed ?: 1f) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { speed = playbackParameters.speed }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    val title = when (page) {
        PlayerSettingsPage.MAIN -> "Playback settings"
        PlayerSettingsPage.QUALITY -> "Quality for this video"
        PlayerSettingsPage.ADVANCED -> "Choose a resolution"
        PlayerSettingsPage.SPEED -> "Playback speed"
    }
    fun goBack() { page = if (page == PlayerSettingsPage.ADVANCED) PlayerSettingsPage.QUALITY else PlayerSettingsPage.MAIN }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BackHandler(enabled = page != PlayerSettingsPage.MAIN, onBack = ::goBack)
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = if (page == PlayerSettingsPage.MAIN) 20.dp else 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (page != PlayerSettingsPage.MAIN) IconAction("Back to playback settings", Icons.AutoMirrored.Outlined.ArrowBack, onClick = ::goBack)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconAction("Close Playback settings", Icons.Outlined.Close, onClick = dismiss)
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
                    Text("Use the CC control on the player to turn available captions on or off.",
                        Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PlayerSettingsPage.QUALITY -> {
                    QualityRow("Auto", "Let the player choose an available stream", qualityMode == QualityMode.AUTO) { onQuality("Auto", QualityMode.AUTO); dismiss() }
                    val highest = qualities.firstOrNull()
                    val saver = qualities.firstOrNull { it.takeWhile(Char::isDigit).toIntOrNull()?.let { height -> height <= 480 } == true } ?: qualities.lastOrNull()
                    if (highest != null) QualityRow("Higher picture quality", "Prefer the highest available: $highest", qualityMode == QualityMode.HIGHER) { onQuality(highest, QualityMode.HIGHER); dismiss() }
                    if (saver != null) QualityRow("Data saver", "Prefer a lower resolution: $saver", qualityMode == QualityMode.DATA_SAVER) { onQuality(saver, QualityMode.DATA_SAVER); dismiss() }
                    if (qualities.isNotEmpty()) SettingsRow("Advanced", if (quality == "Auto") "Choose a resolution" else quality, Icons.Outlined.Settings) { page = PlayerSettingsPage.ADVANCED }
                    else Text("No selectable resolutions are available for this stream.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Applies to this video. Playback may fall back to another available stream if needed.",
                        Modifier.padding(horizontal = 20.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PlayerSettingsPage.ADVANCED -> Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    qualities.forEach { option -> QualityRow(option, "", qualityMode == QualityMode.ADVANCED && quality == option) { onQuality(option, QualityMode.ADVANCED); dismiss() } }
                }
                PlayerSettingsPage.SPEED -> {
                    Text(String.format(Locale.ROOT, "%.2f×", speed), Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { player?.setPlaybackSpeed(((speed * 20).roundToInt() - 1).coerceAtLeast(5) / 20f) }, enabled = player != null && speed > .25f) { Text("−", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall) }
                        Slider(value = speed.coerceIn(.25f, 2f), onValueChange = { player?.setPlaybackSpeed((it * 20).roundToInt() / 20f) }, valueRange = .25f..2f, enabled = player != null, modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = MaterialTheme.colorScheme.onSurface))
                        TextButton(onClick = { player?.setPlaybackSpeed(((speed * 20).roundToInt() + 1).coerceAtMost(40) / 20f) }, enabled = player != null && speed < 2f) { Text("+", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { preset ->
                            FilterChip(selected = kotlin.math.abs(speed - preset) < .01f, onClick = { player?.setPlaybackSpeed(preset) }, enabled = player != null, label = { Text(speedLabel(preset)) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.onSurface, selectedLabelColor = MaterialTheme.colorScheme.surface))
                        }
                    }
                }
            }
        }
    }
}

private fun speedLabel(speed: Float): String = if (kotlin.math.abs(speed - 1f) < .001f) "Normal" else String.format(Locale.ROOT, "%.2f×", speed).replace("0×", "×")

@Composable
private fun SettingsRow(label: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QualityRow(label: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (description.isEmpty()) 48.dp else 68.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { if (selected) Icon(Icons.Outlined.Check, null) }
        Column { Text(label, style = MaterialTheme.typography.bodyLarge); if (description.isNotEmpty()) Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
