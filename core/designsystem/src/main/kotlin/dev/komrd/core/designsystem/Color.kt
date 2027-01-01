package dev.komrd.core.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val White = Color(0xFFFFFFFF)
private val Black = Color(0xFF000000)

// 表紙の色を引き立てるため、UI自体は無彩色に近い階調だけで組む。
private val Ink950 = Color(0xFF0B0C10)
private val Ink900 = Color(0xFF15171C)
private val Ink850 = Color(0xFF1B1D23)
private val Ink700 = Color(0xFF32363F)
private val Ink600 = Color(0xFF575D69)
private val Ink500 = Color(0xFF6B7280)
private val Ink400 = Color(0xFF8E95A3)
private val Ink300 = Color(0xFFA9AFBB)
private val Ink200 = Color(0xFFD5D9E1)
private val Ink100 = Color(0xFFEEF0F4)
private val Ink50 = Color(0xFFF4F5F7)
private val Red600 = Color(0xFFC8102E)
private val Red300 = Color(0xFFFFA19B)
private val Green700 = Color(0xFF137A43)
private val Green400 = Color(0xFF3EE089)

@Immutable
data class Colors(
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val error: Color,
    val onError: Color,
    val success: Color,
    val onSuccess: Color,
    val disabled: Color,
    val onDisabled: Color,
    val surface: Color,
    val onSurface: Color,
    val background: Color,
    val onBackground: Color,
    val outline: Color,
    val transparent: Color = Color.Transparent,
    val white: Color = White,
    val black: Color = Black,
    val text: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val scrim: Color,
    val elevation: Color,
)

internal val LightColors =
    Colors(
        primary = Ink900,
        onPrimary = White,
        secondary = Ink400,
        onSecondary = Ink950,
        tertiary = Ink700,
        onTertiary = White,
        surface = White,
        onSurface = Ink900,
        error = Red600,
        onError = White,
        success = Green700,
        onSuccess = White,
        disabled = Ink200,
        onDisabled = Ink500,
        background = Ink100,
        onBackground = Ink900,
        outline = Ink200,
        text = Ink900,
        textSecondary = Ink600,
        textDisabled = Ink400,
        scrim = Color.Black.copy(alpha = 0.32f),
        elevation = Ink600,
    )

internal val DarkColors =
    Colors(
        primary = Ink50,
        onPrimary = Ink950,
        secondary = Ink500,
        onSecondary = White,
        tertiary = Ink200,
        onTertiary = Ink950,
        surface = Ink850,
        onSurface = Ink50,
        error = Red300,
        onError = Ink950,
        success = Green400,
        onSuccess = Ink950,
        disabled = Ink700,
        onDisabled = Ink400,
        background = Ink950,
        onBackground = Ink50,
        outline = Ink700,
        text = Ink50,
        textSecondary = Ink300,
        textDisabled = Ink500,
        scrim = Color.Black.copy(alpha = 0.72f),
        elevation = Ink200,
    )

val LocalColors = staticCompositionLocalOf { LightColors }
val LocalContentColor = compositionLocalOf { Color.Black }
val LocalContentAlpha = compositionLocalOf { 1f }

fun Colors.contentColorFor(backgroundColor: Color): Color =
    when (backgroundColor) {
        primary -> onPrimary
        secondary -> onSecondary
        tertiary -> onTertiary
        surface -> onSurface
        error -> onError
        success -> onSuccess
        disabled -> onDisabled
        background -> onBackground
        else -> Color.Unspecified
    }
