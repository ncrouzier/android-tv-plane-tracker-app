package tv.overhead.ui

import android.os.SystemClock
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import tv.overhead.R
import tv.overhead.data.Theme

/**
 * The colours of a theme, by job. In the first theme they follow airliner navigation displays: magenta marks the
 * one that matters, cyan is a choice you can make. [tint] recolours the sky and the map in one-colour themes.
 */
class Palette(
    val black: Color, val panel: Color, val line: Color, val dim: Color, val text: Color,
    val cyan: Color, val green: Color, val amber: Color, val magenta: Color, val red: Color, val tint: Color? = null,
)

private fun palette(vararg c: Long, tint: Long? = null) = c.map { Color(0xFF000000 or it) }.let {
    Palette(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8], it[9], tint?.let { t -> Color(0xFF000000 or t) })
}

private val palettes = mapOf(
    //                        ground    panel     lines     quiet     text      choice    good      warm      focus     alarm
    Theme.COCKPIT to palette(0x04070B, 0x0D141C, 0x2B3A48, 0x8DA0AF, 0xEAF0F4, 0x52D6EA, 0x62E08A, 0xFFB640, 0xFF6BDC, 0xFF6257),
    Theme.CONTRAST to palette(0x000000, 0x141414, 0x6A6A6A, 0xD2D2D2, 0xFFFFFF, 0x00F0FF, 0x4DFF88, 0xFFC400, 0xFF7DF0, 0xFF6B5E),
    Theme.BLUE to palette(0x061A33, 0x0B2747, 0x2B5585, 0x9DB8D6, 0xF2F8FF, 0x7FE3FF, 0x8DF0C0, 0xFFD27A, 0xFFA6E6, 0xFF8A80, tint = 0x9CC4FF),
    Theme.AMBER to palette(0x0A0602, 0x1A1006, 0x4D3413, 0xB98A4A, 0xFFCB7D, 0xFFC45E, 0xE69A35, 0xC98235, 0xFFF4DE, 0xFF7A5C, tint = 0xFFB650),
    Theme.GREEN to palette(0x020A05, 0x07170D, 0x1D4A2E, 0x6FB088, 0xB6FFCB, 0x7DFFA6, 0x4FE07F, 0x3BC068, 0xF2FFF5, 0xFFB26B, tint = 0x6CFF9C),
    Theme.RED to palette(0x080000, 0x170505, 0x4A1616, 0xB85A52, 0xFF9A8C, 0xFF6B5C, 0xE8554A, 0xD25046, 0xFFE1DA, 0xFFF0C0, tint = 0xFF5A48),
)

/** The colours in use. Everything that reads one is redrawn when the theme changes. */
object Ink {
    var theme by mutableStateOf(Theme.COCKPIT)
    private val now get() = palettes.getValue(theme)
    val black get() = now.black
    val panel get() = now.panel
    val line get() = now.line
    val dim get() = now.dim
    val text get() = now.text
    val cyan get() = now.cyan
    val green get() = now.green
    val amber get() = now.amber
    val magenta get() = now.magenta
    val red get() = now.red
    val tint get() = now.tint

    /** Low is amber, mid green, high cyan. */
    fun altitude(ft: Int?): Color = when {
        ft == null -> dim
        ft < 12_000 -> lerp(amber, green, (ft / 12_000f).coerceIn(0f, 1f))
        else -> lerp(green, cyan, ((ft - 12_000) / 24_000f).coerceIn(0f, 1f))
    }

    /** A colour from outside the theme, brought into it. */
    fun tinted(c: Color): Color = tint?.let { lerp(black, it, (c.luminance() * 2.2f).coerceAtMost(0.5f)) } ?: c
}

/** B612 was drawn for Airbus cockpit screens, to be read at a distance. */
val Sans = FontFamily(Font(R.font.b612_regular), Font(R.font.b612_bold, FontWeight.Bold))
val Mono = FontFamily(Font(R.font.b612mono_regular), Font(R.font.b612mono_bold, FontWeight.Bold))

object Type {
    val huge get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 64.sp, color = Ink.text)
    val title get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink.text)
    val head get() = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink.text)
    val body get() = TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 22.sp, color = Ink.text)
    val small get() = TextStyle(fontFamily = Sans, fontSize = 13.sp, color = Ink.dim)
    val mono get() = TextStyle(fontFamily = Mono, fontSize = 15.sp, color = Ink.text)
}

/** Keeps content clear of the edges that some TVs crop. */
val SafeX = 44.dp
val SafeY = 26.dp

@Composable
fun Label(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = style.color, maxLines: Int = 1) =
    BasicText(text, modifier, style.copy(color = color), overflow = TextOverflow.Ellipsis, maxLines = maxLines)

/** The current time, refreshed [everyMs]. Read it inside a draw block to redraw without recomposing. */
@Composable
fun rememberNow(everyMs: Long): State<Long> = produceState(SystemClock.elapsedRealtime(), everyMs) {
    while (true) {
        delay(everyMs)
        value = SystemClock.elapsedRealtime()
    }
}
