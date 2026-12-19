package org.rivu.app

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import java.util.Locale

/** Select an actual supported subtitle track rather than only enabling the text renderer. */
internal fun setCaptionsEnabled(player: Player, enabled: Boolean): Boolean {
    val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
    if (!enabled) {
        player.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        return true
    }
    val preferred = Locale.getDefault().language
    val tracks = player.currentTracks.groups.asSequence()
        .filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { group -> (0 until group.length).asSequence().filter(group::isTrackSupported).map { group to it } }
        .toList()
    val best = tracks.minByOrNull { (group, index) ->
        val language = group.getTrackFormat(index).language.orEmpty().lowercase(Locale.ROOT)
        when {
            language == preferred || language.startsWith("$preferred-") -> 0
            language == "en" || language.startsWith("en-") -> 1
            language.isEmpty() || language == "und" -> 2
            else -> 3
        }
    } ?: return false
    val language = best.first.getTrackFormat(best.second).language
    player.trackSelectionParameters = builder
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setPreferredTextLanguage(language)
        .setSelectUndeterminedTextLanguage(true)
        .setOverrideForType(TrackSelectionOverride(best.first.mediaTrackGroup, best.second))
        .build()
    return true
}
