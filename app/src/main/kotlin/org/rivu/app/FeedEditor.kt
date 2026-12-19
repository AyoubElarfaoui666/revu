package org.rivu.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun FeedBar(vm: RivuViewModel) {
    val tabs = vm.library.tabs
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { vm.editing = UserFeed() },
            enabled = vm.libraryReady,
            modifier = Modifier.size(48.dp).testTag("create-feed-button"),
        ) {
            Icon(Icons.Default.Add, contentDescription = "Create a feed")
        }
        DiscoveryTabs(
            options = fixedTabs + tabs.map { it.name },
            selected = when (vm.route.destination) {
                DestinationId.SUBS -> "Subs"
                DestinationId.MUSIC -> "Music"
                DestinationId.LIVE -> "Live"
                DestinationId.PODCASTS -> "Podcasts"
                DestinationId.CUSTOM_FEED -> vm.route.title.ifBlank { "Home" }
                else -> "Home"
            },
        ) { name ->
            val route = when (name) {
                "Home" -> Route.home()
                "Subs" -> Route.subs()
                "Music" -> Route.music()
                "Live" -> Route.live()
                "Podcasts" -> Route.podcasts()
                else -> tabs.firstOrNull { it.name == name }?.route() ?: return@DiscoveryTabs
            }
            if (route == vm.route && route.destination == DestinationId.CUSTOM_FEED) {
                tabs.firstOrNull { it.route() == route }?.let { vm.editing = it }
            } else {
                vm.navigate(route, true)
            }
        }
    }
}

private val starterPrompts = listOf(
    "German A1 lessons explained in Arabic under 15 minutes",
    "Concise Android Kotlin tutorials under 15 minutes",
    "Science documentaries explained in English",
)

@Composable internal fun FeedEditor(vm: RivuViewModel, initial: UserFeed) = key(initial.id) {
    var draft by remember { mutableStateOf(initial) }
    var nameEdited by remember { mutableStateOf(initial.name.isNotBlank()) }
    var limit by remember { mutableStateOf(initial.under.takeIf { it > 0 }?.toString().orEmpty()) }
    var parsed by remember { mutableStateOf(if (initial.description.isNotBlank()) parseFeedDetailed(initial.description) else ParsedFeed(initial)) }
    var preview by remember(draft, limit) { mutableStateOf("") }
    var previewLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isNew = initial.id.isEmpty()
    val others = vm.library.tabs.filterNot { it.id == draft.id }
    val valid = validName(draft.name, others)
    val allowed = draft.topic.isNotBlank() && (limit.isEmpty() || (limit.toIntOrNull() ?: 0) in 1..604_800)
    val criteria = draft.copy(
        name = draft.name.trim(),
        under = limit.toIntOrNull() ?: 0,
        topic = draft.topic.trim(),
        origin = "user",
    )

    fun applyDescription(text: String) {
        val result = parseFeedDetailed(text)
        parsed = result
        val autoName = if (!nameEdited && result.suggestedName.isNotBlank() && validName(result.suggestedName, others)) {
            result.suggestedName
        } else draft.name
        draft = result.feed.copy(
            id = initial.id,
            name = autoName,
            discoveryEnabled = draft.discoveryEnabled,
        )
        limit = result.feed.under.takeIf { it > 0 }?.toString().orEmpty()
    }

    ContentSheet(if (isNew) "Create a feed" else "Edit feed", { vm.editing = null }) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().testTag("feed-editor-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isNew) {
                Text(
                    "Add a custom feed for any topic or mood",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            OutlinedTextField(
                value = draft.description,
                onValueChange = { applyDescription(it.take(240)) },
                modifier = Modifier.fillMaxWidth().testTag("feed-description-input"),
                label = { Text("Describe what you want to see") },
                placeholder = { Text("e.g. German A1 lessons explained in Arabic under 15 minutes") },
                maxLines = 4,
                trailingIcon = {
                    if (draft.description.isNotBlank()) {
                        IconButton(onClick = { applyDescription(draft.description) }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Extract feed filters")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyDescription(draft.description) }),
            )
            if (isNew && draft.description.isBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    starterPrompts.forEach { sample ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { applyDescription(sample) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                sample,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                (vm.library.prefs.topics + listOf("Science", "Cooking", "Travel", "Programming")).distinct().forEach { topic ->
                    SuggestionChip(onClick = { applyDescription(topic) }, label = { Text(topic) })
                }
            }

            if (parsed.unsupportedNotes.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Unsupported constraints were not applied",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        parsed.unsupportedNotes.forEach { note ->
                            Text(note, style = MaterialTheme.typography.bodySmall)
                        }
                        if (parsed.suggestedChoices.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                parsed.suggestedChoices.forEach { choice ->
                                    AssistChip(
                                        onClick = {
                                            val updated = choice.apply(draft)
                                            draft = updated
                                            limit = updated.under.takeIf { it > 0 }?.toString().orEmpty()
                                        },
                                        label = { Text(choice.label) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            Text(
                "Only the structured fields below filter results. Unverified language or duration is rejected when strict filters are set.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = draft.name,
                onValueChange = {
                    nameEdited = it.isNotBlank()
                    draft = draft.copy(name = it.take(50))
                },
                modifier = Modifier.fillMaxWidth().testTag("feed-name-input"),
                singleLine = true,
                label = { Text("Tab name") },
                isError = draft.name.isNotEmpty() && !valid,
            )
            if (!valid && draft.name.isNotEmpty()) {
                Text(
                    "Choose a unique name that isn’t already used by a built-in or saved tab.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            OutlinedTextField(
                value = draft.topic,
                onValueChange = { draft = draft.copy(topic = it.take(150)) },
                modifier = Modifier.fillMaxWidth().testTag("feed-topic-input"),
                label = { Text("Topic") },
                singleLine = true,
            )

            Text("Spoken language (strict filter)", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                mapOf(
                    "" to "Any",
                    "ar" to "Arabic",
                    "ary" to "Darija",
                    "fr" to "French",
                    "en" to "English",
                    "de" to "German",
                    "es" to "Spanish",
                ).forEach { (code, label) ->
                    FilterChip(
                        selected = draft.language == code,
                        onClick = { draft = draft.copy(language = code) },
                        label = { Text(label) },
                    )
                }
            }

            OutlinedTextField(
                value = limit,
                onValueChange = { limit = it.filter(Char::isDigit).take(6) },
                modifier = Modifier.fillMaxWidth().testTag("feed-duration-input"),
                singleLine = true,
                label = { Text("Strictly under (seconds)") },
                placeholder = { Text("Any duration (e.g. 900 for under 15 min)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Include in Smart Discovery", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Off by default. Does not affect Home or global preferences.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = draft.discoveryEnabled,
                    onCheckedChange = { draft = draft.copy(discoveryEnabled = it) },
                )
            }

            if (preview.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(preview, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { vm.editing = null }) { Text("Cancel") }
                TextButton(
                    onClick = {
                        val snapshot = criteria
                        previewLoading = true
                        preview = "Checking recent verified uploads…"
                        scope.launch {
                            val result = try {
                                vm.preview(snapshot).joinToString("\n") { "• ${it.title}" }
                                    .ifEmpty { "No verified matches in this sample." }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                "Couldn’t reach the provider."
                            } finally {
                                previewLoading = false
                            }
                            if (snapshot.topic == draft.topic.trim() && snapshot.language == draft.language && snapshot.under == (limit.toIntOrNull() ?: 0)) {
                                preview = result
                            }
                        }
                    },
                    enabled = allowed && !previewLoading,
                ) { Text("Preview") }
                Button(
                    onClick = { vm.saveFeed(criteria) },
                    enabled = valid && allowed,
                    modifier = Modifier.testTag("feed-save-button"),
                ) { Text("Save") }
            }

            if (!isNew) {
                val index = vm.library.tabs.indexOfFirst { it.id == initial.id }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { vm.moveFeed(initial, -1) }, enabled = index > 0) { Text("Move earlier") }
                    TextButton(onClick = { vm.moveFeed(initial, 1) }, enabled = index >= 0 && index < vm.library.tabs.lastIndex) { Text("Move later") }
                    TextButton(onClick = { vm.deleteFeed(initial) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            } else {
                if (vm.library.tabs.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Manage feeds", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    vm.library.tabs.forEach { feed ->
                        Row(
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Manage ${feed.name}" },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(onClick = { vm.editing = feed }) { Text("Edit ${feed.name}") }
                            TextButton(onClick = { vm.deleteFeed(feed) }) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                val recoverable = vm.library.recoverableFeeds
                if (recoverable.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Hidden migrated feeds", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "These older entries had unknown origin and were hidden from navigation. Recover any you want to keep.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    recoverable.forEach { oldFeed ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(oldFeed.name.ifBlank { oldFeed.topic }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { vm.recoverFeed(oldFeed) }) { Text("Recover") }
                            TextButton(onClick = { vm.discardRecoverableFeed(oldFeed) }) { Text("Discard") }
                        }
                    }
                }
            }
        }
    }
}
