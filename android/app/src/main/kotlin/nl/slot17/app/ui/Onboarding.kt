package nl.slot17.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import nl.slot17.app.AppModel
import nl.slot17.app.Lang
import nl.slot17.core.tr

/** The very first page: which language. The choice shows at once, also in the greeting. */
@Composable
fun FirstLanguagePage(model: AppModel) {
    val nav = LocalNav.current
    var picks by nav.picks
    val still = LocalStill.current
    var greeting by remember { mutableIntStateOf(0) }
    if (picks == 0 && !still) LaunchedEffect(Unit) { while (true) { delay(2200); greeting++ } }
    // Begins with the phone's own language, then the others in turn.
    val turn = remember { val own = Lang.current; listOf(own) + Lang.all.filter { it != own } }
    val hello = if (picks > 0) Lang.current.hello else turn[greeting % turn.size].hello
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(nav.scroll("first/language")).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 16.dp).clip(RoundedCornerShape(20.dp)).background(pal.s3).padding(horizontal = 24.dp, vertical = 10.dp).clearAndSetSemantics {}) { T(hello, 24, weight = 700, align = TextAlign.Center) }
            Mascot(Modifier.size(176.dp), waves = picks)
            T(tr("Choose your language"), 28, Modifier.padding(top = 8.dp).semantics { heading() }, weight = 600, align = TextAlign.Center)
            T(tr("You can change it later in Settings."), 16, Modifier.padding(top = 4.dp, bottom = 20.dp), pal.t2, align = TextAlign.Center)
            val context = androidx.compose.ui.platform.LocalContext.current
            Group(selectable = true) { for (l in Lang.all) radio(l.name, l.code == Lang.code) { Lang.choose(context, if (l.code == Lang.phoneLanguage(context)) null else l.code); picks++ } }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(pal.line))
        Btn(tr("Continue"), Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp), Kind.MAIN, big = true) { model.finishFirstStep() }
    }
}

/**
 * The little receiver, on a grid of 200 by 200. The arcs run towards its aerial: it only listens. [waves] counts the
 * choices made; each one makes it hop and wave for a moment.
 */
@Composable
fun Mascot(modifier: Modifier, waves: Int = 0) {
    val still = LocalStill.current
    val body = pal.pri; val dark = Color(0xFF17181B); val line = pal.t2; val face = Color(0xFFF4F1EA)
    val tones = listOf(pal.weakFill, pal.weakFill, pal.mediumFill, pal.mediumFill, pal.strongFill)
    val empty = Color(0xFF3A3B40)
    val hop = remember { Animatable(0f) }
    if (!still) LaunchedEffect(waves) { if (waves > 0) { hop.snapTo(0f); hop.animateTo(1f, tween(1200, easing = LinearEasing)); hop.snapTo(0f) } }
    val t = if (still) 0.62f else {
        val move = rememberInfiniteTransition(label = "mascot")
        val v by move.animateFloat(0f, 1f, infiniteRepeatable(tween(13_600, easing = LinearEasing), RepeatMode.Restart), label = "t")
        v
    }
    Canvas(modifier.clearAndSetSemantics {}) {
        val seconds = t * 13.6f
        val bob = if (still) 0f else 3f * sin(seconds * 2 * PI / 3.4).toFloat()
        val jump = if (hop.value > 0f) -14f * abs(sin(hop.value * 3 * PI)).toFloat() else 0f
        val wave = if (hop.value > 0f) -60f - 25f * sin(hop.value * 6 * PI).toFloat() else 0f
        val sway = if (still) 0f else 4f * sin(seconds * 2 * PI / 6.8).toFloat()
        val blink = !still && seconds % 3.4f > 3.25f
        val lit = if (still) 4 else (seconds % 3.4f / 3.4f * 6.5f).toInt().coerceAtMost(5)
        scale(size.minDimension / 200f, Offset.Zero) {
            // Feet stand still while the body bobs.
            for (x in listOf(78f, 122f)) drawLine(line, Offset(x, 164f + bob + jump), Offset(x, 182f + jump), 7f, StrokeCap.Round)
            for (x in listOf(72f, 122f)) drawRoundRect(line, Offset(x - 3f, 180f + jump), Size(20f, 8f), CornerRadius(4f))
            translate(0f, bob + jump) {
                drawLine(line, Offset(52f, 124f), Offset(32f, 142f), 7f, StrokeCap.Round)
                rotate(wave, Offset(148f, 124f)) { drawLine(line, Offset(148f, 124f), Offset(168f, 142f), 7f, StrokeCap.Round) }
                rotate(sway, Offset(122f, 78f)) {
                    drawLine(line, Offset(122f, 78f), Offset(138f, 38f), 5f, StrokeCap.Round)
                    arcs(Offset(138f, 38f), if (still) 0.35f else seconds % 1.7f / 1.7f, body)
                    drawCircle(tones.last(), 7f, Offset(138f, 38f))
                }
                drawRoundRect(body, Offset(50f, 78f), Size(100f, 92f), CornerRadius(26f))
                drawRoundRect(dark, Offset(62f, 92f), Size(76f, 44f), CornerRadius(14f))
                for (x in listOf(84f, 116f)) {
                    val h = if (blink) 2f else 14f
                    drawRoundRect(face, Offset(x - 4.5f, 110f - h / 2), Size(9f, h), CornerRadius(4.5f))
                }
                drawPath(Path().apply { moveTo(92f, 122f); quadraticTo(100f, 130f, 108f, 122f) }, face, style = Stroke(3f, cap = StrokeCap.Round))
                for (i in 0 until 5) drawRoundRect(if (i < lit) tones[i] else empty, Offset(66f + i * 14.4f, 144f), Size(10.4f, 13f), CornerRadius(3f))
            }
        }
    }
}

/** Two arcs that shrink towards the ball of the aerial, and get clearer as they arrive. */
private fun DrawScope.arcs(ball: Offset, part: Float, colour: Color) {
    for (shift in listOf(0f, 0.5f)) {
        val p = (part + shift) % 1f
        val r = 34f - 20f * p
        val c = colour.copy(alpha = 0.15f + 0.75f * p)
        drawArc(c, -45f, 90f, false, Offset(ball.x - r, ball.y - r), Size(2 * r, 2 * r), style = Stroke(3.5f, cap = StrokeCap.Round))
        drawArc(c, 135f, 90f, false, Offset(ball.x - r, ball.y - r), Size(2 * r, 2 * r), style = Stroke(3.5f, cap = StrokeCap.Round))
    }
}
