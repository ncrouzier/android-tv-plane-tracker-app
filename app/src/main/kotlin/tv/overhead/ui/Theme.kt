package tv.overhead.ui

import android.os.SystemClock
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import tv.overhead.R

/** Colours follow airliner navigation displays: magenta marks the one that matters, cyan is a choice you can make. */
object Ink {
    val black = Color(0xFF04070B)
    val panel = Color(0xFF0D141C)
    val line = Color(0xFF2B3A48)
    val dim = Color(0xFF8DA0AF)
    val text = Color(0xFFEAF0F4)
    val cyan = Color(0xFF52D6EA)
    val green = Color(0xFF62E08A)
    val amber = Color(0xFFFFB640)
    val magenta = Color(0xFFFF6BDC)
    val red = Color(0xFFFF6257)

    /** Low is amber, mid green, high cyan. */
    fun altitude(ft: Int?): Color = when {
        ft == null -> dim
        ft < 12_000 -> lerp(amber, green, (ft / 12_000f).coerceIn(0f, 1f))
        else -> lerp(green, cyan, ((ft - 12_000) / 24_000f).coerceIn(0f, 1f))
    }
}

/** B612 was drawn for Airbus cockpit screens, to be read at a distance. */
val Sans = FontFamily(Font(R.font.b612_regular), Font(R.font.b612_bold, FontWeight.Bold))
val Mono = FontFamily(Font(R.font.b612mono_regular), Font(R.font.b612mono_bold, FontWeight.Bold))

object Type {
    val huge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 64.sp, color = Ink.text)
    val title = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink.text)
    val head = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink.text)
    val body = TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 22.sp, color = Ink.text)
    val small = TextStyle(fontFamily = Sans, fontSize = 13.sp, color = Ink.dim)
    val mono = TextStyle(fontFamily = Mono, fontSize = 15.sp, color = Ink.text)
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
