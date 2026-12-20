@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.ui.res.stringResource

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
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
    var notificationDialog by remember { mutableStateOf<String?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.uploadNotifications(granted)
        if (!granted) vm.notice = "Enable notifications in Android settings to receive channel alerts."
    }
    LaunchedEffect(vm.libraryReady, vm.library.subscriptions.size, vm.uploadNotificationsEnabled) {
        if (vm.libraryReady && vm.library.subscriptions.isNotEmpty() && vm.uploadNotificationsEnabled &&
            !UploadNotifications.permissionGranted(context) && !UploadNotifications.asked(context)) {
            vm.requestUploadNotificationPermission = true
        }
    }
    LaunchedEffect(vm.requestUploadNotificationPermission) {
        if (vm.requestUploadNotificationPermission) {
            vm.requestUploadNotificationPermission = false
            if (UploadNotifications.permissionGranted(context)) vm.uploadNotifications(true)
            else {
                val canAsk = android.os.Build.VERSION.SDK_INT >= 33 &&
                    (!UploadNotifications.asked(context) || androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, android.Manifest.permission.POST_NOTIFICATIONS))
                notificationDialog = if (canAsk) "request" else "settings"
            }
        }
    }
    val chrome = remember(scope) { ScrollChrome(scope) }
    val chromeEnabled = vm.route.kind in setOf(RouteKind.HOME, RouteKind.SEARCH, RouteKind.SUBSCRIPTIONS, RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED) && !vm.watchExpanded && !vm.searchOpen
    SideEffect { chrome.enabled = chromeEnabled }
    LaunchedEffect(vm.route.key, vm.searchOpen, vm.watchExpanded) { chrome.show() }
    var scrollToTopSignal by remember { mutableIntStateOf(0) }
    val snackbars = remember { SnackbarHostState() }
    var openLink by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf(false) }
    var clearHistory by remember { mutableStateOf(false) }
    val routeStates = rememberSaveableStateHolder()

    var minimizeProgress by remember { mutableFloatStateOf(0f) }
    var settlingPlayer by remember { mutableStateOf(false) }
    var transitionFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(vm.watchExpanded, vm.selected?.url) {
        if (vm.watchExpanded || vm.selected == null) transitionFrame = null
    }
    val watchView = remember { arrayOfNulls<androidx.media3.ui.PlayerView>(1) }
    fun settlePlayer(minimize: Boolean) {
        if (settlingPlayer) return
        settlingPlayer = true
        scope.launch {
            animate(minimizeProgress, if (minimize) 1f else 0f, animationSpec = tween(280, easing = FastOutSlowInEasing)) { value, _ -> minimizeProgress = value }
            if (minimize && vm.watchExpanded) {
                // Keep the last decoded frame visible while Media3 attaches the
                // replacement TextureView in the floating player.
                val texture = watchView[0]?.videoSurfaceView as? android.view.TextureView
                transitionFrame = runCatching {
                    texture?.takeIf { it.isAvailable }?.getBitmap(600, 338)?.asImageBitmap()
                }.getOrNull()
                vm.minimizePlayer()
            }
            // Keep the outgoing watch screen at its final position until Compose
            // has actually removed it. Resetting here can draw the old screen at
            // full size for a frame after the mini-player is already visible.
            if (!minimize || vm.watchExpanded) minimizeProgress = 0f
            settlingPlayer = false
        }
    }
    vm.editing?.let{FeedEditor(vm,it)}
    LaunchedEffect(vm.route.key, vm.libraryReady) {
        var liveCheck = System.currentTimeMillis()
        while (vm.libraryReady) {
            vm.recheck()
            val now = System.currentTimeMillis()
            if (vm.route.isLiveDiscovery() && !vm.homeScrolling && now - liveCheck >= 3 * 60_000L && vm.feeds[vm.route.key]?.loading != true) {
                liveCheck = now
                vm.load(vm.route, refresh = true, userRefresh = false)
            }
            val expiry = when (vm.route.destination.agePolicy()) {
                AgePolicy.RECENT_ONLY -> vm.feeds[vm.route.key]?.items?.minOfOrNull {
                    it.uploadedAt + vm.library.prefs.hours * HOUR - it.uncertainty + 1
                }
                AgePolicy.LIVE_ONLY -> vm.feeds[vm.route.key]?.items?.minOfOrNull { it.observed + 5 * 60_000L }
                AgePolicy.ALL_ERAS, AgePolicy.UNRESTRICTED -> null
            }
            delay(if (expiry == null) 15_000L else (expiry - now).coerceIn(2_000L, 15_000L))
        }
    }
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
    val undoLabel = stringResource(R.string.undo_rec)
    LaunchedEffect(vm.notice, vm.undo) {
        vm.notice?.let { message ->
            val action = vm.undo
            if (snackbars.showSnackbar(message, actionLabel = action?.let { undoLabel }, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                action?.invoke()
            }
            vm.expireUndo(action)
            if (vm.notice == message) vm.notice = null
        }
    }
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
                        if (vm.route.kind in setOf(RouteKind.HOME, RouteKind.SUBSCRIPTIONS)) FeedBar(vm)
                    }
                }
            } },
            bottomBar = { if (vm.route.kind != RouteKind.SHORTS) RivuBottomBar(vm, chrome, chromeEnabled, openLink = { openLink = true }, onHomeReselect = { scrollToTopSignal++ }) },
            containerColor = if (vm.route.kind == RouteKind.SHORTS) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background,
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().nestedScroll(chrome.connection)) {
                when (vm.route.kind) {
                    RouteKind.LIBRARY -> LibraryScreen(vm) { newPlaylist = true }
                    RouteKind.SETTINGS -> SettingsScreen(vm, { export.launch("rivu-library.json") }, { import.launch("application/json") }, { clearHistory = true })
                    RouteKind.DOWNLOADS -> DownloadsScreen(vm)
                    RouteKind.SHORTS -> ShortsScreen(vm, activity)
                    else -> routeStates.SaveableStateProvider(vm.route.key) { FeedScreen(vm, scrollToTopSignal) }
                }
            }
        }
        if (vm.miniPlayerVisible && !vm.watchExpanded && vm.route.kind != RouteKind.SHORTS && !vm.searchOpen) {
            val frame = transitionFrame
            FloatingPlayerLayer(vm, frame) { if (transitionFrame === frame) transitionFrame = null }
        }
        if (vm.searchOpen) SearchScreen(vm)
        AnimatedVisibility(vm.watchExpanded, enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 12 }, exit = ExitTransition.None) {
            if (vm.selected != null) BoxWithConstraints(Modifier.fillMaxSize()) {
                DisposableEffect(Unit) {
                    onDispose { minimizeProgress = 0f }
                }
                val density = LocalDensity.current
                val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val height = constraints.maxHeight.toFloat()
                val margin = with(density) { 12.dp.toPx() }
                val miniWidth = minOf(with(density) { 200.dp.toPx() }, (width - margin * 2).coerceAtLeast(1f))
                val finalScale = miniWidth / width
                val targetX = width - miniWidth - margin
                val targetY = height - WindowInsets.navigationBars.getBottom(density) - with(density) { 64.dp.toPx() } - margin - miniWidth * 9f / 16f
                val topInset = WindowInsets.statusBars.getTop(density).toFloat()
                WatchScreen(vm, activity, modifier = Modifier.graphicsLayer {
                    val progress = minimizeProgress
                    val currentScale = 1f - progress * (1f - finalScale)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = currentScale; scaleY = currentScale
                    translationX = targetX * progress
                    translationY = (targetY - topInset * finalScale) * progress
                }, minimizeProgressProvider = { minimizeProgress }, minimizeScaleProvider = { 1f - minimizeProgress * (1f - finalScale) },
                    onPlayerView = { watchView[0] = it }, onMinimize = { settlePlayer(true) },
                    onDragProgress = { if (!settlingPlayer) minimizeProgress = it },
                    onDragFinished = { settlePlayer(it) })
            }
        }
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (vm.watchExpanded) 8.dp else 88.dp))
    }
    }
    if (openLink) TextEntryDialog("Open a YouTube link", "Video, channel, or playlist URL", "Open", { openLink = false }) { raw ->
        val link = extractYoutubeLink(raw)
        if (link != null) { vm.search(link); openLink = false } else vm.notice = "Paste a complete YouTube video, Short, channel, or playlist link."
    }
    if (newPlaylist) TextEntryDialog("New playlist", "Playlist name", "Create", { newPlaylist = false }) { vm.addPlaylist(it, null); newPlaylist = false }
    if (clearHistory) AlertDialog(onDismissRequest = { clearHistory = false }, title = { Text("Clear watch history?") },
        text = { Text("This removes watch history and resets the viewing signals used for recommendations on this device.") }, confirmButton = { TextButton({ vm.clearHistory(); clearHistory = false }) { Text("Clear history") } },
        dismissButton = { TextButton({ clearHistory = false }) { Text("Cancel") } })
    vm.menuVideo?.let { video -> VideoMenu(vm, video) }
    vm.playlistVideo?.let { video -> PlaylistPicker(vm, video) }
    vm.downloadOptions?.let { options -> DownloadPicker(vm, options) }
    notificationDialog?.let { kind ->
        AlertDialog(onDismissRequest = { notificationDialog = null; vm.uploadNotifications(false) },
            title = { Text("New videos from your channels") },
            text = { Text(if (kind == "request") "Allow notifications to hear when a subscribed channel publishes a video. You can change this in Settings." else "Notifications are blocked. Open Android settings to allow channel upload alerts.") },
            confirmButton = { TextButton(onClick = {
                notificationDialog = null
                if (kind == "request" && android.os.Build.VERSION.SDK_INT >= 33) {
                    UploadNotifications.markAsked(context)
                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    vm.uploadNotifications(true)
                    context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:${context.packageName}")))
                }
            }) { Text(if (kind == "request") "Allow" else "Open settings") } },
            dismissButton = { TextButton(onClick = { notificationDialog = null; vm.uploadNotifications(false) }) { Text("Not now") } })
    }
}

private data class BottomNavItem(val label: String, val kind: RouteKind?, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val bottomNavItems = listOf(
    BottomNavItem("Home", RouteKind.HOME, Icons.Outlined.Home),
    BottomNavItem("Open link", null, Icons.Outlined.AddCircleOutline),
    BottomNavItem("You", RouteKind.LIBRARY, Icons.Outlined.AccountCircle),
)

@Composable private fun RivuBottomBar(vm: RivuViewModel, chrome: ScrollChrome, chromeEnabled: Boolean, openLink: () -> Unit, onHomeReselect: () -> Unit) {
    val background = MaterialTheme.colorScheme.surface
    val foreground = MaterialTheme.colorScheme.onSurface
    Column(Modifier.background(background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        Column(Modifier.clipToBounds().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val hidden = if (chromeEnabled && vm.selected == null) (placeable.height * chrome.fraction).toInt() else 0
            layout(placeable.width, placeable.height - hidden) { placeable.placeRelative(0, 0) }
        }) {
            HorizontalDivider(thickness = .5.dp)
            Row(Modifier.fillMaxWidth().selectableGroup().testTag("bottom-nav"), verticalAlignment = Alignment.CenterVertically) {
                bottomNavItems.forEach { nav ->
                    val selected = when (nav.kind) {
                        RouteKind.LIBRARY -> vm.route.kind in setOf(RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.DOWNLOADS, RouteKind.LOCAL_PLAYLIST, RouteKind.SETTINGS)
                        RouteKind.HOME -> vm.route.kind in setOf(RouteKind.HOME, RouteKind.SUBSCRIPTIONS)
                        else -> vm.route.kind == nav.kind
                    }
                    val iconScale by animateFloatAsState(if (selected) 1f else .94f, animationSpec = tween(160), label = "navigation icon")
                    Column(Modifier.weight(1f).height(64.dp).selectable(selected = selected, role = Role.Tab, onClick = {
                        if (nav.kind == null) openLink()
                        else if (nav.kind == RouteKind.HOME && vm.route == Route.home()) onHomeReselect()
                        else vm.navigate(Route(nav.kind), true)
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
                Text("Rivu", fontWeight = FontWeight.Bold, fontSize = 23.sp, letterSpacing = (-1).sp)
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
    else -> route.title.ifBlank { "Rivu" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun FeedScreen(vm: RivuViewModel, scrollToTopSignal: Int = 0) {
    val route = vm.route
    val storedState = vm.feeds[route.key] ?: FeedState()
    var historySearch by remember(route.key) { mutableStateOf("") }
    var renamePlaylist by remember(route.key) { mutableStateOf(false) }
    var deletePlaylist by remember(route.key) { mutableStateOf(false) }
    var playlistSort by remember(route.key) { mutableStateOf(PlaylistSort.MANUAL) }
    var showPlaylistSort by remember(route.key) { mutableStateOf(false) }
    var showSearchFilters by remember(route.value) { mutableStateOf(false) }
    val searchFilters = if (route.kind == RouteKind.SEARCH) vm.searchFilters(route.value) else SearchRefinements()
    val refiningSearch = route.kind == RouteKind.SEARCH && (searchFilters.activeCount > 0 || route.filter == "live")
    val local = remember(route.key, vm.library, historySearch) { when (route.kind) {
        RouteKind.HISTORY -> vm.library.history.filter { it.title.contains(historySearch, true) || it.author.contains(historySearch, true) }
        RouteKind.SAVED -> vm.library.saved
        RouteKind.LIKED -> vm.library.liked
        RouteKind.LOCAL_PLAYLIST -> vm.library.playlists.find { it.id == route.value }?.videos.orEmpty()
        else -> null
    } }
    val provider=if(route.kind==RouteKind.SEARCH && vm.providerOrder) vm.original(route.key) else null
    val state = if (local != null) FeedState(items = local) else if(provider!=null) storedState.copy(items=provider) else storedState
    val separateFormats = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST)
    var chosenShorts by rememberSaveable(route.key) { mutableStateOf<Boolean?>(if (route.filter == "shorts") true else null) }
    val hasShorts = state.items.any { it.kind == ItemKind.VIDEO && it.short }
    val hasVideos = state.items.any { it.kind == ItemKind.VIDEO && !it.short }
    val showingShorts = chosenShorts ?: (hasShorts && !hasVideos)
    val showFormatTabs = separateFormats && (hasShorts || showingShorts || route.kind == RouteKind.PLAYLIST)
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0 && route == Route.home()) listState.animateScrollToItem(0)
    }
    LaunchedEffect(route.key) { vm.load(route) }
    LaunchedEffect(route.key,listState) {
        if(route.kind==RouteKind.HOME) try {
            snapshotFlow {listState.isScrollInProgress}.collect{vm.homeScrolling=it; if(it && route==Route(RouteKind.HOME)) vm.lockViewport()}
        } finally {vm.homeScrolling=false}
    }
    val density = LocalDensity.current
    val widthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val columns = when {
        route.kind==RouteKind.SUBSCRIPTIONS -> 1
        widthDp >= 1000.dp -> 3
        widthDp >= 680.dp -> 2
        else -> 1
    }
    val feedScope = rememberCoroutineScope()
    LaunchedEffect(listState, route.key, state.items.size, state.hasMore, state.error, state.loading, refiningSearch) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { index ->
            if (!refiningSearch && state.items.isNotEmpty() && index >= listState.layoutInfo.totalItemsCount - 4 && state.hasMore && !state.loading && state.error == null) vm.more(route)
        }
    }
    val displayedItems = remember(state.items, playlistSort, searchFilters, route.kind, route.filter, showingShorts) {
        if (route.kind == RouteKind.SEARCH) refineSearchResults(searchItemsForType(state.items, route.filter), searchFilters, System.currentTimeMillis())
        else {
            val baseItems = state.items
            val formatItems = when {
                separateFormats -> collectionItemsByFormat(baseItems, showingShorts)
                route.kind == RouteKind.CHANNEL && route.filter in setOf("videos", "shorts", "livestreams") ->
                    collectionItemsByFormat(baseItems, route.filter == "shorts")
                else -> baseItems
            }
            sortPlaylist(formatItems, playlistSort)
        }
    }
    // The extractor cannot apply these refinements remotely. Look through a few
    // continuation pages automatically, but never silently exhaust the catalog.
    var automaticPages by remember(route.key, searchFilters) { mutableIntStateOf(0) }
    LaunchedEffect(route.key, searchFilters, displayedItems.size, state.hasMore, state.loading, state.error, automaticPages) {
        val sparseSearch = refiningSearch && displayedItems.size < 8
        val emptyLive = route.suggested && displayedItems.size<2
        if ((sparseSearch || emptyLive) && automaticPages < 3 && state.hasMore && !state.loading && state.error == null) {
            automaticPages++
            vm.more(route)
        }
    }
    val rows = remember(displayedItems, columns,route.kind) { if(route.kind==RouteKind.SUBSCRIPTIONS) groups(displayedItems) else if (columns > 1) displayedItems.chunked(columns) else displayedItems.map { listOf(it) } }
    LaunchedEffect(listState, route.key, rows, columns) {
        if (route == Route(RouteKind.HOME) && rows.isNotEmpty()) {
            val rowIndexByKey = rows.mapIndexed { idx, row -> row.first().url to idx }.toMap()
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo.mapNotNull { rowIndexByKey[it.key as? String] }.maxOrNull() ?: -1
            }.collect { maxRow ->
                if (maxRow >= 0) vm.markHomeSeen((maxRow + 1) * columns - 1)
            }
        }
    }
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
    var chooseTopics by remember{mutableStateOf(false)}
    if(chooseTopics) RecommendationSettings(vm){chooseTopics=false}
    val activity=androidx.activity.compose.LocalActivity.current as? MainActivity
    val foreground by activity?.lifecycle?.currentStateFlow?.collectAsState() ?: remember{mutableStateOf(androidx.lifecycle.Lifecycle.State.RESUMED)}
    LaunchedEffect(listState,rows,foreground,vm.watchExpanded,vm.searchOpen,vm.menuVideo,vm.editing,chooseTopics,vm.library.prefs.learning) {
        if(route.kind !in listOf(RouteKind.HOME,RouteKind.SUBSCRIPTIONS,RouteKind.SEARCH) ||
            !vm.library.prefs.learning || vm.watchExpanded || vm.searchOpen || vm.menuVideo!=null || vm.editing!=null || chooseTopics ||
            foreground!=androidx.lifecycle.Lifecycle.State.RESUMED) return@LaunchedEffect
        val keys=rows.associateBy{it.first().url}
        snapshotFlow {
            val info=listState.layoutInfo
            if(listState.isScrollInProgress) emptyList() else info.visibleItemsInfo.filter {
                minOf(info.viewportEndOffset,it.offset+it.size)-maxOf(info.viewportStartOffset,it.offset)>it.size*.65
            }.flatMap {keys[it.key]?.take(columns)?.filter{it.kind==ItemKind.VIDEO}.orEmpty()}.map{it.url}
        }.collectLatest { urls -> delay(2500);urls.forEach(vm::impression) }
    }
    val refreshState = rememberPullToRefreshState()
    val refreshing = vm.refreshingFeeds.contains(route.key) && state.items.isNotEmpty()
    val whyChannelLabel = stringResource(R.string.smart_channel)
    val continueResume = if (route == Route(RouteKind.HOME) && !vm.library.prefs.privateMode) vm.continueWatching else null
    Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = refreshing, state = refreshState, enabled = local == null, onRefresh = { vm.load(route, refresh = true, userRefresh = true) })) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("video-feed"), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (route.isMusicDestination() && !MusicPolicy.hasMusicHistory(vm.library) && vm.library.prefs.learning) item(key = "music-cold-start", contentType = "onboarding") {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pick optional music styles", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Music recommends tracks from any year based on your taste — choose genres or listen to start personalizing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MusicPolicy.coldStartChoices.forEach { choice ->
                                val selectedChoice = choice in vm.library.prefs.musicSeeds
                                FilterChip(
                                    selected = selectedChoice,
                                    onClick = {
                                        val next = if (selectedChoice) vm.library.prefs.musicSeeds - choice else (vm.library.prefs.musicSeeds + choice).takeLast(6)
                                        vm.preferences(vm.library.prefs.copy(musicSeeds = next))
                                    },
                                    label = { Text(choice) },
                                )
                            }
                        }
                    }
                }
            }
            if(state.items.isEmpty() && route==Route(RouteKind.HOME) && !vm.library.prefs.onboarded && vm.library.history.isEmpty() && vm.library.prefs.learning) item(key="interests", contentType="onboarding") {
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton({chooseTopics=true}) {Text(stringResource(R.string.manage_topics))}
                        TextButton({vm.preferences(vm.library.prefs.copy(onboarded=true))}) {Text(stringResource(R.string.skip_rec))}
                    }
                }
            }
            if (continueResume != null && rows.isEmpty()) item(key = "continue-watching", contentType = "banner") {
                ContinueWatchingCard(continueResume.first, continueResume.second, onResume = { vm.openVideo(continueResume.first) }, onDismiss = vm::dismissContinueWatching)
            }
            if (route.kind == RouteKind.SEARCH) item(key = "search-filters", contentType = "search-filters") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { showSearchFilters = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(RivuIcons.Filters, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (searchFilters.activeCount > 0) "Filters (${searchFilters.activeCount})" else "Filters")
                    }
                    TopicChips(listOf("All", "Videos", "Shorts", "Live", "Channels", "Playlists"), route.filter.replaceFirstChar(Char::uppercase)) { vm.selectSearchType(it.lowercase()) }
                }
                if(vm.original(route.key)!=null) TextButton({vm.providerOrder=!vm.providerOrder}) {
                    Text(stringResource(if(vm.providerOrder) R.string.local_order else R.string.provider_order))
                }
                if (refiningSearch) Text("Filtering loaded results", Modifier.padding(start = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (route.kind == RouteKind.HISTORY) item(key = "history-search", contentType = "search-input") {
                OutlinedTextField(historySearch, { historySearch = it }, label = { Text("Search watch history") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(12.dp))
            }
            if (route.kind == RouteKind.CHANNEL) item(key = "channel-header", contentType = "channel-header") { ChannelHeader(vm, state) }
            if (route.kind == RouteKind.CHANNEL && route.filter == "about" && !state.loading) item(key = "channel-about", contentType = "channel-about") {
                Text("About", Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(state.description.ifBlank { "No channel description is available." }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED)) item(key = "playlist-header", contentType = "playlist-header") {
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
                item(key = "subs-row", contentType = "subs-row") { SubscriptionRow(vm) }
                item(key = "subs-header", contentType = "section-header") { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Latest from your channels", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    IconAction("Refresh subscriptions", Icons.Outlined.Refresh) { vm.load(route, true) }
                } }
            }
            if (state.loading && state.items.isEmpty()) item(key = "feed-skeleton", contentType = "skeleton") { FeedSkeleton(columns = columns) }
            if (!state.loading && displayedItems.isEmpty() && state.error == null && !(route.kind == RouteKind.CHANNEL && route.filter == "about")) item(key = "feed-empty", contentType = "empty") {
                val copy = when (route.kind) {
                    RouteKind.HISTORY -> "Your watch history" to if (showingShorts) "Shorts you watch will appear here." else "Videos you watch will appear here."
                    RouteKind.SAVED -> "Save something for later" to if (showingShorts) "Saved Shorts will appear here." else "Use Save on a video to keep it in Watch later."
                    RouteKind.LIKED -> "Your favorites live here" to if (showingShorts) "Liked Shorts will appear here." else "Like a video to add it to this device’s collection."
                    RouteKind.HOME -> when (route.destination) {
                        DestinationId.MUSIC -> "Your music feed" to "Like songs, save tracks, or pick a style above to hear music from any era."
                        DestinationId.LIVE -> "No live streams found" to "Refresh or load more to look for broadcasts happening now."
                        else -> "No suggestions yet" to "Try refreshing or choosing more interests. Your freshness setting covers the last " + vm.library.prefs.hours + " hours."
                    }
                    RouteKind.SUBSCRIPTIONS -> if(vm.library.subscriptions.isNotEmpty()) "You’re caught up" to "No recent uploads from your channels." else "Your channels, together" to "Search for a channel and subscribe to see its latest videos here."
                    RouteKind.LOCAL_PLAYLIST -> "This playlist is empty" to "Add videos using the menu beside any video."
                    RouteKind.SEARCH -> if (refiningSearch && state.items.isNotEmpty()) "No matches in loaded results" to "Change your filters or load more results." else "No results" to "Try a different search or another filter."
                    else -> if (route.isLiveDiscovery()) "No live streams found" to "Refresh or load more to look for broadcasts happening now."
                        else "No videos here yet" to "Try refreshing or searching for something you enjoy."
                }
                if(route.suggested && !(route.kind==RouteKind.SUBSCRIPTIONS && vm.library.subscriptions.isEmpty())) {
                    EmptyState(copy.first,copy.second,action="Refresh",onAction={vm.load(route,true,true)})
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
                        TextButton({vm.editing=UserFeed()}){Text("Manage feeds")}
                        TextButton({chooseTopics=true}){Text("Interests")}
                    }
                } else if ((route.kind == RouteKind.SEARCH && refiningSearch || separateFormats || route.isLiveDiscovery()) && state.hasMore) EmptyState(copy.first, copy.second, action = "Load more results", onAction = { vm.more(route) })
                else EmptyState(copy.first, copy.second, action = "Search videos", onAction = { vm.searchOpen = true })
            }
            itemsIndexed(rows, key = { _, row -> row.first().url }, contentType = { _, row -> row.first().kind }) { rowIndex, row ->
                Column(Modifier.fillMaxWidth()) {
                    if (columns > 1) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEachIndexed { colIndex, video ->
                                Box(Modifier.weight(1f)) {
                                    FeedVideoCard(video, rowIndex * columns + colIndex, vm, route, displayedItems, previewUrl == video.url)
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    } else {
                        FeedVideoCard(row.first(), rowIndex, vm, route, displayedItems, previewUrl == row.first().url)
                    }
                    if(rowIndex==0 && continueResume!=null) ContinueWatchingCard(continueResume.first,continueResume.second,
                        onResume={vm.openVideo(continueResume.first)},onDismiss=vm::dismissContinueWatching)
                    if(route.kind==RouteKind.SUBSCRIPTIONS && row.size>1) {
                        var expanded by rememberSaveable(row.first().url){mutableStateOf(false)}
                        TextButton({expanded=!expanded},Modifier.padding(horizontal=12.dp)) {
                            Text(if(expanded) "Show less" else "More from this channel ("+(row.size-1)+")")
                        }
                        if (expanded) row.drop(1).forEach { video ->
                            FeedVideoCard(video, 0, vm, route, displayedItems, false)
                        }
                    }
                    if (route.kind == RouteKind.HOME && ((rows.size == 1 && row.size == 1) || (rowIndex == rows.lastIndex && !state.hasMore && vm.hasDeferredVideos(route.key)))) {
                        val lastVideo = row.last()
                        if (lastVideo.authorUrl.isNotBlank()) {
                            TextButton({ vm.openChannel(lastVideo.authorUrl, lastVideo.author) }, Modifier.padding(horizontal = 12.dp)) {
                                Text("More from ${lastVideo.author.ifBlank { "this channel" }}")
                            }
                        }
                    }
                }
            }
            state.error?.let { message -> item(key = "feed-error", contentType = "error") { ErrorState(message, vm::retryFeed) } }
            if (state.loading && state.items.isNotEmpty()) item(key = "feed-loading-more", contentType = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
            else if (state.hasMore && state.error == null && !(refiningSearch && displayedItems.isEmpty())) item(key = "feed-load-more", contentType = "action") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton({ vm.more(route) }) { Text(if (refiningSearch) "Load more results" else "Load more") } } }
            else if (!state.hasMore && state.items.isNotEmpty() && local == null) item(key = "feed-caught-up", contentType = "footer") { Text("You’re all caught up", Modifier.fillMaxWidth().padding(24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (local == null) PullToRefreshDefaults.Indicator(state = refreshState, isRefreshing = refreshing,
            modifier = Modifier.align(Alignment.TopCenter), color = MaterialTheme.colorScheme.primary,
            containerColor = MaterialTheme.colorScheme.surface)
        AnimatedVisibility(
            visible = route == Route(RouteKind.HOME) && vm.prepared.isNotEmpty(),
            enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { -it },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
        ) {
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.onSurface,
                contentColor = MaterialTheme.colorScheme.surface,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .clickable {
                                vm.showPrepared()
                                feedScope.launch { listState.animateScrollToItem(0) }
                            }
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.KeyboardArrowUp, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.smart_new), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = vm::dismissPrepared, modifier = Modifier.size(34.dp).padding(end = 4.dp)) {
                        Icon(Icons.Outlined.Close, "Dismiss fresh recommendations", Modifier.size(16.dp))
                    }
                }
            }
        }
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

@Composable private fun FeedVideoCard(video: Video, index: Int, vm: RivuViewModel, route: Route, displayedItems: List<Video>, preview: Boolean) {
    VideoCard(
        video,
        onOpen = {
            when {
                route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED) && video.kind == ItemKind.VIDEO ->
                    vm.playPlaylist(displayedItems, index)
                video.kind == ItemKind.VIDEO && video.short ->
                    vm.open(video, displayedItems.filter { it.kind == ItemKind.VIDEO && it.short })
                else -> vm.open(video)
            }
        },
        onChannel = { if (video.authorUrl.isNotBlank()) vm.navigate(Route(RouteKind.CHANNEL, video.authorUrl, video.author)) },
        onMenu = { vm.menuVideo = video },
        compact = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST),
        preview = if (preview) ({ FeedPreview(video, vm.repository) }) else null,
    )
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
            Avatar(state.avatar, state.title, size = 72.dp)
            Column(Modifier.weight(1f)) {
                Text(state.title.ifBlank { vm.route.title }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val handle = remember(vm.route.value) { vm.route.value.substringAfter("/@", "").substringBefore('/').substringBefore('?') }
                if (handle.isNotBlank()) Text("@$handle", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (state.subscribers >= 0) Text("${compactCount(state.subscribers)} subscribers", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.description.isNotBlank() && vm.route.filter != "about") Text(state.description, Modifier.fillMaxWidth().clickable(onClickLabel = "About this channel") { vm.selectChannelTab("about") }.padding(horizontal = 16.dp, vertical = 6.dp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val resolvedChannelUrl = state.channelUrl.ifBlank { canonicalChannelUrl(vm.route.value) }
        val resolvedId = channelId(resolvedChannelUrl) ?: resolvedChannelUrl
        val subscribed = vm.library.subscriptions.any { (channelId(it.url) ?: canonicalChannelUrl(it.url)) == resolvedId }
        Button({ vm.subscribe(Subscription(resolvedChannelUrl, state.title, state.avatar)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = state.title.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = if (subscribed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.onSurface,
                contentColor = if (subscribed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface)) { Text(if (subscribed) "Subscribed" else "Subscribe") }
        if (state.channelTabs.isNotEmpty()) {
            val selected = state.channelTabs.indexOf(vm.route.filter).coerceAtLeast(0)
            SecondaryScrollableTabRow(selectedTabIndex = selected, edgePadding = 12.dp, containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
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
                Avatar(sub.avatar, sub.name, size = 56.dp)
                Text(sub.name, Modifier.padding(top = RivuTokens.SpaceSmall), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    }
}
