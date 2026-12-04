package com.bompotis.etesian.launcher.standby

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import com.bompotis.etesian.launcher.WeatherIcon
import android.view.View
import com.bompotis.etesian.launcher.N9

/**
 * The standby block: the battery glyph, the clock, the user's lines and the notification icons, in one colour on black,
 * drawn where [fx], [fy] (0..1 of the free space) put it. Sizes from the user's N9 with Billboard (n9px x 0.64 = dp):
 * a 104px light clock, 22px lines 33px apart, a 176 x 10 battery bar, a 32 x 22 battery glyph
 * (drawn a little larger, 27 x 16.5 dp, to keep the N9's proportion to the clock). Shared by
 * [StandbyDream] and the settings page's preview.
 */
class StandbyView(ctx: Context) : View(ctx) {
    var config = StandbyConfig()
        set(c) { field = c; requestLayout(); invalidate() }
    var values: Map<String, String> = emptyMap()
        set(v) { field = v; invalidate() }
    /** The notification icons: each app's icon and how many it has. */
    var icons: List<Pair<Drawable, Int>> = emptyList()
        set(v) { field = v; invalidate() }
    /** A message or missed-call alert, its count, and the animation's phase (null: still). */
    var alert: Triple<StandbyArt.AlertKind, Int, Float?>? = null
        set(v) { field = v; invalidate() }
    /** The picture behind the block, and how far it is shifted against burn-in. */
    var picture: android.graphics.Bitmap? = null
        set(v) { field = v; invalidate() }
    var pictureShift = 0f to 0f
    var fx = 0.5f
    var fy = 0.35f
    /** The preview draws smaller. */
    var scale = 1f
        set(s) { field = s; invalidate() }

    private val d get() = resources.displayMetrics.density * scale
    private val sp get() = resources.displayMetrics.scaledDensity * scale
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = N9.FONT_LIGHT }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = N9.FONT }
    private val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = N9.FONT_LIGHT }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = N9.FONT }
    private val picPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 170 }   // behind the clock, a step back
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    /** What is drawn, top to bottom. */
    private sealed class Row { abstract val h: Float; abstract val w: Float }
    private class TextRow(val text: String, val paint: Paint, override val h: Float) : Row() { override val w = paint.measureText(text) }
    private class BarRow(val pct: Int, override val w: Float, override val h: Float) : Row()
    private class GlyphRow(override val w: Float, override val h: Float) : Row()
    private class DotClockRow(val text: String, val cell: Float, override val w: Float) : Row() { override val h = cell * 8 }
    private class RingClockRow(val text: String, val date: String, val r: Float) : Row() { override val w = r * 2.3f; override val h = r * 2.3f }
    private class AlertRow(override val w: Float) : Row() { override val h = w * 1.15f }
    private class IconsRow(override val w: Float, override val h: Float) : Row()
    /** A line with the weather in it: the Events view's weather picture, then the line's text. */
    private class WeatherRow(val icon: Drawable, val text: String, val paint: Paint, val size: Float, override val h: Float) : Row() {
        override val w = size + size * 0.3f + paint.measureText(text)
    }
    private class Gap(override val h: Float) : Row() { override val w = 0f }

    private fun rows(): List<Row> {
        val c = config
        clockPaint.color = c.color; linePaint.color = c.color; stroke.color = c.color; fill.color = c.color
        clockPaint.textSize = 66 * d
        linePaint.textSize = c.size * sp
        val lineH = linePaint.textSize * c.spacing / 100f
        val out = mutableListOf<Row>()
        if (c.battery) { out += GlyphRow(27 * d, 16.5f * d); out += Gap(4 * d) }
        var ringDate = false
        if (c.clock) {
            val t = values["time"].orEmpty()
            when (c.clockStyle) {
                StandbyConfig.ClockStyle.N9 -> out += TextRow(t, clockPaint, clockPaint.textSize * 1.05f)
                StandbyConfig.ClockStyle.BIG -> {
                    bigPaint.color = c.color; bigPaint.textSize = 96 * d; out += TextRow(t, bigPaint, bigPaint.textSize * 1.05f)
                }
                StandbyConfig.ClockStyle.DOTS -> { val cell = 7 * d; out += DotClockRow(t, cell, StandbyArt.dotsWidth(t, cell)) }
                StandbyConfig.ClockStyle.RING -> {
                    // the date sits inside the ring, under the time, as on the Sleeping Screen
                    out += RingClockRow(t, values["date_compact"].orEmpty(), 78 * d); ringDate = true
                }
            }
            // The N9 (owner's photo 2026-12-04): the notification icons and their counts right under the time.
            if (c.icons && icons.isNotEmpty()) { out += Gap(8 * d); out += IconsRow(iconsWidth(), 22 * d) }
            out += Gap(if (c.lines.isEmpty()) 6 * d else 30 * d)
        }
        alert?.let { if (c.alerts) { out += AlertRow(150 * d); out += Gap(10 * d) } }
        // With no lines: the N9's own, the compact date under the clock.
        val lines = c.lines.ifEmpty { if (ringDate) emptyList() else listOf(StandbyConfig.Line(listOf(StandbyConfig.Part.Item("date_compact")))) }
        for (l in lines) {
            val bar = l.parts.size == 1 && (l.parts[0] as? StandbyConfig.Part.Item)?.id == StandbyItems.BAR
            if (bar) {
                val pct = values[StandbyItems.BAR]?.toIntOrNull()
                if (pct != null) { out += BarRow(pct, 113 * d, lineH) } else if (l.empty.isNotBlank()) out += TextRow(l.empty, linePaint, lineH)
                continue
            }
            val text = StandbyItems.text(l, values)
            val sky = values[StandbyItems.WEATHER]?.split('|')
            if (text != null && sky != null && sky.size >= 3 && l.parts.any { (it as? StandbyConfig.Part.Item)?.id == StandbyItems.WEATHER }) {
                val size = linePaint.textSize * 1.9f
                val icon = WeatherIcon(sky[0].toIntOrNull() ?: -1, sky[1] != "0").apply {
                    colorFilter = android.graphics.PorterDuffColorFilter(c.color, android.graphics.PorterDuff.Mode.SRC_IN) }
                out += WeatherRow(icon, text, linePaint, size, maxOf(lineH, size * 1.15f))
                continue
            }
            (text ?: l.empty).takeIf { it.isNotBlank() }?.let { out += TextRow(it, linePaint, lineH) }
        }
        // With no clock the icons close the block.
        if (!c.clock && c.icons && icons.isNotEmpty()) { out += Gap(12 * d); out += IconsRow(iconsWidth(), 22 * d) }
        return out
    }

    private fun iconsWidth(): Float = icons.sumOf { (_, n) -> (18 * d + 4 * d + linePaint.measureText("$n") + 14 * d).toDouble() }.toFloat() - 14 * d

    /** The block's size, for moving it. */
    fun blockSize(): Pair<Float, Float> { val r = rows(); return (r.maxOfOrNull { it.w } ?: 0f) to r.sumOf { it.h.toDouble() }.toFloat() }

    override fun onDraw(c: Canvas) {
        picture?.let { b ->
            // fills the view's width, centred, nudged each minute against burn-in
            val sc = width.toFloat() / b.width
            c.save(); c.translate(pictureShift.first * d, (height - b.height * sc) / 2 + pictureShift.second * d); c.scale(sc, sc)
            c.drawBitmap(b, 0f, 0f, picPaint); c.restore()
        }
        val rows = rows()
        // Tests (setprop log.tag.EtesianStandby DEBUG): the block's rows, top to bottom.
        if (android.util.Log.isLoggable("EtesianStandby", android.util.Log.DEBUG))
            android.util.Log.d("EtesianStandby", "rows=" + rows.filter { it !is Gap }.joinToString(",") { it.javaClass.simpleName })
        val bw = rows.maxOfOrNull { it.w } ?: return
        val bh = rows.sumOf { it.h.toDouble() }.toFloat()
        val left = (width - bw).coerceAtLeast(0f) * fx
        var y = (height - bh).coerceAtLeast(0f) * fy
        for (r in rows) {
            val x = when (config.align) {
                StandbyConfig.Align.LEFT -> left
                StandbyConfig.Align.CENTRE -> left + (bw - r.w) / 2
                StandbyConfig.Align.RIGHT -> left + bw - r.w
            }
            when (r) {
                is TextRow -> c.drawText(r.text, x, y + r.h * 0.5f - (r.paint.ascent() + r.paint.descent()) / 2, r.paint)
                is BarRow -> {
                    val top = y + (r.h - 6 * d) / 2
                    stroke.strokeWidth = 1 * d
                    c.drawRect(x + 0.5f * d, top + 0.5f * d, x + r.w - 0.5f * d, top + 6 * d - 0.5f * d, stroke)
                    c.drawRect(x, top, x + r.w * r.pct / 100f, top + 6 * d, fill)
                }
                is GlyphRow -> drawBattery(c, x, y, r.w, r.h)
                is DotClockRow -> StandbyArt.drawDots(c, r.text, x, y, r.cell, fill)
                is RingClockRow -> {
                    val cx = x + r.w / 2; val cy = y + r.h / 2
                    StandbyArt.drawRing(c, cx, cy, r.r, 1.1f * d, fill)
                    clockPaint.textSize = r.r * 0.62f
                    c.drawText(r.text, cx - clockPaint.measureText(r.text) / 2, cy + clockPaint.textSize * 0.25f, clockPaint)
                    datePaint.color = config.color; datePaint.textSize = r.r * 0.2f
                    c.drawText(r.date, cx - datePaint.measureText(r.date) / 2, cy + r.r * 0.48f, datePaint)
                }
                is AlertRow -> alert?.let { (k, n, ph) -> StandbyArt.drawAlert(c, k, n, x, y, r.w, ph, fill, linePaint) }
                is WeatherRow -> {
                    val top = (y + (r.h - r.size) / 2).toInt()
                    r.icon.setBounds(x.toInt(), top, (x + r.size).toInt(), top + r.size.toInt()); r.icon.draw(c)
                    c.drawText(r.text, x + r.size * 1.3f, y + r.h * 0.5f - (r.paint.ascent() + r.paint.descent()) / 2, r.paint)
                }
                is IconsRow -> {
                    var ix = x
                    for ((icon, n) in icons) {
                        val s = (18 * d).toInt()
                        icon.setBounds(ix.toInt(), (y + (r.h - s) / 2).toInt(), ix.toInt() + s, (y + (r.h + s) / 2).toInt())
                        icon.setTint(config.color); icon.draw(c)
                        ix += s + 4 * d
                        c.drawText("$n", ix, y + r.h / 2 - (linePaint.ascent() + linePaint.descent()) / 2, linePaint)
                        ix += linePaint.measureText("$n") + 14 * d
                    }
                }
                is Gap -> {}
            }
            y += r.h
        }
    }

    private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = android.graphics.Color.BLACK
        strokeCap = Paint.Cap.BUTT; strokeJoin = Paint.Join.MITER
    }

    /**
     * The N9's battery glyph, measured from the user's N9 (n9-ref/billboard/user-standby.png) in units of a 22nd of its
     * height: a 33 x 22 body with a 3-unit outline, a 1-unit gap, the fill inside, and a 3 x 7 nub. Charging, a plug is
     * cut out of the fill; full on a charger, the tick (2.2 units thick) is, both in black.
     */
    private fun drawBattery(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val u = h / 22f
        val pct = values["battery"]?.toIntOrNull()
        fill.style = Paint.Style.FILL
        // outline: the body less its inside
        val body = RectF(x, y, x + 33 * u, y + 22 * u)
        val hole = RectF(body.left + 3 * u, body.top + 3 * u, body.right - 3 * u, body.bottom - 3 * u)
        val outline = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRoundRect(body, u, u, android.graphics.Path.Direction.CW); addRect(hole, android.graphics.Path.Direction.CW)
        }
        c.drawPath(outline, fill)
        c.drawRect(body.right, y + 8 * u, body.right + 3 * u, y + 15 * u, fill)
        if (pct == null) return
        val inner = RectF(hole.left + u, hole.top + u, hole.right - u, hole.bottom - u)
        c.drawRect(inner.left, inner.top, inner.left + inner.width() * pct.coerceIn(0, 100) / 100f, inner.bottom, fill)
        when (values[StandbyItems.MARK]) {
            // Full on a charger: the tick cut into the fill.
            "tick" -> {
                tick.strokeWidth = 2.2f * u
                c.drawPath(android.graphics.Path().apply {
                    moveTo(x + 10 * u, y + 10.5f * u); lineTo(x + 14 * u, y + 14 * u); lineTo(x + 21 * u, y + 7 * u)
                }, tick)
            }
            // Charging (the N9, owner's photo 2026-12-04): a plug pointing at the nub, black where it crosses the fill and
            // in the glyph's colour over the empty part, so it shows at any level.
            "plug" -> {
                val plug = android.graphics.Path().apply {
                    addRect(x + 6 * u, y + 10.2f * u, x + 12 * u, y + 11.8f * u, android.graphics.Path.Direction.CW)          // cord
                    addRoundRect(RectF(x + 11 * u, y + 7 * u, x + 19 * u, y + 15 * u), 2 * u, 2 * u, android.graphics.Path.Direction.CW) // head
                    addRect(x + 19 * u, y + 8.4f * u, x + 24 * u, y + 9.9f * u, android.graphics.Path.Direction.CW)        // prongs
                    addRect(x + 19 * u, y + 12.1f * u, x + 24 * u, y + 13.6f * u, android.graphics.Path.Direction.CW)
                }
                val split = inner.left + inner.width() * pct.coerceIn(0, 100) / 100f
                c.save(); c.clipRect(inner.left, inner.top, split, inner.bottom); c.drawPath(plug, cut); c.restore()
                c.save(); c.clipRect(split, inner.top, inner.right, inner.bottom); c.drawPath(plug, fill); c.restore()
            }
        }
    }
}
