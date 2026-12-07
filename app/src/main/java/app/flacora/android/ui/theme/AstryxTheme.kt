package app.flacora.android.ui.theme

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flacora.android.core.ThemeMode
import app.flacora.android.core.ThemePreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class StateColors(
    val bg: Color,
    val fg: Color,
    val border: Color,
    val icon: Color,
)

data class AstryxKit(
    val preset: ThemePreset,
    val dark: Boolean,
    val page: Color,
    val bgBase: Color,
    val bgDeep: Color,
    val layer01: Color,
    val layer02: Color,
    val layer04: Color,
    val bgContrast: Color,
    val bgButtonNeutral: Color,
    val submitFg: Color,
    val textBase: Color,
    val textStrong: Color,
    val textMuted: Color,
    val textFaint: Color,
    val textAccent: Color,
    val iconBase: Color,
    val iconMuted: Color,
    val iconFaint: Color,
    val borderBase: Color,
    val borderStrong: Color,
    val borderFocus: Color,
    val surfaceRaised: Color,
    val surfaceFloat: Color,
    val hover: Color,
    val scrim: Color,
    val info: StateColors,
    val success: StateColors,
    val warning: StateColors,
    val danger: StateColors,
    val kindTiles: List<Pair<Color, Color>>,
    val cardRadius: Dp,
    val elementRadius: Dp,
    val innerRadius: Dp,
    val bodyFamily: FontFamily,
    val headingFamily: FontFamily,
    val monoFamily: FontFamily,
)

val LocalAstryxKit = staticCompositionLocalOf<AstryxKit> {
    error("No AstryxKit provided")
}

object AstryxThemeEngine {
    private val json = Json { ignoreUnknownKeys = true }
    private val presetJsonCache = mutableMapOf<ThemePreset, JsonObject>()
    private val fontCache = mutableMapOf<String, FontFamily>()

    fun fontFamily(context: Context, assetPath: String): FontFamily {
        return fontCache.getOrPut(assetPath) {
            runCatching {
                FontFamily(Typeface.createFromAsset(context.assets, assetPath))
            }.getOrElse { FontFamily.SansSerif }
        }
    }

    fun families(context: Context, preset: ThemePreset): Pair<FontFamily, FontFamily> {
        val figtree = fontFamily(context, "fonts/Figtree.ttf")
        return when (preset) {
            ThemePreset.NEUTRAL -> figtree to figtree
            ThemePreset.BUTTER -> {
                val outfit = fontFamily(context, "fonts/Outfit.ttf")
                outfit to outfit
            }
            ThemePreset.CHOCOLATE -> {
                fontFamily(context, "fonts/AlbertSans.ttf") to fontFamily(context, "fonts/Fraunces.ttf")
            }
            ThemePreset.GOTHIC -> {
                val fustat = fontFamily(context, "fonts/Fustat.ttf")
                fustat to fustat
            }
            ThemePreset.MATCHA -> {
                fontFamily(context, "fonts/DMSans.ttf") to fontFamily(context, "fonts/PlaywriteUSTrad.ttf")
            }
            ThemePreset.STONE -> {
                figtree to fontFamily(context, "fonts/Montserrat.ttf")
            }
            ThemePreset.Y2K -> {
                val poppins = fontFamily(context, "fonts/Poppins-Regular.ttf")
                poppins to fontFamily(context, "fonts/Poppins-SemiBold.ttf")
            }
        }
    }

    fun kit(context: Context, preset: ThemePreset, dark: Boolean): AstryxKit {
        val effectiveDark = dark || preset.alwaysDark
        val (bodyFam, headingFam) = families(context, preset)
        val kindTiles = if (effectiveDark) {
            listOf(
                parseHex("#253c5a") to parseHex("#a1caff"),
                parseHex("#28413c") to parseHex("#81c9bb"),
                parseHex("#4a2f51") to parseHex("#eaacf8"),
                parseHex("#453a1c") to parseHex("#e3c36c"),
            )
        } else {
            listOf(
                parseHex("#b9d7ff") to parseHex("#003978"),
                parseHex("#a9e2d6") to parseHex("#00463d"),
                parseHex("#f7d5ff") to parseHex("#5c0e6c"),
                parseHex("#fae19e") to parseHex("#4b3900"),
            )
        }

        if (preset == ThemePreset.NEUTRAL) {
            return neutralKit(effectiveDark, kindTiles, bodyFam, headingFam)
        }

        val root = loadPresetJson(context, preset) ?: return neutralKit(effectiveDark, kindTiles, bodyFam, headingFam)
        val modeObj = root[if (effectiveDark) "dark" else "light"]?.jsonObject
            ?: return neutralKit(effectiveDark, kindTiles, bodyFam, headingFam)
        val numbersObj = root["numbers"]?.jsonObject

        fun c(name: String, fallback: Color = Color.Unspecified): Color {
            val hex = modeObj[name]?.jsonPrimitive?.content ?: return fallback
            return parseHex(hex)
        }

        val surfaceRaised = c("backgroundCard")
        fun status(name: String): StateColors {
            val muted = c("${name.lowercase()}Muted")
            val fg = c("text$name")
            return StateColors(
                bg = statusBackground(surfaceRaised, muted, fg),
                fg = fg,
                border = c("border$name"),
                icon = c("icon$name"),
            )
        }

        val cardRadius = (numbersObj?.get("radius.container")?.jsonPrimitive?.floatOrNull ?: 16f).dp
        val elementRadius = (numbersObj?.get("radius.element")?.jsonPrimitive?.floatOrNull ?: 12f).dp
        val innerRadius = (numbersObj?.get("radius.inner")?.jsonPrimitive?.floatOrNull ?: 6f).dp

        val textPrimary = c("textPrimary")
        val textSecondary = c("textSecondary")
        val accent = c("accent")
        val onAccent = c("onAccent")

        return AstryxKit(
            preset = preset,
            dark = effectiveDark,
            page = c("backgroundBody"),
            bgBase = c("backgroundSurface"),
            bgDeep = c("backgroundBody"),
            layer01 = c("backgroundMuted"),
            layer02 = c("backgroundMuted"),
            layer04 = c("accentMuted"),
            bgContrast = accent,
            bgButtonNeutral = c("neutral"),
            submitFg = onAccent,
            textBase = textPrimary,
            textStrong = textPrimary,
            textMuted = textSecondary,
            textFaint = textSecondary,
            textAccent = c("textAccent"),
            iconBase = c("iconPrimary"),
            iconMuted = c("iconSecondary"),
            iconFaint = c("iconDisabled"),
            borderBase = c("border"),
            borderStrong = c("borderEmphasized"),
            borderFocus = accent,
            surfaceRaised = surfaceRaised,
            surfaceFloat = c("backgroundPopover"),
            hover = c("overlayHover"),
            scrim = c("overlay"),
            info = status("Info"),
            success = status("Success"),
            warning = status("Warning"),
            danger = status("Error"),
            kindTiles = kindTiles,
            cardRadius = cardRadius,
            elementRadius = elementRadius,
            innerRadius = innerRadius,
            bodyFamily = bodyFam,
            headingFamily = headingFam,
            monoFamily = FontFamily.Monospace,
        )
    }

    private fun neutralKit(
        dark: Boolean,
        kindTiles: List<Pair<Color, Color>>,
        bodyFam: FontFamily,
        headingFam: FontFamily,
    ): AstryxKit {
        fun pick(light: String, night: String) = parseHex(if (dark) night else light)
        val body = pick("#f1f1f1", "#1b1b1b")
        val surface = pick("#ffffff", "#262626")
        val text = pick("#000000", "#ffffff")
        val secondary = pick("#474747", "#9e9e9e")
        val iconSecondary = pick("#6a6a6a", "#9e9e9e")
        val accent = pick("#1b1b1b", "#f1f1f1")
        val onAccent = pick("#ffffff", "#111111")
        val selected = pick("#d4d4d4", "#474747")
        val gray = pick("#e2e2e2", "#303030")
        val emphasized = pick("#d4d4d4", "#525252")

        fun st(lBg: String, dBg: String, lFg: String, dFg: String): StateColors {
            val fg = pick(lFg, dFg)
            return StateColors(bg = pick(lBg, dBg), fg = fg, border = fg, icon = fg)
        }

        return AstryxKit(
            preset = ThemePreset.NEUTRAL,
            dark = dark,
            page = body,
            bgBase = surface,
            bgDeep = body,
            layer01 = gray,
            layer02 = gray,
            layer04 = selected,
            bgContrast = accent,
            bgButtonNeutral = text.copy(alpha = if (dark) 0.10f else 0.06f),
            submitFg = onAccent,
            textBase = text,
            textStrong = text,
            textMuted = secondary,
            textFaint = secondary,
            textAccent = accent,
            iconBase = text,
            iconMuted = iconSecondary,
            iconFaint = iconSecondary,
            borderBase = text.copy(alpha = if (dark) 0.10f else 0.08f),
            borderStrong = emphasized,
            borderFocus = accent,
            surfaceRaised = surface,
            surfaceFloat = surface,
            hover = text.copy(alpha = 0.05f),
            scrim = Color.Black.copy(alpha = if (dark) 0.8f else 0.5f),
            info = st("#b9d7ff", "#253c5a", "#003978", "#a1caff"),
            success = st("#bce0bb", "#2b422b", "#00490b", "#90ca90"),
            warning = st("#fae19e", "#453a1c", "#4b3900", "#eec448"),
            danger = st("#ffc4be", "#5b2b28", "#76000c", "#ffaea7"),
            kindTiles = kindTiles,
            cardRadius = 16.dp,
            elementRadius = 12.dp,
            innerRadius = 6.dp,
            bodyFamily = bodyFam,
            headingFamily = headingFam,
            monoFamily = FontFamily.Monospace,
        )
    }

    private fun loadPresetJson(context: Context, preset: ThemePreset): JsonObject? {
        return presetJsonCache.getOrPut(preset) {
            val file = "themes/${preset.key}.json"
            val raw = runCatching { context.assets.open(file).bufferedReader().use { it.readText() } }.getOrNull()
                ?: return null
            runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        }
    }

    private fun statusBackground(surface: Color, muted: Color, ink: Color): Color {
        val alpha = muted.alpha
        val blended = Color(
            red = surface.red * (1f - alpha) + muted.red * alpha,
            green = surface.green * (1f - alpha) + muted.green * alpha,
            blue = surface.blue * (1f - alpha) + muted.blue * alpha,
            alpha = 1f,
        )
        val lBg = blended.luminance() + 0.05f
        val lFg = ink.luminance() + 0.05f
        val ratio = maxOf(lBg, lFg) / minOf(lBg, lFg)
        return if (ratio >= 4.5f) {
            blended
        } else {
            val tint = 0.06f
            Color(
                red = surface.red * (1f - tint) + ink.red * tint,
                green = surface.green * (1f - tint) + ink.green * tint,
                blue = surface.blue * (1f - tint) + ink.blue * tint,
                alpha = 1f,
            )
        }
    }

    fun parseHex(hex: String): Color {
        val clean = hex.trim().removePrefix("#")
        return when (clean.length) {
            6 -> {
                val rgb = clean.toLong(16)
                Color(
                    red = ((rgb shr 16) and 0xFF) / 255f,
                    green = ((rgb shr 8) and 0xFF) / 255f,
                    blue = (rgb and 0xFF) / 255f,
                    alpha = 1f,
                )
            }
            8 -> {
                // Astryx JSON uses #RRGGBBAA
                val rgba = clean.toLong(16)
                Color(
                    red = ((rgba shr 24) and 0xFF) / 255f,
                    green = ((rgba shr 16) and 0xFF) / 255f,
                    blue = ((rgba shr 8) and 0xFF) / 255f,
                    alpha = (rgba and 0xFF) / 255f,
                )
            }
            else -> Color.Magenta
        }
    }
}

@Composable
fun FlacoraTheme(
    preset: ThemePreset,
    mode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val wantDark = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val kit = remember(preset, wantDark) {
        AstryxThemeEngine.kit(context, preset, wantDark)
    }

    val colorScheme = if (kit.dark) {
        darkColorScheme(
            primary = kit.bgContrast,
            onPrimary = kit.submitFg,
            secondary = kit.layer04,
            onSecondary = kit.textStrong,
            background = kit.page,
            onBackground = kit.textBase,
            surface = kit.surfaceRaised,
            onSurface = kit.textStrong,
            surfaceVariant = kit.layer01,
            onSurfaceVariant = kit.textMuted,
            outline = kit.borderStrong,
            outlineVariant = kit.borderBase,
            error = kit.danger.fg,
            onError = kit.surfaceRaised,
        )
    } else {
        lightColorScheme(
            primary = kit.bgContrast,
            onPrimary = kit.submitFg,
            secondary = kit.layer04,
            onSecondary = kit.textStrong,
            background = kit.page,
            onBackground = kit.textBase,
            surface = kit.surfaceRaised,
            onSurface = kit.textStrong,
            surfaceVariant = kit.layer01,
            onSurfaceVariant = kit.textMuted,
            outline = kit.borderStrong,
            outlineVariant = kit.borderBase,
            error = kit.danger.fg,
            onError = kit.surfaceRaised,
        )
    }

    val typography = remember(kit.bodyFamily, kit.headingFamily) {
        Typography(
            headlineMedium = TextStyle(fontFamily = kit.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
            titleLarge = TextStyle(fontFamily = kit.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
            titleMedium = TextStyle(fontFamily = kit.headingFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
            bodyLarge = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp),
            bodyMedium = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp),
            bodySmall = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp),
            labelLarge = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp),
            labelMedium = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp),
            labelSmall = TextStyle(fontFamily = kit.bodyFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp),
        )
    }

    CompositionLocalProvider(LocalAstryxKit provides kit) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}
