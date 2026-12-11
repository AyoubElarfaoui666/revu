package org.rivu.app

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun RivuApp(vm: RivuViewModel, activity: MainActivity) {
    val context = LocalContext.current
    if (!vm.libraryReady) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            RivuMark(Modifier.size(56.dp))
        }
        return
    }
    val scope = rememberCoroutineScope()
    val chrome = remember(scope) { ScrollChrome(scope) }
    val chromeEnabled = vm.route.kind in setOf(RouteKind.HOME, RouteKind.SEARCH, RouteKind.SUBSCRIPTIONS, RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED) && !vm.watchExpanded && !vm.searchOpen
    SideEffect { chrome.enabled = chromeEnabled }
    LaunchedEffect(vm.route.key, vm.searchOpen, vm.watchExpanded) { chrome.show() }
    LaunchedEffect(vm.route.key) {
        if (vm.route.isLiveDiscovery()) while (true) {
            delay(5 * 60_000L)
            vm.load(vm.route, refresh = true)
        }
    }
    val snackbars = remember { SnackbarHostState() }
    var openLink by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf(false) }
    var clearHistory by remember { mutableStateOf(false) }
    val routeStates = rememberSaveableStateHolder()
    var topicClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15 * 60_000L); topicClock = System.currentTimeMillis() } }
    val personalTopics = remember(vm.library.history, vm.library.signals, topicClock) { RecommendationEngine.dynamicTopics(vm.library, System.currentTimeMillis()) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val snapshot = vm.library
            scope.launch {
                val result = withContext(Dispatchers.IO) { cancellableResult {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(vm.store.export(snapshot).toByteArray()) }
                } }
                vm.notice = if (result.isSuccess) "Library exported" else "Couldn’t export your library. Please try another location."
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { cancellableResult {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val size = reader.read(buffer)
                        if (size < 0) break
                        require(out.length + size <= 2_000_000)
                        out.append(buffer, 0, size)
                    }
                    out.toString()
                }
            } }
            result.onSuccess(vm::importSubscriptions).onFailure { vm.notice = "Couldn’t read that file. Choose a subscriptions JSON file up to 2 MB." }
        }
    }
    LaunchedEffect(vm.notice) { vm.notice?.let { message ->
        snackbars.showSnackbar(message)
        if (vm.notice == message) vm.notice = null
    } }
    BackHandler(enabled = vm.searchOpen || vm.watchExpanded || vm.routes.size > 1 || vm.route.kind != RouteKind.HOME) { vm.back() }
    if (activity.inPip) {
        PlayerSurface(vm, Modifier.fillMaxSize(), controls = false)
        return
    }
    CompositionLocalProvider(LocalScrollChrome provides chrome) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Scaffold(
            topBar = { if (vm.route.kind != RouteKind.SHORTS) {
                Column(Modifier.background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars))
                    Column(Modifier.clipToBounds().layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        chrome.travelPx = placeable.height.toFloat().coerceAtLeast(1f)
                        val hidden = if (chromeEnabled) (placeable.height * chrome.fraction).toInt() else 0
                        layout(placeable.width, placeable.height - hidden) { placeable.placeRelative(0, -hidden) }
                    }) {
                        Header(vm)
                        if (vm.route.kind in setOf(RouteKind.HOME, RouteKind.SUBSCRIPTIONS)) DiscoveryTabs(
                            (listOf("Home", "Subs", "Music", "Live", "Podcasts", "Gaming", "Technology", "Nature", "Learning") + personalTopics).distinct(),
                            if (vm.route.kind == RouteKind.SUBSCRIPTIONS) "Subs" else vm.route.title.ifBlank { "Home" },
                        ) { label ->
                            if (label == "Subs") vm.navigate(Route(RouteKind.SUBSCRIPTIONS), true)
                            else vm.navigate(Route(RouteKind.HOME, when (label) { "Home" -> ""; "Live" -> "live now"; else -> "$label videos" }, if (label == "Home") "" else label), true)
                        }
                    }
                }
            } },
            bottomBar = { RivuBottomBar(vm, chrome, chromeEnabled) { openLink = true }
            }, containerColor = if (vm.route.kind == RouteKind.SHORTS) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background,
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().nestedScroll(chrome.connection)) {
                when (vm.route.kind) {
                    RouteKind.LIBRARY -> LibraryScreen(vm) { newPlaylist = true }
                    RouteKind.SETTINGS -> SettingsScreen(vm, { export.launch("revu-library.json") }, { import.launch("application/json") }, { clearHistory = true })
                    RouteKind.DOWNLOADS -> DownloadsScreen(vm)
                    RouteKind.SHORTS -> ShortsScreen(vm, activity)
                    else -> routeStates.SaveableStateProvider(vm.route.key) { FeedScreen(vm) }
                }
            }
        }
        if (vm.miniPlayerVisible && !vm.watchExpanded && vm.route.kind != RouteKind.SHORTS && !vm.searchOpen) {
            FloatingPlayerLayer(vm)
        }
        if (vm.searchOpen) SearchScreen(vm)
        AnimatedVisibility(vm.watchExpanded, enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 12 }, exit = ExitTransition.None) {
            if (vm.selected != null) WatchScreen(vm, activity)
        }
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (vm.watchExpanded) 8.dp else 88.dp))
    }
    }
    if (openLink) TextEntryDialog("Open a YouTube link", "Video, channel, or playlist URL", "Open", { openLink = false }) {
        if (it.trim().startsWith("https://")) { vm.search(it); openLink = false } else vm.notice = "Paste a complete https:// YouTube link."
    }
    if (newPlaylist) TextEntryDialog("New playlist", "Playlist name", "Create", { newPlaylist = false }) { vm.addPlaylist(it, null); newPlaylist = false }
    if (clearHistory) AlertDialog(onDismissRequest = { clearHistory = false }, title = { Text("Clear watch history?") },
        text = { Text("This removes watch history and resets the viewing signals used for recommendations on this device.") }, confirmButton = { TextButton({ vm.clearHistory(); clearHistory = false }) { Text("Clear history") } },
        dismissButton = { TextButton({ clearHistory = false }) { Text("Cancel") } })
    vm.menuVideo?.let { video -> VideoMenu(vm, video) }
    vm.playlistVideo?.let { video -> PlaylistPicker(vm, video) }
    vm.downloadOptions?.let { options -> DownloadPicker(vm, options) }
}

@Composable private fun RivuBottomBar(vm: RivuViewModel, chrome: ScrollChrome, chromeEnabled: Boolean, openLink: () -> Unit) {
    val short = vm.route.kind == RouteKind.SHORTS
    val background = if (short) Color.Black else MaterialTheme.colorScheme.surface
    val foreground = if (short) Color.White else MaterialTheme.colorScheme.onSurface
    Column(Modifier.background(background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        Column(Modifier.clipToBounds().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val hidden = if (chromeEnabled && vm.selected == null) (placeable.height * chrome.fraction).toInt() else 0
            layout(placeable.width, placeable.height - hidden) { placeable.placeRelative(0, 0) }
        }) {
            HorizontalDivider(thickness = .5.dp)
            Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                data class Nav(val label: String, val kind: RouteKind?, val icon: androidx.compose.ui.graphics.vector.ImageVector)
                val tabs = listOf(Nav("Home", RouteKind.HOME, Icons.Outlined.Home), Nav("Shorts", RouteKind.SHORTS, RivuIcons.Shorts),
                    Nav("Open link", null, Icons.Outlined.AddCircleOutline), Nav("You", RouteKind.LIBRARY, Icons.Outlined.AccountCircle))
                tabs.forEach { nav ->
                    val selected = when (nav.kind) {
                        RouteKind.LIBRARY -> vm.route.kind in setOf(RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.DOWNLOADS, RouteKind.LOCAL_PLAYLIST, RouteKind.SETTINGS)
                        RouteKind.HOME -> vm.route.kind in setOf(RouteKind.HOME, RouteKind.SUBSCRIPTIONS)
                        else -> vm.route.kind == nav.kind
                    }
                    val iconScale by animateFloatAsState(if (selected) 1f else .94f, animationSpec = tween(160), label = "navigation icon")
                    Column(Modifier.weight(1f).height(64.dp).selectable(selected = selected, role = Role.Tab, onClick = {
                        if (nav.kind == null) openLink() else vm.navigate(Route(nav.kind), true)
                    }).semantics { contentDescription = nav.label }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(when {
                            selected && nav.kind == RouteKind.HOME -> Icons.Filled.Home
                            else -> nav.icon
                        }, null, Modifier.size(if (nav.kind == null) 30.dp else 24.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale }, tint = foreground)
                        Text(nav.label, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, color = foreground,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
        Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable private fun Header(vm: RivuViewModel) {
    val route = vm.route
    if (route.kind == RouteKind.SEARCH) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Back", Icons.AutoMirrored.Outlined.ArrowBack) { vm.back() }
            Row(Modifier.weight(1f).height(40.dp).searchBox { vm.query = route.value; vm.searchOpen = true }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(route.value, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    val main = route.kind in setOf(RouteKind.HOME, RouteKind.LIBRARY, RouteKind.SUBSCRIPTIONS)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (main) {
            Row(Modifier.weight(1f).padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(RivuTokens.SpaceSmall), verticalAlignment = Alignment.CenterVertically) {
                RivuMark(Modifier.size(28.dp))
                Text("Revu", fontWeight = FontWeight.Bold, fontSize = 23.sp, letterSpacing = (-1).sp)
            }
        } else {
            IconAction("Back", Icons.AutoMirrored.Outlined.ArrowBack) { vm.back() }
            val title = if (route.kind == RouteKind.CHANNEL) vm.feeds[route.key]?.title?.ifBlank { routeTitle(route) } ?: routeTitle(route) else routeTitle(route)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        IconAction("Search", Icons.Outlined.Search) { vm.searchOpen = true }
        IconAction("Your library", Icons.Outlined.AccountCircle) { vm.navigate(Route(RouteKind.LIBRARY), true) }
    }
}
@Composable private fun Modifier.searchBox(onClick: () -> Unit): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
    .background(MaterialTheme.colorScheme.surfaceVariant)
    .clickable(onClickLabel = "Search", onClick = onClick)
fun routeTitle(route: Route) = when (route.kind) {
    RouteKind.HISTORY -> "History"
    RouteKind.SAVED -> "Watch later"
    RouteKind.LIKED -> "Liked videos"
    RouteKind.DOWNLOADS -> "Downloads"
    RouteKind.SETTINGS -> "Settings"
    RouteKind.SEARCH -> route.value
    RouteKind.CHANNEL -> route.title.ifBlank { "Channel" }
    else -> route.title.ifBlank { "Revu" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun FeedScreen(vm: RivuViewModel) {
    val route = vm.route
    val storedState = vm.feeds[route.key] ?: FeedState()
    var historySearch by remember(route.key) { mutableStateOf("") }
    var renamePlaylist by remember(route.key) { mutableStateOf(false) }
    var deletePlaylist by remember(route.key) { mutableStateOf(false) }
    var playlistSort by remember(route.key) { mutableStateOf(PlaylistSort.MANUAL) }
    var showPlaylistSort by remember(route.key) { mutableStateOf(false) }
    var showSearchFilters by remember(route.value) { mutableStateOf(false) }
    val searchFilters = if (route.kind == RouteKind.SEARCH) vm.searchFilters(route.value) else SearchRefinements()
    val refiningSearch = route.kind == RouteKind.SEARCH && (searchFilters.activeCount > 0 || route.filter in setOf("shorts", "live"))
    val local = remember(route.key, vm.library, historySearch) { when (route.kind) {
        RouteKind.HISTORY -> vm.library.history.filter { it.title.contains(historySearch, true) || it.author.contains(historySearch, true) }
        RouteKind.SAVED -> vm.library.saved
        RouteKind.LIKED -> vm.library.liked
        RouteKind.LOCAL_PLAYLIST -> vm.library.playlists.find { it.id == route.value }?.videos.orEmpty()
        else -> null
    } }
    val state = if (local != null) FeedState(items = local) else storedState
    val separateFormats = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST)
    var chosenShorts by rememberSaveable(route.key) { mutableStateOf<Boolean?>(if (route.filter == "shorts") true else null) }
    val hasShorts = state.items.any { it.kind == ItemKind.VIDEO && it.short }
    val hasVideos = state.items.any { it.kind == ItemKind.VIDEO && !it.short }
    val showingShorts = chosenShorts ?: (hasShorts && !hasVideos)
    val showFormatTabs = separateFormats && (hasShorts || showingShorts || route.kind == RouteKind.PLAYLIST)
    val listState = rememberLazyListState()
    LaunchedEffect(route.key) { vm.load(route) }
    LaunchedEffect(listState, route.key, state.items.size, state.hasMore, state.error, state.loading, refiningSearch) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { index ->
            if (!refiningSearch && index >= listState.layoutInfo.totalItemsCount - 4 && state.hasMore && !state.loading && state.error == null) vm.more(route)
        }
    }
    val tablet = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 680.dp.roundToPx() }
    val displayedItems = remember(state.items, playlistSort, searchFilters, route.kind, route.filter, showingShorts) {
        if (route.kind == RouteKind.SEARCH) refineSearchResults(searchItemsForType(state.items, route.filter), searchFilters, System.currentTimeMillis())
        else {
            val formatItems = when {
                separateFormats -> collectionItemsByFormat(state.items, showingShorts)
                route.kind == RouteKind.CHANNEL && route.filter in setOf("videos", "shorts", "livestreams") ->
                    collectionItemsByFormat(state.items, route.filter == "shorts")
                else -> state.items
            }
            sortPlaylist(formatItems, playlistSort)
        }
    }
    // The extractor cannot apply these refinements remotely. Look through a few
    // continuation pages automatically, but never silently exhaust the catalog.
    var automaticPages by remember(route.key, searchFilters) { mutableIntStateOf(0) }
    LaunchedEffect(route.key, searchFilters, displayedItems.size, state.hasMore, state.loading, state.error, automaticPages) {
        val sparseSearch = refiningSearch && displayedItems.size < 8
        val emptyLive = route.isLiveDiscovery() && displayedItems.isEmpty()
        if ((sparseSearch || emptyLive) && automaticPages < 3 && state.hasMore && !state.loading && state.error == null) {
            automaticPages++
            vm.more(route)
        }
    }
    val rows = remember(displayedItems, tablet) { if (tablet) displayedItems.chunked(2) else displayedItems.map { listOf(it) } }
    val previewNetworkAllowed = if (route.kind == RouteKind.HOME && vm.library.feedPreview != FeedPreviewMode.OFF) rememberFeedPreviewAllowed(vm.library.feedPreview) else false
    val previewEnabled = previewNetworkAllowed && !vm.searchOpen && !vm.watchExpanded && vm.selected == null &&
        vm.menuVideo == null && vm.playlistVideo == null && vm.downloadOptions == null
    val previewRows = remember(rows) {
        rows.mapNotNull { row ->
            val video = row.firstOrNull { it.kind == ItemKind.VIDEO && !it.short && it.duration > 0 }
            if (video == null) null else row.first().url to video.url
        }.toMap()
    }
    var previewUrl by remember(route.key) { mutableStateOf<String?>(null) }
    LaunchedEffect(listState, previewRows, previewEnabled) {
        previewUrl = null
        if (!previewEnabled) return@LaunchedEffect
        snapshotFlow {
            if (listState.isScrollInProgress) null else {
                val layout = listState.layoutInfo
                val visible = layout.visibleItemsInfo.mapNotNull { item ->
                    (item.key as? String)?.let { previewRows[it] }?.let { PreviewViewportItem(it, item.offset, item.size) }
                }
                visiblePreview(visible, layout.viewportStartOffset, layout.viewportEndOffset)
            }
        }.collectLatest { url ->
            previewUrl = null
            if (url != null) { delay(900); previewUrl = url }
        }
    }
    val refreshState = rememberPullToRefreshState()
    val refreshing = vm.refreshingFeeds.contains(route.key) && state.items.isNotEmpty()
    Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = refreshing, state = refreshState, enabled = local == null, onRefresh = { vm.load(route, true) })) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("video-feed"), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (route.kind == RouteKind.SEARCH) item(key = "search-filters", contentType = "search-filters") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { showSearchFilters = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(RivuIcons.Filters, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (searchFilters.activeCount > 0) "Filters (${searchFilters.activeCount})" else "Filters")
                    }
                    TopicChips(listOf("All", "Videos", "Shorts", "Live", "Channels", "Playlists"), route.filter.replaceFirstChar(Char::uppercase)) { vm.selectSearchType(it.lowercase()) }
                }
                if (refiningSearch) Text("Filtering loaded results", Modifier.padding(start = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (route.kind == RouteKind.HISTORY) item {
                OutlinedTextField(historySearch, { historySearch = it }, label = { Text("Search watch history") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(12.dp))
            }
            if (route.kind == RouteKind.CHANNEL) item { ChannelHeader(vm, state) }
            if (route.kind == RouteKind.CHANNEL && route.filter == "about" && !state.loading) item {
                Text("About", Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(state.description.ifBlank { "No channel description is available." }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED)) item {
                PlaylistHeader(
                    title = when (route.kind) {
                        RouteKind.SAVED -> "Watch later"
                        RouteKind.LIKED -> "Liked videos"
                        else -> state.title.ifBlank { route.title.ifBlank { "Playlist" } }
                    },
                    videos = displayedItems,
                    hasMore = state.hasMore,
                    local = route.kind != RouteKind.PLAYLIST,
                    onPlay = {
                        val firstVideo = displayedItems.indexOfFirst { it.kind == ItemKind.VIDEO && !it.short }
                        vm.playPlaylist(displayedItems, if (firstVideo >= 0) firstVideo else displayedItems.indexOfFirst { it.kind == ItemKind.VIDEO })
                    },
                    onShuffle = if (!state.hasMore && displayedItems.count { it.kind == ItemKind.VIDEO && !it.short } > 1)
                        ({ vm.playPlaylist(displayedItems.filter { it.kind == ItemKind.VIDEO && !it.short }.shuffled()) }) else null,
                )
                if (route.kind != RouteKind.PLAYLIST) OutlinedButton({ showPlaylistSort = true }, Modifier.padding(start = 16.dp, top = 4.dp)) {
                    Text(playlistSort.label); Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(20.dp))
                }
                if (route.kind == RouteKind.LOCAL_PLAYLIST) Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton({ renamePlaylist = true }) { Text("Rename") }
                    TextButton({ deletePlaylist = true }) { Text("Delete") }
                }
            }
            if (showFormatTabs) item(key = "collection-format", contentType = "collection-format") {
                TopicChips(listOf("Videos", "Shorts"), if (showingShorts) "Shorts" else "Videos") { chosenShorts = it == "Shorts" }
            }
            if (route.kind == RouteKind.SUBSCRIPTIONS) {
                item { SubscriptionRow(vm) }
                item { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Latest from your channels", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    IconAction("Refresh subscriptions", Icons.Outlined.Refresh) { vm.load(route, true) }
                } }
            }
            if (state.loading && state.items.isEmpty()) item { FeedSkeleton(columns = if (tablet) 2 else 1) }
            if (!state.loading && displayedItems.isEmpty() && state.error == null && !(route.kind == RouteKind.CHANNEL && route.filter == "about")) item {
                val copy = when (route.kind) {
                    RouteKind.HISTORY -> "Your watch history" to if (showingShorts) "Shorts you watch will appear here." else "Videos you watch will appear here."
                    RouteKind.SAVED -> "Save something for later" to if (showingShorts) "Saved Shorts will appear here." else "Use Save on a video to keep it in Watch later."
                    RouteKind.LIKED -> "Your favorites live here" to if (showingShorts) "Liked Shorts will appear here." else "Like a video to add it to this device’s collection."
                    RouteKind.SUBSCRIPTIONS -> "Your channels, together" to "Search for a channel and subscribe to see its latest videos here."
                    RouteKind.LOCAL_PLAYLIST -> "This playlist is empty" to "Add videos using the menu beside any video."
                    RouteKind.SEARCH -> if (refiningSearch && state.items.isNotEmpty()) "No matches in loaded results" to "Change your filters or load more results." else "No results" to "Try a different search or another filter."
                    else -> if (route.isLiveDiscovery()) "No live streams found" to "Refresh or load more to look for broadcasts happening now."
                        else "No videos here yet" to "Try refreshing or searching for something you enjoy."
                }
                if ((route.kind == RouteKind.SEARCH && refiningSearch || separateFormats || route.isLiveDiscovery()) && state.hasMore) EmptyState(copy.first, copy.second, action = "Load more results", onAction = { vm.more(route) })
                else EmptyState(copy.first, copy.second, action = "Search videos", onAction = { vm.searchOpen = true })
            }
            items(rows, key = { it.first().url }, contentType = { it.first().kind }) { row ->
                if (tablet) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { video ->
                            Box(Modifier.weight(1f)) {
                                FeedVideoCard(video, vm, route, displayedItems, previewUrl == video.url)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                } else {
                    FeedVideoCard(row.first(), vm, route, displayedItems, previewUrl == row.first().url)
                }
            }
            state.error?.let { message -> item { ErrorState(message, vm::retryFeed) } }
            if (state.loading && state.items.isNotEmpty()) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
            else if (state.hasMore && state.error == null && !(refiningSearch && displayedItems.isEmpty())) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton({ vm.more(route) }) { Text(if (refiningSearch) "Load more results" else "Load more") } } }
            else if (!state.hasMore && state.items.isNotEmpty() && local == null) item { Text("You’re all caught up", Modifier.fillMaxWidth().padding(24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (local == null) PullToRefreshDefaults.Indicator(state = refreshState, isRefreshing = refreshing,
            modifier = Modifier.align(Alignment.TopCenter), color = MaterialTheme.colorScheme.primary,
            containerColor = MaterialTheme.colorScheme.surface)
    }
    if (renamePlaylist) TextEntryDialog("Rename playlist", "New name", "Save", { renamePlaylist = false }) {
        vm.renamePlaylist(route.value, it); renamePlaylist = false
    }
    if (showSearchFilters) SearchFilterSheet(route.filter, searchFilters, { showSearchFilters = false }) { type, filters ->
        showSearchFilters = false
        vm.applySearchFilters(route.value, type, filters)
    }
    if (showPlaylistSort) ChoiceDialog("Sort playlist", PlaylistSort.entries.map { it.label }, playlistSort.label, { showPlaylistSort = false }) { label ->
        playlistSort = PlaylistSort.entries.first { it.label == label }; showPlaylistSort = false
    }
    if (deletePlaylist) AlertDialog(onDismissRequest = { deletePlaylist = false }, title = { Text("Delete playlist?") },
        text = { Text("Delete “${route.title}” from this device?") },
        confirmButton = { TextButton({ deletePlaylist = false; vm.deletePlaylist(route.value) }) { Text("Delete") } },
        dismissButton = { TextButton({ deletePlaylist = false }) { Text("Cancel") } })
}

@Composable private fun FeedVideoCard(video: Video, vm: RivuViewModel, route: Route, displayedItems: List<Video>, preview: Boolean) {
    VideoCard(video, { if (route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED) && video.kind == ItemKind.VIDEO) vm.playPlaylist(displayedItems, displayedItems.indexOf(video)) else vm.open(video) }, { if (video.authorUrl.isNotBlank()) vm.navigate(Route(RouteKind.CHANNEL, video.authorUrl, video.author)) }, { vm.menuVideo = video },
        compact = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST),
        preview = if (preview) ({ FeedPreview(video, vm.repository) }) else null)
}

@Composable private fun PlaylistHeader(title: String, videos: List<Video>, hasMore: Boolean, local: Boolean, onPlay: () -> Unit, onShuffle: (() -> Unit)?) {
    val hasShorts = videos.any { it.kind == ItemKind.VIDEO && it.short }
    val hasVideos = videos.any { it.kind == ItemKind.VIDEO && !it.short }
    Column(Modifier.fillMaxWidth().background(
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surface))
    ).padding(horizontal = 16.dp, vertical = 16.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            val cover = videos.firstOrNull { it.kind == ItemKind.VIDEO }
            if (cover != null) VideoThumbnail(cover) else Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Playlist · ${if (local) "On this device · " else ""}${videos.size}${if (hasMore) "+" else ""} ${if (hasShorts && !hasVideos) "Shorts" else "videos"}",
            Modifier.padding(top = 6.dp, bottom = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPlay, enabled = videos.any { it.kind == ItemKind.VIDEO }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
                Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(8.dp))
                Text(if (hasShorts && hasVideos) "Play videos" else if (hasShorts) "Watch Shorts" else "Play all")
            }
            if (onShuffle != null) FilledTonalButton(onClick = onShuffle, enabled = videos.count { it.kind == ItemKind.VIDEO } > 1, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Shuffle")
            }
        }
        if (hasShorts) Text("Shorts open in the Shorts feed.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun ChannelHeader(vm: RivuViewModel, state: FeedState) {
    Column {
        if (state.banner.isNotBlank()) coil.compose.AsyncImage(state.banner, null,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(96.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(state.avatar, state.title, Modifier.size(72.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title.ifBlank { vm.route.title }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val handle = remember(vm.route.value) { vm.route.value.substringAfter("/@", "").substringBefore('/').substringBefore('?') }
                if (handle.isNotBlank()) Text("@$handle", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (state.subscribers >= 0) Text("${compactCount(state.subscribers)} subscribers", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.description.isNotBlank() && vm.route.filter != "about") Text(state.description, Modifier.fillMaxWidth().clickable(onClickLabel = "About this channel") { vm.selectChannelTab("about") }.padding(horizontal = 16.dp, vertical = 6.dp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val subscribed = vm.library.subscriptions.any { it.url == vm.route.value }
        Button({ vm.subscribe(Subscription(vm.route.value, state.title, state.avatar)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = state.title.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = if (subscribed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.onSurface,
                contentColor = if (subscribed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface)) { Text(if (subscribed) "Subscribed" else "Subscribe") }
        if (state.channelTabs.isNotEmpty()) {
            val selected = state.channelTabs.indexOf(vm.route.filter).coerceAtLeast(0)
            ScrollableTabRow(selectedTabIndex = selected, edgePadding = 12.dp, containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
                state.channelTabs.forEach { tab ->
                    val label = when (tab) { "livestreams" -> "Live"; else -> tab.replaceFirstChar(Char::uppercase) }
                    Tab(selected = vm.route.filter == tab, onClick = { vm.selectChannelTab(tab) },
                        selectedContentColor = MaterialTheme.colorScheme.onSurface, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        text = { Text(label) })
                }
            }
        } else HorizontalDivider()
    }
}
@Composable private fun SubscriptionRow(vm: RivuViewModel) {
    LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(vm.library.subscriptions, key = { it.url }, contentType = { "subscription" }) { sub ->
            Column(Modifier.width(72.dp).clickable { vm.navigate(Route(RouteKind.CHANNEL, sub.url, sub.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(sub.avatar, sub.name, Modifier.size(56.dp))
                Text(sub.name, Modifier.padding(top = RivuTokens.SpaceSmall), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    }
}
