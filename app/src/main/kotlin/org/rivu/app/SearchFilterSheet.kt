package org.rivu.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SearchFilterSheet(type: String, filters: SearchRefinements, dismiss: () -> Unit, apply: (String, SearchRefinements) -> Unit) {
    var draftType by remember(type) { mutableStateOf(type) }
    var draft by remember(filters) { mutableStateOf(filters) }
    val supportsVideoDetails = draftType in setOf("all", "videos", "shorts")
    ContentSheet("Search filters", dismiss) {
        Text("Type", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FilterChoices(listOf("all" to "All", "videos" to "Videos", "shorts" to "Shorts", "live" to "Live", "channels" to "Channels", "playlists" to "Playlists"), draftType) {
            draftType = it
            if (it in setOf("channels", "playlists", "live")) draft = SearchRefinements()
        }
        Text("Duration", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FilterChoices(SearchDuration.entries.map { it to it.label }, draft.duration, supportsVideoDetails) { draft = draft.copy(duration = it) }
        Text("Upload date", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FilterChoices(SearchDate.entries.map { it to it.label }, draft.date, supportsVideoDetails) { draft = draft.copy(date = it) }
        Text("Sort by", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FilterChoices(SearchOrder.entries.map { it to it.label }, draft.order, supportsVideoDetails) { draft = draft.copy(order = it) }
        Text("Videos, channels and playlists search the catalog. Shorts, Live and the other filters refine loaded results; load more to include additional results.",
            Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { draftType = "all"; draft = SearchRefinements() }, modifier = Modifier.weight(1f)) { Text("Clear") }
            Button(onClick = { apply(draftType, draft) }, modifier = Modifier.weight(1f)) { Text("Apply") }
        }
    }
}

@Composable
private fun <T> FilterChoices(choices: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, enabled = enabled,
                label = { Text(label, maxLines = 1) }, shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                    selectedLabelColor = MaterialTheme.colorScheme.surface))
        }
    }
}
