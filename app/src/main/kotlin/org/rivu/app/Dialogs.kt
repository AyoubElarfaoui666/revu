package org.rivu.app

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

@Composable fun TextEntryDialog(title: String, label: String, action: String, dismiss: () -> Unit, submit: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        OutlinedTextField(value, { value = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (value.isNotBlank()) submit(value) }))
    }, confirmButton = { TextButton({ submit(value) }, enabled = value.isNotBlank()) { Text(action) } }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
}
@Composable fun ChoiceDialog(title: String, options: List<String>, selected: String, dismiss: () -> Unit, choose: (String) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        LazyColumn { items(options, key = { it }, contentType = { "choice" }) { label ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { choose(label) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(label == selected, null); Text(label, Modifier.padding(start = 8.dp))
            }
        } }
    }, confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.close_action)) } })
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ContentSheet(title: String, dismiss: () -> Unit, scrollResetKey: Any? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            IconAction("Close $title", Icons.Outlined.Close, onClick = dismiss)
        }
        val scroll = rememberScrollState()
        LaunchedEffect(scrollResetKey) { scroll.scrollTo(0) }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll).padding(20.dp), content = content)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun VideoMenu(vm: RivuViewModel, video: Video) {
    val context = LocalContext.current
    fun closeMenu() {
        vm.menuVideo = null
        vm.menuDownloadEntry = null
    }
    ModalBottomSheet(onDismissRequest = ::closeMenu) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(video.title, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 2)
            val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
            if (vm.route.kind == RouteKind.DOWNLOADS) {
                val downloadEntry = vm.menuDownloadEntry ?: vm.library.downloads.firstOrNull { canonicalVideoUrl(it.video.url) == videoId }
                if (downloadEntry != null) {
                    val isActive = downloadEntry.state in setOf(DownloadState.QUEUED, DownloadState.DOWNLOADING, DownloadState.MUXING)
                    LibraryRow(
                        title = if (isActive) "Cancel download" else "Remove from Downloads",
                        icon = Icons.Outlined.RemoveCircleOutline,
                    ) {
                        vm.removeDownload(downloadEntry)
                        closeMenu()
                    }
                    if (downloadEntry.state == DownloadState.COMPLETED && downloadEntry.fileUri.isNotBlank()) {
                        LibraryRow("Open with", icon = Icons.Outlined.PlayArrow) {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW)
                                        .setDataAndType(
                                            android.net.Uri.parse(downloadEntry.fileUri),
                                            downloadEntry.mime.ifBlank { if (downloadEntry.isAudioOnly) "audio/*" else "video/*" },
                                        )
                                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                )
                            }.onFailure { vm.notice = "Saved in Downloads/Rivu." }
                            closeMenu()
                        }
                    }
                }
            }
            if (video.kind == ItemKind.VIDEO) {
                val isSaved = videoId in vm.savedIdSet
                LibraryRow(if (isSaved) "Remove from Watch later" else "Save to Watch later", icon = Icons.Outlined.Schedule) { vm.toggleSave(video); closeMenu() }
                LibraryRow(stringResource(R.string.save_playlist), icon = Icons.AutoMirrored.Outlined.PlaylistAdd) { closeMenu(); vm.playlistVideo = video }
                if (vm.route.kind in setOf(RouteKind.HISTORY, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST)) {
                    LibraryRow("Remove from this list", icon = Icons.Outlined.RemoveCircleOutline) { vm.removeLocal(video); closeMenu() }
                }
                if (vm.route.kind != RouteKind.DOWNLOADS) {
                    LibraryRow(stringResource(R.string.why_video), icon = Icons.Outlined.Info) { vm.why(video); closeMenu() }
                    if (!vm.library.prefs.privateMode) {
                        if (vm.library.prefs.learning) LibraryRow(stringResource(R.string.more_similar), icon = Icons.Outlined.ThumbUp) { vm.feedback(video, "more"); closeMenu() }
                        LibraryRow(stringResource(R.string.negative_rec), icon = Icons.Outlined.RemoveCircleOutline) { vm.feedback(video, "negative"); closeMenu() }
                        LibraryRow(stringResource(R.string.dislike_rec), icon = Icons.Outlined.RemoveCircleOutline) { vm.feedback(video, "negative"); closeMenu() }
                        if (channelId(video.authorUrl) != null) LibraryRow("Don’t recommend this channel", icon = Icons.Outlined.RemoveCircleOutline) { vm.feedback(video, "mute"); closeMenu() }
                        if (video.authorUrl.isNotBlank() || video.author.isNotBlank()) LibraryRow("Block channel everywhere", icon = Icons.Outlined.AccountCircle) { vm.feedback(video, "block"); closeMenu() }
                        LibraryRow(stringResource(R.string.remove_rec), icon = Icons.Outlined.RemoveCircleOutline) { vm.feedback(video, "hide"); closeMenu() }
                    }
                }
                LibraryRow(stringResource(R.string.download_action), icon = Icons.Outlined.Download) { closeMenu(); vm.prepareDownload(video) }
            }
            if (video.authorUrl.isNotBlank()) LibraryRow("Go to channel", icon = Icons.Outlined.AccountCircle) { closeMenu(); vm.openChannel(video.authorUrl, video.author) }
            LibraryRow(stringResource(R.string.share_action), icon = Icons.AutoMirrored.Outlined.Reply) { shareVideo(context, video); closeMenu() }
            if (vm.route.kind == RouteKind.LOCAL_PLAYLIST) {
                val items = vm.library.playlists.firstOrNull { it.id == vm.route.value }?.videos.orEmpty()
                val index = items.indexOfFirst { canonicalVideoUrl(it.url) == videoId }
                if (index > 0) LibraryRow("Move up", icon = Icons.Outlined.KeyboardArrowUp) { vm.movePlaylistVideo(video, -1); closeMenu() }
                if (index >= 0 && index < items.lastIndex) LibraryRow("Move down", icon = Icons.Outlined.KeyboardArrowDown) { vm.movePlaylistVideo(video, 1); closeMenu() }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun PlaylistPicker(vm: RivuViewModel, video: Video) {
    var create by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { vm.playlistVideo = null }) {
        Text(stringResource(R.string.save_playlist), Modifier.padding(20.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn {
            item(key = "new-playlist", contentType = "action") { LibraryRow(stringResource(R.string.new_playlist), icon = Icons.Outlined.Add) { create = true } }
            item(key = "watch-later", contentType = "playlist") {
                val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
                val saved = videoId in vm.savedIdSet
                PlaylistChoice(stringResource(R.string.later), saved) { vm.toggleSave(video) }
            }
            items(vm.library.playlists, key = { it.id }, contentType = { "playlist" }) { p ->
                val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
                val included = p.videos.any { canonicalVideoUrl(it.url) == videoId }
                PlaylistChoice(p.name, included) { vm.setPlaylistMembership(p.id, video, it) }
            }
        }
        TextButton({ vm.playlistVideo = null }, Modifier.align(Alignment.End).padding(end = 16.dp, bottom = 16.dp)) { Text(stringResource(R.string.done)) }
    }
    if (create) TextEntryDialog(stringResource(R.string.new_playlist), "Playlist name", "Create", { create = false }) { vm.addPlaylist(it, video); create = false }
}
@Composable private fun PlaylistChoice(label: String, selected: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = selected, role = Role.Checkbox, onValueChange = onChange)
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Checkbox(checked = selected, onCheckedChange = null)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun DownloadPicker(vm: RivuViewModel, options: List<DownloadOption>) {
    val videoOptions = remember(options) { options.filterNot { it.isAudioOnly } }
    val audioOptions = remember(options) { options.filter { it.isAudioOnly } }
    var selectedTab by remember(options) { mutableStateOf(if (videoOptions.isNotEmpty()) "Video" else "Audio") }
    val activeOptions = if (selectedTab == "Video") videoOptions else audioOptions
    ModalBottomSheet(
        onDismissRequest = { vm.downloadOptions = null; vm.downloadVideo = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.download_action), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            vm.downloadVideo?.let { target ->
                Text(
                    target.title,
                    Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if (options.isEmpty()) {
                Text(
                    "No downloadable video or audio stream is available for this video.",
                    Modifier.padding(20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (videoOptions.isNotEmpty()) {
                        FilterChip(
                            selected = selectedTab == "Video",
                            onClick = { selectedTab = "Video" },
                            label = { Text("Video (${videoOptions.size})") },
                            leadingIcon = { Icon(Icons.Outlined.HighQuality, null, Modifier.size(18.dp)) },
                        )
                    }
                    if (audioOptions.isNotEmpty()) {
                        FilterChip(
                            selected = selectedTab == "Audio",
                            onClick = { selectedTab = "Audio" },
                            label = { Text("Audio (${audioOptions.size})") },
                            leadingIcon = { Icon(RivuIcons.Headphones, null, Modifier.size(18.dp)) },
                        )
                    }
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(activeOptions, key = { it.id }, contentType = { "download-option" }) { option ->
                        LibraryRow(
                            title = option.label,
                            subtitle = option.detail,
                            icon = if (option.isAudioOnly) RivuIcons.Headphones else Icons.Outlined.Download,
                        ) { vm.download(option) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun CommentsSheet(vm: RivuViewModel, dismiss: () -> Unit) {
    val state = vm.comments
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.comments_action), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            IconAction("Close comments", Icons.Outlined.Close, onClick = dismiss)
        }
        Text("Read-only · Posting comments requires YouTube", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 600.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(state.items, key = { it.id }, contentType = { "comment" }) { comment ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(comment.avatar, comment.author)
                    Column(Modifier.weight(1f)) {
                        Text(listOf(comment.author, comment.date).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val body = remember(comment.text) { androidx.core.text.HtmlCompat.fromHtml(comment.text, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString() }
                        Text(body, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(RivuTokens.SpaceSmall), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ThumbUp, null, Modifier.size(16.dp)); Text(compactCount(comment.likes), style = MaterialTheme.typography.labelSmall)
                        }
                        if (org.schabi.newpipe.extractor.Page.isValid(comment.repliesPage)) {
                            val replies = vm.commentReplies[comment.id] ?: RepliesState()
                            TextButton(onClick = { vm.toggleReplies(comment) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text(if (replies.expanded) "Hide replies" else if (comment.replyCount > 0) "View ${compactCount(comment.replyCount.toLong())} replies" else "View replies")
                            }
                            if (replies.expanded) {
                                replies.items.forEach { reply ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Avatar(reply.avatar, reply.author, size = 28.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(listOf(reply.author, reply.date).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(remember(reply.text) { androidx.core.text.HtmlCompat.fromHtml(reply.text, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString() }, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
                                            if (reply.likes >= 0) Text("${compactCount(reply.likes)} likes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (replies.loading) CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), strokeWidth = 2.dp)
                                if (replies.error != null) TextButton({ vm.loadReplies(comment, more = replies.items.isNotEmpty()) }) { Text("Retry loading replies") }
                                else if (replies.hasMore && !replies.loading) TextButton({ vm.loadReplies(comment, more = true) }) { Text("More replies") }
                                else if (!replies.loading && replies.items.isEmpty()) Text("No replies available.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (state.loading) item(key = "comments-loading", contentType = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            state.error?.let { error -> item(key = "comments-error", contentType = "error") { ErrorState(error) { vm.loadComments(state.items.isNotEmpty()) } } }
            if (!state.loading && state.items.isEmpty() && state.error == null) item(key = "comments-empty", contentType = "empty") { EmptyState("No comments available", "Comments may be disabled or unavailable for this video.", Icons.AutoMirrored.Outlined.Comment) }
            if (state.hasMore && !state.loading && state.error == null) item(key = "comments-more", contentType = "action") { TextButton({ vm.loadComments(true) }, Modifier.fillMaxWidth()) { Text("Load more comments") } }
        }
    }
}
