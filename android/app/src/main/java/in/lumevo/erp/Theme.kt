package `in`.lumevo.erp

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** Text and background of a status pill, a module tile or a chart series. */
@Immutable
class Tone(val fg: Color, val bg: Color)

@Immutable
class Palette(
    val dark: Boolean,
    val canvas: Color, val card: Color, val field: Color, val line: Color, val edge: Color, val track: Color,
    val ink: Color, val soft: Color, val faint: Color,
    /** Main buttons. */
    val action: Color, val onAction: Color,
    /** Words and icons that can be tapped, and whatever is selected. */
    val accent: Color, val chosen: Color,
    /** The top of the home screen, in the colour of the logo. */
    val deep: Color, val deepField: Color, val deepSoft: Color,
    /** The highlight of the logo. Only ever on [deep]. */
    val mint: Color = Color(0xFF7BF2BC),
    private val tones: Map<String, Tone>
) {
    val sheet get() = if (dark) Color(0xFF1A211F) else canvas
    val onAccent get() = if (dark) onAction else Color.White
    fun tone(name: String) = tones[name] ?: tones.getValue("gray")
    val danger get() = tone("red").fg
}

private fun tones(vararg t: Pair<String, Pair<Long, Long>>) =
    t.associate { (name, c) -> name to Tone(Color(c.first), Color(c.second)) }

private val light = Palette(
    dark = false,
    canvas = Color.White, card = Color.White, field = Color(0xFFF0F3F0), line = Color(0xFFE7EBE7), edge = Color(0xFFD5DCD6), track = Color(0xFFDCE3DD),
    ink = Color(0xFF13201C), soft = Color(0xFF47534F), faint = Color(0xFF5D6864),
    action = Color(0xFF073832), onAction = Color.White, accent = Color(0xFF007453), chosen = Color(0xFFE2F3EA),
    deep = Color(0xFF073832), deepField = Color(0xFF174A42), deepSoft = Color(0xFFBCD8CE),
    tones = tones(
        "gray" to (0xFF55585E to 0xFFECECE9), "blue" to (0xFF1C57B3 to 0xFFE3EDFC),
        "green" to (0xFF11713A to 0xFFDFF3E6), "orange" to (0xFFA54A08 to 0xFFFCEAD6),
        "red" to (0xFFB42318 to 0xFFFCE5E2), "yellow" to (0xFF7D5900 to 0xFFFBF0C8),
        "purple" to (0xFF6938B8 to 0xFFEEE6FB), "teal" to (0xFF0B6B69 to 0xFFDCF2F0),
        "pink" to (0xFFA82A6B to 0xFFFBE3EF), "indigo" to (0xFF3F49B8 to 0xFFE7E9FB)
    )
)

private val dark = Palette(
    dark = true,
    canvas = Color(0xFF0C1110), card = Color(0xFF0C1110), field = Color(0xFF252E2B), line = Color(0xFF232C29), edge = Color(0xFF34403C), track = Color(0xFF33403B),
    ink = Color(0xFFF1F4F2), soft = Color(0xFFB9C3BF), faint = Color(0xFF95A09B),
    action = Color(0xFF7BF2BC), onAction = Color(0xFF073832), accent = Color(0xFF7BF2BC), chosen = Color(0xFF12372F),
    deep = Color(0xFF082B26), deepField = Color(0xFF163F38), deepSoft = Color(0xFFABC8BE),
    tones = tones(
        "gray" to (0xFFCFD2D8 to 0xFF2A2E36), "blue" to (0xFF93BBFA to 0xFF1A2A45),
        "green" to (0xFF7BD79B to 0xFF14321F), "orange" to (0xFFF7B27A to 0xFF3D2612),
        "red" to (0xFFFF9C92 to 0xFF431C18), "yellow" to (0xFFF2D16B to 0xFF372C0C),
        "purple" to (0xFFC4A7F5 to 0xFF2D2144), "teal" to (0xFF7AD6D2 to 0xFF0F3332),
        "pink" to (0xFFF5A3CB to 0xFF40192D), "indigo" to (0xFFAAB2FA to 0xFF20254D)
    )
)

val LocalPalette = staticCompositionLocalOf { light }
val erp: Palette @Composable get() = LocalPalette.current

@OptIn(ExperimentalTextApi::class)
private val inter = FontFamily(listOf(400, 500, 600, 700).map {
    Font(R.font.inter, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

/** Digits of one width where amounts stand under each other. Elsewhere they would pull dates and codes apart. */
private fun style(size: Int, line: Int, weight: Int, spacing: Double, scale: Float, even: Boolean = false) =
    TextStyle(fontFamily = inter, fontSize = (size * scale).sp, lineHeight = (line * scale).sp, fontWeight = FontWeight(weight), letterSpacing = (spacing * scale).sp, fontFeatureSettings = if (even) "tnum" else null)

private class Sizes(scale: Float) {
    val display = style(26, 32, 700, -0.4, scale)
    val document = style(24, 30, 700, -0.5, scale)
    val title = style(19, 25, 600, -0.2, scale)
    val heading = style(16, 22, 600, -0.1, scale)
    val body = style(15, 21, 400, 0.0, scale)
    val strong = style(15, 21, 600, 0.0, scale)
    val money = style(15, 21, 600, 0.0, scale, true)
    val small = style(13, 18, 400, 0.0, scale)
    val smallStrong = style(13, 18, 600, 0.0, scale)
    // The smallest text gives way last.
    val tiny = style(12, 16, 500, 0.0, maxOf(scale, 0.92f))
    val tile = style(12, 16, 500, -0.25, maxOf(scale, 0.92f))
    val clock = style(38, 46, 700, -0.8, scale, true)
    val figure = style(28, 34, 600, -0.6, scale, true)
    val amount = style(24, 30, 600, -0.5, scale, true)
}

/** Light or dark, or whatever the phone does. */
enum class Shade(val label: String, val dark: Boolean?) {
    Phone("Same as the phone", null), Light("Light", false), Dark("Dark", true);
    companion object { var chosen by mutableStateOf(Phone) }
}

/** What people can choose in Profile. The phone's own text size counts on top of it. */
enum class TextSize(val label: String, val scale: Float) { Small("Small", 0.86f), Normal("Normal", 0.93f), Large("Large", 1.06f), Largest("Largest", 1.2f) }

/** The few text sizes the app uses. Everything else is one of these with another colour. */
object Type {
    private var sizes by mutableStateOf(Sizes(TextSize.Normal.scale))
    var chosen by mutableStateOf(TextSize.Normal)
        private set

    fun choose(size: TextSize) { chosen = size; sizes = Sizes(size.scale) }

    val display get() = sizes.display
    val document get() = sizes.document
    val title get() = sizes.title
    val heading get() = sizes.heading
    val body get() = sizes.body
    val strong get() = sizes.strong
    /** Amounts in a column. */
    val money get() = sizes.money
    val small get() = sizes.small
    val smallStrong get() = sizes.smallStrong
    val tiny get() = sizes.tiny
    val tile get() = sizes.tile
    val clock get() = sizes.clock
    val figure get() = sizes.figure
    val amount get() = sizes.amount
}

@Composable
fun ErpTheme(deepTop: Boolean = false, content: @Composable () -> Unit) {
    val p = if (Shade.chosen.dark ?: isSystemInDarkTheme()) dark else light
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = p.action, onPrimary = p.onAction, primaryContainer = p.field, onPrimaryContainer = p.ink,
        secondary = p.action, onSecondary = p.onAction, secondaryContainer = p.field, onSecondaryContainer = p.ink,
        background = p.canvas, onBackground = p.ink, surface = p.card, onSurface = p.ink,
        surfaceVariant = p.field, onSurfaceVariant = p.soft, outline = p.line, outlineVariant = p.line,
        surfaceContainer = p.card, surfaceContainerLow = p.card, surfaceContainerHigh = p.card,
        surfaceContainerHighest = p.field, surfaceContainerLowest = p.card, surfaceTint = Color.Transparent,
        error = p.danger
    )
    val type = Typography(
        displaySmall = Type.display, headlineSmall = Type.title, titleLarge = Type.title, titleMedium = Type.heading,
        titleSmall = Type.strong, bodyLarge = Type.body, bodyMedium = Type.body, bodySmall = Type.small,
        labelLarge = Type.strong, labelMedium = Type.smallStrong, labelSmall = Type.tiny
    )
    val shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp))
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !p.dark && !deepTop; isAppearanceLightNavigationBars = !p.dark }
    }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = colors, typography = type, shapes = shapes, content = content)
    }
}
