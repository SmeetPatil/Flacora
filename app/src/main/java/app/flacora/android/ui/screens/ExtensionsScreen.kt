package app.flacora.android.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.ExtensionStatus
import app.flacora.android.core.ExtensionUpdateCheckState
import app.flacora.android.core.Extensions
import app.flacora.android.core.InstalledExtension
import app.flacora.android.core.Services
import app.flacora.android.core.UpdateCheckers
import app.flacora.android.state.ConfirmAction
import app.flacora.android.state.FlacoraUiState
import app.flacora.android.state.FlacoraViewModel
import app.flacora.android.ui.components.FilterChipBar
import app.flacora.android.ui.components.FlacoraCard
import app.flacora.android.ui.components.KindTile
import app.flacora.android.ui.components.NeutralBadge
import app.flacora.android.ui.components.PageHeader
import app.flacora.android.ui.components.SectionHeader
import app.flacora.android.ui.components.ServiceChip
import app.flacora.android.ui.components.StatusBadge
import app.flacora.android.ui.components.WrappingSegmentedRow
import app.flacora.android.ui.components.titleCaseLabel
import app.flacora.android.ui.theme.LocalAstryxKit

private const val EXTENSIONS_RENTRY_URL = "https://rentry.org/flacora"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtensionsScreen(
    state: FlacoraUiState,
    vm: FlacoraViewModel,
    onPickPackages: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val context = LocalContext.current
    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { vm.error("Could not open link: ${it.message}") }
    }

    if (state.confirmAction == ConfirmAction.RemoveAllExtensions) {
        RemoveAllExtensionsDialog(state, vm)
    }

    val categories = ExtensionKind.entries
    val presentCategories = remember(state.installed) {
        categories.mapNotNull { kind ->
            val count = state.installed.count { it.manifest.kind == kind }
            if (count > 0) kind to count else null
        }
    }
    val activeFilter = state.extensionFilter?.takeIf { f -> presentCategories.any { it.first == f } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeader(
                title = "Extensions",
                subtitle = "",
                actions = {
                    if (state.loaded && state.installed.isNotEmpty()) {
                        IconButton(
                            onClick = { vm.checkExtensionUpdates() },
                            enabled = state.extensionUpdateCheck != ExtensionUpdateCheckState.CHECKING,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Check Extension Updates", tint = k.iconBase)
                        }
                        IconButton(
                            onClick = { vm.setConfirmAction(ConfirmAction.RemoveAllExtensions) },
                            enabled = state.removing.isEmpty(),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove All", tint = k.danger.icon)
                        }
                    }
                },
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Get Extensions on Rentry",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = k.info.fg,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier.clickable { openUrl(EXTENSIONS_RENTRY_URL) },
                    )
                    if (state.loaded && state.installed.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val checking = state.checkingExtensions.isNotEmpty()
                            OutlinedButton(
                                onClick = { vm.checkAllExtensions() },
                                enabled = !checking && state.importingCount == 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(if (checking) "Checking…" else "Check Status", fontSize = 12.sp)
                            }
                            Button(
                                onClick = onPickPackages,
                                colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (state.importingCount > 0) "Installing…" else "Install .fext", fontSize = 12.sp)
                            }
                        }
                    }
                }

                val updateMsg = when (state.extensionUpdateCheck) {
                    ExtensionUpdateCheckState.IDLE -> null
                    ExtensionUpdateCheckState.CHECKING -> "Checking extension versions…"
                    ExtensionUpdateCheckState.FAILED -> if (state.extensionVersions.isEmpty()) {
                        "Could not check updates. Try again."
                    } else {
                        "Could not check updates. Previous results are kept."
                    }
                    ExtensionUpdateCheckState.READY -> {
                        val count = state.installed.count {
                            UpdateCheckers.newer(state.extensionVersions, it.manifest.id, it.manifest.version) != null
                        }
                        if (count > 0) "$count update${if (count == 1) "" else "s"} available."
                        else "Version information checked."
                    }
                }
                if (updateMsg != null) {
                    Text(
                        text = updateMsg,
                        fontSize = 12.sp,
                        color = if (state.extensionUpdateCheck == ExtensionUpdateCheckState.FAILED) k.warning.fg else k.textMuted,
                    )
                }
            }
        }

        if (!state.loaded) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = k.textMuted)
                    Text("Loading Installed Extensions…", color = k.textMuted)
                }
            }
            return@LazyColumn
        }

        if (state.installed.isEmpty()) {
            item {
                FlacoraCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(40.dp))
                        Text(
                            text = if (state.importingCount > 0) "Installing Packages…" else "No Extensions Installed",
                            fontFamily = k.headingFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = k.textStrong,
                        )
                        Text(
                            text = "Import a .fext package from storage, or restore the built-in Android extension pack.",
                            fontSize = 13.sp,
                            color = k.textMuted,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.restoreBuiltInExtensions() },
                                colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
                            ) {
                                Text("Restore Built-in Extensions")
                            }
                            OutlinedButton(onClick = onPickPackages) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import .fext Package")
                            }
                        }
                    }
                }
            }
            return@LazyColumn
        }

        if (presentCategories.size > 1) {
            item {
                val chips = listOf("All (${state.installed.size})" to (activeFilter == null)) +
                    presentCategories.map { (kind, cnt) -> "${kind.label()} ($cnt)" to (activeFilter == kind) }
                FilterChipBar(
                    items = chips,
                    onSelect = { idx ->
                        vm.setExtensionFilter(if (idx == 0) null else presentCategories[idx - 1].first)
                    },
                )
            }
        }

        for (kind in categories) {
            if (activeFilter != null && activeFilter != kind) continue
            val group = state.installed.filter { it.manifest.kind == kind }.sortedBy { it.manifest.name.lowercase() }
            if (group.isEmpty()) continue
            item(key = "cat-${kind.name}") {
                SectionHeader(kind.label(), group.size)
            }
            items(group, key = { it.manifest.id }) { ext ->
                ExtensionCard(state, ext, vm, onOpenUrl = ::openUrl)
            }
        }

        item {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = { vm.restoreBuiltInExtensions() }) {
                    Text("Restore Missing Built-in Extensions", fontSize = 12.sp, color = k.textMuted)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtensionCard(
    state: FlacoraUiState,
    installed: InstalledExtension,
    vm: FlacoraViewModel,
    onOpenUrl: (String) -> Unit,
) {
    val k = LocalAstryxKit.current
    val manifest = installed.manifest
    val id = manifest.id
    val website = manifest.description.trim().removePrefix("https://").removePrefix("http://")
    val siteUrl = Extensions.siteUrl(manifest.description)
    val newerVersion = UpdateCheckers.newer(state.extensionVersions, id, manifest.version)
    val removing = id in state.removing
    val checking = id in state.checkingExtensions
    val confirming = state.confirmAction == ConfirmAction.RemoveExtension(id)
    val busy = state.importingCount > 0 || vm.runningExtension(id, state) || (manifest.status.isNotEmpty() && checking)
    val settingsOpen = state.extensionSettingsOpenId == id

    FlacoraCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KindTile(manifest.kind)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        manifest.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = k.textStrong,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    NeutralBadge("v${manifest.version}")
                    if (newerVersion != null) {
                        Text(
                            "v$newerVersion available",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = k.info.fg,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .clickable { onOpenUrl(EXTENSIONS_RENTRY_URL) },
                        )
                    }
                }
                if (website.isNotEmpty()) {
                    Text(
                        text = website,
                        fontSize = 12.sp,
                        color = k.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (siteUrl != null) Modifier.clickable { onOpenUrl(siteUrl) } else Modifier,
                    )
                }
                if (!manifest.kind.isLookup()) {
                    val svcs = vm.servicesOf(id, manifest.services, state)
                    if (svcs.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (svcName in svcs) {
                                ServiceChip(Services.byName(svcName), fallback = svcName)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ExtensionStatusChip(state, id, checking, onRecheck = { vm.checkExtensionStatus(id) })

            if (removing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = k.textMuted)
                    Text("Removing…", fontSize = 12.sp, color = k.textMuted)
                }
            } else if (confirming) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { vm.setConfirmAction(null) }) {
                        Text("Cancel", fontSize = 12.sp, color = k.textMuted)
                    }
                    Button(
                        onClick = { vm.removeExtension(id) },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = k.danger.fg, contentColor = k.surfaceRaised),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Confirm", fontSize = 12.sp)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (manifest.options.isNotEmpty()) {
                        IconButton(onClick = { vm.toggleExtensionSettings(id) }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "Extension Settings",
                                tint = if (settingsOpen) k.textAccent else k.iconMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = { vm.setConfirmAction(ConfirmAction.RemoveExtension(id)) },
                        enabled = !busy,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = k.danger.icon, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (!checking) {
            val issue = when (val st = state.extensionStatus[id]) {
                is ExtensionStatus.Offline -> st.reason.takeIf { it.isNotBlank() }?.let { it to k.danger.fg }
                is ExtensionStatus.Unknown -> st.reason.takeIf { it.isNotBlank() }?.let { it to k.warning.fg }
                else -> null
            }
            if (issue != null) {
                Spacer(Modifier.height(6.dp))
                Text(issue.first, fontSize = 11.sp, color = issue.second)
            }
        }

        if (settingsOpen && manifest.options.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = k.borderBase)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in manifest.options) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            titleCaseLabel(option.label),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = k.textStrong,
                            modifier = Modifier.weight(1f),
                        )
                        WrappingSegmentedRow(
                            labels = option.choices.map { titleCaseLabel(it.label) },
                            selectedIndex = vm.pickIndex(id, option, state),
                            onPick = { idx -> vm.setPick(id, option.key, idx) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionStatusChip(
    state: FlacoraUiState,
    id: String,
    checking: Boolean,
    onRecheck: () -> Unit,
) {
    val k = LocalAstryxKit.current
    val canRecheck = !checking && state.importingCount == 0 && id !in state.removing
    when {
        checking -> StatusBadge("Checking…", Icons.Rounded.Schedule, null)
        else -> {
            val (label, icon, colors) = when (val st = state.extensionStatus[id]) {
                ExtensionStatus.Online -> Triple("Online", Icons.Rounded.CheckCircleOutline, k.success)
                ExtensionStatus.Degraded -> Triple("Degraded", Icons.Rounded.WarningAmber, k.warning)
                is ExtensionStatus.Offline -> Triple("Offline", Icons.Rounded.Close, k.danger)
                is ExtensionStatus.Unknown -> Triple("Status Unknown", Icons.Rounded.WarningAmber, k.warning)
                is ExtensionStatus.Services -> if (st.services.isEmpty()) {
                    Triple("Offline", Icons.Rounded.Close, k.danger)
                } else {
                    Triple("Online", Icons.Rounded.CheckCircleOutline, k.success)
                }
                null -> Triple("Not Checked", Icons.Rounded.Schedule, null)
            }
            StatusBadge(label, icon, colors, onClick = if (canRecheck) onRecheck else null)
        }
    }
}

@Composable
private fun RemoveAllExtensionsDialog(state: FlacoraUiState, vm: FlacoraViewModel) {
    val k = LocalAstryxKit.current
    val count = state.installed.size
    val blocker = vm.removeAllExtensionsBlocker(state)
    val exts = "$count installed extension${if (count == 1) "" else "s"}"
    val detail = blocker?.let { "$exts. $it" }
        ?: "This will uninstall $exts. You can reinstall them from .fext packages or restore built-in extensions."
    AlertDialog(
        onDismissRequest = { vm.setConfirmAction(null) },
        containerColor = k.surfaceFloat,
        titleContentColor = k.textStrong,
        textContentColor = k.textBase,
        title = { Text("Remove all extensions?") },
        text = { Text(detail) },
        confirmButton = {
            Button(
                onClick = { vm.removeAllExtensions() },
                enabled = count > 0 && blocker == null,
                colors = ButtonDefaults.buttonColors(containerColor = k.danger.fg, contentColor = k.surfaceRaised),
            ) {
                Text("Remove All")
            }
        },
        dismissButton = {
            TextButton(onClick = { vm.setConfirmAction(null) }) { Text("Keep Extensions", color = k.textStrong) }
        },
    )
}
