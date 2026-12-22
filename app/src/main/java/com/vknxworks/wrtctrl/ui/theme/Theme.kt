package com.vknxworks.wrtctrl.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vknxworks.wrtctrl.R
import com.vknxworks.wrtctrl.data.settings.ThemeChoice

/** One Signal palette (dark or light). The accent fill is the same in both; see [CtrlColors.Accent]. */
@Immutable
data class CtrlPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val raised: Color,
    /** Card borders. */
    val outline: Color,
    /** Borders on controls (buttons, avatar, text fields, the tab bar). */
    val controlOutline: Color,
    val divider: Color,
    val text: Color,
    val muted: Color,
    /** Disabled and stopped. */
    val stopped: Color,
    /** The accent as text or icon colour on the background (readable on white in light mode). */
    val accentText: Color,
    val warn: Color,
    val error: Color,
    val onError: Color,
    val switchTrackOff: Color,
    val progressTrack: Color,
    val pinEmpty: Color,
)

/**
 * Ctrl / Signal: the look shared by every Ctrl app. Near-black (dark) or warm off-white (light)
 * base, following the phone's dark theme setting, and one accent. Change [Accent] to recolour the
 * whole app; [Dark] and [Light] hold the rest. The other properties read the palette in use, so they
 * only work inside composables.
 */
object CtrlColors {
    /** The one accent colour, as a fill (hero cards, main buttons, selected tab, switches, PIN dots). */
    val Accent get() = PulseAccent.fill(Color(0xFFA78BFA))
    /** Content on an accent fill, in both themes. */
    val OnAccent = Color(0xFF000000)

    /** The app's own colour: the seed of every tone when wallpaper colours are off or unavailable. */
    private val TonalSeed = Color(0xFFA78BFA)

    /** Ctrl Tonal: the palettes below with their tones from the wallpaper (or [TonalSeed]). */
    val Dark: CtrlPalette get() = BaseDark.withTonal(PulseAccent.tonal(TonalSeed, true))

    val Light: CtrlPalette get() = BaseLight.withTonal(PulseAccent.tonal(TonalSeed, false))

    private val BaseDark get() = CtrlPalette(
        isDark = true,
        background = Color(0xFF000000),
        surface = Color(0xFF111215),
        raised = Color(0xFF1A1B1F),
        outline = Color(0xFF111215),
        controlOutline = Color(0xFF1F2025),
        divider = Color(0xFF1C1D22),
        text = Color(0xFFF4F5F7),
        muted = Color(0xFF8E929B),
        stopped = Color(0xFF7A7E87),
        accentText = Accent,
        warn = Color(0xFFF2C94C),
        error = Color(0xFFFB7185),
        onError = Color(0xFF000000),
        switchTrackOff = Color(0xFF26272D),
        progressTrack = Color(0xFF1F2025),
        pinEmpty = Color(0xFF2E2F35),
    )

    private val BaseLight get() = CtrlPalette(
        isDark = false,
        background = Color(0xFFF3F4F7),
        surface = Color(0xFFFFFFFF),
        raised = Color(0xFFE9EBEF),
        outline = Color(0xFFFFFFFF),
        controlOutline = Color(0xFFD9DCE2),
        divider = Color(0xFFECEEF1),
        text = Color(0xFF111216),
        muted = Color(0xFF5E626C),
        stopped = Color(0xFF747882),
        accentText = PulseAccent.ink(Color(0xFF6D28D9)),
        warn = Color(0xFFA86F00),
        error = Color(0xFFD12B4A),
        onError = Color(0xFFFFFFFF),
        switchTrackOff = Color(0xFFDADDE3),
        progressTrack = Color(0xFFE3E6EA),
        pinEmpty = Color(0xFFCDD1D8),
    )

    val Palette: CtrlPalette @Composable @ReadOnlyComposable get() = LocalCtrlColors.current
    val Background: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.surface
    val Raised: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.raised
    val Outline: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.outline
    val ControlOutline: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.controlOutline
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.divider
    val Text: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.text
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.muted
    val Stopped: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.stopped
    val AccentText: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.accentText
    val Warn: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.warn
    val Error: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.error
    val SwitchTrackOff: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.switchTrackOff
    val ProgressTrack: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.progressTrack
    val PinEmpty: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.pinEmpty
}

/** The Signal palette in use (dark or light, following the phone). */
val LocalCtrlColors = staticCompositionLocalOf { CtrlColors.Dark }

private fun schemeFor(p: CtrlPalette): ColorScheme = if (p.isDark) {
    darkColorScheme(
        primary = CtrlColors.Accent,
        onPrimary = CtrlColors.OnAccent,
        primaryContainer = CtrlColors.Accent,
        onPrimaryContainer = CtrlColors.OnAccent,
        inversePrimary = CtrlColors.Accent,
        secondary = p.text,
        onSecondary = CtrlColors.OnAccent,
        secondaryContainer = p.raised,
        onSecondaryContainer = p.text,
        tertiary = p.warn,
        onTertiary = CtrlColors.OnAccent,
        tertiaryContainer = p.raised,
        onTertiaryContainer = p.text,
        background = p.background,
        onBackground = p.text,
        surface = p.background,
        onSurface = p.text,
        surfaceVariant = p.raised,
        onSurfaceVariant = p.muted,
        surfaceTint = Color.Transparent,
        inverseSurface = p.text,
        inverseOnSurface = p.background,
        surfaceBright = p.raised,
        surfaceDim = p.background,
        surfaceContainerLowest = p.background,
        surfaceContainerLow = p.surface,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surface,
        surfaceContainerHighest = p.raised,
        outline = p.controlOutline,
        outlineVariant = p.divider,
        error = p.error,
        onError = p.onError,
        errorContainer = Color(0xFF2A1416),
        onErrorContainer = Color(0xFFFFD6D6),
        scrim = Color.Black,
    )
} else {
    lightColorScheme(
        // Material uses primary mostly for text and icons (text buttons, checkboxes, spinners), so in
        // light mode it's the darker accent; fills use primaryContainer, the accent itself.
        primary = p.accentText,
        onPrimary = Color.White,
        primaryContainer = CtrlColors.Accent,
        onPrimaryContainer = CtrlColors.OnAccent,
        inversePrimary = CtrlColors.Accent,
        secondary = p.text,
        onSecondary = Color.White,
        secondaryContainer = p.raised,
        onSecondaryContainer = p.text,
        tertiary = p.warn,
        onTertiary = Color.White,
        tertiaryContainer = p.raised,
        onTertiaryContainer = p.text,
        background = p.background,
        onBackground = p.text,
        surface = p.background,
        onSurface = p.text,
        surfaceVariant = p.raised,
        onSurfaceVariant = p.muted,
        surfaceTint = Color.Transparent,
        inverseSurface = p.text,
        inverseOnSurface = p.background,
        surfaceBright = p.surface,
        surfaceDim = p.raised,
        surfaceContainerLowest = p.surface,
        surfaceContainerLow = p.surface,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surface,
        surfaceContainerHighest = p.raised,
        outline = p.controlOutline,
        outlineVariant = p.divider,
        error = p.error,
        onError = p.onError,
        errorContainer = Color(0xFFFBE4E4),
        onErrorContainer = Color(0xFF5C1010),
        scrim = Color.Black,
    )
}

/** All UI text and headings. */
val SystemSans: FontFamily = FontFamily.Default

/** The phone's own monospace font: only for code-like text (addresses, rules, IDs). No fonts are bundled. */
val JetBrainsMono: FontFamily = FontFamily.Monospace

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = SystemSans,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.em,
)

private val AppTypography = Typography(
    displayLarge = style(56, 56, 700, -0.04),
    displayMedium = style(48, 50, 700, -0.04),
    displaySmall = style(36, 40, 700, -0.035),
    headlineLarge = style(40, 42, 700, -0.035),
    headlineMedium = style(30, 34, 700, -0.03),
    headlineSmall = style(24, 30, 700, -0.02),
    titleLarge = style(20, 26, 600, -0.01),
    titleMedium = style(18, 24, 600),
    titleSmall = style(15, 20, 600),
    bodyLarge = style(16, 24, 400),
    bodyMedium = style(14, 21, 400),
    bodySmall = style(12, 17, 400),
    labelLarge = style(14, 20, 600),
    labelMedium = style(12, 16, 500),
    labelSmall = style(11, 14, 500, 0.01),
)

/** The Signal type roles that Material's scale doesn't have. */
object CtrlType {
    /** Section labels: mono, upper case, wide tracking (use with [CtrlColors.Muted]). */
    val Label = TextStyle(fontFamily = SystemSans, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.em)
    /** The "PROX/CTRL" wordmark. */
    val Wordmark = TextStyle(fontFamily = SystemSans, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.em)
    /** Small data readouts: IDs, states, sizes. */
    val Mono = TextStyle(fontFamily = SystemSans, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)
    /** Status words in list rows ("RUN", "STOP"). */
    val MonoStatus = TextStyle(fontFamily = SystemSans, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.em)
    /** Hero / display title (node name). */
    val Display = TextStyle(fontFamily = SystemSans, fontSize = 56.sp, lineHeight = 54.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.04).em)
    /** Page headline. */
    val Headline = TextStyle(fontFamily = SystemSans, fontSize = 40.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.035).em)
    /** The giant number on a hero card. */
    val BigNumber = TextStyle(fontFamily = SystemSans, fontSize = 64.sp, lineHeight = 58.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.05).em)
    /** A medium readout on a secondary card ("38.4 / 64 GB"). */
    val Readout = TextStyle(fontFamily = SystemSans, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.03).em)
    /** PIN pad digits. */
    val Key = TextStyle(fontFamily = SystemSans, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium)
}

/** Corner radii of the Signal look. */
object CtrlShapes {
    val Card = RoundedCornerShape(22.dp)
    val Hero = RoundedCornerShape(30.dp)
    val Control = RoundedCornerShape(14.dp)
    val Button = RoundedCornerShape(percent = 50)
    val Field = RoundedCornerShape(16.dp)
    val Badge = RoundedCornerShape(9.dp)
    val Dot = RoundedCornerShape(percent = 50)
    val Dialog = RoundedCornerShape(30.dp)
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(9.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

/** Horizontal page margin used everywhere. */
val Gutter = 20.dp

/**
 * WrtCtrl's theme: Signal dark or Signal light, following the phone's dark theme setting. There is no
 * theme setting and no wallpaper colours; [choice] and [dynamic] are only kept so saved settings still
 * load. [darkTheme] can force dark (the consoles stay dark in both).
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun WrtCtrlTheme(
    choice: ThemeChoice = ThemeChoice.SYSTEM,
    dynamic: Boolean = false,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val pulseContext = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(pulseContext.resources.configuration) { PulseAccent.load(pulseContext); 0 }
    val palette = if (darkTheme) CtrlColors.Dark else CtrlColors.Light
    CompositionLocalProvider(LocalCtrlColors provides palette) {
        MaterialTheme(colorScheme = schemeFor(palette), typography = AppTypography, shapes = AppShapes, content = { NoKeyboardLearning(content) })
    }
}

/**
 * Health colours for usage bars, status dots and the attention list. Running and healthy use the
 * accent; stopped is grey; warnings and failures keep their own colours so they always stand out.
 */
object Health {
    val ok: Color @Composable @ReadOnlyComposable get() = CtrlColors.AccentText
    val warn: Color @Composable @ReadOnlyComposable get() = CtrlColors.Warn
    val critical: Color @Composable @ReadOnlyComposable get() = CtrlColors.Error
    val idle: Color @Composable @ReadOnlyComposable get() = CtrlColors.Stopped
}

/**
 * Status and navigation bars in the background colour, with light icons in dark mode and dark icons
 * in light mode. Follows the phone's dark theme setting as it changes.
 */
@Composable
fun SignalSystemBars(activity: ComponentActivity) {
    val dark = isSystemInDarkTheme()
    DisposableEffect(dark) {
        activity.enableEdgeToEdge(statusBarStyle = signalBarStyle(dark), navigationBarStyle = signalBarStyle(dark))
        onDispose { }
    }
}

/** The bar style for [dark]; used before the first frame too. */
fun signalBarStyle(dark: Boolean): SystemBarStyle =
    if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)

/** Whether the phone is in dark mode, outside of composition. */
fun Context.isSystemDark(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** Ctrl Tonal: a palette with its backgrounds, text, accent text and controls taken from [t]. */
private fun CtrlPalette.withTonal(t: Tonal) = copy(
    background = t.background,
    surface = t.surface,
    raised = t.raised,
    outline = t.raised,
    controlOutline = t.highest,
    divider = t.raised,
    text = t.text,
    muted = t.muted,
    accentText = t.primary,
    switchTrackOff = t.highest,
    progressTrack = t.raised,
    pinEmpty = t.highest,
)

/**
 * Asks the keyboard not to learn from anything typed in the app (EditorInfo's "no personalised learning" flag on
 * every text field): what you type here don't come back later as suggestions in
 * other apps and aren't synced by the keyboard's maker. Words the keyboard already knows are still suggested.
 * It is a request: a keyboard can ignore it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun NoKeyboardLearning(content: @Composable () -> Unit) {
    androidx.compose.ui.platform.InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod(
                androidx.compose.ui.platform.PlatformTextInputMethodRequest { info ->
                    request.createInputConnection(info).also {
                        info.imeOptions = info.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                },
            )
        },
        content = content,
    )
}
