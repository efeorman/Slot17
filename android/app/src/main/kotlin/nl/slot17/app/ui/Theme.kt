package nl.slot17.app.ui

import android.provider.Settings
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import nl.slot17.app.Lang
import nl.slot17.core.Level

/** The colours of the design, in a dark and a light set. Colour is never the only sign: a word or a shape says it too. */
class Palette(
    val dark: Boolean,
    val bg: Color, val s1: Color, val s2: Color, val s3: Color, val s4: Color, val line: Color,
    val tx: Color, val t2: Color, val t3: Color, val seg: Color,
    val weak: Color, val weakFill: Color, val medium: Color, val mediumFill: Color, val strong: Color, val strongFill: Color,
    val idle: Color, val idleFill: Color, val ok: Color,
    val warnBg: Color, val badBg: Color, val infoBg: Color,
    val pri: Color, val onPri: Color, val sec: Color, val onSec: Color,
    val outline: Color, val outlineSoft: Color, val inverse: Color, val onInverse: Color,
) {
    fun of(level: Level): Color = when (level) { Level.OK -> ok; Level.WARN -> medium; Level.BAD -> strong; Level.IDLE -> t3 }
    fun bgOf(level: Level): Color = when (level) { Level.WARN -> warnBg; Level.BAD -> badBg; else -> infoBg }
}

private fun c(rgb: Long) = Color(0xFF000000 or rgb)

val DarkPalette = Palette(true,
    c(0x121316), c(0x1c1d20), c(0x222327), c(0x2c2d32), c(0x37383d), Color(255, 248, 235, 33),
    c(0xf4f1ea), c(0xc0bcb3), c(0x9f9b92), c(0x2c2d32),
    c(0xa6b9cd), c(0x8fa6bd), c(0xf3c846), c(0xf3c846), c(0xff6a61), c(0xff5147),
    c(0xbba3ff), c(0xbba3ff), c(0x62d597),
    c(0x383016), c(0x421c19), c(0x1b2c40),
    c(0xe9e2d4), c(0x2f2b22), c(0x4a473f), c(0xf1eadc),
    c(0x958f86), c(0x494741), c(0xe7e3db), c(0x2f2e2b))

val LightPalette = Palette(false,
    c(0xfaf8f3), c(0xf4f1ea), c(0xeeebe4), c(0xe6e3dc), c(0xdfdcd4), Color(30, 25, 15, 38),
    c(0x1c1b19), c(0x55524c), c(0x66625b), c(0xdcd8cf),
    c(0x456180), c(0x6b88a6), c(0x765600), c(0xe3b000), c(0xbf241b), c(0xd8352b),
    c(0x5f3dcb), c(0x7556dd), c(0x156f3c),
    c(0xf4e4ad), c(0xf8d3ce), c(0xdbe7f5),
    c(0x4b473d), c(0xffffff), c(0xe6decc), c(0x221f18),
    c(0x77736b), c(0xcbc7be), c(0x32312e), c(0xf4f1ea))

val LocalPalette = staticCompositionLocalOf { DarkPalette }
/** Text so large that rows wrap and the note buttons stand in two rows. */
val LocalLargeText = staticCompositionLocalOf { false }
/** For the tests that measure texts: also the ones a screen reader skips stay findable. */
internal val LocalMeasured = staticCompositionLocalOf { false }

/** Skipped by a screen reader: what holds this text says it in one sentence. */
@Composable
internal fun Modifier.unread(): Modifier = if (LocalMeasured.current) this else clearAndSetSemantics {}

/** How many letters a label and its value may have together to stand on one line. */
val LocalRowRoom = staticCompositionLocalOf { 32 }
/** The phone asks for less movement: nothing slides, bobs or waves. */
val LocalStill = staticCompositionLocalOf { false }

val pal: Palette @Composable get() = LocalPalette.current

@Composable
fun Slot17Theme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val context = LocalContext.current
    val still = remember { runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.pri, onPrimary = p.onPri, secondaryContainer = p.sec, onSecondaryContainer = p.onSec, background = p.bg, onBackground = p.tx,
        surface = p.bg, onSurface = p.tx, onSurfaceVariant = p.t2, surfaceVariant = p.s2, surfaceContainerHighest = p.s4, outline = p.outline,
        outlineVariant = p.outlineSoft, error = p.strong)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalPalette provides p,
            LocalContentColor provides p.tx,
            LocalStill provides (still || LocalStill.current),
            LocalLargeText provides (LocalConfiguration.current.fontScale >= 1.45f),
            LocalLayoutDirection provides if (Lang.current.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            content = content)
    }
}

/** Labels in a fixed width (the tabs, the note buttons) grow with the phone's text size up to here, and then stay whole. */
@Composable
fun Capped(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, minOf(d.fontScale, 1.3f)), content = content)
}

/** One text of the app: words break where they must, so a long word never runs out of its box. */
@Composable
fun T(text: String, size: Int = 16, modifier: Modifier = Modifier, color: Color = Color.Unspecified, weight: Int = 400,
      lines: Int = Int.MAX_VALUE, align: TextAlign? = null, height: TextUnit = TextUnit.Unspecified) {
    // A figure, a name or a line of English on a page that reads from the right: its own order, at the page's side.
    val own = LocalLayoutDirection.current == LayoutDirection.Rtl && text.any { it.isLetterOrDigit() } && text.none { it in '\u0590'..'\u08FF' }
    Text(text, modifier, color = if (color == Color.Unspecified) LocalContentColor.current else color, fontSize = size.sp, fontWeight = FontWeight(weight),
        maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = if (own && (align == null || align == TextAlign.Start)) TextAlign.Right else if (own && align == TextAlign.End) TextAlign.Left else align, lineHeight = if (height == TextUnit.Unspecified) (size * 1.35f).sp else height,
        style = LocalTextStyle.current.merge(TextStyle(lineBreak = LineBreak.Paragraph, letterSpacing = 0.sp, textDirection = if (own) TextDirection.Ltr else TextDirection.Unspecified)))
}
