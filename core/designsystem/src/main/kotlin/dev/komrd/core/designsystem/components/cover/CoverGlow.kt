package dev.komrd.core.designsystem.components.cover

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import coil3.Image
import coil3.toBitmap
import dev.komrd.core.designsystem.KomrdTheme
import kotlin.math.abs

private const val SAMPLE_SIZE = 16
private const val MAX_SATURATION = 0.65f
private const val DARK_LIGHTNESS = 0.32f
private const val LIGHT_LIGHTNESS = 0.82f

/** 表紙を代表する色。ハードウェアBitmapは読めないため、`allowHardware(false)`で取得した画像を渡す。 */
fun accentColorOf(cover: Image): Color {
    val sample = Bitmap.createScaledBitmap(cover.toBitmap(), SAMPLE_SIZE, SAMPLE_SIZE, true)
    val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
    sample.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
    return accentColorOf(pixels)
}

/** 鮮やかな画素ほど重く数える平均色。白い余白や黒い縁に引きずられない。 */
internal fun accentColorOf(pixels: IntArray): Color {
    var red = 0f
    var green = 0f
    var blue = 0f
    var total = 0f
    for (pixel in pixels) {
        val r = (pixel shr 16 and 0xFF) / 255f
        val g = (pixel shr 8 and 0xFF) / 255f
        val b = (pixel and 0xFF) / 255f
        val weight = maxOf(r, g, b) - minOf(r, g, b) + 0.02f
        red += r * weight
        green += g * weight
        blue += b * weight
        total += weight
    }
    return Color(red / total, green / total, blue / total)
}

/** 色相を保ったまま、上に載る文字が読める明るさへ揃える。 */
internal fun Color.toGlow(dark: Boolean): Color {
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val chroma = max - min
    val lightness = (max + min) / 2
    val saturation = if (chroma == 0f) 0f else chroma / (1 - abs(2 * lightness - 1))
    val hue =
        when {
            chroma == 0f -> 0f
            max == red -> 60 * (((green - blue) / chroma + 6) % 6)
            max == green -> 60 * ((blue - red) / chroma + 2)
            else -> 60 * ((red - green) / chroma + 4)
        }
    return Color.hsl(
        hue = hue.coerceIn(0f, 360f),
        saturation = saturation.coerceIn(0f, MAX_SATURATION),
        lightness = if (dark) DARK_LIGHTNESS else LIGHT_LIGHTNESS,
    )
}

/** 画面上部に[accent]をにじませる。nullなら通常の背景のまま。 */
@Composable
fun Modifier.coverGlow(accent: Color?): Modifier {
    val background = KomrdTheme.colors.background
    val target = accent?.toGlow(dark = background.luminance() < 0.5f) ?: background
    val glow by animateColorAsState(target, tween(durationMillis = 600), label = "cover glow")
    return drawBehind {
        drawRect(background)
        drawRect(
            Brush.radialGradient(
                colors = listOf(glow, background),
                center = Offset(size.width * 0.22f, size.height * 0.1f),
                radius = size.width * 1.15f,
            ),
        )
    }
}
