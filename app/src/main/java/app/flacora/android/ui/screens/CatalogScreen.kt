package app.flacora.android.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.core.CatalogItem
import app.flacora.android.core.CatalogItemKind
import app.flacora.android.core.CatalogResultPage
import app.flacora.android.core.Services
import app.flacora.android.state.AppPage
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.ui.components.CoverArt
import app.flacora.android.ui.components.EmptyState
import app.flacora.android.ui.components.ErrorBanner
import app.flacora.android.ui.components.FilterChipBar
import app.flacora.android.ui.components.FlacoraCard
import app.flacora.android.ui.components.PageHeader
import app.flacora.android.ui.components.ProviderIcon
import app.flacora.android.ui.components.SectionHeader
import app.flacora.android.ui.components.StatusBadge
import app.flacora.android.ui.theme.LocalAstryxKit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogScreen(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val providers = remember(state.installed, state.removing) { vm.catalogProviders(state) }
    val chosenProvider = vm.chosenCatalogProvider(state)
    val cat = state.catalog
    val libraryUrls = remember(state.history, state.libraryFiles) { vm.libraryUrlSet(state) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "Catalog",
                subtitle = "Browse music services and choose tracks to send to Downloads.",
            )
        }

        if (!state.loaded) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = k.textMuted)
                    Text("Loading Catalog…", color = k.textMuted)
                }
            }
            return@LazyColumn
        }

        if (providers.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "Install a Catalog Extension",
                    body = cat.error ?: "Install a catalog extension for your music service.",
                    actionLabel = "Go to Extensions",
                    onAction = { vm.setPage(AppPage.EXTENSIONS) },
                )
            }
            return@LazyColumn
        }

        item {
            FlacoraCard {
                val labels = providers.map {
                    it.manifest.name.removeSuffix(" Web") to (chosenProvider?.manifest?.id == it.manifest.id)
                }
                val icons = providers.map<_, (@Composable () -> Unit)?> { p ->
                    val label = p.manifest.name.removeSuffix(" Web")
                    val svc = Services.byName(label)
                    svc?.let { { ProviderIcon(it, size = 14.dp) } }
                }
                FilterChipBar(
                    items = labels,
                    leadingIcons = icons,
                    onSelect = { idx -> vm.selectCatalogProvider(providers[idx].manifest.id) },
                )

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = cat.input,
                    onValueChange = { vm.setCatalogInput(it) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search or Paste a Music Link…", fontSize = 14.sp, color = k.textMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = k.iconMuted) },
                    trailingIcon = {
                        if (cat.input.isNotEmpty()) {
                            IconButton(onClick = { vm.setCatalogInput("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear Search", tint = k.iconMuted)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(k.elementRadius),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.submitCatalog() }),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val canSubmit = cat.input.trim().isNotEmpty() && state.importingCount == 0
                    Button(
                        onClick = { vm.submitCatalog() },
                        enabled = canSubmit,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(k.elementRadius),
                        colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                    ) {
                        Text("Go")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    val homeActive = cat.homeFeedActive()
                    if (homeActive) {
                        Button(
                            onClick = { vm.toggleCatalogHome() },
                            shape = RoundedCornerShape(k.elementRadius),
                            colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                        ) {
                            Icon(Icons.Rounded.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Home Feed")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { vm.toggleCatalogHome() },
                            shape = RoundedCornerShape(k.elementRadius),
                        ) {
                            Icon(Icons.Rounded.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Home Feed")
                        }
                    }
                }
            }
        }

        if (cat.busy || cat.canGoBack) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (cat.canGoBack) {
                        TextButton(onClick = { vm.catalogBack() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Back", color = k.textStrong)
                        }
                    }
                    if (cat.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = k.textAccent)
                        Text("Loading Catalog…", fontSize = 12.sp, color = k.textMuted)
                        TextButton(onClick = { vm.cancelCatalog() }) {
                            Text("Cancel", color = k.danger.fg)
                        }
                    }
                }
            }
        }

        cat.error?.let { err ->
            item {
                val missing = err == FlacoraViewModel.MISSING_CATALOG_EXTENSION
                ErrorBanner(
                    title = if (missing) "Catalog Extension Required" else "Catalog Request Failed",
                    detail = err,
                    actionLabel = if (missing) "Go to Extensions" else if (cat.canRetry) "Try Again" else null,
                    onAction = if (missing) { { vm.setPage(AppPage.EXTENSIONS) } } else if (cat.canRetry) { { vm.retryCatalog() } } else null,
                )
            }
        }

        val result = cat.result
        if (result == null) {
            if (!cat.busy && cat.error == null) {
                item {
                    EmptyState(
                        icon = Icons.Rounded.Search,
                        title = "Browse Music Catalogs",
                        body = "Pick a provider above, search for a track or album, paste a music link, or open Home Feed.",
                    )
                }
            }
        } else {
            item {
                CatalogResultsHeader(result, cat.selected, vm)
            }

            if (cat.showingHome() && result.items.isNotEmpty()) {
                val shelves = buildHomeShelves(result)
                items(shelves, key = { it.first }) { (shelfTitle, shelfItems) ->
                    CatalogFeedShelf(shelfTitle, shelfItems, cat.selected, vm)
                }
            } else if (result.items.isEmpty()) {
                item {
                    Text("No items found.", color = k.textMuted, modifier = Modifier.padding(vertical = 20.dp))
                }
            } else {
                item {
                    FlacoraCard {
                        result.items.forEachIndexed { idx, item ->
                            if (idx > 0) {
                                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 6.dp))
                            }
                            CatalogItemRow(
                                item = item,
                                selected = item.url in cat.selected,
                                inLibrary = item.kind == CatalogItemKind.TRACK && item.url in libraryUrls,
                                quickDisabled = state.importingCount > 0,
                                onToggleTrack = { vm.toggleCatalogTrackSelected(item.url) },
                                onQuickQueue = { vm.quickQueueCatalogTrack(item.url, item.title) },
                                onOpenItem = { vm.openCatalog(item.url, nested = true) },
                            )
                        }
                    }
                }
            }

            if (result.next != null && !cat.busy) {
                item {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        OutlinedButton(onClick = { vm.catalogMore() }) {
                            Text("Load More")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogResultsHeader(
    result: CatalogResultPage,
    selected: Set<String>,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    val hasTracks = result.items.any { it.kind == CatalogItemKind.TRACK }
    val allSelected = hasTracks && result.items.filter { it.kind == CatalogItemKind.TRACK }.all { it.url in selected }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            result.artwork?.let {
                CoverArt(coverUrl = it, size = 56.dp, placeholder = Icons.Rounded.Album)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    result.title,
                    fontFamily = k.headingFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    color = k.textStrong,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (result.note.isNotEmpty()) {
                    Text(result.note, fontSize = 12.sp, color = k.textMuted)
                }
            }
        }

        if (hasTracks || selected.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasTracks) {
                    OutlinedButton(
                        onClick = { vm.selectAllCatalogTracks() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            if (allSelected) Icons.Rounded.Close else Icons.Rounded.CheckCircleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (allSelected) "Clear Selection" else "Select Loaded Tracks", fontSize = 12.sp)
                    }
                }
                if (selected.isNotEmpty()) {
                    if (!allSelected) {
                        TextButton(onClick = { vm.clearCatalogSelection() }) {
                            Text("Clear", fontSize = 12.sp, color = k.textMuted)
                        }
                    }
                    Button(
                        onClick = { vm.prepareCatalogTracks() },
                        colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("To Downloads (${selected.size})", fontSize = 12.sp)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

private fun buildHomeShelves(result: CatalogResultPage): List<Pair<String, List<CatalogItem>>> {
    return if (result.sections.isEmpty()) {
        CatalogItemKind.entries.mapNotNull { kind ->
            val list = result.items.filter { it.kind == kind }
            if (list.isEmpty()) null else kind.plural() to list
        }
    } else {
        val byUrl = result.items.associateBy { it.url }
        result.sections.mapNotNull { sec ->
            val list = sec.urls.mapNotNull { byUrl[it] }
            if (list.isEmpty()) null else sec.title to list
        }
    }
}

@Composable
private fun CatalogFeedShelf(
    title: String,
    items: List<CatalogItem>,
    selectedUrls: Set<String>,
    vm: FlacoraViewModel,
) {
    val k = LocalAstryxKit.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it.url }) { item ->
                val selected = item.url in selectedUrls
                Surface(
                    modifier = Modifier
                        .width(148.dp)
                        .clip(RoundedCornerShape(k.elementRadius))
                        .clickable {
                            if (item.kind == CatalogItemKind.TRACK) {
                                vm.toggleCatalogTrackSelected(item.url)
                            } else {
                                vm.openCatalog(item.url, nested = true)
                            }
                        },
                    shape = RoundedCornerShape(k.elementRadius),
                    color = k.surfaceRaised,
                    border = BorderStroke(1.dp, if (selected) k.borderFocus else k.borderBase),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CoverArt(
                            coverUrl = item.artwork,
                            size = 128.dp,
                            round = item.kind == CatalogItemKind.ARTIST,
                            placeholder = kindIcon(item.kind),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                item.title,
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = k.textStrong,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = k.success.fg, modifier = Modifier.size(15.dp))
                            }
                        }
                        Text(
                            item.detail.ifEmpty { item.kind.label() },
                            fontSize = 11.sp,
                            color = k.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogItemRow(
    item: CatalogItem,
    selected: Boolean,
    inLibrary: Boolean,
    quickDisabled: Boolean,
    onToggleTrack: () -> Unit,
    onQuickQueue: () -> Unit,
    onOpenItem: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val desc = if (item.detail.isEmpty()) item.kind.label() else "${item.kind.label()} · ${item.detail}"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (item.kind != CatalogItemKind.TRACK) Modifier.clickable(onClick = onOpenItem)
                else Modifier.clickable(onClick = onToggleTrack),
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CoverArt(
            coverUrl = item.artwork,
            size = 44.dp,
            round = item.kind == CatalogItemKind.ARTIST,
            placeholder = kindIcon(item.kind),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.title,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                color = k.textStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                desc,
                fontSize = 12.sp,
                color = k.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (inLibrary) {
                Spacer(Modifier.height(3.dp))
                StatusBadge("In Library", Icons.Rounded.CheckCircleOutline, k.info)
            }
        }
        if (item.kind == CatalogItemKind.TRACK) {
            IconButton(onClick = onQuickQueue, enabled = !quickDisabled, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = "Quick Queue", tint = k.iconBase)
            }
            if (selected) {
                Button(
                    onClick = onToggleTrack,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                ) {
                    Text("Selected", fontSize = 12.sp)
                }
            } else {
                OutlinedButton(
                    onClick = onToggleTrack,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Select", fontSize = 12.sp)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Open", fontSize = 12.sp, color = k.textMuted)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun kindIcon(kind: CatalogItemKind) = when (kind) {
    CatalogItemKind.TRACK -> Icons.Rounded.MusicNote
    CatalogItemKind.ALBUM -> Icons.Rounded.Album
    CatalogItemKind.PLAYLIST -> Icons.AutoMirrored.Rounded.QueueMusic
    CatalogItemKind.ARTIST -> Icons.Rounded.Mic
}
