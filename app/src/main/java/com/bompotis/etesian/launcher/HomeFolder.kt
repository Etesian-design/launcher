package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * A Home view's folder (2026-12-28, owner): not the Applications view's lit tile and its panel under a notch, but a tray
 * of dark glass, Belle's panel in the N9's squircle. Larger than one cell its applications are on it, each a tap away
 * ([HomeFolderTray]); one cell is the same glass with them small ([icon]). Open, it is a panel of that glass in the
 * middle of the view ([FolderPanel]).
 */
internal object HomeFolder {
    private const val RIM = 0x40FFFFFF
    const val TRAY_CORNER_DP = 52f
    private fun glass(ctx: Context, top: Int, bottom: Int, cornerDp: Float) =
        FieldDrawable(intArrayOf(top, bottom), RIM, ctx.resources.displayMetrics.density, ctx.dp(cornerDp).toFloat(), shade = false)

    fun tray(ctx: Context): Drawable = glass(ctx, 0x99505258.toInt(), 0x99202226.toInt(), TRAY_CORNER_DP)
    fun panel(ctx: Context): Drawable = glass(ctx, 0xF53A3C42.toInt(), 0xF5202226.toInt(), 60f)

    /** How many fit on a tray of [w] × [h] with places [pitch] apart: columns and rows, at least one of each. */
    fun places(w: Int, h: Int, pitch: Int): Pair<Int, Int> = max(1, w / max(1, pitch)) to max(1, h / max(1, pitch))

    /** Of [n] applications on [places] places: how many are shown as themselves; the rest share the last place. */
    fun direct(n: Int, places: Int) = if (n <= places) n else places - 1

    /** One cell: the glass in the icons' own shape with up to nine small icons, or four larger ones. */
    fun icon(ctx: Context, apps: List<Bitmap>, px: Int): Bitmap {
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        tray(ctx).apply { (this as FieldDrawable).setBounds(0, 0, px, px); draw(c) }
        small(c, apps, 0f, 0f, px.toFloat())
        return out
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    fun small(c: Canvas, apps: List<Bitmap>, x: Float, y: Float, s: Float) {
        val n = if (apps.size <= 4) 2 else 3
        val pad = s * 0.17f; val gap = s * 0.06f
        val each = (s - 2 * pad - (n - 1) * gap) / n
        apps.take(n * n).forEachIndexed { i, b ->
            val l = x + pad + (i % n) * (each + gap); val t = y + pad + (i / n) * (each + gap)
            c.drawBitmap(b, null, RectF(l, t, l + each, t + each), smooth)
        }
    }
}

/** A folder larger than one cell: the glass with its applications to start, the last place opening the rest, its name below. */
@SuppressLint("ViewConstructor")
internal class HomeFolderTray(ctx: Context, name: String, private val apps: List<AppInfo>, gridIcon: Int, nameSp: Float, names: Boolean,
                              private val launch: (AppInfo, View) -> Unit, private val open: () -> Unit) : ViewGroup(ctx) {
    private val icon = (gridIcon * 0.8f).toInt()
    private val pitch = icon + dp(7f)
    private val pad = dp(7f)
    private val tray = View(ctx).apply { background = HomeFolder.tray(ctx) }
    private val label = TextView(ctx).apply {
        text = name; textSize = nameSp; setTextColor(N9.TEXT); typeface = N9.FONT; gravity = Gravity.CENTER_HORIZONTAL
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4f), 0, dp(2f))
        visibility = if (names) VISIBLE else GONE
    }
    /** The glass alone, without the name under it. */
    val trayHeight get() = tray.height
    private var cols = 0
    private var rows = 0
    /** The places on the tray: applications, then what opens the rest. */
    private var cells: List<View> = emptyList()
    private val dots = HashMap<View, AppInfo>()
    private var noteMode = Badges.OFF
    private var count: (AppInfo) -> Int = { 0 }

    init {
        contentDescription = name
        addView(tray); addView(label)
        setOnClickListener { open() }
    }

    private fun fill(c: Int, r: Int) {
        if (c == cols && r == rows) return
        cols = c; rows = r
        cells.forEach(::removeView); dots.clear()
        val direct = HomeFolder.direct(apps.size, c * r)
        cells = apps.take(direct).map { a -> Place(a).also { v -> dots[v] = a; v.setOnClickListener { launch(a, v) } } } +
            (if (direct < apps.size) listOf(Rest(apps.drop(direct)).also { it.setOnClickListener { open() } }) else emptyList())
        cells.forEach { addView(it); it.alpha = if (dimmed) 0.5f else 1f }
    }

    private inner class Place(val app: AppInfo) : ImageView(context) {
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        init { tag = "icon"; setImageBitmap(app.icon); contentDescription = app.label; scaleType = ScaleType.FIT_CENTER }
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (noteMode == Badges.OFF || count(app) <= 0) return
            val r = dp(6f).toFloat()
            dot.color = N9.BACKGROUND; c.drawCircle(width - r, r, r, dot)
            dot.color = N9.ACCENT; c.drawCircle(width - r, r, r - dp(1.5f), dot)
        }
    }

    private inner class Rest(val list: List<AppInfo>) : View(context) {
        init { contentDescription = "${list.size} more" }
        override fun onDraw(c: Canvas) {
            val s = width.toFloat() * 1.16f; val o = (width - s) / 2
            HomeFolder.small(c, list.map { it.icon }, o, o, s)
        }
    }

    /** A dot on each application that has notifications ([Badges]): a number would hide so small an icon. */
    fun notes(mode: String, count: (AppInfo) -> Int) { noteMode = mode; this.count = count; cells.forEach { it.invalidate() } }

    private var dimmed = false
    fun dim(on: Boolean) { dimmed = on; (cells + label).forEach { it.alpha = if (on) 0.5f else 1f } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec); val h = MeasureSpec.getSize(heightMeasureSpec)
        fun exactly(n: Int) = MeasureSpec.makeMeasureSpec(max(0, n), MeasureSpec.EXACTLY)
        label.measure(exactly(w), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val inner = h - (if (label.visibility == GONE) 0 else label.measuredHeight)
        val (c, r) = HomeFolder.places(w - 2 * pad, inner - 2 * pad, pitch)
        fill(c, r)
        tray.measure(exactly(w), exactly(inner))
        val s = min(icon, min((w - 2 * pad) / c, (inner - 2 * pad) / r))
        cells.forEach { it.measure(exactly(s), exactly(s)) }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val inner = tray.measuredHeight
        tray.layout(0, 0, r - l, inner)
        if (label.visibility != GONE) label.layout(0, inner, r - l, inner + label.measuredHeight)
        val cw = (r - l - 2 * pad) / max(1, cols); val ch = (inner - 2 * pad) / max(1, rows)
        cells.forEachIndexed { i, v ->
            val x = pad + (i % cols) * cw + (cw - v.measuredWidth) / 2; val y = pad + (i / cols) * ch + (ch - v.measuredHeight) / 2
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }
}
