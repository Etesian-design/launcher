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
import kotlin.math.sqrt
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
    fun fromPhoto(ctx: Context, uri: Uri, style: PictureStyle, color: Int, amount: Int = 0): String? = runCatching {
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }
            ?: return null
        save(ctx, convert(ctx, src, style, color, amount))
    }.getOrNull()

    /** The patterns offered, after the Sleeping Screen's and Glance Background's pictures (drawn here, in dots). */
    val PATTERNS = listOf("rings" to "Rings", "stars" to "Stars", "flower" to "Flower", "skyline" to "Skyline",
        "dandelion" to "Dandelion", "bamboo" to "Bamboo", "waves" to "Waves", "leaf" to "Leaf", "owl" to "Owl")

    /** A picture drawn from nothing, in dots of [color] (rings, stars, flower, skyline, dandelion, bamboo, waves, leaf, owl). */
    fun pattern(ctx: Context, name: String, color: Int): String {
        val (w, h) = size(ctx)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val d = ctx.resources.displayMetrics.density
        val r = Random(name.hashCode())
        val dot = 1.3f * d
        fun dotted(x0: Float, y0: Float, x1: Float, y1: Float, gap: Float = 4.5f * d, rad: Float = dot) {
            val n = max(1, (hypot(x1 - x0, y1 - y0) / gap).toInt())
            for (i in 0..n) c.drawCircle(x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n, rad, p)
        }
        val cx = w / 2f
        when (name) {
            "rings" -> for (k in 1..9) { p.alpha = 220 - k * 20; drawRing(c, cx, h * 0.62f, k * w / 16f, dot, p, 20 + k * 14) }
            "stars" -> repeat(260) { p.alpha = 60 + r.nextInt(190); c.drawCircle(r.nextFloat() * w, r.nextFloat() * h, d * (0.6f + r.nextFloat() * 1.4f), p) }
            "flower" -> {
                // petals of dots out from a dotted heart, lower right, like the Sleeping Screen's flower
                val fx = w * 0.62f; val fy = h * 0.72f; val R = w * 0.42f
                for (k in 0 until 14) {
                    val a = 2 * PI * k / 14 + 0.2
                    for (j in 0..22) {
                        val t = j / 22f; val wv = sin(t * PI).toFloat() * R * 0.11f
                        for (s in -2..2) {
                            val off = s / 2f * wv
                            val x = fx + (cos(a) * R * t - sin(a) * off).toFloat(); val y = fy + (sin(a) * R * t + cos(a) * off).toFloat()
                            p.alpha = (255 * (0.35f + 0.65f * t)).toInt(); c.drawCircle(x, y, dot * (0.6f + t * 0.6f), p)
                        }
                    }
                }
                p.alpha = 255; for (k in 0 until 40) { val a = r.nextFloat() * 2 * PI; val rr = r.nextFloat() * R * 0.12f
                    c.drawCircle(fx + (cos(a) * rr).toFloat(), fy + (sin(a) * rr).toFloat(), dot, p) }
            }
            "skyline" -> {
                // towers on a line and their reflection below, Glance Background's city
                val base = h * 0.68f
                var x = w * 0.04f
                while (x < w * 0.96f) {
                    val bw = w * (0.06f + r.nextFloat() * 0.07f); val bh = h * (0.05f + r.nextFloat() * 0.16f)
                    for (side in listOf(-1f, 1f)) {
                        p.alpha = if (side < 0) 230 else 90
                        val top = base + side * bh
                        val yy = floatArrayOf(min(base, top), max(base, top))
                        var gy = yy[0]; while (gy <= yy[1]) { var gx = x; while (gx <= x + bw) { c.drawCircle(gx, gy, dot * 0.9f, p); gx += 4.5f * d }; gy += 4.5f * d }
                    }
                    x += bw + 3 * d
                }
                // the tall mast
                p.alpha = 230; dotted(cx, base, cx, base - h * 0.36f); c.drawCircle(cx, base - h * 0.22f, 9 * d, p.apply { style = Paint.Style.STROKE; strokeWidth = dot })
                p.style = Paint.Style.FILL
            }
            "dandelion" -> {
                val fx = w * 0.55f; val fy = h * 0.5f
                dotted(fx, fy, fx - w * 0.05f, h * 0.95f)
                for (k in 0 until 70) {
                    val a = r.nextFloat() * 2 * PI; val L = w * (0.18f + r.nextFloat() * 0.06f)
                    val ex = fx + (cos(a) * L).toFloat(); val ey = fy + (sin(a) * L).toFloat()
                    p.alpha = 120; dotted(fx, fy, ex, ey, 6 * d, dot * 0.6f)
                    p.alpha = 255; for (j in 0 until 5) { val b2 = a + (j - 2) * 0.25; c.drawCircle(ex + (cos(b2) * 5 * d).toFloat(), ey + (sin(b2) * 5 * d).toFloat(), dot * 0.7f, p) }
                }
                p.alpha = 160; repeat(6) { val sx = r.nextFloat() * w * 0.4f; val sy = r.nextFloat() * h * 0.3f; c.drawCircle(sx, sy, dot, p); dotted(sx, sy, sx + 10 * d, sy + 12 * d, 4 * d, dot * 0.5f) }
            }
            "bamboo" -> for (k in 0 until 4) {
                val x0 = w * (0.18f + k * 0.2f) + r.nextFloat() * 10 * d; val lean = (r.nextFloat() - 0.5f) * w * 0.08f
                p.alpha = 200 - k * 25
                dotted(x0, h.toFloat(), x0 + lean, h * (0.15f + r.nextFloat() * 0.2f), 4 * d, dot * 1.4f)
                var y = h * 0.9f
                while (y > h * 0.3f) {
                    val t = (h - y) / h; val nx = x0 + lean * t / 0.8f
                    c.drawRect(nx - 5 * d, y, nx + 5 * d, y + dot, p)
                    if (r.nextFloat() < 0.5f) { val s = if (r.nextBoolean()) 1 else -1; dotted(nx, y, nx + s * w * 0.12f, y - h * 0.03f, 4 * d, dot) }
                    y -= h * (0.07f + r.nextFloat() * 0.04f)
                }
            }
            "waves" -> for (k in 0 until 9) {
                val y0 = h * (0.55f + k * 0.045f); p.alpha = 70 + k * 20
                var x = 0f; while (x < w) { c.drawCircle(x, y0 + (sin(x / w * 2 * PI * 2 + k * 0.7) * h * 0.012f).toFloat(), dot, p); x += 5 * d - k * 0.25f * d }
            }
            "leaf" -> {
                val fx = cx; val top = h * 0.32f; val bot = h * 0.82f; val half = w * 0.26f
                var y = top
                while (y <= bot) {
                    val t = (y - top) / (bot - top); val wv = sin(t * PI).toFloat() * half
                    p.alpha = 255; c.drawCircle(fx - wv, y, dot, p); c.drawCircle(fx + wv, y, dot, p)
                    y += 4.5f * d
                }
                dotted(fx, top, fx, bot + h * 0.05f)
                for (k in 1..7) { val y0 = top + (bot - top) * k / 8f; val wv = sin(k / 8f * PI).toFloat() * half
                    p.alpha = 150; dotted(fx, y0, fx - wv * 0.9f, y0 - h * 0.04f); dotted(fx, y0, fx + wv * 0.9f, y0 - h * 0.04f) }
            }
            "owl" -> {
                // a perched owl in rows of dots: round body, two big eyes, ear tufts, a branch
                val ox = w * 0.5f; val oy = h * 0.66f; val bw = w * 0.22f; val bh = h * 0.15f
                var y = oy - bh
                while (y < oy + bh) {
                    val t = (y - (oy - bh)) / (2 * bh); val half = sin(t * PI).toFloat().let { sqrt(it) } * bw
                    var x = ox - half
                    while (x <= ox + half) { p.alpha = (110 + 120 * t).toInt(); c.drawCircle(x, y, dot * 0.9f, p); x += 5 * d }
                    y += 5 * d
                }
                p.alpha = 255
                for (s in listOf(-1, 1)) {
                    val ex = ox + s * bw * 0.42f; val ey = oy - bh * 0.62f
                    c.drawCircle(ex, ey, bw * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.BLACK })
                    drawRing(c, ex, ey, bw * 0.3f, dot, p, 26); drawRing(c, ex, ey, bw * 0.16f, dot, p, 14); c.drawCircle(ex, ey, dot * 2.5f, p)
                    dotted(ox + s * bw * 0.55f, oy - bh * 0.92f, ox + s * bw * 0.85f, oy - bh * 1.35f)
                }
                dotted(ox - bw * 0.06f, oy - bh * 0.4f, ox, oy - bh * 0.25f); dotted(ox + bw * 0.06f, oy - bh * 0.4f, ox, oy - bh * 0.25f)
                p.alpha = 180; dotted(w * 0.1f, oy + bh + 4 * d, w * 0.92f, oy + bh - 6 * d, 4 * d, dot * 1.3f)
            }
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
    fun convert(ctx: Context, src: Bitmap, style: PictureStyle, color: Int, amount: Int = 0): Bitmap {
        val (w, h) = size(ctx)
        val d = ctx.resources.displayMetrics.density
        // few: a coarse grid and only the brightest parts, so the screen stays mostly black
        val cell = floatArrayOf(6f, 4.5f, 3.5f)[amount.coerceIn(0, 2)] * d
        val floor = floatArrayOf(0.3f, 0.22f, 0.18f)[amount.coerceIn(0, 2)]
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
                    if (v < floor) continue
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
