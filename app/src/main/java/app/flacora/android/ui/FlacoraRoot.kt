package app.flacora.android.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.R
import app.flacora.android.core.UpdateCheckers
import app.flacora.android.state.AppPage
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.ui.components.MiniPlayerBar
import app.flacora.android.ui.components.SidecarPreviewDialog
import app.flacora.android.ui.components.ToastBanner
import app.flacora.android.ui.screens.CatalogScreen
import app.flacora.android.ui.screens.DownloadsScreen
import app.flacora.android.ui.screens.ExtensionsScreen
import app.flacora.android.ui.screens.LibraryScreen
import app.flacora.android.ui.screens.SettingsScreen
import app.flacora.android.ui.theme.FlacoraTheme
import app.flacora.android.ui.theme.LocalAstryxKit

@Composable
fun FlacoraRoot(vm: FlacoraViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current

    val packagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) vm.importPackageUris(uris)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val display = uri.lastPathSegment?.substringAfterLast(':')?.ifEmpty { "Flacora" } ?: "Flacora"
            val resolvedPath = "${vm.paths.defaultDownloadsDir.parent ?: ""}/$display"
            vm.setOutputFolder(resolvedPath, treeUri = uri.toString())
        }
    }

    val csvExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) vm.exportLibraryToUri(uri, isCsv = true)
    }

    val jsonExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) vm.exportLibraryToUri(uri, isCsv = false)
    }

    FlacoraTheme(
        preset = state.settings.themePreset,
        mode = state.settings.theme,
    ) {
        val k = LocalAstryxKit.current

        state.sidecarPreview?.let { preview ->
            SidecarPreviewDialog(
                preview = preview,
                onOpenExternal = { vm.openExternally(preview.path) },
                onDismiss = { vm.dismissSidecarPreview() },
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(k.page),
        ) {
            val isTablet = maxWidth >= 600.dp

            Scaffold(
                containerColor = k.page,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    if (!isTablet) {
                        CompactBrandBar(state, onCheckUpdates = {
                            val rel = state.availableUpdate
                            if (rel != null) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(rel.url))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            } else {
                                vm.recheckAppUpdate()
                            }
                        })
                    }
                },
                bottomBar = {
                    Column(modifier = Modifier.navigationBarsPadding()) {
                        state.player?.let { player ->
                            MiniPlayerBar(
                                player = player,
                                onTogglePlay = { vm.togglePlayPause() },
                                onSeek = { vm.seekPlayer(it) },
                                onShare = { vm.shareFile(player.filePath) },
                                onClose = { vm.stopPlayer() },
                            )
                        }
                        if (!isTablet) {
                            BottomNavBar(state, vm)
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (isTablet) {
                        TabletNavRail(state, vm)
                        VerticalDivider(color = k.borderBase, modifier = Modifier.fillMaxHeight())
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when (state.page) {
                            AppPage.DOWNLOADS -> DownloadsScreen(state, vm)
                            AppPage.CATALOG -> CatalogScreen(state, vm)
                            AppPage.LIBRARY -> LibraryScreen(
                                state = state,
                                vm = vm,
                                onExportCsv = { csvExporter.launch("flacora-library.csv") },
                                onExportJson = { jsonExporter.launch("flacora-library.json") },
                            )
                            AppPage.EXTENSIONS -> ExtensionsScreen(
                                state = state,
                                vm = vm,
                                onPickPackages = { packagePicker.launch(arrayOf("*/*")) },
                            )
                            AppPage.SETTINGS -> SettingsScreen(
                                state = state,
                                vm = vm,
                                onPickOutputFolder = { folderPicker.launch(null) },
                            )
                        }

                        // Toast overlay at bottom of content pane
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.noticeToast?.let { toast ->
                                ToastBanner(toast = toast, onDismiss = { vm.dismissNotice() })
                            }
                            state.infoToast?.let { toast ->
                                ToastBanner(
                                    toast = toast,
                                    onDismiss = { vm.dismissInfo() },
                                    onUndo = if (toast.hasUndo) { { vm.undoLast() } } else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactBrandBar(state: FlacoraUiState, onCheckUpdates: () -> Unit) {
    val k = LocalAstryxKit.current
    Surface(
        color = k.bgBase,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(R.drawable.app_logo),
                        contentDescription = "Flacora",
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        "Flacora",
                        fontFamily = k.headingFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        color = k.textStrong,
                    )
                }
                Text(
                    text = when {
                        state.availableUpdate != null -> "Update v${state.availableUpdate.version}"
                        state.checkingAppUpdate -> "Checking…"
                        else -> "v${UpdateCheckers.CURRENT_VERSION}"
                    },
                    fontSize = 12.sp,
                    color = if (state.availableUpdate != null) k.success.fg else k.textFaint,
                    modifier = Modifier.clickable(onClick = onCheckUpdates),
                )
            }
            HorizontalDivider(color = k.borderBase)
        }
    }
}

private data class NavItemSpec(
    val page: AppPage,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val badge: String?,
)

@Composable
private fun navSpecs(state: FlacoraUiState): List<NavItemSpec> {
    val active = state.activeJobCount
    return listOf(
        NavItemSpec(AppPage.DOWNLOADS, Icons.Rounded.Download, if (active > 0) active.toString() else null),
        NavItemSpec(AppPage.CATALOG, Icons.Rounded.Search, null),
        NavItemSpec(AppPage.LIBRARY, Icons.Rounded.LibraryMusic, if (state.history.isNotEmpty()) state.history.size.toString() else null),
        NavItemSpec(AppPage.EXTENSIONS, Icons.Rounded.Extension, if (state.loaded) state.installed.size.toString() else null),
        NavItemSpec(AppPage.SETTINGS, Icons.Rounded.Settings, null),
    )
}

@Composable
private fun BottomNavBar(state: FlacoraUiState, vm: FlacoraViewModel) {
    val k = LocalAstryxKit.current
    val items = navSpecs(state)
    Column {
        HorizontalDivider(color = k.borderBase)
        NavigationBar(containerColor = k.bgBase, tonalElevation = 0.dp) {
            for (item in items) {
                val selected = state.page == item.page
                NavigationBarItem(
                    selected = selected,
                    onClick = { vm.setPage(item.page) },
                    icon = {
                        if (item.badge != null) {
                            BadgedBox(badge = { Badge { Text(item.badge) } }) {
                                Icon(item.icon, contentDescription = item.page.label)
                            }
                        } else {
                            Icon(item.icon, contentDescription = item.page.label)
                        }
                    },
                    label = {
                        Text(
                            item.page.label,
                            fontFamily = k.bodyFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = k.textStrong,
                        selectedTextColor = k.textStrong,
                        indicatorColor = k.layer04,
                        unselectedIconColor = k.iconMuted,
                        unselectedTextColor = k.textMuted,
                    ),
                )
            }
        }
    }
}

@Composable
private fun TabletNavRail(state: FlacoraUiState, vm: FlacoraViewModel) {
    val k = LocalAstryxKit.current
    val items = navSpecs(state)
    NavigationRail(
        containerColor = k.bgBase,
        modifier = Modifier.statusBarsPadding().padding(top = 12.dp),
        header = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 12.dp)) {
                Image(
                    painter = painterResource(R.drawable.app_logo),
                    contentDescription = "Flacora",
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text("v${UpdateCheckers.CURRENT_VERSION}", fontSize = 10.sp, color = k.textFaint)
            }
        },
    ) {
        for (item in items) {
            val selected = state.page == item.page
            NavigationRailItem(
                selected = selected,
                onClick = { vm.setPage(item.page) },
                icon = {
                    if (item.badge != null) {
                        BadgedBox(badge = { Badge { Text(item.badge) } }) {
                            Icon(item.icon, contentDescription = item.page.label)
                        }
                    } else {
                        Icon(item.icon, contentDescription = item.page.label)
                    }
                },
                label = { Text(item.page.label, fontSize = 11.sp) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = k.textStrong,
                    selectedTextColor = k.textStrong,
                    indicatorColor = k.layer04,
                    unselectedIconColor = k.iconMuted,
                    unselectedTextColor = k.textMuted,
                ),
            )
        }
    }
}
