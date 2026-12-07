package app.flacora.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.R
import app.flacora.android.core.ExtensionKind
import app.flacora.android.core.MusicService
import app.flacora.android.state.AudioPlayerState
import app.flacora.android.state.SidecarPreview
import app.flacora.android.state.ToastMessage
import app.flacora.android.state.ToastTone
import app.flacora.android.ui.theme.LocalAstryxKit
import app.flacora.android.ui.theme.StateColors
import coil.compose.AsyncImage
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

@Composable
fun FlacoraCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val k = LocalAstryxKit.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(k.cardRadius),
        color = k.surfaceRaised,
        border = BorderStroke(1.dp, k.borderBase),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            content = content,
        )
    }
}

@Composable
fun PageHeader(
    title: String,
    subtitle: String,
    actions: @Composable (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = k.headingFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 24.sp,
                    color = k.textStrong,
                )
                if (subtitle.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        fontFamily = k.bodyFamily,
                        fontSize = 13.sp,
                        color = k.textMuted,
                    )
                }
            }
            if (actions != null) {
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    actions()
                }
            }
        }
    }
}

@Composable
fun SectionHeader(title: String, count: Int? = null) {
    val k = LocalAstryxKit.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        Text(
            text = title,
            fontFamily = k.headingFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            color = k.textStrong,
        )
        if (count != null) {
            NeutralBadge(count.toString())
        }
    }
}

@Composable
fun NeutralBadge(
    text: String,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = k.layer02,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingIcon != null) leadingIcon()
            Text(
                text = text,
                fontFamily = k.bodyFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                color = k.textBase,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StatusBadge(
    label: String,
    icon: ImageVector? = null,
    colors: StateColors? = null,
    onClick: (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    val bg = colors?.bg ?: k.layer02
    val fg = colors?.fg ?: k.textMuted
    val border = colors?.border?.copy(alpha = 0.3f) ?: k.borderBase
    Surface(
        modifier = if (onClick != null) Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onClick) else Modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            }
            Text(
                text = label,
                fontFamily = k.bodyFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

fun providerLogoRes(service: MusicService?): Int? {
    return when (service?.key) {
        "amazon" -> R.drawable.provider_amazon
        "apple" -> R.drawable.provider_apple
        "deezer" -> R.drawable.provider_deezer
        "qobuz" -> R.drawable.provider_qobuz
        "spotify" -> R.drawable.provider_spotify
        "tidal" -> R.drawable.provider_tidal
        "youtube-music" -> R.drawable.provider_youtube_music
        else -> null
    }
}

@Composable
fun ProviderIcon(service: MusicService?, size: Dp = 15.dp) {
    val k = LocalAstryxKit.current
    val res = providerLogoRes(service)
    if (res != null) {
        Image(
            painter = painterResource(res),
            contentDescription = service?.name,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    } else {
        Icon(
            Icons.Rounded.Link,
            contentDescription = service?.name,
            tint = k.iconMuted,
            modifier = Modifier.size(size),
        )
    }
}

@Composable
fun ServiceChip(service: MusicService?, fallback: String = "Link") {
    NeutralBadge(
        text = service?.name ?: fallback,
        leadingIcon = if (providerLogoRes(service) != null) {
            { ProviderIcon(service, size = 13.dp) }
        } else {
            null
        },
    )
}

@Composable
fun KindTile(kind: ExtensionKind, size: Dp = 44.dp) {
    val k = LocalAstryxKit.current
    val (idx, icon) = when (kind) {
        ExtensionKind.DOWNLOADER -> 0 to Icons.Rounded.CloudDownload
        ExtensionKind.RESOLVER -> 1 to Icons.Rounded.Link
        ExtensionKind.LYRICS -> 2 to Icons.Rounded.GraphicEq
        ExtensionKind.METADATA -> 3 to Icons.Rounded.Tag
    }
    val (bg, fg) = k.kindTiles[idx]
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(k.elementRadius))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = kind.label(), tint = fg, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun CoverArt(
    coverPath: String? = null,
    coverUrl: String? = null,
    size: Dp = 52.dp,
    round: Boolean = false,
    placeholder: ImageVector = Icons.Rounded.MusicNote,
) {
    val k = LocalAstryxKit.current
    val shape = if (round) CircleShape else RoundedCornerShape(k.innerRadius + 2.dp)
    val model: Any? = when {
        !coverPath.isNullOrBlank() && File(coverPath).isFile -> File(coverPath)
        !coverUrl.isNullOrBlank() -> coverUrl
        else -> null
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(k.layer02),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                placeholder,
                contentDescription = null,
                tint = k.iconMuted,
                modifier = Modifier.size(size * 0.45f),
            )
        }
    }
}

@Composable
fun FilterChipBar(
    items: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit,
    leadingIcons: List<(@Composable () -> Unit)?>? = null,
) {
    val k = LocalAstryxKit.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEachIndexed { idx, (label, selected) ->
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onSelect(idx) },
                shape = RoundedCornerShape(999.dp),
                color = if (selected) k.bgContrast else k.layer01,
                border = BorderStroke(1.dp, if (selected) k.bgContrast else k.borderBase),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    leadingIcons?.getOrNull(idx)?.invoke()
                    Text(
                        text = label,
                        fontFamily = k.bodyFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = if (selected) k.submitFg else k.textBase,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrappingSegmentedRow(
    labels: List<String>,
    selectedIndex: Int?,
    onPick: (Int) -> Unit,
) {
    val k = LocalAstryxKit.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(k.innerRadius))
                    .clickable { onPick(idx) },
                shape = RoundedCornerShape(k.innerRadius),
                color = if (selected) k.bgContrast else k.bgButtonNeutral,
                border = BorderStroke(1.dp, if (selected) k.bgContrast else k.borderBase),
            ) {
                Text(
                    text = label,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    fontFamily = k.bodyFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    color = if (selected) k.submitFg else k.textBase,
                )
            }
        }
    }
}

@Composable
fun ErrorBanner(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(k.elementRadius),
        color = k.danger.bg,
        border = BorderStroke(1.dp, k.danger.border.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = k.danger.icon, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontFamily = k.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = k.danger.fg)
                Text(detail, fontFamily = k.bodyFamily, fontSize = 12.sp, color = k.danger.fg.copy(alpha = 0.9f))
            }
            if (actionLabel != null && onAction != null) {
                OutlinedButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, k.danger.border.copy(alpha = 0.5f)),
                ) {
                    Text(actionLabel, fontSize = 12.sp, color = k.danger.fg)
                }
            }
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(k.layer02),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = k.iconMuted, modifier = Modifier.size(26.dp))
        }
        Text(
            text = title,
            fontFamily = k.headingFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            color = k.textStrong,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            fontFamily = k.bodyFamily,
            fontSize = 13.sp,
            color = k.textMuted,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(k.elementRadius),
                colors = ButtonDefaults.buttonColors(containerColor = k.bgContrast, contentColor = k.submitFg),
            ) {
                Text(actionLabel, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun ToastBanner(
    toast: ToastMessage,
    onDismiss: () -> Unit,
    onUndo: (() -> Unit)? = null,
) {
    val k = LocalAstryxKit.current
    val state = when (toast.tone) {
        ToastTone.SUCCESS -> k.success
        ToastTone.WARNING -> k.warning
        ToastTone.ERROR -> k.danger
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(k.elementRadius),
        color = state.bg,
        border = BorderStroke(1.dp, state.border.copy(alpha = 0.35f)),
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (toast.tone != ToastTone.SUCCESS) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = state.icon, modifier = Modifier.size(18.dp))
            }
            Text(
                text = toast.message,
                modifier = Modifier.weight(1f),
                fontFamily = k.bodyFamily,
                fontSize = 13.sp,
                color = state.fg,
            )
            if (toast.hasUndo && onUndo != null) {
                TextButton(onClick = onUndo, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Undo", fontWeight = FontWeight.SemiBold, color = state.fg)
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = state.icon, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun MiniPlayerBar(
    player: AudioPlayerState,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    val k = LocalAstryxKit.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = k.surfaceFloat,
        border = BorderStroke(1.dp, k.borderBase),
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CoverArt(coverPath = player.coverPath, size = 40.dp, placeholder = Icons.Rounded.Album)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        player.title,
                        fontFamily = k.bodyFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = k.textStrong,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (player.artist.isNotEmpty()) {
                        Text(
                            player.artist,
                            fontFamily = k.bodyFamily,
                            fontSize = 11.sp,
                            color = k.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    "${formatMs(player.positionMs)} / ${formatMs(player.durationMs)}",
                    fontFamily = k.monoFamily,
                    fontSize = 11.sp,
                    color = k.textMuted,
                )
                IconButton(onClick = onTogglePlay, modifier = Modifier.size(36.dp)) {
                    Icon(
                        if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (player.isPlaying) "Pause" else "Play",
                        tint = k.textStrong,
                    )
                }
                IconButton(onClick = onShare, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share", tint = k.iconMuted, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Player", tint = k.iconMuted, modifier = Modifier.size(18.dp))
                }
            }
            if (player.durationMs > 0L) {
                Slider(
                    value = player.positionMs.toFloat().coerceIn(0f, player.durationMs.toFloat()),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..player.durationMs.toFloat(),
                    modifier = Modifier.fillMaxWidth().height(20.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = k.bgContrast,
                        activeTrackColor = k.bgContrast,
                        inactiveTrackColor = k.layer02,
                    ),
                )
            }
        }
    }
}

@Composable
fun SidecarPreviewDialog(
    preview: SidecarPreview,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val k = LocalAstryxKit.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = k.surfaceFloat,
        titleContentColor = k.textStrong,
        textContentColor = k.textBase,
        title = {
            Text(preview.title, fontFamily = k.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = k.borderBase)
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .clip(RoundedCornerShape(k.innerRadius))
                        .background(k.bgDeep)
                        .border(1.dp, k.borderBase, RoundedCornerShape(k.innerRadius))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = preview.content,
                        fontFamily = k.monoFamily,
                        fontSize = 12.sp,
                        color = k.textBase,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = k.textStrong) }
        },
        dismissButton = {
            TextButton(onClick = onOpenExternal) { Text("Open Externally", color = k.textAccent) }
        },
    )
}

fun titleCaseLabel(label: String): String {
    val connectors = setOf(
        "a", "an", "and", "as", "at", "by", "for", "from", "in",
        "of", "on", "or", "per", "the", "to", "via", "with",
    )
    val words = label.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return words.mapIndexed { idx, word ->
        val middle = idx > 0 && idx < words.lastIndex
        val keepAsIs = (middle && word in connectors) ||
            word == "px" ||
            word.any { it in charArrayOf('.', '/', '\\', '@') } ||
            word.any { it.isUpperCase() }
        if (keepAsIs) word else word.replaceFirstChar { it.uppercaseChar() }
    }.joinToString(" ")
}

fun formatAgo(dateSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): String {
    val diff = (nowSec - dateSec).coerceAtLeast(0L)
    return when {
        diff < 60 -> "Just Now"
        diff < 3600 -> "${diff / 60} min ago"
        diff < 86400 -> "${diff / 3600} h ago"
        diff < 2_592_000 -> "${diff / 86400} d ago"
        else -> {
            val zdt = Instant.ofEpochSecond(dateSec).atOffset(ZoneOffset.UTC)
            "%04d-%02d-%02d".format(zdt.year, zdt.monthValue, zdt.dayOfMonth)
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSecs = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSecs / 60, totalSecs % 60)
}
