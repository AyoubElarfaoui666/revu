package org.rivu.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

@Composable internal fun MusicStyleChoices(prefs: Preferences, update: (Preferences) -> Unit) {
    val styles = remember(prefs.excludedLanguages) { MusicPolicy.availableStyles(prefs) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        styles.forEach { choice ->
            val selected = choice in prefs.musicSeeds
            FilterChip(
                selected = selected,
                onClick = {
                    val seeds = if (selected) prefs.musicSeeds - choice else (prefs.musicSeeds + choice).distinct()
                    update(prefs.copy(musicSeeds = seeds))
                },
                label = { Text(choice) },
            )
        }
    }
}

@Composable private fun Toggle(label: Int, value: Boolean, onChange: (Boolean) -> Unit) {
    ToggleText(stringResource(label), value, onChange)
}

@Composable private fun ToggleText(label: String, value: Boolean, onChange: (Boolean) -> Unit, subtitle: String = "") {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(value, onChange)
    }
}

@Composable private fun ModeCard(
    name: String,
    badge: String,
    availability: String,
    description: String,
    selected: Boolean,
    click: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).selectable(selected, role = Role.RadioButton, onClick = click),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(listOf(badge, availability).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (description.isNotBlank()) Text(description, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
            }
            RadioButton(selected, null)
        }
    }
}

private fun formatMinutes(minutes: Int): String {
    val clamped = ((minutes % 1440) + 1440) % 1440
    return "%02d:%02d".format(Locale.ROOT, clamped / 60, clamped % 60)
}

@Composable internal fun RecommendationSettings(vm: RivuViewModel, dismiss: () -> Unit) {
    val p = vm.library.prefs
    val download by vm.models.state.collectAsStateWithLifecycle()
    val readyModes by vm.models.readyModes.collectAsStateWithLifecycle()
    val verifiedShas by vm.models.verifiedShas.collectAsStateWithLifecycle()
    val status by vm.semantic.message.collectAsStateWithLifecycle()
    val discoveryStatus by vm.discovery.status.collectAsStateWithLifecycle()
    val discoveryMode by vm.discovery.actualMode.collectAsStateWithLifecycle()
    val retiredBytes by produceState(0L, download.status, verifiedShas) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.models.retiredBytes }
    }
    var reset by remember { mutableStateOf(false) }
    var cleanRetiredConfirm by remember { mutableStateOf(false) }
    var removeConfirm by remember { mutableStateOf<ModeId?>(null) }
    var removeAllConfirm by remember { mutableStateOf(false) }
    var topic by remember { mutableStateOf("") }
    var discovery by remember(p.discovery) { mutableFloatStateOf(p.discovery.toFloat()) }
    var section by remember { mutableStateOf("Your feed") }
    var modelDetails by remember { mutableStateOf(false) }
    fun update(next: Preferences) = vm.preferences(next.copy(onboarded = true))
    fun mb(bytes: Long) = "%.1f MB".format(Locale.ROOT, bytes / 1e6)

    ContentSheet(stringResource(R.string.rec_title), dismiss, scrollResetKey = section) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Your feed", "AI models", "Interests", "Privacy & discovery").forEach { label ->
                FilterChip(selected = section == label, onClick = { section = label }, label = { Text(label) }, border = null,
                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        selectedContainerColor = MaterialTheme.colorScheme.onSurface, selectedLabelColor = MaterialTheme.colorScheme.surface))
            }
        }
        Spacer(Modifier.height(12.dp))
        if (section == "Your feed") {
        Toggle(R.string.personalize, p.enabled) { update(p.copy(enabled = it)) }
        Text("Fresh uploads in Home and feeds", style = MaterialTheme.typography.titleMedium)
        Text("Music, Shorts and Up next can include older videos.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (hours in listOf(24, 72, 168)) {
                FilterChip(
                    selected = p.hours == hours,
                    onClick = { update(p.copy(hours = hours)) },
                    label = { Text(if (hours == 24) "24 hours" else "${hours / 24} days") },
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        selectedContainerColor = MaterialTheme.colorScheme.onSurface, selectedLabelColor = MaterialTheme.colorScheme.surface),
                )
            }
        }
        Text(
            "Your profile and AI scoring stay on this device. YouTube searches may include your topics and languages.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        }

        if (section == "AI models") {
        if (!AI_SUPPORTED && !ONNX_SUPPORTED) {
            Text("Rivu Lite", style = MaterialTheme.typography.titleMedium)
            Text("This build uses local interests and viewing signals. Optional AI models are available in the full build.")
        } else {
        Text("Choose your recommendation mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Lite is ready immediately. Optional AI models use text and run on this device.", Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("AI prepares newly found suggestions in the background on unmetered Wi-Fi above 20% battery. Android may delay work; playback, battery saver or heat can pause it.", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModeCard("Lite", "Default", "No download", "Fast recommendations using local interests and viewing signals.", !p.ai) {
            update(p.copy(ai = false))
        }
        TextButton({ modelDetails = !modelDetails }) { Text(if (modelDetails) "Hide technical details" else "Show technical details") }
        for (mode in ModeId.entries) {
            val bd = AssetInventory.storageBreakdown(mode, verifiedShas)
            val info = when (mode) {
                ModeId.AI -> "Bekko Static 128D + mMARCO MiniLM (${mb(bd.fullPackageBytes)})" to
                    "Fast ONNX text retrieval + cross-encoder reranking. Text metadata only; no thumbnail AI."
                ModeId.PRO -> "Bekko A8M + Horizon Multilingual (${mb(bd.fullPackageBytes)})" to
                    "Contextual GGUF encoder + Horizon ONNX multilingual reranker. Background reranking runs while charging."
                ModeId.SUPER -> "Bekko A25M + Qwen3 0.6B Q4_K_M (${mb(bd.fullPackageBytes)})" to
                    "Deeper GGUF retrieval + Qwen3 0.6B Q4_K_M neural reranking. Background reranking runs while charging."
                ModeId.ULTRA -> "Harrier 270M + Qwen3 0.6B Q6_K (${mb(bd.fullPackageBytes)})" to
                    "Harrier 270M Q8_0 multilingual encoder + higher-precision Qwen3 0.6B Q6_K reranker."
            }
            val avail = when {
                !vm.models.isAbiSupported(mode) -> "Unavailable on this device"
                mode in readyModes -> "Installed"
                bd.verifiedAvailableBytes > 0L -> "${mb(bd.remainingTransferBytes)} left to download"
                else -> "Download ${mb(bd.remainingTransferBytes)}"
            }
            ModeCard(mode.label, if (modelDetails) "${mb(bd.fullPackageBytes)} package" else "", avail, if (modelDetails) "${info.first}\n${info.second}" else "", p.ai && p.mode == mode) {
                update(p.copy(mode = mode, ai = true))
            }
        }

            val bd = AssetInventory.storageBreakdown(p.mode, verifiedShas)
            val totalBytes = bd.fullPackageBytes
            if (modelDetails) Text(
                "Preferred: ${p.mode.label} · Full package ${mb(bd.fullPackageBytes)} · Verified on device ${mb(bd.verifiedAvailableBytes)}",
                style = MaterialTheme.typography.labelLarge,
            )
            if (modelDetails) Text(
                "Remaining transfer: ${mb(bd.remainingTransferBytes)} · Temp free space needed: ${mb(bd.tempFreeSpaceRequiredBytes)} (weights ≠ peak RAM)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (bd.exceedsReviewCeiling) {
                Text(
                    "Review notice: package exceeds 800 MB.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val effective = when {
                !p.ai -> "Fallback · lexical + behavior"
                p.privateMode || !p.enabled -> "Fallback · personalization inactive"
                !vm.models.isAbiSupported(p.mode) -> "Fallback · unsupported device ABI"
                !download.ready -> "Fallback · ${p.mode.label} models needed"
                status.isBlank() -> "${p.mode.label} · ready for next ranking"
                else -> status
            }
            Text(if (modelDetails) "Model assets: ${download.status} · Active engine: $effective"
                else when {
                    !p.enabled || p.privateMode -> "Personalization is off."
                    p.ai && download.ready -> "${p.mode.label} is ready on this device."
                    download.ready -> "Using built-in recommendations. Select a mode to use its AI model."
                    else -> "Using built-in recommendations. Download ${p.mode.label} to use AI."
                }, style = MaterialTheme.typography.bodySmall)

            if (BuildConfig.DEBUG && modelDetails) {
                var inspect by remember { mutableStateOf(false) }
                TextButton({ inspect = !inspect }) { Text(if (inspect) "Hide feed inspector" else "Feed inspector") }
                if (inspect) {
                    Surface(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        val tel = vm.semantic.lastTelemetry.collectAsStateWithLifecycle().value
                        val telLine = tel?.let {
                            "\nStages: enc=${it.encodedCount} (${"%.0f".format(it.encoderRunMs)}ms) · shortlist=${it.shortlistSize} · rerank=${it.rerankedPairs} (${"%.0f".format(it.rerankerRunMs)}ms) · moved=${it.positionChanges} · imgBytes=${it.imageBytesSeen}"
                        }.orEmpty()
                        Text(
                            (vm.metrics.ifBlank { "No Home ranking sample yet." }) +
                                telLine +
                                "\nDiscovery: $discoveryStatus · mode=${discoveryMode.ifBlank { "none" }}",
                            Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            Toggle(R.string.wifi_only, p.wifi) { update(p.copy(wifi = it)) }
            if (download.running) {
                LinearProgressIndicator(
                    progress = { (download.bytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                val fileProgress = if (download.currentFile.isNotBlank() && download.fileTotalBytes > 0L) {
                    " · File ${download.fileIndex}/${download.fileCount}: ${download.currentFile} (${download.fileBytes * 100 / download.fileTotalBytes}%)"
                } else ""
                Text(
                    "${download.bytes * 100 / totalBytes.coerceAtLeast(1L)}% · ${download.speed / 1024} KiB/s$fileProgress",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton({ vm.models.stop() }) { Text(stringResource(R.string.pause_model)) }
            } else if (!download.ready) {
                Button(
                    onClick = { update(p.copy(ai = true)); vm.models.start() },
                    enabled = vm.models.isAbiSupported(p.mode),
                ) {
                    Text(
                        if (download.bytes <= bd.verifiedAvailableBytes) "Download ${p.mode.label} (${mb(bd.remainingTransferBytes)})"
                        else stringResource(R.string.resume_model),
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { removeConfirm = p.mode }) {
                        Text("Remove ${p.mode.label} models")
                    }
                }
            }
            if (retiredBytes > 0L) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Unused legacy/retired model files · ${mb(retiredBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { cleanRetiredConfirm = true }) { Text("Clean up") }
                }
            }
            if (download.running || readyModes.isNotEmpty() || download.bytes > 0 || retiredBytes > 0) {
                TextButton({ removeAllConfirm = true }) { Text("Delete all local AI models") }
            }
        }
        }

        if (section == "Privacy & discovery") {
        Toggle(R.string.learning_pause, p.paused) { update(p.copy(paused = it)) }
        Toggle(R.string.private_mode, p.privateMode) { update(p.copy(privateMode = it)) }
        Text(stringResource(R.string.how_rec), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        DiscoveryControls(vm)

        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        }
        if (section == "Interests") {
        Text(stringResource(R.string.manage_topics), style = MaterialTheme.typography.titleMedium)
        val suggestions = remember(p.languages, p.excludedLanguages, Locale.getDefault()) {
            val language = p.languages.map(::languageCode).firstOrNull { it in discoveryLanguages && it !in p.excludedLanguages }
                ?: deviceLanguage()
            discoveryLanguages.getValue(language).topics.take(8)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (p.topics + suggestions).distinct().forEach { s ->
                FilterChip(
                    selected = s in p.topics,
                    onClick = { update(p.copy(topics = if (s in p.topics) p.topics - s else (p.topics + s).takeLast(20))) },
                    label = { Text(s) },
                )
            }
        }
        OutlinedTextField(
            value = topic,
            onValueChange = { topic = it.take(60) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.add_topic)) },
            trailingIcon = {
                TextButton(
                    onClick = {
                        update(p.copy(topics = (p.topics + topic.trim()).distinct().takeLast(20)))
                        topic = ""
                    },
                    enabled = topic.isNotBlank(),
                ) { Text("+") }
            },
        )
        Text(stringResource(R.string.music_styles), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
        MusicStyleChoices(p, ::update)
        Text(stringResource(R.string.preferred), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            discoveryLanguages.keys.forEach { code ->
                val label = if (code == "ary") "Darija" else Locale.forLanguageTag(code).displayLanguage
                FilterChip(
                    selected = code in p.languages,
                    onClick = {
                        val nextLangs = if (code in p.languages) p.languages - code else p.languages + code
                        update(p.copy(languages = nextLangs, excludedLanguages = if (code == "ary") p.excludedLanguages - code - "ar" else p.excludedLanguages - code))
                    },
                    label = { Text(label) },
                )
            }
        }
        Text(stringResource(R.string.excluded), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            discoveryLanguages.keys.forEach { code ->
                val label = if (code == "ary") "Darija" else Locale.forLanguageTag(code).displayLanguage
                FilterChip(
                    selected = code in p.excludedLanguages,
                    onClick = {
                        val nextExcl = if (code in p.excludedLanguages) p.excludedLanguages - code else p.excludedLanguages + code
                        val preferred = if (code == "ar") p.languages - "ar" - "ary" else p.languages - code
                        update(p.copy(excludedLanguages = nextExcl, languages = preferred))
                    },
                    label = { Text(label) },
                )
            }
        }
        Text("${stringResource(R.string.discover_level)} · ${discovery.toInt()}%", Modifier.padding(top = 8.dp))
        Slider(discovery, { discovery = it }, valueRange = 0f..40f, steps = 7, onValueChangeFinished = { update(p.copy(discovery = discovery.toInt())) })
        }

        if (section == "Privacy & discovery") {
        if (p.muted.isNotEmpty()) {
            Text("Muted from recommendations · ${p.muted.size}", style = MaterialTheme.typography.titleSmall)
            p.muted.forEach { id ->
                TextButton({ update(p.copy(muted = p.muted - id)) }) { Text("Recommend again · $id") }
            }
        }
        Text("${stringResource(R.string.blocked_channels)} · ${p.blocked.size}", style = MaterialTheme.typography.titleMedium)
        p.blocked.forEach { id ->
            TextButton({ update(p.copy(blocked = p.blocked - id)) }) { Text("×  ${id.substringAfterLast('/')}") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        TextButton({ vm.clearRecommendations(false) }) { Text("Clear discovery & recommendation cache") }
        TextButton({ reset = true }) { Text(stringResource(R.string.reset_rec), color = MaterialTheme.colorScheme.error) }
        }
    }

    if (removeAllConfirm) AlertDialog(
        onDismissRequest = { removeAllConfirm = false },
        title = { Text("Delete all AI models?") },
        text = { Text("The downloaded models will be removed. Recommendations can still use the built-in on-device ranker.") },
        confirmButton = { TextButton({ vm.semantic.close(true); vm.models.stop(true); update(p.copy(ai = false)); removeAllConfirm = false }) { Text("Delete models") } },
        dismissButton = { TextButton({ removeAllConfirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    removeConfirm?.let { target ->
        val shared = vm.models.sharedWithOtherModes(target)
        val exclusiveMb = mb(vm.models.removableBytes(target, includeShared = false))
        val allMb = mb(vm.models.removableBytes(target, includeShared = true))
        AlertDialog(
            onDismissRequest = { removeConfirm = null },
            title = { Text("Remove ${target.label} model?") },
            text = {
                Text(
                    if (shared.isNotEmpty()) {
                        "Qwen3 weights are shared with ${shared.joinToString { it.label }}. Keeping shared weights frees $exclusiveMb; removing all weights frees $allMb and disables ${shared.joinToString { it.label }} until redownloaded."
                    } else {
                        "Remove ${target.label} weights ($allMb) from this device? Browsing will continue using the local fallback."
                    },
                )
            },
            confirmButton = {
                TextButton({
                    vm.models.removeMode(target, includeShared = shared.isEmpty())
                    if (shared.isEmpty() && p.mode == target) update(p.copy(ai = false))
                    removeConfirm = null
                }) { Text(if (shared.isNotEmpty()) "Remove exclusive only" else "Remove") }
            },
            dismissButton = {
                Row {
                    if (shared.isNotEmpty()) {
                        TextButton({
                            vm.models.removeMode(target, includeShared = true)
                            if (p.mode == target || p.mode in shared) update(p.copy(ai = false))
                            removeConfirm = null
                        }) { Text("Remove shared too", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton({ removeConfirm = null }) { Text(stringResource(android.R.string.cancel)) }
                }
            },
        )
    }

    if (cleanRetiredConfirm) AlertDialog(
        onDismissRequest = { cleanRetiredConfirm = false },
        title = { Text("Clean up unused model files?") },
        text = { Text("Remove ${mb(retiredBytes)} of retired or unmatched model files (such as legacy EmbeddingGemma, projector, or E5 weights). Your verified active models and library data stay intact.") },
        confirmButton = {
            TextButton({
                vm.models.cleanRetiredAssets()
                cleanRetiredConfirm = false
            }) { Text("Clean up") }
        },
        dismissButton = { TextButton({ cleanRetiredConfirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )

    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        text = { Text(stringResource(R.string.reset_info)) },
        confirmButton = { TextButton({ vm.clearRecommendations(true); reset = false; dismiss() }) { Text(stringResource(R.string.reset_rec)) } },
        dismissButton = { TextButton({ reset = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable private fun DiscoveryControls(vm: RivuViewModel) {
    val service = vm.discovery
    val o by service.options.collectAsStateWithLifecycle()
    val status by service.status.collectAsStateWithLifecycle()
    val last by service.last.collectAsStateWithLifecycle()
    val lastAttempt by service.lastAttempt.collectAsStateWithLifecycle()
    val eligibleAfter by service.eligibleAfter.collectAsStateWithLifecycle()
    val deferredReason by service.deferredReason.collectAsStateWithLifecycle()
    val actualMode by service.actualMode.collectAsStateWithLifecycle()
    val matchCount by service.matchCount.collectAsStateWithLifecycle()
    val bytes by service.bytes.collectAsStateWithLifecycle()
    val rollingReqs by service.rollingRequests.collectAsStateWithLifecycle()
    val rollingBytes by service.rollingBytes.collectAsStateWithLifecycle()

    val proposed = remember(vm.library, o.excluded) { DiscoveryTopics.proposedPhrases(vm.library, o.excluded) }
    val dateFormat = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    val pausedNow = o.pausedUntilMs > System.currentTimeMillis()
    var customOutbound by remember { mutableStateOf("") }

    Text(stringResource(R.string.smart), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.smart_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Toggle(R.string.smart_enable, o.enabled) { vm.configureDiscovery(o.copy(enabled = it)) }
    if (!o.enabled) return

    // Separate source switches (Section 8.A)
    ToggleText(stringResource(R.string.smart_public_feeds), o.publicFeeds,
        { vm.configureDiscovery(o.copy(publicFeeds = it)) },
        subtitle = "After two days away, checks continue daily until you turn them off.")
    ToggleText("Refresh subscriptions", o.refreshSubscriptions, { vm.configureDiscovery(o.copy(refreshSubscriptions = it)) })
    ToggleText("Search approved topics", o.searchTopics, { vm.configureDiscovery(o.copy(searchTopics = it)) })
    ToggleText(
        "Discover unfamiliar creators",
        o.discoverCreators,
        { vm.configureDiscovery(o.copy(discoverCreators = it)) },
        subtitle = "Within approved topics only. Never auto-subscribes or adds Home tabs.",
    )
    Toggle(R.string.smart_wifi, o.wifi) { vm.configureDiscovery(o.copy(wifi = it)) }
    Toggle(R.string.smart_power, o.charging) { vm.configureDiscovery(o.copy(charging = it)) }

    // Pause for 24 hours
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pausedNow) {
            OutlinedButton({ service.resumeFromPause(vm.library) }) { Text("Resume discovery") }
        } else {
            OutlinedButton({ service.pauseFor24Hours(vm.library) }) { Text("Pause 24 hours") }
        }
        OutlinedButton({ service.refresh(vm.library) }, enabled = o.allowed(vm.library)) {
            Text(stringResource(R.string.smart_refresh))
        }
    }

    // Refresh interval choices (Section 8.B)
    Text("Refresh cadence", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1 to "1 hour", 3 to "3 hours", 6 to "6 hours", 12 to "12 hours", 0 to "Manual only").forEach { (hours, label) ->
            FilterChip(
                selected = o.intervalHours == hours,
                onClick = { vm.configureDiscovery(o.copy(intervalHours = hours)) },
                label = { Text(label) },
            )
        }
    }

    // Quiet hours in local time (Section 8.A & 8.B)
    ToggleText(
        "Quiet hours (local time)",
        o.quietEnabled,
        { vm.configureDiscovery(o.copy(quietEnabled = it)) },
        subtitle = if (o.quietEnabled) "${formatMinutes(o.quietStartMinutes)} – ${formatMinutes(o.quietEndMinutes)}" else "Initially off",
    )
    if (o.quietEnabled) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Triple("22:00–07:00", 22 * 60, 7 * 60),
                Triple("23:00–08:00", 23 * 60, 8 * 60),
                Triple("00:00–06:00", 0, 6 * 60),
            ).forEach { (label, start, end) ->
                FilterChip(
                    selected = o.quietStartMinutes == start && o.quietEndMinutes == end,
                    onClick = { vm.configureDiscovery(o.copy(quietStartMinutes = start, quietEndMinutes = end)) },
                    label = { Text(label) },
                )
            }
        }
    }

    // Explicit approval for outbound topic phrases (Section 8.A)
    Text("Approved outbound topics (${o.approvedTopics.size})", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
    Text(
        "Personal topic searches only use phrases you approve below. Even generic requests to YouTube can reveal broad interests.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val unapproved = proposed.filter { phrase -> o.approvedTopics.none { normalizeName(it) == normalizeName(phrase) } }
    if (unapproved.isNotEmpty()) {
        TextButton(onClick = {
            vm.configureDiscovery(o.copy(approvedTopics = o.approvedTopics + unapproved))
        }) { Text("Approve proposed topics (${unapproved.size})") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (o.approvedTopics.toList() + proposed).distinctBy(::normalizeName).forEach { phrase ->
            val isApproved = o.approvedTopics.any { normalizeName(it) == normalizeName(phrase) }
            FilterChip(
                selected = isApproved,
                onClick = {
                    val nextApproved = if (isApproved) {
                        o.approvedTopics.filterNot { normalizeName(it) == normalizeName(phrase) }.toSet()
                    } else {
                        o.approvedTopics + phrase
                    }
                    vm.configureDiscovery(o.copy(approvedTopics = nextApproved))
                },
                label = { Text(phrase) },
            )
        }
    }
    OutlinedTextField(
        value = customOutbound,
        onValueChange = { customOutbound = it.take(64) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Add approved outbound phrase") },
        trailingIcon = {
            TextButton(
                onClick = {
                    DiscoveryTopics.sanitizeOutboundPhrase(customOutbound)?.let { clean ->
                        vm.configureDiscovery(o.copy(approvedTopics = o.approvedTopics + clean))
                    }
                    customOutbound = ""
                },
                enabled = DiscoveryTopics.sanitizeOutboundPhrase(customOutbound) != null,
            ) { Text("Approve") }
        },
    )

    // Budgets (Section 8.B)
    Text(stringResource(R.string.smart_budget), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(30 to 10, 60 to 15, 100 to 25).forEach { (calls, mbLimit) ->
            FilterChip(
                selected = o.calls == calls && o.megabytes == mbLimit,
                onClick = { vm.configureDiscovery(o.copy(calls = calls, megabytes = mbLimit)) },
                label = { Text("$calls req · $mbLimit MB / 24h") },
            )
        }
    }
    Text("${stringResource(R.string.storage_rec)} · %.2f MB / ${o.cacheMb} MB".format(Locale.ROOT, bytes / 1e6))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(50, 100, 200).forEach { cap ->
            FilterChip(
                selected = o.cacheMb == cap,
                onClick = { vm.configureDiscovery(o.copy(cacheMb = cap)) },
                label = { Text("$cap MB") },
            )
        }
    }

    // Truthful status panel (Section 8.A — never promises an exact next run!)
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                if (o.allowed(vm.library)) status else stringResource(R.string.smart_paused),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (deferredReason.isNotBlank()) Text("Deferred: $deferredReason", style = MaterialTheme.typography.bodySmall)
            if (actualMode.isNotBlank()) Text("Actual mode: $actualMode", style = MaterialTheme.typography.bodySmall)
            if (last > 0L) Text("Last successful refresh: ${dateFormat.format(java.util.Date(last))}", style = MaterialTheme.typography.bodySmall)
            if (lastAttempt > 0L) Text("Last attempt: ${dateFormat.format(java.util.Date(lastAttempt))}", style = MaterialTheme.typography.bodySmall)
            if (eligibleAfter > 0L) Text("Eligible after: ${dateFormat.format(java.util.Date(eligibleAfter))}", style = MaterialTheme.typography.bodySmall)
            Text(
                "Rolling 24h: $rollingReqs / ${o.calls} req · %.2f / ${o.megabytes} MB · $matchCount prepared matches"
                    .format(Locale.ROOT, rollingBytes / 1e6),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
