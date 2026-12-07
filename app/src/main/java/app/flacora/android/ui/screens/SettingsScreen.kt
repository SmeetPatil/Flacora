package app.flacora.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.R
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.Extensions
import app.flacora.android.core.FilenamePattern
import app.flacora.android.core.FolderOrganization
import app.flacora.android.core.OutputLayout
import app.flacora.android.core.Services
import app.flacora.android.core.ThemeMode
import app.flacora.android.core.ThemePreset
import app.flacora.android.core.UpdateCheckers
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.ui.components.FlacoraCard
import app.flacora.android.ui.components.PageHeader
import app.flacora.android.ui.components.SectionHeader
import app.flacora.android.ui.components.StatusBadge
import app.flacora.android.ui.components.WrappingSegmentedRow
import app.flacora.android.ui.theme.AstryxThemeEngine
import app.flacora.android.ui.theme.LocalAstryxKit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
    onPickOutputFolder: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val context = LocalContext.current
    val tagWriters = remember(state.installed, state.removing) { vm.downloadTagWriters(state) }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { vm.error("Could not open website: ${it.message}") }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "Settings",
                subtitle = "Where downloads go, how Flacora looks, and which extension handles each service.",
            )
        }

        // Downloads
        item { SectionHeader("Downloads") }
        item {
            FlacoraCard {
                SettingBlock(
                    title = "Download Folder",
                    detail = state.settings.outputTreeUri?.let { "Custom SAF folder + ${state.settings.output}" }
                        ?: state.settings.output,
                    monoDetail = true,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onPickOutputFolder, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Change…", fontSize = 12.sp)
                        }
                        if (state.settings.output != vm.paths.defaultDownloadsDir.absolutePath || state.settings.outputTreeUri != null) {
                            IconButton(onClick = { vm.resetDefaultOutput() }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.RotateLeft, contentDescription = "Reset to Default Folder", tint = k.iconMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))

                SettingBlock("File Name", "Choose how new audio files are named.") {
                    WrappingSegmentedRow(
                        labels = FilenamePattern.ALL.map { it.label },
                        selectedIndex = FilenamePattern.ALL.indexOf(state.settings.layout.filename),
                        onPick = { idx ->
                            vm.setOutputLayout(state.settings.layout.copy(filename = FilenamePattern.ALL[idx]))
                        },
                    )
                }

                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))

                SettingBlock("Folder Organization", "Group new downloads inside the selected folder.") {
                    WrappingSegmentedRow(
                        labels = FolderOrganization.ALL.map { it.label },
                        selectedIndex = FolderOrganization.ALL.indexOf(state.settings.layout.folders),
                        onPick = { idx ->
                            vm.setOutputLayout(state.settings.layout.copy(folders = FolderOrganization.ALL[idx]))
                        },
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text("Path Preview", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = k.textMuted)
                Spacer(Modifier.height(4.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(k.innerRadius),
                    color = k.bgDeep,
                    border = BorderStroke(1.dp, k.borderBase),
                ) {
                    Text(
                        text = OutputLayout.preview(state.settings.output, state.settings.layout),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        fontFamily = k.monoFamily,
                        fontSize = 11.sp,
                        color = k.textBase,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (tagWriters.isNotEmpty()) {
                    HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Automatically Tag Downloads", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = k.textStrong)
                            Text(
                                "Update tags and cover art on new FLACs with a matching Web extension.",
                                fontSize = 12.sp,
                                color = k.textMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = state.settings.autoTag,
                            onCheckedChange = { vm.toggleAutoTag() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = k.submitFg,
                                checkedTrackColor = k.bgContrast,
                            ),
                        )
                    }
                }
            }
        }

        // Appearance
        item { SectionHeader("Appearance") }
        item {
            FlacoraCard {
                Text("Theme", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = k.textStrong)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (preset in ThemePreset.ALL) {
                        val previewKit = remember(preset, k.dark) {
                            AstryxThemeEngine.kit(context, preset, k.dark)
                        }
                        val selected = state.settings.themePreset == preset
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(k.elementRadius))
                                .clickable { vm.setThemePreset(preset) },
                            shape = RoundedCornerShape(k.elementRadius),
                            color = previewKit.surfaceRaised,
                            border = BorderStroke(
                                if (selected) 2.dp else 1.dp,
                                if (selected) k.borderFocus else previewKit.borderStrong,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(previewKit.bgContrast),
                                )
                                Text(
                                    preset.label,
                                    fontFamily = previewKit.headingFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    color = previewKit.textStrong,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))

                val modeDetail = if (state.settings.themePreset == ThemePreset.GOTHIC) {
                    "Gothic uses a dark palette in every mode."
                } else {
                    "Follow the system, or always use light or dark."
                }
                SettingBlock("Color Mode", modeDetail) {
                    WrappingSegmentedRow(
                        labels = ThemeMode.ALL.map { it.label },
                        selectedIndex = ThemeMode.ALL.indexOf(state.settings.theme),
                        onPick = { idx -> vm.setThemeMode(ThemeMode.ALL[idx]) },
                    )
                }
            }
        }

        // Default Extension
        item { SectionHeader("Default Extension") }
        item {
            FlacoraCard {
                val defaultRows = mutableListOf<Triple<String, String, List<app.flacora.android.core.InstalledExtension>>>()
                for (svc in Services.SERVICES.take(Services.PRIMARY_DOWNLOAD_COUNT)) {
                    val candidates = vm.installedDownloadersFor(svc.primaryHost, state)
                    if (candidates.size >= 2) {
                        defaultRows.add(Triple(svc.key, svc.name, candidates))
                    }
                }
                val resolvers = state.installed
                    .filter { it.manifest.kind == ExtensionKind.RESOLVER }
                    .sortedWith(compareBy({ Extensions.rank(it.manifest.id) }, { it.manifest.name.lowercase() }))

                if (defaultRows.isEmpty() && resolvers.size <= 1) {
                    Text("One Extension per Service", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = k.textStrong)
                    Text(
                        "When two installed extensions can download from the same service, choose which one to use here.",
                        fontSize = 12.sp,
                        color = k.textMuted,
                    )
                } else {
                    defaultRows.forEachIndexed { idx, (prefKey, title, candidates) ->
                        if (idx > 0) HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                        val labels = listOf("Automatic") + candidates.map { it.manifest.name }
                        val current = state.settings.preferred[prefKey]?.let { id ->
                            candidates.indexOfFirst { it.manifest.id == id }.takeIf { it >= 0 }?.plus(1)
                        } ?: 0
                        SettingBlock(title, "${candidates.size} extensions can download from $title.") {
                            WrappingSegmentedRow(
                                labels = labels,
                                selectedIndex = current,
                                onPick = { picked ->
                                    val chosen = if (picked == 0) null else candidates[picked - 1].manifest.id
                                    vm.setPreferred(prefKey, chosen)
                                },
                            )
                        }
                    }
                    if (resolvers.size > 1) {
                        if (defaultRows.isNotEmpty()) HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                        val labels = listOf("Automatic") + resolvers.map { it.manifest.name }
                        val current = state.settings.preferred[FlacoraViewModel.RESOLVER_KEY]?.let { id ->
                            resolvers.indexOfFirst { it.manifest.id == id }.takeIf { it >= 0 }?.plus(1)
                        } ?: 0
                        SettingBlock(
                            "Link Resolver",
                            "Finds Spotify, Apple Music and YouTube tracks on a service you can download from.",
                        ) {
                            WrappingSegmentedRow(
                                labels = labels,
                                selectedIndex = current,
                                onPick = { picked ->
                                    val chosen = if (picked == 0) null else resolvers[picked - 1].manifest.id
                                    vm.setPreferred(FlacoraViewModel.RESOLVER_KEY, chosen)
                                },
                            )
                        }
                    }
                }
            }
        }

        // Helpers
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionHeader("Helpers")
                IconButton(onClick = { vm.refreshTools() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Helpers", tint = k.iconMuted, modifier = Modifier.size(18.dp))
                }
            }
        }
        item {
            FlacoraCard {
                val tools = state.tools
                SettingBlock("FLAC Metadata & Tag Engine", tools?.flacEngine ?: "Checking…") {
                    StatusBadge("Ready", Icons.Rounded.CheckCircleOutline, k.success)
                }
                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                SettingBlock(
                    "Browser for Protected Sites",
                    tools?.webViewEngine ?: "System WebView unavailable.",
                ) {
                    if (tools?.webViewEngine != null) {
                        StatusBadge("Installed", Icons.Rounded.CheckCircleOutline, k.success)
                    } else {
                        StatusBadge("Missing", Icons.Rounded.WarningAmber, k.warning)
                    }
                }
            }
        }

        // Queue
        item { SectionHeader("Queue") }
        item {
            FlacoraCard {
                SettingBlock(
                    "Concurrent Downloads",
                    "Run up to this many downloads at once. Browser-backed extensions still run one at a time.",
                ) {
                    WrappingSegmentedRow(
                        labels = listOf("1", "2", "3", "4"),
                        selectedIndex = state.settings.maxConcurrentJobs.coerceIn(1, 4) - 1,
                        onPick = { idx -> vm.setMaxConcurrentJobs(idx + 1) },
                    )
                }
            }
        }

        // Storage
        item { SectionHeader("Storage") }
        item {
            FlacoraCard {
                SettingBlock("Data Folder", vm.paths.root.absolutePath, monoDetail = true) {}
                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                SettingBlock("Cover Art Cache", "Remove unused cached album artwork from the data folder.") {
                    OutlinedButton(onClick = { vm.clearCoverCache() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clean Cache", fontSize = 12.sp)
                    }
                }
                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))
                val histCount = state.history.size
                SettingBlock(
                    "Library History",
                    "$histCount download${if (histCount == 1) "" else "s"} remembered. Clearing it keeps the files.",
                ) {
                    if (histCount > 0) {
                        Button(
                            onClick = { vm.clearHistory() },
                            colors = ButtonDefaults.buttonColors(containerColor = k.danger.fg, contentColor = k.surfaceRaised),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Clear", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // About & Projects
        item { SectionHeader("About & Projects") }
        item {
            FlacoraCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(R.drawable.app_logo),
                            contentDescription = "Flacora",
                            modifier = Modifier.size(36.dp),
                        )
                        Column {
                            Text("Flacora", fontFamily = k.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = k.textStrong)
                            Text("v${UpdateCheckers.CURRENT_VERSION}", fontSize = 12.sp, color = k.textMuted)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        state.availableUpdate?.let { rel ->
                            StatusBadge(
                                label = "Update v${rel.version}",
                                icon = Icons.Rounded.CheckCircleOutline,
                                colors = k.success,
                                onClick = { openUrl(rel.url) },
                            )
                        }
                        OutlinedButton(
                            onClick = { vm.recheckAppUpdate() },
                            enabled = !state.checkingAppUpdate,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(if (state.checkingAppUpdate) "Checking…" else "Check Updates", fontSize = 12.sp)
                        }
                    }
                }

                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openUrl("https://afkarxyz.gumroad.com/coffee") }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Coffee, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(18.dp))
                        Text("Buy Me a Coffee", fontSize = 14.sp, color = k.textStrong)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(16.dp))
                }

                HorizontalDivider(color = k.borderBase, modifier = Modifier.padding(vertical = 8.dp))

                ProjectRow(
                    logoRes = R.drawable.project_spotbye,
                    name = "SpotBye",
                    onOpenSite = { openUrl("https://spotbye.vip/") },
                    onOpenStatus = { openUrl("https://status.spotbye.vip/") },
                )
                Spacer(Modifier.height(6.dp))
                ProjectRow(
                    logoRes = R.drawable.project_stream_hoarder,
                    name = "Stream Hoarder",
                    onOpenSite = { openUrl("https://streamhoarder.app/") },
                    onOpenStatus = { openUrl("https://status.streamhoarder.app/") },
                )
            }
        }
    }
}

@Composable
private fun ProjectRow(
    logoRes: Int,
    name: String,
    onOpenSite: () -> Unit,
    onOpenStatus: () -> Unit,
) {
    val k = LocalAstryxKit.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f).clickable(onClick = onOpenSite).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Image(painter = painterResource(logoRes), contentDescription = name, modifier = Modifier.size(18.dp))
            Text(name, fontSize = 14.sp, color = k.textStrong)
        }
        TextButton(onClick = onOpenStatus, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("Status", fontSize = 12.sp, color = k.textMuted)
        }
    }
}

@Composable
private fun SettingBlock(
    title: String,
    detail: String,
    monoDetail: Boolean = false,
    control: @Composable () -> Unit,
) {
    val k = LocalAstryxKit.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = k.textStrong)
                if (detail.isNotEmpty()) {
                    Text(
                        detail,
                        fontFamily = if (monoDetail) k.monoFamily else k.bodyFamily,
                        fontSize = 12.sp,
                        color = k.textMuted,
                    )
                }
            }
        }
        control()
    }
}
