package nl.slot17.app

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import nl.slot17.app.ui.DarkPalette
import nl.slot17.app.ui.Icons17
import nl.slot17.app.ui.Tone
import nl.slot17.core.Meters

/**
 * The tile on the car's screen, one family with the iPhone's Live Activity on CarPlay: a near-black ground, the channel
 * large in white, its level in a badge, the sound in a round one, and here ten rising capsules as the meter. Drawn on a
 * field of 480 by 480, the size Android Auto asks for. It stays dark by day and by night. As in the app an idle radio's
 * bars are hollow, and an urgent level has a white line round the tile: the kinds differ without their colours.
 */
object CarPicture {
    data class Other(val channel: String, val level: String, val tone: Tone)
    /** Without a [channel] it is a message: the icon, the words and empty bars. */
    data class Look(val title: String, val channel: String = "", val level: String = "", val time: String = "", val strength: Double? = null,
                    val tone: Tone = Tone.OLD, val urgentLevel: Double = 50.0, val others: List<Other> = emptyList(), val icon: String = "ant",
                    val sub: String = "", /** On the phone's steady clock. */ val heardAt: Double = 0.0)

    private const val FIELD = 480f
    private const val EDGE = 30f
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val p = DarkPalette

    private fun fill(t: Tone): Color = when (t) {
        Tone.WEAK -> p.weakFill; Tone.MEDIUM -> p.mediumFill; Tone.STRONG, Tone.URGENT -> p.strongFill; Tone.IDLE -> p.idleFill; Tone.OLD -> p.t3
    }
    private fun words(t: Tone): Color = when (t) {
        Tone.WEAK -> p.weak; Tone.MEDIUM -> p.medium; Tone.STRONG, Tone.URGENT -> p.strong; Tone.IDLE -> p.idle; Tone.OLD -> p.t2
    }

    fun draw(look: Look, size: Int, rtl: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.scale(size / FIELD, size / FIELD)
        val tile = RectF(3f, 3f, FIELD - 3f, FIELD - 3f)
        c.drawRoundRect(tile, 44f, 44f, paint(p.s1).apply { shader = LinearGradient(0f, 0f, 0f, FIELD, 0xFF24262B.toInt(), 0xFF111215.toInt(), Shader.TileMode.CLAMP) })
        val urgent = look.tone == Tone.URGENT && look.channel.isNotEmpty()
        c.drawRoundRect(tile, 44f, 44f, paint(if (urgent) p.tx else Color(0x24FFFFFF)).apply { style = Paint.Style.STROKE; strokeWidth = if (urgent) 6f else 2f })
        if (look.channel.isEmpty()) message(c, look, rtl) else reading(c, look, rtl)
        return bitmap
    }

    private fun reading(c: Canvas, look: Look, rtl: Boolean) {
        val wide = FIELD - 2 * EDGE
        badge(c, look.icon, look.tone, if (rtl) EDGE + 36f else FIELD - EDGE - 36f, 72f, 36f)
        val channel = line(c, look.channel, 74f, bold, p.tx, 98f, atEnd = false, rtl, wide * 0.5f)
        pill(c, look.title, look.tone, EDGE + channel + 16f, wide - channel - 16f - 72f - 14f, 72f, rtl)
        val lit = look.strength?.let { Meters.level(it, look.urgentLevel) } ?: 0
        bars(c, RectF(EDGE, 138f, FIELD - EDGE, 322f), lit, look.tone)
        val time = line(c, look.time, 32f, medium, p.t2, 392f, atEnd = true, rtl, wide * 0.48f)
        line(c, look.level, 58f, bold, words(look.tone), 392f, atEnd = false, rtl, wide - time - 18f)
        // The next two channels, each with its colour as a dot: hollow for an idle radio.
        val half = wide / 2
        look.others.forEachIndexed { i, o ->
            val from = EDGE + (if (rtl) 1 - i else i) * half
            c.drawCircle(if (rtl) from + half - 9f else from + 9f, 435f, 8f, paint(fill(o.tone)).apply { if (o.tone == Tone.IDLE) { style = Paint.Style.STROKE; strokeWidth = 3f } })
            val t = text(31f, medium, p.t2)
            val said = "${o.channel}  ${o.level}"
            fit(t, said, half - 36f)
            t.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            c.drawText(said, if (rtl) from + half - 26f else from + 26f, 445f, t)
        }
    }

    /** What the level is called: black on white when urgent, black on violet for an idle radio, else tinted. */
    private fun pill(c: Canvas, words: String, tone: Tone, start: Float, room: Float, middle: Float, rtl: Boolean) {
        val solid = tone == Tone.URGENT || tone == Tone.IDLE
        val t = text(27f, bold, if (solid) Color(0xFF121316) else words(tone))
        fit(t, words, room - 28f)
        val w = t.measureText(words) + 28f
        val left = if (rtl) FIELD - start - w else start
        c.drawRoundRect(RectF(left, middle - 21f, left + w, middle + 21f), 21f, 21f,
            paint(if (tone == Tone.URGENT) p.tx else if (solid) fill(tone) else fill(tone).copy(alpha = 0.2f)))
        t.textAlign = Paint.Align.CENTER
        c.drawText(words, left + w / 2, middle - (t.ascent() + t.descent()) / 2, t)
    }

    private fun badge(c: Canvas, icon: String, tone: Tone, x: Float, y: Float, r: Float) {
        c.drawCircle(x, y, r, paint(fill(tone).copy(alpha = 0.22f)))
        c.save(); c.translate(x - r * 0.58f, y - r * 0.58f); c.scale(r * 1.16f / 24f, r * 1.16f / 24f); glyph(c, icon, words(tone).toArgb()); c.restore()
    }

    private fun message(c: Canvas, look: Look, rtl: Boolean) {
        badge(c, look.icon, look.tone, FIELD / 2, 86f, 50f)
        bars(c, RectF(EDGE, 166f, FIELD - EDGE, 286f), 0, Tone.OLD)
        val wide = (FIELD - 2 * EDGE).toInt()
        val high = if (look.sub.isEmpty()) 130 else 92
        var letters = 48f
        var block: StaticLayout
        do {
            val t = text(letters, bold, if (look.tone == Tone.OLD) p.tx else words(look.tone))
            block = StaticLayout.Builder.obtain(look.title, 0, look.title.length, t, wide).setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR).setIncludePad(false).setMaxLines(3)
                .setEllipsize(TextUtils.TruncateAt.END).build()
            letters -= 3f
        } while (letters > 27f && (block.height > high || cut(block)))
        c.save(); c.translate(EDGE, 308f + (high - block.height) / 2); block.draw(c); c.restore()
        if (look.sub.isNotEmpty()) {
            val t = text(30f, medium, p.t2).apply { textAlign = Paint.Align.CENTER }
            fit(t, look.sub, wide.toFloat())
            c.drawText(look.sub, FIELD / 2, 434f, t)
        }
    }

    private fun cut(l: StaticLayout) = l.getEllipsisCount(l.lineCount - 1) > 0 ||
        // A word broken over two lines reads badly: the letters get smaller first.
        (0 until l.lineCount - 1).any { i -> val e = l.getLineEnd(i); e in 1 until l.text.length && l.text[e - 1].code < 0x2E80 && l.text[e - 1].isLetter() && l.text[e].isLetter() }

    private fun bars(c: Canvas, area: RectF, lit: Int, tone: Tone) {
        val gap = 11f
        val w = (area.width() - 9 * gap) / 10
        val colour = fill(tone)
        for (i in 0 until 10) {
            val h = area.height() * (0.3f + 0.7f * i / 9)
            val x = area.left + i * (w + gap)
            val r = RectF(x, area.bottom - h, x + w, area.bottom)
            if (i >= lit) { c.drawRoundRect(r, w / 2, w / 2, paint(p.s4).apply { alpha = 190 }); continue }
            if (tone == Tone.IDLE) {
                r.inset(2.5f, 2.5f)
                c.drawRoundRect(r, w / 2, w / 2, paint(colour).apply { style = Paint.Style.STROKE; strokeWidth = 5f })
                continue
            }
            // A soft light round the lit capsules, and a little brighter at the top.
            c.drawRoundRect(r, w / 2, w / 2, paint(colour.copy(alpha = 0.35f)).apply { maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL) })
            c.drawRoundRect(r, w / 2, w / 2, paint(colour).apply { shader = LinearGradient(0f, r.top, 0f, r.bottom, lerp(colour, Color.White, 0.2f).toArgb(), colour.toArgb(), Shader.TileMode.CLAMP) })
        }
    }

    /** One line at the start or the end side, smaller where it would not fit. Gives its width. */
    private fun line(c: Canvas, words: String, size: Float, face: Typeface, colour: Color, y: Float, atEnd: Boolean, rtl: Boolean, room: Float): Float {
        val t = text(size, face, colour)
        fit(t, words, room)
        val right = atEnd != rtl
        t.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText(words, if (right) FIELD - EDGE else EDGE, y, t)
        return t.measureText(words)
    }

    private fun fit(t: TextPaint, words: String, room: Float) { val w = t.measureText(words); if (w > room) t.textSize *= room / w }
    private fun text(size: Float, face: Typeface, colour: Color) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = face; color = colour.toArgb() }
    private fun paint(colour: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour.toArgb() }

    fun icon(name: String, size: Int, colour: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it); c.scale(size / 24f, size / 24f); glyph(c, name, colour)
    }

    private fun glyph(c: Canvas, name: String, colour: Int) {
        for (part in Icons17.parts(name)) {
            val path = PathParser.createPathFromPathData(part.drop(1)) ?: continue
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
            if (part[0] == 'F') path.fillType = Path.FillType.EVEN_ODD
            else pen.apply { style = Paint.Style.STROKE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            c.drawPath(path, pen)
        }
    }
}
