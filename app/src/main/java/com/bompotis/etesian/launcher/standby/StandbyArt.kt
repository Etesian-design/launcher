package com.bompotis.etesian.launcher.standby

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The standby screen's art, after Symbian's Sleeping Screen and Lumia's Glance Background: a dot-matrix clock (round
 * pixels), the dotted ring around a clock, the animated alert for new messages and missed calls (a big glyph of dots
 * with rings pulsing out), and pictures made of dots. Few pixels are lit, so an AMOLED screen stays cheap to run.
 */
object StandbyArt {
    // ---------------------------------------------------------------- dot-matrix digits, 5 x 7
    private val GLYPHS = mapOf(
        '0' to listOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
        '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
        '2' to listOf("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
        '3' to listOf("11111", "00010", "00100", "00010", "00001", "10001", "01110"),
        '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
        '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
        '6' to listOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
        '7' to listOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
        '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
        '9' to listOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
        ':' to listOf("0", "0", "1", "0", "1", "0", "0"),
        ' ' to listOf("0", "0", "0", "0", "0", "0", "0"),
    )

    /** Width of [text] in dot-matrix cells of [cell] px (a cell's gap included). */
    fun dotsWidth(text: String, cell: Float) = text.sumOf { (GLYPHS[it] ?: GLYPHS[' ']!!)[0].length + 1 } * cell - cell

    /** [text] in round pixels, [cell] px apart, top-left at [x], [y]; seven cells tall. */
    fun drawDots(c: Canvas, text: String, x: Float, y: Float, cell: Float, p: Paint) {
        var cx = x
        for (ch in text) {
            val g = GLYPHS[ch] ?: GLYPHS[' ']!!
            for ((r, row) in g.withIndex()) for ((k, bit) in row.withIndex())
                if (bit == '1') c.drawCircle(cx + k * cell + cell / 2, y + r * cell + cell / 2, cell * 0.38f, p)
            cx += (g[0].length + 1) * cell
        }
    }

    /** A ring of dots round [cx], [cy] (the Sleeping Screen's clock face). */
    fun drawRing(c: Canvas, cx: Float, cy: Float, r: Float, dot: Float, p: Paint, count: Int = 60) {
        for (i in 0 until count) {
            val a = 2 * PI * i / count
            c.drawCircle(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), if (i % 5 == 0) dot * 1.6f else dot, p)
        }
    }

    // ---------------------------------------------------------------- alerts
    enum class AlertKind { MESSAGE, CALL }

    /**
     * A new message's envelope or a missed call's handset, drawn in dots in a [size] square at [x], [y], with three
     * dotted rings: [phase] 0..1 moves them outwards (the arrival animation), null holds them still.
     */
    fun drawAlert(c: Canvas, kind: AlertKind, count: Int, x: Float, y: Float, size: Float, phase: Float?, p: Paint, text: Paint) {
        val cx = x + size / 2; val cy = y + size / 2
        val dot = size / 60f
        val alpha = p.alpha
        for (k in 0 until 3) {
            val t = ((phase ?: 0.5f) + k / 3f) % 1f
            val r = size * (0.28f + 0.22f * t)
            p.alpha = (alpha * (if (phase == null) 0.55f else 1f - t)).toInt().coerceIn(0, 255)
            drawRing(c, cx, cy, r, dot * (1.2f - 0.4f * t), p, (36 + k * 8))
        }
        p.alpha = alpha
        val g = size * 0.42f
        val step = dot * 2.6f
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
            val n = max(1, (hypot(x1 - x0, y1 - y0) / step).toInt())
            for (i in 0..n) c.drawCircle(x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n, dot * 0.9f, p)
        }
        when (kind) {
            AlertKind.MESSAGE -> {
                val l = cx - g / 2; val r = cx + g / 2; val t = cy - g * 0.33f; val b = cy + g * 0.33f
                line(l, t, r, t); line(r, t, r, b); line(r, b, l, b); line(l, b, l, t)
                line(l, t, cx, cy + g * 0.05f); line(cx, cy + g * 0.05f, r, t)
            }
            AlertKind.CALL -> {
                // a handset: two ear pieces joined by an arc
                val w = g * 0.5f
                for (i in 0..12) {
                    val a = PI * (0.15 + 0.7 * i / 12)
                    c.drawCircle(cx + (w * cos(a + PI)).toFloat(), cy + (w * 0.7f * sin(a + PI)).toFloat() + g * 0.12f, dot * 0.9f, p)
                }
                for (s in listOf(-1, 1)) {
                    val ex = cx + s * w * 0.95f; val ey = cy + g * 0.2f
                    line(ex - g * 0.12f, ey, ex + g * 0.12f, ey); line(ex - g * 0.12f, ey + g * 0.12f, ex + g * 0.12f, ey + g * 0.12f)
                }
            }
        }
        if (count > 1) c.drawText("$count", cx, y + size + text.textSize * 0.2f, text.apply { textAlign = Paint.Align.CENTER })
        text.textAlign = Paint.Align.LEFT
    }

    // ---------------------------------------------------------------- pictures
    enum class PictureStyle { DOTS, TINT }

    private fun dir(ctx: Context) = File(ctx.filesDir, "standby").apply { mkdirs() }
    fun file(ctx: Context, name: String) = File(dir(ctx), name)

    /** Turns the photo at [uri] into a standby picture (dots in its colours, or the standby colour in three tones). */
    fun fromPhoto(ctx: Context, uri: Uri, style: PictureStyle, color: Int): String? = runCatching {
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }
            ?: return null
        save(ctx, convert(ctx, src, style, color))
    }.getOrNull()

    /** A picture drawn from nothing: "rings" (dotted circles) or "stars" (a sky of dots). */
    fun pattern(ctx: Context, name: String, color: Int): String {
        val (w, h) = size(ctx)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val d = ctx.resources.displayMetrics.density
        when (name) {
            "rings" -> for (k in 1..9) { p.alpha = 220 - k * 20; drawRing(c, w / 2f, h * 0.62f, k * w / 16f, 1.3f * d, p, 20 + k * 14) }
            else -> { val r = Random(7); repeat(260) { p.alpha = 60 + r.nextInt(190); c.drawCircle(r.nextFloat() * w, r.nextFloat() * h, d * (0.6f + r.nextFloat() * 1.4f), p) } }
        }
        return save(ctx, b)
    }

    fun load(ctx: Context, name: String): Bitmap? = runCatching { BitmapFactory.decodeFile(file(ctx, name).path) }.getOrNull()
    fun delete(ctx: Context, name: String) { file(ctx, name).delete() }

    private fun size(ctx: Context): Pair<Int, Int> {
        val m = ctx.resources.displayMetrics
        return min(m.widthPixels, m.heightPixels) to max(m.widthPixels, m.heightPixels)
    }

    private fun save(ctx: Context, b: Bitmap): String {
        val name = "pic-${System.currentTimeMillis()}.png"
        file(ctx, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }

    /**
     * Dots: the photo on a grid of 3.5 dp cells, each a round dot as large as the cell is bright, in the cell's colour
     * made brighter, with edges counted as bright so outlines show (the Sleeping Screen's flower). Tint: three tones of
     * the standby colour, dark parts black (Glance Background's silhouettes).
     */
    fun convert(ctx: Context, src: Bitmap, style: PictureStyle, color: Int): Bitmap {
        val (w, h) = size(ctx)
        val d = ctx.resources.displayMetrics.density
        val cell = 3.5f * d
        val cols = (w / cell).toInt(); val rows = (h / cell).toInt()
        // the photo scaled to cover the screen, one pixel per cell
        val s = max(cols.toFloat() / src.width, rows.toFloat() / src.height)
        val sw = (src.width * s).toInt().coerceAtLeast(cols); val sh = (src.height * s).toInt().coerceAtLeast(rows)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val ox = (sw - cols) / 2; val oy = (sh - rows) / 2
        val lum = Array(rows) { y -> FloatArray(cols) { x -> val px = small.getPixel(x + ox, y + oy)
            (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f } }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (y in 0 until rows) for (x in 0 until cols) {
            val l = lum[y][x]
            val edge = if (x in 1 until cols - 1 && y in 1 until rows - 1)
                (hypot(lum[y][x + 1] - lum[y][x - 1], lum[y + 1][x] - lum[y - 1][x]) * 2.2f).coerceAtMost(1f) else 0f
            when (style) {
                PictureStyle.DOTS -> {
                    // only bright subjects and edges: flat mid tones drop out, so few pixels are lit
                    val bright = ((l - 0.5f) / 0.5f).coerceIn(0f, 1f)
                    val v = max(bright * bright * 0.7f, edge)
                    if (v < 0.18f) continue
                    val px = small.getPixel(x + ox, y + oy)
                    val hsv = FloatArray(3).also { Color.colorToHSV(px, it) }
                    hsv[1] = min(1f, hsv[1] * 1.4f); hsv[2] = 1f
                    p.color = Color.HSVToColor(hsv)
                    c.drawCircle(x * cell + cell / 2, y * cell + cell / 2, cell * 0.42f * v, p)
                }
                PictureStyle.TINT -> {
                    val tone = when { l > 0.62f -> 1f; l > 0.34f -> 0.5f; else -> 0f }
                    if (tone == 0f) continue
                    p.color = color; p.alpha = (tone * 230).toInt()
                    c.drawRect(x * cell, y * cell, x * cell + cell * 0.82f, y * cell + cell * 0.82f, p)
                }
            }
        }
        return out
    }
}
