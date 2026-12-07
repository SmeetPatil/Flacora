package app.flacora.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.Extensions
import app.flacora.android.core.Services
import app.flacora.android.core.TrackLinks
import app.flacora.android.state.AppPage
import app.flacora.android.state.ConfirmAction
import app.flacora.android.state.DownloadJob
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.state.JobStatus
import app.flacora.android.state.QueueFilter
import app.flacora.android.ui.components.CoverArt
import app.flacora.android.ui.components.EmptyState
import app.flacora.android.ui.components.ErrorBanner
import app.flacora.android.ui.components.FilterChipBar
import app.flacora.android.ui.components.FlacoraCard
import app.flacora.android.ui.components.NeutralBadge
import app.flacora.android.ui.components.PageHeader
import app.flacora.android.ui.components.ProviderIcon
import app.flacora.android.ui.components.SectionHeader
import app.flacora.android.ui.components.ServiceChip
import app.flacora.android.ui.components.StatusBadge
import app.flacora.android.ui.components.WrappingSegmentedRow
import app.flacora.android.ui.components.titleCaseLabel
import app.flacora.android.ui.theme.LocalAstryxKit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val clipboard = LocalClipboardManager.current
    val active = state.activeJobCount
    val failedCount = state.jobs.count { it.status is JobStatus.Failed }
    val cancelledCount = state.jobs.count { it.status == JobStatus.Cancelled }

    if (state.confirmAction == ConfirmAction.CancelAll && active > 0) {
        CancelAllDialog(state.jobs, onKeep = { vm.setConfirmAction(null) }, onConfirm = {
            vm.setConfirmAction(null)
            vm.cancelAllJobs()
        })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "Downloads",
                subtitle = "Paste links from your music services. They download one after another.",
                actions = {
                    if (active > 1) {
                        OutlinedButton(
                            onClick = { vm.setConfirmAction(ConfirmAction.CancelAll) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel All", fontSize = 12.sp)
                        }
                    }
                    if (failedCount > 0 || cancelledCount > 0) {
                        val retryLabel = when {
                            failedCount > 0 && cancelledCount > 0 -> "Retry All"
                            failedCount > 0 -> "Retry Failed"
                            else -> "Retry Cancelled"
                        }
                        OutlinedButton(
                            onClick = { vm.retryFailedJobs() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(retryLabel, fontSize = 12.sp)
                        }
                    }
                },
            )
        }

        if (!state.loaded || state.installed.isNotEmpty() || state.jobs.isNotEmpty()) {
            item {
                ComposerCard(state, vm, onPaste = {
                    clipboard.getText()?.text?.let { pasted ->
                        val next = if (state.urlInput.isBlank()) pasted else "${state.urlInput.trim()} $pasted"
                        vm.setUrlInput(next)
                    }
                })
            }
        }

        if (state.jobs.isEmpty()) {
            item {
                val noExt = state.installed.isEmpty() && state.loaded
                EmptyState(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    title = if (noExt) "Install an Extension to Start" else "Nothing in the Queue",
                    body = if (noExt) {
                        "Import a .fext package or restore built-in Android extensions on the Extensions page."
                    } else {
                        "Paste a link above and tap Download. Multiple links at once are queued in order."
                    },
                    actionLabel = if (noExt) "Go to Extensions" else null,
                    onAction = if (noExt) { { vm.setPage(AppPage.EXTENSIONS) } } else null,
                )
            }
        } else {
            val queuedCount = state.jobs.count { it.status == JobStatus.Queued }
            val choosingCount = state.jobs.count { it.status == JobStatus.Choosing }
            val doneCount = state.jobs.count { it.status == JobStatus.Done }
            val failedOrCancelled = failedCount + cancelledCount
            val activeWork = state.jobs.count { it.status == JobStatus.Running || it.status == JobStatus.Queued }
            val finished = state.jobs.size - active

            item {
                QueueHeaderRow(
                    total = state.jobs.size,
                    doneCount = doneCount,
                    active = active,
                    finished = finished,
                    queuedCount = queuedCount,
                    paused = state.queuePaused,
                    hasFailures = failedCount > 0,
                    onTogglePause = { vm.toggleQueuePause() },
                    onCopyFailed = {
                        val urls = vm.failedUrls()
                        if (urls.isNotEmpty()) {
                            clipboard.setText(AnnotatedString(urls.joinToString("\n")))
                            vm.success("Copied ${urls.size} failed link${if (urls.size == 1) "" else "s"}")
                        }
                    },
                    onClearFinished = { vm.clearFinishedJobs() },
                )
            }

            val buckets = listOf(
                Triple(QueueFilter.ACTIVE, "Active ($activeWork)", activeWork),
                Triple(QueueFilter.CHOOSING, "Choosing ($choosingCount)", choosingCount),
                Triple(QueueFilter.FAILED, "Failed ($failedOrCancelled)", failedOrCancelled),
                Triple(QueueFilter.DONE, "Done ($doneCount)", doneCount),
            ).filter { it.third > 0 }

            val effectiveFilter = if (buckets.any { it.first == state.queueFilter }) state.queueFilter else QueueFilter.ALL

            if (buckets.size > 1) {
                item {
                    val chips = listOf("All (${state.jobs.size})" to (effectiveFilter == QueueFilter.ALL)) +
                        buckets.map { it.second to (effectiveFilter == it.first) }
                    FilterChipBar(
                        items = chips,
                        onSelect = { idx ->
                            val filter = if (idx == 0) QueueFilter.ALL else buckets[idx - 1].first
                            vm.setQueueFilter(filter)
                        },
                    )
                }
            }

            if (choosingCount > 1) {
                item {
                    BulkChooseBar(state, choosingCount, vm)
                }
            }

            val firstQueuedId = state.jobs.firstOrNull { it.status == JobStatus.Queued }?.id
            val visibleJobs = state.jobs.filter { job ->
                when (effectiveFilter) {
                    QueueFilter.ALL -> true
                    QueueFilter.ACTIVE -> job.status == JobStatus.Running || job.status == JobStatus.Queued
                    QueueFilter.CHOOSING -> job.status == JobStatus.Choosing
                    QueueFilter.FAILED -> job.status is JobStatus.Failed || job.status == JobStatus.Cancelled
                    QueueFilter.DONE -> job.status == JobStatus.Done
                }
            }

            items(visibleJobs, key = { it.id }) { job ->
                JobCard(state, job, firstQueuedId, vm, onCopyLog = {
                    clipboard.setText(AnnotatedString(job.log.joinToString("\n")))
                    vm.success("Copied job log to clipboard.")
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerCard(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
    onPaste: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val links = vm.pastedLinks(state.urlInput)
    val service = vm.detectedService(state.urlInput)
    val host = vm.firstHost(state.urlInput)
    val collection = links.size == 1 && TrackLinks.isCatalogUrl(links[0])
    val selectedDownloader = host?.let { vm.selectedFor(it, state) }
    val selectedResolver = host?.let { vm.resolverFor(it, state) }
    val canAdd = state.importingCount == 0 && (collection || selectedDownloader != null || selectedResolver != null || links.size > 1)

    FlacoraCard {
        OutlinedTextField(
            value = state.urlInput,
            onValueChange = { vm.setUrlInput(it) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Paste Track or Collection Links…", fontSize = 14.sp, color = k.textMuted) },
            leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, tint = k.iconMuted) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (links.size > 1) {
                        NeutralBadge("${links.size} Links")
                        Spacer(Modifier.width(4.dp))
                    } else if (service != null) {
                        ServiceChip(service)
                        Spacer(Modifier.width(4.dp))
                    }
                    if (state.urlInput.isNotEmpty()) {
                        IconButton(onClick = { vm.clearUrlInput() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear Links", tint = k.iconMuted)
                        }
                    } else {
                        IconButton(onClick = onPaste) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste", tint = k.iconMuted)
                        }
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(k.elementRadius),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (canAdd) vm.enqueue() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = k.borderFocus,
                unfocusedBorderColor = k.borderStrong,
                focusedContainerColor = k.bgBase,
                unfocusedContainerColor = k.bgBase,
                focusedTextColor = k.textStrong,
                unfocusedTextColor = k.textStrong,
            ),
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { vm.enqueue() },
                enabled = canAdd,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(k.elementRadius),
                colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
            ) {
                Icon(
                    if (collection) Icons.Rounded.Search else Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                val label = when {
                    collection -> "Browse"
                    links.size > 1 -> "Download (${links.size})"
                    else -> "Download"
                }
                Text(label, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { vm.setPage(AppPage.SETTINGS) },
                shape = RoundedCornerShape(k.elementRadius),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                border = BorderStroke(1.dp, k.borderBase),
            ) {
                Icon(Icons.Rounded.Folder, contentDescription = "Destination", tint = k.iconMuted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    state.settings.output.substringAfterLast('/').ifEmpty { "Flacora" },
                    fontSize = 12.sp,
                    color = k.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        RouteSection(state, vm, links, host, collection, selectedDownloader, selectedResolver)

        // Batch service picker when 2+ links include at least one resolver link
        val hasResolverLink = links.size > 1 && links.any { url ->
            !TrackLinks.isCatalogUrl(url) && Extensions.urlHost(url)?.let { vm.resolverFor(it, state) != null } == true
        }
        if (state.loaded && hasResolverLink) {
            val destinations = Services.SERVICES.filter { vm.batchHasDownloader(it, state) }
            if (destinations.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Service for Resolved Tracks",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = k.textMuted,
                )
                Spacer(Modifier.height(6.dp))
                val selectedBatch = vm.activeBatchService(state)
                val items = listOf("Choose per Track" to (selectedBatch == null)) +
                    destinations.map { it.name to (selectedBatch == it) }
                val icons: List<(@Composable () -> Unit)?> = listOf(null) +
                    destinations.map { svc -> { ProviderIcon(svc, size = 14.dp) } }
                FilterChipBar(
                    items = items,
                    leadingIcons = icons,
                    onSelect = { idx ->
                        vm.setBatchService(if (idx == 0) null else destinations[idx - 1])
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteSection(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
    links: List<String>,
    host: String?,
    collection: Boolean,
    selectedDownloader: app.flacora.android.core.InstalledExtension?,
    selectedResolver: app.flacora.android.core.InstalledExtension?,
) {
    val k = LocalAstryxKit.current
    if (!state.loaded) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = k.textMuted)
            Text("Loading Extensions…", fontSize = 12.sp, color = k.textMuted)
        }
        return
    }
    if (collection) {
        Text("Open this music page and select individual tracks in Catalog.", fontSize = 12.sp, color = k.textMuted)
        return
    }
    if (host == null) {
        val direct = Services.SERVICES.take(Services.PRIMARY_DOWNLOAD_COUNT)
            .filter { vm.installedDownloadersFor(it.primaryHost, state).isNotEmpty() }
            .map { it.name }
        val hasResolver = state.installed.any { it.manifest.kind == ExtensionKind.RESOLVER }
        val directPart = when (direct.size) {
            0 -> "Install a downloader extension for direct lossless downloads."
            1 -> "${direct[0]} links download directly."
            else -> "${direct.dropLast(1).joinToString(", ")} and ${direct.last()} links download directly."
        }
        val hint = if (hasResolver) "$directPart Spotify, Apple Music and YouTube use a link resolver." else directPart
        Text(hint, fontSize = 12.sp, color = k.textMuted)
        return
    }

    val existingUrls = remember(state.history, state.libraryFiles) { vm.libraryUrlSet(state) }
    val dups = links.count { it in existingUrls }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selectedDownloader == null && selectedResolver != null) {
            val resolvers = vm.resolversFor(host, state)
            Text("Using", fontSize = 12.sp, color = k.textMuted, modifier = Modifier.align(Alignment.CenterVertically))
            if (resolvers.size > 1) {
                val curIdx = resolvers.indexOfFirst { it.manifest.id == selectedResolver.manifest.id }.coerceAtLeast(0)
                WrappingSegmentedRow(
                    labels = resolvers.map { it.manifest.name },
                    selectedIndex = curIdx,
                    onPick = { idx -> vm.setPreferred(FlacoraViewModel.RESOLVER_KEY, resolvers[idx].manifest.id) },
                )
            } else {
                NeutralBadge(selectedResolver.manifest.name)
            }
            Icon(
                Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = k.iconFaint,
                modifier = Modifier.size(14.dp).align(Alignment.CenterVertically),
            )
            Text(
                "finds it on a service you can download from",
                fontSize = 12.sp,
                color = k.textMuted,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        } else if (selectedDownloader == null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = k.warning.fg, modifier = Modifier.size(15.dp))
                Text("No installed extension handles $host", fontSize = 12.sp, color = k.warning.fg)
                TextButton(onClick = { vm.setPage(AppPage.EXTENSIONS) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("Go to Extensions", fontSize = 12.sp, color = k.textAccent)
                }
            }
        } else {
            Text("Using", fontSize = 12.sp, color = k.textMuted, modifier = Modifier.align(Alignment.CenterVertically))
            val candidates = vm.candidatesFor(host, state)
            if (candidates.size > 1) {
                val curIdx = candidates.indexOfFirst { it.manifest.id == selectedDownloader.manifest.id }.coerceAtLeast(0)
                WrappingSegmentedRow(
                    labels = candidates.map { it.manifest.name },
                    selectedIndex = curIdx,
                    onPick = { idx -> vm.setPreferred(vm.serviceKey(host), candidates[idx].manifest.id) },
                )
            } else {
                NeutralBadge(selectedDownloader.manifest.name)
            }

            for (option in selectedDownloader.manifest.options) {
                Text(
                    titleCaseLabel(option.label),
                    fontSize = 12.sp,
                    color = k.textMuted,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                val pickedIdx = vm.pickIndex(selectedDownloader.manifest.id, option, state)
                WrappingSegmentedRow(
                    labels = option.choices.map { titleCaseLabel(it.label) },
                    selectedIndex = pickedIdx,
                    onPick = { idx -> vm.setPick(selectedDownloader.manifest.id, option.key, idx) },
                )
            }
        }

        if (dups > 0) {
            StatusBadge(
                label = if (links.size == 1) "In Library" else "$dups in Library",
                icon = Icons.Rounded.CheckCircleOutline,
                colors = k.info,
            )
        }
    }
}

@Composable
private fun QueueHeaderRow(
    total: Int,
    doneCount: Int,
    active: Int,
    finished: Int,
    queuedCount: Int,
    paused: Boolean,
    hasFailures: Boolean,
    onTogglePause: () -> Unit,
    onCopyFailed: () -> Unit,
    onClearFinished: () -> Unit,
) {
    val k = LocalAstryxKit.current
    var menuOpen by remember { mutableStateOf(false) }

    val summary = buildList {
        if (doneCount > 0 && total > 1) add("$doneCount / $total Done")
        if (active > 0) add("$active Active")
        if (finished > 0 && (doneCount == 0 || total == 1)) add("$finished Finished")
    }.joinToString(" · ")

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            SectionHeader("Queue")
            if (summary.isNotEmpty()) {
                Text(summary, fontSize = 11.sp, color = k.textFaint)
            }
            if (paused) {
                StatusBadge("Paused", Icons.Rounded.Pause, k.warning)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (queuedCount > 0 || (paused && active > 0)) {
                OutlinedButton(
                    onClick = onTogglePause,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(
                        if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (paused) "Resume" else "Pause", fontSize = 12.sp)
                }
            }
            if (finished > 0) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More Queue Actions", tint = k.iconMuted)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (hasFailures) {
                            DropdownMenuItem(
                                text = { Text("Copy Failed Links") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onCopyFailed()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Clear Finished", color = k.danger.fg) },
                            leadingIcon = { Icon(Icons.Rounded.Close, contentDescription = null, tint = k.danger.icon) },
                            onClick = {
                                menuOpen = false
                                onClearFinished()
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulkChooseBar(
    state: FlacoraUiState,
    choosingCount: Int,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val services = remember(state.jobs) {
        state.jobs.filter { it.status == JobStatus.Choosing }
            .flatMap { it.choices }
            .map { it.service }
            .distinctBy { it.key }
    }
    if (services.isEmpty()) return

    FlacoraCard {
        Text(
            "Apply service to $choosingCount waiting tracks:",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = k.textStrong,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (service in services) {
                OutlinedButton(
                    onClick = { vm.chooseAllWithService(service) },
                    shape = RoundedCornerShape(k.elementRadius),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    ProviderIcon(service, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(service.name, fontSize = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobCard(
    state: FlacoraUiState,
    job: DownloadJob,
    firstQueuedId: Long?,
    vm: FlacoraViewModel,
    onCopyLog: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val title = job.title ?: job.url
    val subtitle = listOfNotNull(job.artist, job.album).filter { it.isNotEmpty() }.joinToString(" · ")

    FlacoraCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverArt(coverPath = job.cover, size = 54.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    fontFamily = k.bodyFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = k.textStrong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = k.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    job.resolved?.let { (_, from) ->
                        ServiceChip(from)
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = k.iconFaint,
                            modifier = Modifier.size(13.dp).align(Alignment.CenterVertically),
                        )
                    }
                    if (job.lookupFile != null) {
                        val label = if (job.extension.manifest.canWriteTags()) "Tag Audio" else job.extension.manifest.kind.label()
                        NeutralBadge(label)
                        Text(
                            job.extension.manifest.name,
                            fontSize = 11.sp,
                            color = k.textFaint,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    } else {
                        ServiceChip(job.service)
                        val by = job.resolved?.let { (res, _) -> "$res · ${job.extension.manifest.name}" }
                            ?: job.extension.manifest.name
                        Text(
                            by,
                            fontSize = 11.sp,
                            color = k.textFaint,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    job.quality?.let { NeutralBadge(it) }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            JobStatusBadge(job)
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (job.status) {
                    JobStatus.Done -> {
                        val mainFile = job.mainFile()
                        if (mainFile != null) {
                            IconButton(
                                onClick = {
                                    vm.playOrOpenFile(
                                        mainFile,
                                        title = job.title ?: mainFile.substringAfterLast('/'),
                                        artist = job.artist.orEmpty(),
                                        coverPath = job.cover,
                                    )
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = k.iconBase, modifier = Modifier.size(19.dp))
                            }
                            IconButton(onClick = { vm.shareFile(mainFile) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Share, contentDescription = "Share", tint = k.iconMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                    JobStatus.Cancelled -> {
                        IconButton(onClick = { vm.retryJob(job.id) }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Try Again", tint = k.iconBase, modifier = Modifier.size(18.dp))
                        }
                    }
                    JobStatus.Queued, JobStatus.Running, JobStatus.Choosing -> {
                        if (job.status == JobStatus.Queued && firstQueuedId != null && firstQueuedId != job.id) {
                            IconButton(onClick = { vm.moveJobToTop(job.id) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move to Top", tint = k.iconBase, modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { vm.cancelJob(job.id) }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                if (job.status == JobStatus.Choosing) Icons.Rounded.Close else Icons.Rounded.Stop,
                                contentDescription = "Cancel",
                                tint = k.danger.icon,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    is JobStatus.Failed -> {}
                }
                if (job.log.isNotEmpty()) {
                    IconButton(onClick = { vm.toggleJobLog(job.id) }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (job.showLog) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Details",
                            tint = k.iconMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (job.isFinished) {
                    IconButton(onClick = { vm.removeJob(job.id) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = k.danger.icon, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (job.isRunning) {
            Spacer(Modifier.height(8.dp))
            val stageLabel = job.stage?.let(::titleCaseLabel) ?: "Working"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stageLabel, fontSize = 12.sp, color = k.textMuted)
                job.progress?.let { pct ->
                    Text("${(pct * 100).toInt()}%", fontFamily = k.monoFamily, fontSize = 11.sp, color = k.textMuted)
                }
            }
            Spacer(Modifier.height(4.dp))
            val p = job.progress
            if (p != null) {
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                    color = k.bgContrast,
                    trackColor = k.layer02,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                    color = k.bgContrast,
                    trackColor = k.layer02,
                )
            }
        }

        if (job.status == JobStatus.Choosing) {
            Spacer(Modifier.height(10.dp))
            ResolverChoicesPanel(state, job, vm)
        }

        if (job.status is JobStatus.Failed) {
            Spacer(Modifier.height(10.dp))
            val errTitle = when (job.extension.manifest.kind) {
                ExtensionKind.DOWNLOADER -> "Download Failed"
                ExtensionKind.RESOLVER -> "Link Resolution Failed"
                else -> if (job.extension.manifest.canWriteTags()) "Tagging Failed" else "Lookup Failed"
            }
            ErrorBanner(
                title = errTitle,
                detail = job.status.reason,
                actionLabel = "Try Again",
                onAction = { vm.retryJob(job.id) },
            )
        }

        if (job.showLog && job.log.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(k.innerRadius))
                    .background(k.bgDeep)
                    .border(1.dp, k.borderBase, RoundedCornerShape(k.innerRadius))
                    .padding(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Log (${job.log.size} lines)", fontSize = 11.sp, color = k.textFaint)
                    TextButton(onClick = onCopyLog, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy Log", fontSize = 11.sp)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (line in job.log) {
                        Text(
                            text = line,
                            fontFamily = k.monoFamily,
                            fontSize = 11.sp,
                            color = if (line.startsWith("Error:")) k.danger.fg else k.textMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JobStatusBadge(job: DownloadJob) {
    val k = LocalAstryxKit.current
    when (job.status) {
        JobStatus.Queued -> StatusBadge("Waiting", Icons.Rounded.Schedule, null)
        JobStatus.Choosing -> StatusBadge("Choose a Service", Icons.Rounded.SwapVert, k.info)
        JobStatus.Running -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = k.textAccent)
                Text(if (job.lookupFile != null) "Running" else "Downloading", fontSize = 12.sp, color = k.textMuted)
            }
        }
        JobStatus.Done -> StatusBadge(
            if (job.extension.manifest.canWriteTags()) "Tagged" else "Saved",
            Icons.Rounded.CheckCircleOutline,
            k.success,
        )
        is JobStatus.Failed -> StatusBadge("Failed", Icons.Rounded.ErrorOutline, k.danger)
        JobStatus.Cancelled -> StatusBadge("Cancelled", Icons.Rounded.Close, null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResolverChoicesPanel(
    state: FlacoraUiState,
    job: DownloadJob,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val heading = when (val svc = job.batchService) {
        null -> "${job.extension.manifest.name} found this track. Download it from:"
        else -> if (state.importingCount > 0 && job.choices.any { it.service == svc }) {
            "Waiting for installation before using ${svc.name}."
        } else {
            "${svc.name} is unavailable for this track. Choose a service."
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(k.elementRadius))
            .background(k.bgDeep)
            .border(1.dp, k.borderBase, RoundedCornerShape(k.elementRadius))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.Link, contentDescription = null, tint = k.textAccent, modifier = Modifier.size(15.dp))
            Text(heading, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = k.textStrong)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            job.choices.forEachIndexed { idx, choice ->
                OutlinedButton(
                    onClick = { vm.choose(job.id, idx) },
                    shape = RoundedCornerShape(k.elementRadius),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    ProviderIcon(choice.service, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("${choice.service.name} via ${choice.downloaderName}", fontSize = 12.sp)
                }
            }
        }
        val skip = job.choices.map { it.service.name }.toSet() + listOfNotNull(job.service?.name)
        val others = job.links.map { it.first }.filter { it !in skip }
        if (others.isNotEmpty()) {
            Text(
                "Also on ${others.joinToString(", ")} (no installed extension downloads from there)",
                fontSize = 11.sp,
                color = k.textFaint,
            )
        }
    }
}

@Composable
private fun CancelAllDialog(
    jobs: List<DownloadJob>,
    onKeep: () -> Unit,
    onConfirm: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val running = jobs.count { it.status == JobStatus.Running }
    val queued = jobs.count { it.status == JobStatus.Queued }
    val choosing = jobs.count { it.status == JobStatus.Choosing }
    val total = running + queued + choosing
    val detail = buildString {
        append("$total job${if (total == 1) "" else "s"} will be canceled ($running active, $queued queued")
        if (choosing > 0) append(", $choosing awaiting a service choice")
        append(").")
    }
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = k.surfaceFloat,
        titleContentColor = k.textStrong,
        textContentColor = k.textBase,
        title = { Text("Cancel all jobs?") },
        text = { Text(detail) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = k.danger.fg, contentColor = k.surfaceRaised),
            ) {
                Text("Cancel All")
            }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text("Keep Downloading", color = k.textStrong) }
        },
    )
}
