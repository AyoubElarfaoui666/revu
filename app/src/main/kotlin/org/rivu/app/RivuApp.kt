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
    val chromeEnabled = vm.route.kind in setOf(RouteKind.HOME, RouteKind.SEARCH, RouteKind.SUBSCRIPTIONS, RouteKind.LIBRARY, RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.DOWNLOADS, RouteKind.TOP_SONGS) && !vm.watchExpanded && !vm.searchOpen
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
    val activityState by activity.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(vm.route.key, vm.libraryReady, activityState) {
        if (activityState != androidx.lifecycle.Lifecycle.State.RESUMED) return@LaunchedEffect
        var liveCheck = System.currentTimeMillis()
        var subLiveSweep = System.currentTimeMillis()
        while (vm.libraryReady) {
            vm.recheck()
            val now = System.currentTimeMillis()
            if (!vm.route.isLiveDiscovery() && now - subLiveSweep >= 2 * 60_000L && !vm.homeScrolling) {
                subLiveSweep = now
                vm.refreshSubscribedLiveStatus(force = false)
            }
            if (vm.route.isLiveDiscovery() && !vm.homeScrolling && now - liveCheck >= 2 * 60_000L && vm.feeds[vm.route.key]?.loading != true) {
                liveCheck = now
                vm.load(vm.route, refresh = true, userRefresh = false)
            }
            val expiry = when (vm.route.destination.agePolicy()) {
                AgePolicy.RECENT_ONLY -> vm.feeds[vm.route.key]?.items?.minOfOrNull {
                    it.uploadedAt + vm.library.prefs.hours * HOUR - it.uncertainty + 1
                }
                AgePolicy.LIVE_ONLY -> vm.feeds[vm.route.key]?.items?.minOfOrNull { it.observed + LIVE_TTL_MS }
                AgePolicy.ALL_ERAS, AgePolicy.UNRESTRICTED -> null
            }
            delay(if (expiry == null) 15_000L else (expiry - now).coerceIn(2_000L, 15_000L))
        }
    }
    var showExport by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let(vm::exportProfile)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        it?.let(vm::previewProfile)
    }
    if (showExport) AlertDialog(
        onDismissRequest = { showExport = false },
        title = { Text(stringResource(R.string.profile_export)) },
        text = { Text(stringResource(R.string.profile_warning)) },
        confirmButton = { TextButton(onClick = {
            showExport = false
            export.launch("rivu-profile-${java.time.LocalDate.now()}.json")
        }) { Text(stringResource(R.string.profile_export)) } },
        dismissButton = { TextButton(onClick = { showExport = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (vm.transferBusy) androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = MaterialTheme.shapes.large) {
            CircularProgressIndicator(Modifier.padding(24.dp))
        }
    }
    vm.pendingProfile?.let { transfer ->
        val data = transfer.data
        var background by remember(transfer) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text(stringResource(R.string.profile_replace)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.profile_counts, data.subscriptions.size, data.history.size,
                        data.liked.size, data.saved.size, data.playlists.size, data.signals.size, transfer.positions.size),
                        fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.profile_replace_detail))
                    if (transfer.discovery == null) Text(stringResource(R.string.profile_legacy))
                    if (transfer.discovery?.enabled == true || transfer.notifications == true) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(background, { background = it })
                            Text(stringResource(R.string.profile_background))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.confirmRestore(background) }) {
                Text(stringResource(R.string.profile_confirm), color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text(stringResource(R.string.cancel)) } },
        )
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
    CompositionLocalProvider(
        LocalScrollChrome provides chrome,
        LocalLiveChannelKeys provides vm.liveChannelLookupKeys,
        LocalDiscoveryImages provides vm.discovery.images,
    ) {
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
                    RouteKind.SETTINGS -> SettingsScreen(vm, { showExport = true }, { restore.launch("application/json") }, { import.launch("application/json") }, { clearHistory = true })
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
        dismissButton = { TextButton({ clearHistory = false }) { Text(stringResource(R.string.cancel)) } })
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

private data class BottomNavItem(val label: Int, val kind: RouteKind?, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val bottomNavItems = listOf(
    BottomNavItem(R.string.home, RouteKind.HOME, Icons.Outlined.Home),
    BottomNavItem(R.string.open_link, null, Icons.Outlined.AddCircleOutline),
    BottomNavItem(R.string.you, RouteKind.LIBRARY, Icons.Outlined.AccountCircle),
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
                    val navLabel = stringResource(nav.label)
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
                    }).semantics { contentDescription = navLabel }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(when {
                            selected && nav.kind == RouteKind.HOME -> Icons.Filled.Home
                            else -> nav.icon
                        }, null, Modifier.size(if (nav.kind == null) 30.dp else 24.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale }, tint = foreground)
                        Text(navLabel, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, color = foreground,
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
            val fallback = routeTitle(route, androidx.compose.ui.platform.LocalResources.current)
            val title = if (route.kind == RouteKind.CHANNEL) vm.feeds[route.key]?.title?.ifBlank { fallback } ?: fallback else fallback
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        IconAction(stringResource(R.string.search), Icons.Outlined.Search) { vm.searchOpen = true }
        IconAction(stringResource(R.string.library), Icons.Outlined.AccountCircle) { vm.navigate(Route(RouteKind.LIBRARY), true) }
    }
}
@Composable private fun Modifier.searchBox(onClick: () -> Unit): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
    .background(MaterialTheme.colorScheme.surfaceVariant)
    .clickable(onClickLabel = stringResource(R.string.search), onClick = onClick)
fun routeTitle(route: Route, resources: android.content.res.Resources? = null) = when (route.kind) {
    RouteKind.HISTORY -> resources?.getString(R.string.history) ?: "History"
    RouteKind.SAVED -> resources?.getString(R.string.later) ?: "Watch later"
    RouteKind.LIKED -> resources?.getString(R.string.liked) ?: "Liked videos"
    RouteKind.DOWNLOADS -> resources?.getString(R.string.downloads) ?: "Downloads"
    RouteKind.TOP_SONGS -> resources?.getString(R.string.top_songs) ?: "Your Top Songs"
    RouteKind.SETTINGS -> resources?.getString(R.string.settings) ?: "Settings"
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
    val onMusic = route.isMusicDestination() || route.kind == RouteKind.TOP_SONGS
    val musicCatalogItems = if (onMusic) vm.feeds[Route.music().key]?.items.orEmpty() else emptyList()
    // Keep playlist classification off the UI thread. Feed impressions and
    // download progress do not affect the chart. Never retain it in private mode.
    val data = vm.library
    val music = if (onMusic && data.prefs.enabled && !data.prefs.privateMode) {
        val summary by produceState<List<MusicPolicy.TopSongEntry>?>(null, data.liked, data.saved, data.playlists,
            data.history, data.signals, data.prefs.actions, data.prefs.blocked, data.prefs.muted,
            data.prefs.hidden, data.prefs.boosts, musicCatalogItems) {
            value = withContext(Dispatchers.Default) {
                MusicPolicy.topLikedSongsPlaylist(data.profile(), musicCatalogItems)
            }
        }
        summary
    } else null
    val topMusicSongs = music.orEmpty()
    val topSongByUrl = remember(topMusicSongs) {
        topMusicSongs.associateBy { canonicalVideoUrl(it.video.url) }
    }
    var showTopSongsMenu by remember(route.key) { mutableStateOf(false) }
    val local = remember(route.key, vm.library, historySearch, topMusicSongs) { when (route.kind) {
        RouteKind.HISTORY -> vm.library.history.filter { it.title.contains(historySearch, true) || it.author.contains(historySearch, true) }
        RouteKind.SAVED -> vm.library.saved
        RouteKind.LIKED -> vm.library.liked
        RouteKind.LOCAL_PLAYLIST -> vm.library.playlists.find { it.id == route.value }?.videos.orEmpty()
        RouteKind.TOP_SONGS -> topMusicSongs.map { it.video }
        else -> null
    } }
    val provider=if(route.kind==RouteKind.SEARCH && vm.providerOrder) vm.original(route.key) else null
    val state = if (local != null) FeedState(items = local, loading = route.kind == RouteKind.TOP_SONGS && music == null && data.prefs.enabled && !data.prefs.privateMode) else if(provider!=null) storedState.copy(items=provider) else storedState
    val separateFormats = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST)
    var chosenShorts by rememberSaveable(route.key) { mutableStateOf<Boolean?>(if (route.filter == "shorts") true else null) }
    val (hasShorts, hasVideos) = remember(state.items) {
        var shorts = false
        var videos = false
        for (item in state.items) {
            if (item.kind == ItemKind.VIDEO) {
                if (item.short) shorts = true else videos = true
                if (shorts && videos) break
            }
        }
        shorts to videos
    }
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
    val previewNetworkAllowed = if (route.kind == RouteKind.HOME && !vm.library.prefs.privateMode && vm.library.feedPreview != FeedPreviewMode.OFF) rememberFeedPreviewAllowed(vm.library.feedPreview) else false
    val previewEnabled = previewNetworkAllowed && !vm.searchOpen && !vm.watchExpanded && vm.selected == null &&
        vm.menuVideo == null && vm.playlistVideo == null && vm.downloadOptions == null
    val previewRows = remember(rows, previewEnabled) {
        if (!previewEnabled) emptyMap() else rows.mapNotNull { row ->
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
    LaunchedEffect(listState,route.key,rows,columns,foreground,vm.watchExpanded,vm.searchOpen,vm.menuVideo,vm.editing,chooseTopics,vm.library.prefs.learning) {
        if(route.kind !in listOf(RouteKind.HOME,RouteKind.SUBSCRIPTIONS,RouteKind.SEARCH) ||
            !vm.library.prefs.learning || vm.watchExpanded || vm.searchOpen || vm.menuVideo!=null || vm.editing!=null || chooseTopics ||
            foreground!=androidx.lifecycle.Lifecycle.State.RESUMED) return@LaunchedEffect
        val keys=rows.associateBy{it.first().url}
        snapshotFlow {
            val info=listState.layoutInfo
            if(listState.isScrollInProgress) emptyList() else info.visibleItemsInfo.filter {
                minOf(info.viewportEndOffset,it.offset+it.size)-maxOf(info.viewportStartOffset,it.offset)>it.size*.65
            }.flatMap {keys[it.key]?.take(columns)?.filter{it.kind==ItemKind.VIDEO}.orEmpty()}.map{it.url}
        }.collectLatest { urls -> delay(2500); vm.impressions(urls) }
    }
    val refreshState = rememberPullToRefreshState()
    val refreshing = vm.refreshingFeeds.contains(route.key) && state.items.isNotEmpty()
    val whyChannelLabel = stringResource(R.string.smart_channel)
    val continueResume = if (route == Route(RouteKind.HOME) && !vm.library.prefs.privateMode) vm.continueWatching else null
    val liveChannelKeys = vm.liveChannelLookupKeys
    Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = refreshing, state = refreshState, enabled = local == null, onRefresh = { vm.load(route, refresh = true, userRefresh = true) })) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("video-feed"), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (route.isMusicDestination() && topMusicSongs.isNotEmpty()) item(key = "music-top-songs", contentType = "music-top-songs") {
                MusicTopSongsPlaylistRow(
                    songs = topMusicSongs,
                    onOpen = { vm.navigate(Route.topSongs()) },
                    onMenu = { showTopSongsMenu = true },
                )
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
            if (route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED, RouteKind.TOP_SONGS)) item(key = "playlist-header", contentType = "playlist-header") {
                PlaylistHeader(
                    title = when (route.kind) {
                        RouteKind.SAVED -> stringResource(R.string.later)
                        RouteKind.LIKED -> stringResource(R.string.liked)
                        RouteKind.TOP_SONGS -> stringResource(R.string.top_songs)
                        else -> state.title.ifBlank { route.title.ifBlank { "Playlist" } }
                    },
                    videos = displayedItems,
                    hasMore = state.hasMore,
                    local = route.kind !in setOf(RouteKind.PLAYLIST, RouteKind.TOP_SONGS),
                    subtitleOverride = if (route.kind == RouteKind.TOP_SONGS) {
                        "Playlist · ${displayedItems.size} ${if (displayedItems.size == 1) "song" else "songs"}"
                    } else null,
                    onPlay = {
                        val firstVideo = displayedItems.indexOfFirst { it.kind == ItemKind.VIDEO && !it.short }
                        vm.playPlaylist(displayedItems, if (firstVideo >= 0) firstVideo else displayedItems.indexOfFirst { it.kind == ItemKind.VIDEO })
                    },
                    onShuffle = if (!state.hasMore && displayedItems.count { it.kind == ItemKind.VIDEO && !it.short } > 1)
                        ({ vm.playPlaylist(displayedItems.filter { it.kind == ItemKind.VIDEO && !it.short }.shuffled()) }) else null,
                )
                if (route.kind !in setOf(RouteKind.PLAYLIST, RouteKind.TOP_SONGS)) OutlinedButton({ showPlaylistSort = true }, Modifier.padding(start = 16.dp, top = 4.dp)) {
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
                    Text(stringResource(R.string.feed_latest), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    IconAction(stringResource(R.string.feed_refresh), Icons.Outlined.Refresh) { vm.load(route, true, true) }
                } }
            }
            if (state.loading && state.items.isEmpty()) item(key = "feed-skeleton", contentType = "skeleton") { FeedSkeleton(columns = columns) }
            if (!state.loading && displayedItems.isEmpty() && state.error == null && !(route.kind == RouteKind.CHANNEL && route.filter == "about")) item(key = "feed-empty", contentType = "empty") {
                val copy = when (route.kind) {
                    RouteKind.HISTORY -> "Your watch history" to if (showingShorts) "Shorts you watch will appear here." else "Videos you watch will appear here."
                    RouteKind.SAVED -> "Save something for later" to if (showingShorts) "Saved Shorts will appear here." else "Use Save on a video to keep it in Watch later."
                    RouteKind.LIKED -> "Your favorites live here" to if (showingShorts) "Liked Shorts will appear here." else "Like a video to add it to this device’s collection."
                    RouteKind.HOME -> when (route.destination) {
                        DestinationId.MUSIC -> stringResource(R.string.music) to stringResource(R.string.feed_no_matches)
                        DestinationId.LIVE -> stringResource(R.string.live) to stringResource(R.string.feed_no_live)
                        DestinationId.PODCASTS -> stringResource(R.string.podcasts) to stringResource(R.string.feed_no_episodes)
                        DestinationId.HOME -> stringResource(R.string.home) to stringResource(R.string.feed_no_matches)
                        else -> "No suggestions yet" to "Try refreshing or choosing more interests. Your freshness setting covers the last " + vm.library.prefs.hours + " hours."
                    }
                    RouteKind.SUBSCRIPTIONS -> stringResource(R.string.subs_full) to stringResource(
                        if (vm.library.subscriptions.isEmpty()) R.string.feed_subscribe_hint else R.string.feed_no_matches
                    )
                    RouteKind.LOCAL_PLAYLIST -> "This playlist is empty" to "Add videos using the menu beside any video."
                    RouteKind.TOP_SONGS -> "No top songs yet" to "Like or listen to official songs to build Your Top Songs playlist."
                    RouteKind.SEARCH -> if (refiningSearch && state.items.isNotEmpty()) "No matches in loaded results" to "Change your filters or load more results." else "No results" to "Try a different search or another filter."
                    else -> if (route.isLiveDiscovery()) "No live streams found" to "Refresh or load more to look for broadcasts happening now."
                        else "No videos here yet" to "Try refreshing or searching for something you enjoy."
                }
                if(route.suggested && !(route.kind==RouteKind.SUBSCRIPTIONS && vm.library.subscriptions.isEmpty())) {
                    EmptyState(copy.first, copy.second, action = stringResource(R.string.feed_refresh), onAction = { vm.load(route, true, true) })
                    if (route.kind == RouteKind.HOME && vm.library.prefs.learning && !route.isMusicDestination()) {
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
                            TextButton({chooseTopics=true}) { Text(stringResource(R.string.manage_topics)) }
                        }
                    }
                } else if ((route.kind == RouteKind.SEARCH && refiningSearch || separateFormats || route.isLiveDiscovery()) && state.hasMore) EmptyState(copy.first, copy.second, action = "Load more results", onAction = { vm.more(route) })
                else EmptyState(copy.first, copy.second, action = stringResource(R.string.search), onAction = { vm.searchOpen = true })
            }
            itemsIndexed(rows, key = { _, row -> row.first().url }, contentType = { _, row -> row.first().kind }) { rowIndex, row ->
                Column(Modifier.fillMaxWidth()) {
                    if (columns > 1) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEachIndexed { colIndex, video ->
                                Box(Modifier.weight(1f)) {
                                    FeedVideoCard(video, rowIndex * columns + colIndex, vm, route, displayedItems, previewUrl == video.url, liveChannelKeys, topSongByUrl)
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    } else {
                        FeedVideoCard(row.first(), rowIndex, vm, route, displayedItems, previewUrl == row.first().url, liveChannelKeys, topSongByUrl)
                    }
                    if(rowIndex==0 && continueResume!=null) ContinueWatchingCard(continueResume.first,continueResume.second,
                        onResume={vm.openVideo(continueResume.first)},onDismiss=vm::dismissContinueWatching)
                    if(route.kind==RouteKind.SUBSCRIPTIONS && row.size>1) {
                        var expanded by rememberSaveable(row.first().url){mutableStateOf(false)}
                        TextButton({expanded=!expanded},Modifier.padding(horizontal=12.dp)) {
                            Text(if(expanded) "Show less" else "More from this channel ("+(row.size-1)+")")
                        }
                        if (expanded) row.drop(1).forEach { video ->
                            FeedVideoCard(video, 0, vm, route, displayedItems, false, liveChannelKeys)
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
            state.error?.let { message ->
                item(key = "feed-error", contentType = "error") {
                    ErrorState(message, vm::retryFeed)
                    if (state.items.isEmpty() && vm.library.downloads.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton({ vm.navigate(Route(RouteKind.DOWNLOADS)) }) {
                                Text(stringResource(R.string.downloads))
                            }
                        }
                    }
                }
            }
            if (state.loading && state.items.isNotEmpty()) item(key = "feed-loading-more", contentType = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
            else if (state.hasMore && state.error == null && !(refiningSearch && displayedItems.isEmpty())) item(key = "feed-load-more", contentType = "action") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton({ vm.more(route) }) { Text(stringResource(R.string.feed_more)) } } }
            else if (!state.hasMore && state.items.isNotEmpty() && local == null) item(key = "feed-caught-up", contentType = "footer") { Text(stringResource(R.string.feed_caught_up), Modifier.fillMaxWidth().padding(24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
        dismissButton = { TextButton({ deletePlaylist = false }) { Text(stringResource(R.string.cancel)) } })
    if (showTopSongsMenu && topMusicSongs.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest = { showTopSongsMenu = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Text(stringResource(R.string.top_songs), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium, maxLines = 2)
                LibraryRow("Open playlist", icon = Icons.AutoMirrored.Outlined.PlaylistPlay) {
                    showTopSongsMenu = false
                    vm.navigate(Route.topSongs())
                }
                LibraryRow("Play all", icon = Icons.Outlined.PlayArrow) {
                    showTopSongsMenu = false
                    vm.playPlaylist(topMusicSongs.map { it.video }, 0)
                }
                if (topMusicSongs.size > 1) {
                    LibraryRow("Shuffle", icon = Icons.Outlined.PlayArrow) {
                        showTopSongsMenu = false
                        vm.playPlaylist(topMusicSongs.map { it.video }.shuffled(), 0)
                    }
                }
            }
        }
    }
}

@Composable private fun FeedVideoCard(
    video: Video,
    index: Int,
    vm: RivuViewModel,
    route: Route,
    displayedItems: List<Video>,
    preview: Boolean,
    liveChannelKeys: Set<String> = emptySet(),
    topSongByUrl: Map<String, MusicPolicy.TopSongEntry> = emptyMap(),
) {
    val isLiveChannel = if (video.kind == ItemKind.CHANNEL) {
        isChannelInKeySet(liveChannelKeys, video.url, video.title)
    } else {
        isChannelInKeySet(liveChannelKeys, video.authorUrl, video.author)
    }
    val topSongFallbackSubtitle = if (route.kind == RouteKind.TOP_SONGS && metadata(video).isBlank()) {
        topSongByUrl[canonicalVideoUrl(video.url)]?.let { entry ->
            when {
                entry.listenCount > 1 -> "${entry.listenCount} listens"
                entry.listenCount == 1 -> "1 listen"
                entry.liked -> "Liked"
                else -> "Saved"
            }
        }
    } else null
    VideoCard(
        video,
        onOpen = {
            when {
                route.kind in setOf(RouteKind.PLAYLIST, RouteKind.LOCAL_PLAYLIST, RouteKind.SAVED, RouteKind.LIKED, RouteKind.TOP_SONGS) && video.kind == ItemKind.VIDEO ->
                    vm.playPlaylist(displayedItems, index)
                video.kind == ItemKind.VIDEO && video.short ->
                    vm.open(video, displayedItems.filter { it.kind == ItemKind.VIDEO && it.short })
                else -> vm.open(video)
            }
        },
        onChannel = { if (video.authorUrl.isNotBlank()) vm.navigate(Route(RouteKind.CHANNEL, video.authorUrl, video.author)) },
        onMenu = { vm.menuDownloadEntry = null; vm.menuVideo = video },
        compact = route.kind in setOf(RouteKind.HISTORY, RouteKind.SAVED, RouteKind.LIKED, RouteKind.LOCAL_PLAYLIST, RouteKind.PLAYLIST, RouteKind.TOP_SONGS),
        preview = if (preview) ({ FeedPreview(video, vm.repository) }) else null,
        isChannelLive = isLiveChannel,
        subtitleOverride = topSongFallbackSubtitle,
    )
}

@Composable internal fun PlaylistHeader(
    title: String,
    videos: List<Video>,
    hasMore: Boolean,
    local: Boolean,
    onPlay: () -> Unit,
    onShuffle: (() -> Unit)?,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
    subtitleOverride: String? = null,
    playEnabled: Boolean = videos.any { it.kind == ItemKind.VIDEO },
) {
    val hasShorts = videos.any { it.kind == ItemKind.VIDEO && it.short }
    val hasVideos = videos.any { it.kind == ItemKind.VIDEO && !it.short }
    Column(Modifier.fillMaxWidth().background(
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surface))
    ).padding(horizontal = 16.dp, vertical = 16.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            val cover = videos.firstOrNull { it.kind == ItemKind.VIDEO }
            if (cover != null) VideoThumbnail(cover) else Icon(emptyIcon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        val subtitle = subtitleOverride ?: "Playlist · ${if (local) "On this device · " else ""}${videos.size}${if (hasMore) "+" else ""} ${if (hasShorts && !hasVideos) "Shorts" else "videos"}"
        Text(subtitle,
            Modifier.padding(top = 6.dp, bottom = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPlay, enabled = playEnabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
                Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(8.dp))
                Text(if (hasShorts && hasVideos) "Play videos" else if (hasShorts) "Watch Shorts" else "Play all")
            }
            if (onShuffle != null) FilledTonalButton(onClick = onShuffle, enabled = playEnabled && videos.count { it.kind == ItemKind.VIDEO } > 1, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Shuffle")
            }
        }
        if (hasShorts) Text("Shorts open in the Shorts feed.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun ChannelHeader(vm: RivuViewModel, state: FeedState) {
    val resolvedChannelUrl = state.channelUrl.ifBlank { canonicalChannelUrl(vm.route.value) }
    val channelName = state.title.ifBlank { vm.route.title }
    val channelIsLive = isChannelInKeySet(vm.liveChannelLookupKeys, resolvedChannelUrl, channelName)
    Column {
        if (state.banner.isNotBlank()) coil.compose.AsyncImage(state.banner, null,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(96.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(enabled = channelIsLive, onClickLabel = "Watch live") {
                vm.liveVideoForSubscribedChannel(resolvedChannelUrl, channelName)?.let(vm::openVideo)
            }) {
                Avatar(state.avatar, channelName, size = 72.dp, isLive = channelIsLive)
            }
            Column(Modifier.weight(1f)) {
                Text(channelName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val handle = remember(vm.route.value) { vm.route.value.substringAfter("/@", "").substringBefore('/').substringBefore('?') }
                if (handle.isNotBlank()) Text("@$handle", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (state.subscribers >= 0) Text("${compactCount(state.subscribers)} subscribers", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.description.isNotBlank() && vm.route.filter != "about") Text(state.description, Modifier.fillMaxWidth().clickable(onClickLabel = "About this channel") { vm.selectChannelTab("about") }.padding(horizontal = 16.dp, vertical = 6.dp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val resolvedId = channelId(resolvedChannelUrl) ?: resolvedChannelUrl
        val subscribed = resolvedId in vm.subscribedIdSet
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
@Composable private fun MusicTopSongsPlaylistRow(
    songs: List<MusicPolicy.TopSongEntry>,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
) {
    val cover = songs.firstOrNull()?.video
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp)
            .testTag("music-top-songs"),
        verticalAlignment = Alignment.Top,
    ) {
        PlaylistArtwork(cover, songs.size.toLong(), Modifier.width(144.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 2.dp)) {
            Text(
                stringResource(R.string.top_songs),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                stringResource(R.string.top_songs_subtitle),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconAction("More options for Your Top Songs", Icons.Outlined.MoreVert, onClick = onMenu)
    }
}

@Composable private fun SubscriptionRow(vm: RivuViewModel) {
    val liveKeys = vm.liveChannelLookupKeys
    val orderedSubs = remember(vm.library.subscriptions, liveKeys) {
        if (liveKeys.isEmpty()) vm.library.subscriptions
        else vm.library.subscriptions.sortedByDescending { isChannelInKeySet(liveKeys, it.url, it.name) }
    }
    LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(orderedSubs, key = { it.url }, contentType = { "subscription" }) { sub ->
            val subLive = isChannelInKeySet(liveKeys, sub.url, sub.name)
            Column(Modifier.width(72.dp).clickable { vm.navigate(Route(RouteKind.CHANNEL, sub.url, sub.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(sub.avatar, sub.name, size = 56.dp, isLive = subLive)
                Text(sub.name, Modifier.padding(top = RivuTokens.SpaceSmall), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    }
}
