package org.rivu.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable fun SearchScreen(vm: RivuViewModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var searchToRemove by remember { mutableStateOf<String?>(null) }
    val voiceSearch = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull { it.isNotBlank() }?.let { vm.search(it) }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(vm.query) { vm.clearSuggestions(); delay(250); vm.suggest(vm.query) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Close search", Icons.AutoMirrored.Outlined.ArrowBack) { keyboard?.hide(); vm.searchOpen = false }
            Row(Modifier.weight(1f).height(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(vm.query, { vm.query = it }, singleLine = true,
                    modifier = Modifier.weight(1f).padding(start = 16.dp).focusRequester(focus).semantics { contentDescription = "Search input" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); vm.search() }),
                    decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) {
                        if (vm.query.isEmpty()) Text("Search Rivu", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    } })
                if (vm.query.isNotEmpty()) IconAction("Clear search", Icons.Outlined.Close, Modifier.size(40.dp)) { vm.query = "" }
            }
            IconAction("Submit search", Icons.Outlined.Search) { keyboard?.hide(); vm.search() }
            IconAction("Voice search", RivuIcons.Microphone) {
                keyboard?.hide()
                try {
                    voiceSearch.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Search Rivu")
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    })
                } catch (_: ActivityNotFoundException) {
                    vm.notice = "Voice search isn't available on this device."
                } catch (_: SecurityException) {
                    vm.notice = "Voice search couldn't be opened on this device."
                }
            }
        }
        // Keep matching history available while typing, before remote suggestions arrive.
        val matchingHistory = vm.library.searches.takeUnless { vm.library.prefs.privateMode }.orEmpty().filter { it.contains(vm.query.trim(), ignoreCase = true) }
        val remoteSuggestions = if (vm.query.isBlank()) emptyList() else vm.suggestions
        val suggestions = (matchingHistory.map { it to true } + remoteSuggestions.map { it to false })
            .distinctBy { it.first.lowercase() }
        LazyColumn(Modifier.fillMaxSize()) {
            items(suggestions, key = { it.first.lowercase() }, contentType = { "suggestion" }) { (term, recent) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).combinedClickable(
                    onClick = { keyboard?.hide(); vm.search(term) },
                    onLongClickLabel = if (recent) "Remove from recent searches" else null,
                    onLongClick = if (recent) ({ searchToRemove = term }) else null,
                ).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (recent) Icons.Outlined.History else Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(term, Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 1)
                    IconButton(onClick = { vm.query = term }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Use suggestion $term", Modifier.size(24.dp).rotate(45f))
                    }
                }
            }
            if (vm.query.isBlank() && suggestions.isEmpty()) item(key = "search-empty", contentType = "empty") { EmptyState("What would you like to watch?", "Search by title, topic, or channel. You can also paste a YouTube link.", Icons.Outlined.Search) }
        }
    }
    searchToRemove?.let { term ->
        AlertDialog(
            onDismissRequest = { searchToRemove = null },
            title = { Text("Remove from search history?") },
            text = { Text("Remove \"$term\" from your recent searches on this device?") },
            confirmButton = { TextButton(onClick = { vm.removeSearch(term); searchToRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { searchToRemove = null }) { Text("Cancel") } },
        )
    }
}
