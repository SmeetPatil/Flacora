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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.LibraryEntry
import app.flacora.android.core.Services
import app.flacora.android.state.AppPage
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.state.LibrarySort
import app.flacora.android.state.LibraryStatusFilter
import app.flacora.android.ui.components.CoverArt
import app.flacora.android.ui.components.EmptyState
import app.flacora.android.ui.components.FilterChipBar
import app.flacora.android.ui.components.FlacoraCard
import app.flacora.android.ui.components.NeutralBadge
import app.flacora.android.ui.components.PageHeader
import app.flacora.android.ui.components.ProviderIcon
import app.flacora.android.ui.components.StatusBadge
import app.flacora.android.ui.components.WrappingSegmentedRow
import app.flacora.android.ui.components.formatAgo
import app.flacora.android.ui.theme.LocalAstryxKit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val missingCount = remember(state.history, state.libraryFiles) {
        state.history.count { vm.entryIsMissing(it, state) }
    }
    val hasLyricsCount = remember(state.history, state.libraryFiles) {
        state.history.count { vm.entryHasLyrics(it, state) }
    }
    val entries = remember(
        state.history,
        state.searchInput,
        state.libraryService,
        state.libraryStatusFilter,
        state.librarySort,
        state.libraryFiles,
    ) { vm.filteredHistory(state) }

    val count = state.history.size
    val filtering = state.searchInput.trim().isNotEmpty() ||
        vm.activeLibraryService(state) != null ||
        vm.activeLibraryStatusFilter(state) != LibraryStatusFilter.ALL

    val subtitle = when {
        !state.loaded -> "Loading your download history…"
        count == 0 -> "Your finished downloads appear here."
        filtering -> "${entries.size} of $count Download${if (count == 1) "" else "s"}"
        count == 1 -> "1 Download"
        else -> "$count Downloads"
    }

    var exportMenuOpen by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "Library",
                subtitle = subtitle,
                actions = {
                    if (state.history.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { exportMenuOpen = true }) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = "Export Library", tint = k.iconBase)
                            }
                            DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Export CSV Spreadsheet") },
                                    onClick = {
                                        exportMenuOpen = false
                                        onExportCsv()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Export JSON") },
                                    onClick = {
                                        exportMenuOpen = false
                                        onExportJson()
                                    },
                                )
                            }
                        }
                        if (state.history.size > 1 || state.librarySelectMode) {
                            IconButton(onClick = { vm.toggleLibrarySelectMode() }) {
                                Icon(
                                    Icons.Rounded.Checklist,
                                    contentDescription = "Select Tracks",
                                    tint = if (state.librarySelectMode) k.textAccent else k.iconBase,
                                )
                            }
                        }
                        IconButton(onClick = { vm.clearHistory() }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear Library", tint = k.danger.icon)
                        }
                    }
                },
            )
        }

        if (!state.loaded) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = k.textMuted)
                    Text("Loading Library…", color = k.textMuted)
                }
            }
            return@LazyColumn
        }

        if (state.history.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "No Downloads Yet",
                    body = "Finished downloads are listed here with their artwork, so you can play them or find them again.",
                    actionLabel = "Start Downloading",
                    onAction = { vm.setPage(AppPage.DOWNLOADS) },
                )
            }
            return@LazyColumn
        }

        item {
            OutlinedTextField(
                value = state.searchInput,
                onValueChange = { vm.setSearchInput(it) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search the Library", fontSize = 14.sp, color = k.textMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = k.iconMuted) },
                trailingIcon = {
                    if (state.searchInput.isNotEmpty()) {
                        IconButton(onClick = { vm.setSearchInput("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear Search", tint = k.iconMuted)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(k.elementRadius),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = k.borderFocus,
                    unfocusedBorderColor = k.borderStrong,
                    focusedContainerColor = k.surfaceRaised,
                    unfocusedContainerColor = k.surfaceRaised,
                    focusedTextColor = k.textStrong,
                    unfocusedTextColor = k.textStrong,
                ),
            )
        }

        if (state.history.size > 1) {
            item {
                val distinctServices = remember(state.history) {
                    state.history.map { it.service.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
                }
                val activeService = vm.activeLibraryService(state)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (distinctServices.size > 1 || activeService != null) {
                        val chips = listOf("All" to (activeService == null)) +
                            distinctServices.map { svc -> svc to (activeService?.equals(svc, ignoreCase = true) == true) }
                        FilterChipBar(
                            items = chips,
                            onSelect = { idx ->
                                vm.setLibraryService(if (idx == 0) null else distinctServices[idx - 1])
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Sort", fontSize = 12.sp, color = k.textMuted)
                        WrappingSegmentedRow(
                            labels = LibrarySort.entries.map { it.label },
                            selectedIndex = LibrarySort.entries.indexOf(state.librarySort),
                            onPick = { idx -> vm.setLibrarySort(LibrarySort.entries[idx]) },
                        )
                    }
                }
            }
        }

        if (missingCount > 0 || hasLyricsCount > 0) {
            item {
                val activeStatus = vm.activeLibraryStatusFilter(state)
                val statusItems = buildList {
                    add(LibraryStatusFilter.ALL to "All Files")
                    if (hasLyricsCount > 0) add(LibraryStatusFilter.HAS_LYRICS to "Has Lyrics ($hasLyricsCount)")
                    if (missingCount > 0) add(LibraryStatusFilter.MISSING to "Missing ($missingCount)")
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChipBar(
                        items = statusItems.map { it.second to (it.first == activeStatus) },
                        onSelect = { idx -> vm.setLibraryStatusFilter(statusItems[idx].first) },
                    )
                    if (missingCount > 0) {
                        OutlinedButton(
                            onClick = { vm.removeMissingEntries() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Remove Missing ($missingCount)", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (state.librarySelectMode) {
            item {
                LibraryBatchBar(state, vm)
            }
        }

        if (entries.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "No Matches",
                    body = "Nothing in the library matches that search.",
                    actionLabel = "Clear Filters",
                    onAction = {
                        vm.setSearchInput("")
                        vm.setLibraryService(null)
                        vm.setLibraryStatusFilter(LibraryStatusFilter.ALL)
                    },
                )
            }
        } else {
            items(entries, key = { (_, entry) -> "${entry.date}-${entry.url}-${entry.mainFile()}" }) { (origIdx, entry) ->
                LibraryEntryCard(state, origIdx, entry, vm)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryBatchBar(state: FlacoraUiState, vm: FlacoraViewModel) {
    val k = LocalAstryxKit.current
    val selectedCount = state.librarySelected.size
    val lookupProviders = remember(state.installed) {
        state.installed.filter { it.manifest.supportsLookup() && it.manifest.tagWriterUpdate() == null }
    }

    FlacoraCard {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "$selectedCount Selected",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = k.textStrong,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            OutlinedButton(onClick = { vm.selectVisibleLibrary() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("Select Visible", fontSize = 12.sp)
            }
            if (selectedCount > 0) {
                TextButton(onClick = { vm.clearLibrarySelection() }) {
                    Text("Clear", fontSize = 12.sp, color = k.textMuted)
                }
                if (lookupProviders.isNotEmpty()) {
                    OutlinedButton(onClick = { vm.toggleLibraryBatchLookup() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Rounded.Tag, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lyrics & Metadata", fontSize = 12.sp)
                    }
                }
                Button(
                    onClick = { vm.removeSelectedEntries() },
                    colors = ButtonDefaults.buttonColors(containerColor = k.danger.fg, contentColor = k.surfaceRaised),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Remove Selected", fontSize = 12.sp)
                }
            }
            TextButton(onClick = { vm.toggleLibrarySelectMode() }) {
                Text("Done", fontSize = 12.sp, color = k.textAccent)
            }
        }

        if (state.libraryBatchLookupOpen && selectedCount > 0) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = k.borderBase)
            Spacer(Modifier.height(8.dp))
            Text("Run lookup on selected FLACs:", fontSize = 12.sp, color = k.textMuted)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (item in lookupProviders) {
                    val label = item.manifest.name.removeSuffix(" Web")
                    OutlinedButton(
                        onClick = { vm.enqueueBatchLookup(item.manifest.id) },
                        enabled = state.importingCount == 0 && item.manifest.id !in state.removing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(label, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryEntryCard(
    state: FlacoraUiState,
    index: Int,
    entry: LibraryEntry,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val mainFile = entry.mainFile()
    val flacFile = entry.flacFile()
    val sidecarInfo = mainFile?.let { state.libraryFiles[it] }
    val missing = sidecarInfo?.exists == false
    val subtitle = listOf(entry.artist, entry.album).filter { it.isNotEmpty() }.joinToString(" · ")
    val service = Services.byName(entry.service)
    val hasLookups = remember(state.installed) { state.installed.any { it.manifest.supportsLookup() } }

    val lookupTarget = if (flacFile != null && hasLookups && !missing) entry.date to flacFile else null
    val lookupOpen = lookupTarget != null && lookupTarget == state.lookupPicker
    val inspectTarget = if (mainFile != null && !missing) entry.date to mainFile else null
    val inspectOpen = inspectTarget != null && inspectTarget == state.trackInspector

    FlacoraCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.librarySelectMode) {
                val selected = vm.entrySelectionKey(entry) in state.librarySelected
                Checkbox(
                    checked = selected,
                    onCheckedChange = { vm.toggleLibraryEntrySelected(index) },
                )
            }
            CoverArt(coverPath = entry.cover, size = 48.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = k.textStrong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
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
                    ProviderIcon(service, size = 14.dp)
                    if (entry.quality.isNotEmpty()) {
                        Text(entry.quality, fontSize = 11.sp, color = k.textMuted)
                    }
                    Text(formatAgo(entry.date), fontSize = 11.sp, color = k.textFaint)
                    if (missing) {
                        StatusBadge("Missing", Icons.Rounded.WarningAmber, k.warning)
                    }
                    sidecarInfo?.sidecars?.forEach { (label, sidecarPath) ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { vm.playOrOpenFile(sidecarPath, title = "$label · ${entry.title}") },
                            shape = RoundedCornerShape(999.dp),
                            color = k.layer02,
                            border = BorderStroke(1.dp, k.borderBase),
                        ) {
                            Text(
                                label,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = k.textBase,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (lookupTarget != null) {
                IconButton(onClick = { vm.toggleLookupPicker(lookupTarget.first, lookupTarget.second) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.Tag,
                        contentDescription = "Lyrics & Metadata",
                        tint = if (lookupOpen) k.textAccent else k.iconMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (inspectTarget != null) {
                IconButton(onClick = { vm.toggleTrackInspector(inspectTarget.first, inspectTarget.second) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.Info,
                        contentDescription = "Track Details",
                        tint = if (inspectOpen) k.textAccent else k.iconMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (mainFile != null) {
                if (missing && entry.url.isNotBlank()) {
                    IconButton(onClick = { vm.redownloadEntry(index) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Re-download", tint = k.iconBase, modifier = Modifier.size(18.dp))
                    }
                } else {
                    IconButton(
                        onClick = { vm.playOrOpenFile(mainFile, entry.title, entry.artist, entry.cover) },
                        enabled = !missing,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = k.iconBase, modifier = Modifier.size(19.dp))
                    }
                    IconButton(
                        onClick = { vm.shareFile(mainFile) },
                        enabled = !missing,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share", tint = k.iconMuted, modifier = Modifier.size(17.dp))
                    }
                }
            }
            IconButton(onClick = { vm.removeEntry(index) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Remove from Library", tint = k.danger.icon, modifier = Modifier.size(18.dp))
            }
        }

        if (lookupOpen) {
            Spacer(Modifier.height(8.dp))
            LookupProvidersPanel(state, index, vm)
        }
        if (inspectOpen) {
            Spacer(Modifier.height(8.dp))
            TrackInspectorPanel(state, entry, inspectTarget.second)
        }
    }
}

@Composable
private fun TrackInspectorPanel(
    state: FlacoraUiState,
    entry: LibraryEntry,
    filePath: String,
) {
    val k = LocalAstryxKit.current
    val hasKey = filePath in state.trackSpecs
    val specs = state.trackSpecs[filePath]

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(k.elementRadius))
            .background(k.bgDeep)
            .border(1.dp, k.borderBase, RoundedCornerShape(k.elementRadius))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Track Details", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = k.textStrong)
        SpecRow("File", filePath)
        if (!hasKey) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = k.textMuted)
                Text("Reading FLAC tags…", fontSize = 12.sp, color = k.textMuted)
            }
        } else if (specs == null) {
            if (entry.quality.isNotEmpty()) SpecRow("Quality", entry.quality)
            if (entry.extension.isNotEmpty()) SpecRow("Downloaded With", entry.extension)
        } else {
            val parts = buildList {
                if (specs.bitsPerSample != null && specs.sampleRate != null) {
                    val khz = specs.sampleRate / 1000.0
                    val khzStr = if (khz % 1.0 == 0.0) "${khz.toInt()}" else "%.1f".format(khz)
                    add("${specs.bitsPerSample}-bit / $khzStr kHz")
                }
                specs.channels?.let { ch ->
                    add(when (ch) { 1 -> "Mono"; 2 -> "Stereo"; else -> "$ch ch" })
                }
                specs.durationSecs?.let { s -> add("%d:%02d".format(s / 60, s % 60)) }
                add("%.2f MB".format(specs.sizeBytes / (1024.0 * 1024.0)))
            }
            SpecRow("Audio", parts.joinToString(" · "))
            specs.coverSummary?.let { SpecRow("Artwork", it) }
            if (entry.extension.isNotEmpty()) SpecRow("Downloaded With", entry.extension)
            if (specs.tags.isNotEmpty()) {
                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 4.dp))
                for ((label, value) in specs.tags) {
                    SpecRow(label, value)
                }
            }
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    val k = LocalAstryxKit.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, modifier = Modifier.width(96.dp), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = k.textMuted)
        Text(value, modifier = Modifier.weight(1f), fontSize = 12.sp, color = k.textBase)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookupProvidersPanel(
    state: FlacoraUiState,
    index: Int,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val lyrics = mutableListOf<Pair<String, String>>()
    val tags = mutableListOf<Pair<String, String>>()
    val jsonExport = mutableListOf<Pair<String, String>>()
    val metadata = mutableListOf<Pair<String, String>>()

    for (item in state.installed.filter { it.manifest.supportsLookup() }) {
        val label = item.manifest.name.removeSuffix(" Web")
        when {
            item.manifest.kind == ExtensionKind.LYRICS -> lyrics.add(item.manifest.id to label)
            item.manifest.canWriteTags() -> tags.add(item.manifest.id to label)
            item.manifest.id == "musicbrainz" -> jsonExport.add(item.manifest.id to label)
            else -> metadata.add(item.manifest.id to label)
        }
    }

    val sections = listOf(
        Triple("Get Lyrics", Icons.Rounded.Mic, lyrics),
        Triple("Tag FLAC", Icons.Rounded.Tag, tags),
        Triple("Export JSON", Icons.Rounded.FileUpload, jsonExport),
        Triple("Export Metadata", Icons.Rounded.FileUpload, metadata),
    ).filter { it.third.isNotEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(k.elementRadius))
            .background(k.bgDeep)
            .border(1.dp, k.borderBase, RoundedCornerShape(k.elementRadius))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Lyrics & Metadata", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = k.textStrong)
        sections.forEachIndexed { secIdx, (title, icon, items) ->
            if (secIdx > 0) HorizontalDivider(color = k.borderBase)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(14.dp))
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = k.textMuted)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for ((id, label) in items) {
                    OutlinedButton(
                        onClick = { vm.enqueueLookup(index, id) },
                        enabled = state.importingCount == 0 && id !in state.removing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(label, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
