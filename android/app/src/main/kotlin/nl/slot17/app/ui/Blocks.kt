package nl.slot17.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.slot17.app.ActionState
import nl.slot17.app.show
import nl.slot17.core.Level
import nl.slot17.core.tr
import kotlin.math.roundToInt

@Composable
fun Sym(name: String, size: Dp = 24.dp, color: Color = pal.tx, modifier: Modifier = Modifier) =
    Icon(Icons17[name], null, modifier.size(size), tint = color)

fun iconOf(level: Level): String = when (level) { Level.OK -> "ok"; Level.WARN -> "warn"; Level.BAD -> "bad"; Level.IDLE -> "off" }

// ---- Groups of rows ----

/** The rows of one group, collected first so that each knows whether it is the first or the last. */
class GroupScope {
    internal class Entry(val flat: Boolean, val draw: @Composable () -> Unit)
    internal val entries = mutableListOf<Entry>()

    /** Any content as a row. */
    fun item(content: @Composable () -> Unit) { entries.add(Entry(false, content)) }
    internal fun info(content: @Composable () -> Unit) { entries.add(Entry(true, content)) }

    /** Opens a page or a sheet. */
    fun nav(label: String, value: String = "", sub: String = "", icon: String? = null, tone: Level? = null, enabled: Boolean = true, tap: () -> Unit) =
        item { RowLine(label, value, sub, icon, tone, chevron = "chevR", enabled = enabled, tap = tap) }

    /** Opens a choice. */
    fun pick(label: String, value: String, sub: String = "", enabled: Boolean = true, tap: () -> Unit) =
        item { RowLine(label, value, sub, chevron = "chevUD", enabled = enabled, tap = tap) }

    /** Does something here. */
    fun act(label: String, sub: String = "", icon: String? = null, danger: Boolean = false, enabled: Boolean = true, tap: () -> Unit) =
        item { RowLine(label, "", sub, icon, enabled = enabled, colour = if (danger) pal.strong else Color.Unspecified, weight = 500, tap = tap) }

    fun switch(label: String, on: Boolean, sub: String = "", enabled: Boolean = true, change: (Boolean) -> Unit) =
        item {
            Row(Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).rowSize(sub).alpha(if (enabled) 1f else 0.5f),
                verticalAlignment = Alignment.CenterVertically) {
                Labels(label, sub, Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = pal.onPri, checkedTrackColor = pal.pri,
                    uncheckedThumbColor = pal.outline, uncheckedTrackColor = pal.s4, uncheckedBorderColor = pal.outline))
            }
        }

    fun radio(label: String, on: Boolean, sub: String = "", enabled: Boolean = true, tap: () -> Unit) =
        item {
            Row(Modifier.fillMaxWidth().selectable(on, enabled = enabled, role = Role.RadioButton, onClick = tap).rowSize(sub),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(on, null, enabled = enabled, colors = RadioButtonDefaults.colors(selectedColor = pal.pri, unselectedColor = pal.t2))
                Spacer(Modifier.width(16.dp))
                Labels(label, sub, Modifier.weight(1f))
            }
        }

    /** A fact, not a button. */
    fun fact(label: String, value: String, sub: String = "", icon: String? = null, tone: Level? = null) = info { FactLine(label, value, sub, icon, tone) }

    /** One check: an icon and a word, and a page or sheet behind it when there is one. */
    fun check(level: Level, label: String, value: String, sub: String = "", icon: String = iconOf(level), tap: (() -> Unit)? = null) =
        if (tap != null) nav(label, value, sub, icon, level, tap = tap) else fact(label, value, sub, icon, level)

    fun note(text: String) = item { T(text, 14, Modifier.fillMaxWidth().padding(16.dp), pal.t2) }
}

/** How many letters a label and its value may have together on one line: fewer on a narrow phone. */
@Composable
private fun rowRoom() = minOf(LocalRowRoom.current, if (LocalConfiguration.current.screenWidthDp < 380) 26 else 32)

/** About how many letters wide a text is: a Chinese character takes the place of two. */
private fun room(text: String) = text.sumOf { if (Character.isIdeographic(it.code)) 2L else 1L }.toInt()

private fun Modifier.rowSize(sub: String) = heightIn(min = if (sub.isEmpty()) 56.dp else 72.dp).padding(horizontal = 16.dp, vertical = 8.dp)

@Composable
private fun Labels(label: String, sub: String, modifier: Modifier, colour: Color = Color.Unspecified, weight: Int = 400) {
    Column(modifier) {
        T(label, 16, color = if (colour == Color.Unspecified) pal.tx else colour, weight = weight)
        if (sub.isNotEmpty()) T(sub, 14, color = pal.t2)
    }
}

@Composable
private fun RowLine(label: String, value: String, sub: String, icon: String? = null, tone: Level? = null, chevron: String? = null,
                    enabled: Boolean = true, colour: Color = Color.Unspecified, weight: Int = 400, tap: () -> Unit) {
    // A long value goes under the label instead of squeezing it.
    val below = sub.isEmpty() && value.isNotEmpty() && (room(value) > 16 || LocalLargeText.current || room(value) + room(label) > rowRoom())
    val under = if (below) value else sub
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = tap).rowSize(under).alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Sym(icon, 24.dp, if (tone == null) pal.t2 else pal.of(tone)); Spacer(Modifier.width(16.dp)) }
        Labels(label, under, Modifier.weight(1f), colour, weight)
        if (!below && value.isNotEmpty()) { Spacer(Modifier.width(12.dp)); T(value, 14, color = pal.t2, align = TextAlign.End) }
        if (chevron != null) { Spacer(Modifier.width(8.dp)); Sym(chevron, 20.dp, pal.t3) }
    }
}

@Composable
private fun FactLine(label: String, value: String, sub: String, icon: String?, tone: Level?) {
    val long = room(value) > 22 || room(value) + room(label) > rowRoom() - 2 || LocalLargeText.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Sym(icon, 24.dp, if (tone == null) pal.t2 else pal.of(tone)); Spacer(Modifier.width(16.dp)) }
        Column(Modifier.weight(1f)) {
            T(label, 15, color = pal.tx)
            if (long && value.isNotEmpty()) T(value, 14, color = pal.t2)
            if (sub.isNotEmpty()) T(sub, 14, color = pal.t2)
        }
        if (!long && value.isNotEmpty()) { Spacer(Modifier.width(12.dp)); T(value, 15, color = pal.t2, align = TextAlign.End) }
    }
}

@Composable
fun GroupName(text: String, modifier: Modifier = Modifier) = T(text, 14, modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() }, pal.t2, 600)

@Composable
fun Section(header: String = "", footer: String = "", content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        if (header.isNotEmpty()) GroupName(header)
        content()
        if (footer.isNotEmpty()) T(footer, 14, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), pal.t2)
    }
}

/** Rows that belong together: buttons as separate blocks with small gaps, facts as one block with thin lines. */
@Composable
fun Group(header: String = "", footer: String = "", selectable: Boolean = false, rows: GroupScope.() -> Unit) {
    val entries = GroupScope().apply(rows).entries
    if (entries.isEmpty()) return
    val inSheet = LocalInSheet.current
    val back = if (inSheet) pal.s3 else pal.s1
    Section(header, footer) {
        if (entries.all { it.flat }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(back)) {
                entries.forEachIndexed { i, e ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(pal.line))
                    e.draw()
                }
            }
        } else Column(if (selectable) Modifier.selectableGroup() else Modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            entries.forEachIndexed { i, e -> Box(Modifier.fillMaxWidth().clip(groupShape(i, entries.size)).background(back)) { e.draw() } }
        }
    }
}

fun groupShape(i: Int, n: Int): Shape {
    val top = if (i == 0) 20.dp else 4.dp
    val bottom = if (i == n - 1) 20.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
fun Card17(modifier: Modifier = Modifier, colour: Color = if (LocalInSheet.current) pal.s3 else pal.s1, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colour).padding(padding), content = content)

/** Plain paragraphs, on the text edge. */
@Composable
fun Words(vararg paragraphs: String, head: String = "") {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (head.isNotEmpty()) T(head, 16, Modifier.semantics { heading() }, weight = 600)
        for (p in paragraphs) if (p.isNotEmpty()) T(p, 16, color = pal.t2)
    }
}

// ---- Buttons ----

enum class Kind { MAIN, TONAL, OUTLINE, DANGER, TEXT }

@Composable
fun Btn(label: String, modifier: Modifier = Modifier, kind: Kind = Kind.TONAL, icon: String? = null, enabled: Boolean = true, big: Boolean = false,
        tap: () -> Unit) {
    val back = when (kind) { Kind.MAIN -> pal.pri; Kind.TONAL -> pal.sec; else -> Color.Transparent }
    val front = when (kind) { Kind.MAIN -> pal.onPri; Kind.TONAL -> pal.onSec; Kind.DANGER -> pal.strong; else -> pal.tx }
    val border = when (kind) { Kind.OUTLINE -> pal.outline; Kind.DANGER -> pal.strong; else -> null }
    val shape = RoundedCornerShape(28.dp)
    Row(modifier.heightIn(min = if (big) 56.dp else 48.dp).alpha(if (enabled) 1f else 0.45f).clip(shape).background(back)
        .then(if (border != null) Modifier.border(BorderStroke(1.dp, border), shape) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = tap).padding(horizontal = if (kind == Kind.TEXT) 12.dp else 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Sym(icon, 20.dp, front); Spacer(Modifier.width(8.dp)) }
        T(label, if (big) 17 else 16, color = front, weight = 600, align = TextAlign.Center)
    }
}

/** Buttons under a group, next to each other while they fit. */
@Composable
fun Buttons(note: String = "", content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        if (note.isNotEmpty()) T(note, 14, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), pal.t2)
    }
}

/** A round 48 dp button with only an icon; [label] is what a screen reader says. */
@Composable
fun IconBtn(icon: String, label: String, modifier: Modifier = Modifier, colour: Color = pal.tx, back: Color = Color.Transparent, enabled: Boolean = true, tap: () -> Unit) {
    Box(modifier.size(48.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(back)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = null, onClick = tap).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) { Sym(icon, 24.dp, colour) }
}

/** One of a few, as connected buttons. */
@Composable
fun <X> Segments(options: List<Pair<X, String>>, chosen: X, modifier: Modifier = Modifier, enabled: Boolean = true, tap: (X) -> Unit) {
    val large = LocalLargeText.current
    @Composable fun one(i: Int, m: Modifier) {
        val (value, label) = options[i]
        val on = value == chosen
        val shape = when {
            on -> RoundedCornerShape(24.dp)
            large -> RoundedCornerShape(12.dp)
            i == 0 -> RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 8.dp, bottomEnd = 8.dp)
            i == options.size - 1 -> RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 24.dp, bottomEnd = 24.dp)
            else -> RoundedCornerShape(8.dp)
        }
        Box(m.heightIn(min = 48.dp).clip(shape).background(if (on) pal.pri else if (LocalInSheet.current) pal.s4 else pal.s2)
            .selectable(on, enabled = enabled, role = Role.RadioButton) { tap(value) }.padding(horizontal = if (options.size > 3 || label.split(' ').any { it.length > 10 }) 4.dp else 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            T(label, 14, color = if (on) pal.onPri else pal.tx, weight = 600, align = TextAlign.Center)
        }
    }
    if (large) Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) { options.indices.forEach { one(it, Modifier.fillMaxWidth()) } }
    else Row(modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        // With many options a long word gets more of the width than the short ones.
        options.indices.forEach { one(it, Modifier.weight(if (options.size > 3) room(options[it].second).coerceAtLeast(6).toFloat() else 1f).fillMaxHeight()) }
    }
}

/** A value with round minus and plus buttons beside the bar, because a thumb in a car misses a thin bar. */
@Composable
fun Adjust(label: String, value: Double, range: ClosedFloatingPointRange<Double>, step: Double, sub: String = "", text: (Double) -> String, change: (Double) -> Unit) {
    var held by remember(value) { mutableStateOf(value) }
    fun snap(v: Double) = (((v / step).roundToInt()) * step).coerceIn(range)
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            T(label, 16, Modifier.padding(end = 12.dp)); T(text(held), 16, color = pal.t2, weight = 600)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("minus", tr("{name}: less", "name" to label), back = pal.s4, enabled = value > range.start + 1e-9) { change(snap(value - step)) }
            Slider(held.toFloat(), { held = snap(it.toDouble()) }, Modifier.weight(1f).padding(horizontal = 8.dp)
                .semantics { contentDescription = label; stateDescription = text(held) },
                valueRange = range.start.toFloat()..range.endInclusive.toFloat(), onValueChangeFinished = { change(held) },
                colors = SliderDefaults.colors(thumbColor = pal.pri, activeTrackColor = pal.pri, inactiveTrackColor = pal.s4))
            IconBtn("plus", tr("{name}: more", "name" to label), back = pal.s4, enabled = value < range.endInclusive - 1e-9) { change(snap(value + step)) }
        }
        if (sub.isNotEmpty()) T(sub, 14, Modifier.padding(top = 4.dp), pal.t2)
    }
}

@Composable
fun Field(label: String, value: String, modifier: Modifier = Modifier, problem: String = "", hint: String = "", mono: Boolean = false, lines: Int = 1,
          keys: KeyboardOptions = KeyboardOptions.Default, change: (String) -> Unit) {
    Column(modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        T(label, 14, Modifier.padding(start = 16.dp, bottom = 8.dp).unread(), pal.t2, 600)
        BasicTextField(value, change, Modifier.fillMaxWidth().semantics { contentDescription = label; if (problem.isNotEmpty()) error(problem) },
            textStyle = TextStyle(color = pal.tx, fontSize = 16.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default, textDirection = TextDirection.Content),
            cursorBrush = SolidColor(pal.pri), singleLine = lines == 1, minLines = lines, keyboardOptions = keys) { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).background(pal.s2)
                .border(1.5.dp, if (problem.isEmpty()) pal.t3 else pal.strong, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 16.dp),
                contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty() && hint.isNotEmpty()) T(hint, 16, color = pal.t3)
                inner()
            }
        }
        if (problem.isNotEmpty()) Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            Sym("warn", 20.dp, pal.strong); Spacer(Modifier.width(8.dp)); T(problem, 14, color = pal.strong)
        }
    }
}

/** What an action on the Pi or the server came to. */
@Composable
fun ActionLine(state: ActionState, modifier: Modifier = Modifier) {
    if (state.text.isEmpty()) return
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Sym(if (state.busy) "wait" else iconOf(state.level), 20.dp, if (state.busy) pal.t2 else pal.of(state.level))
        Spacer(Modifier.width(8.dp))
        T(show(state.text), 14, Modifier.weight(1f), pal.t2)
    }
}

/** What needs attention now, with the one thing to do about it. */
@Composable
fun Notice(level: Level, icon: String, title: String, text: String, small: String = "", button: String = "", busy: Boolean = false,
           modifier: Modifier = Modifier, tap: () -> Unit = {}) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(pal.bgOf(level)).padding(16.dp)) {
        Row {
            Sym(icon, 28.dp, if (level == Level.IDLE) pal.tx else pal.of(level)); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(title, 20, Modifier.semantics { heading() }, weight = 600)
                T(text, 16, Modifier.padding(top = 4.dp))
                if (small.isNotEmpty()) T(small, 14, Modifier.padding(top = 4.dp), pal.t2)
            }
        }
        if (button.isNotEmpty()) Btn(button, Modifier.fillMaxWidth().padding(top = 12.dp), Kind.MAIN, enabled = !busy, tap = tap)
    }
}

@Composable
fun ProgressLine(label: String, part: Float) {
    Column(Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) { stateDescription = "${(part * 100).roundToInt()} %" }) {
        T(label, 14, color = pal.t2)
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(8.dp).clip(CircleShape).background(pal.s4)) {
            Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(pal.pri))
        }
    }
}

val LocalInSheet = androidx.compose.runtime.staticCompositionLocalOf { false }
