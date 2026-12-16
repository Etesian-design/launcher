package com.bompotis.etesian.launcher.platform

import android.app.ActivityTaskManager
import android.app.WindowConfiguration
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager

/**
 * Snapping by layout (etesian-design XZones and XLayoutPicker, 21-desktop.md): while a window is dragged by its title
 * bar, Shift shows the current layout's numbered zones, the one under the pointer lit; dragging to the top edge drops
 * the snap layouts picker. Letting go over a zone puts the window there. Super+Z opens the picker for the focused
 * window: a click, or a layout's number then a zone's, snaps it; Esc closes.
 */
class SnapZones(base: Context, private val displayId: Int) {
    companion object {
        private const val TAG = "EtesianSnap"
        /** KeyGestureEvent.KEY_GESTURE_TYPE_ETESIAN_SNAP_LAYOUTS (frameworks patch). */
        const val GESTURE_SNAP_LAYOUTS = 1001
        private const val ACCENT = 0xFF0067BC.toInt()
        private const val GAP_DP = 8f
        private const val PREF = "snap_layout"

        class Layout(val label: String, val zones: List<RectF>)
        private fun r(x: Float, y: Float, w: Float, h: Float) = RectF(x, y, x + w, y + h)
        val LAYOUTS = listOf(
            Layout("1/2 + 1/2", listOf(r(0f, 0f, .5f, 1f), r(.5f, 0f, .5f, 1f))),
            Layout("Three columns", listOf(r(0f, 0f, 1 / 3f, 1f), r(1 / 3f, 0f, 1 / 3f, 1f), r(2 / 3f, 0f, 1 / 3f, 1f))),
            Layout("2/3 + 1/3", listOf(r(0f, 0f, 2 / 3f, 1f), r(2 / 3f, 0f, 1 / 3f, 1f))),
            Layout("Focus centre", listOf(r(0f, 0f, .25f, 1f), r(.25f, 0f, .5f, 1f), r(.75f, 0f, .25f, 1f))),
            Layout("Main + stack", listOf(r(0f, 0f, .5f, 1f), r(.5f, 0f, .5f, .5f), r(.5f, .5f, .5f, .5f))),
            Layout("Quarters", listOf(r(0f, 0f, .5f, .5f), r(.5f, 0f, .5f, .5f), r(0f, .5f, .5f, .5f), r(.5f, .5f, .5f, .5f))),
        )
    }

    private val ctx: Context = base.createWindowContext(
        base.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId),
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL, null)
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val main = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("desktop", Context.MODE_PRIVATE)
    private var layout: Int
        get() = prefs.getInt(PREF, 0).coerceIn(0, LAYOUTS.lastIndex)
        set(v) { prefs.edit().putInt(PREF, v).apply() }

    fun stop() = hide()

    // ---------- the work area and zones ----------

    /** The monitor less the menu bar and a dock that reserves its edge, with the design's gap. */
    private fun area(): Rect {
        val m = wm.currentWindowMetrics
        val ins = m.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.tappableElement())
        val b = m.bounds
        return Rect(b.left + ins.left, b.top + ins.top, b.right - ins.right, b.bottom - ins.bottom)
    }

    private fun zones(l: Int, a: Rect = area()): List<Rect> {
        val g = dp(GAP_DP)
        return LAYOUTS[l].zones.map { z ->
            val x0 = a.left + z.left * a.width(); val x1 = a.left + z.right * a.width()
            val y0 = a.top + z.top * a.height(); val y1 = a.top + z.bottom * a.height()
            Rect((x0 + if (z.left == 0f) g else g / 2).toInt(), (y0 + if (z.top == 0f) g else g / 2).toInt(),
                (x1 - if (z.right >= .999f) g else g / 2).toInt(), (y1 - if (z.bottom >= .999f) g else g / 2).toInt())
        }
    }

    private fun snap(task: Int, to: Rect) {
        Log.i(TAG, "task $task to $to")
        // After the shell has finished its own drop (its edge snap or maximise), so ours is the last word.
        main.postDelayed({
            runCatching { ActivityTaskManager.getService().resizeTask(task, to, ActivityTaskManager.RESIZE_MODE_USER) }
                .onFailure { Log.w(TAG, "resize", it) }
        }, 350)
    }

    // ---------- dragging a window (the shell reports its header drags) ----------

    fun onDrag(task: Int, x: Float, y: Float, meta: Int, phase: Int) {
        when (phase) {
            0 -> {
                val top = y <= area().top + dp(6f)
                val shift = meta and KeyEvent.META_SHIFT_ON != 0
                when {
                    top -> { hideZones(); showPicker(interactive = false).hover(x, y) }
                    shift -> { hidePicker(); showZones().hover(x, y) }
                    else -> { picker?.takeIf { !it.interactive }?.let { p -> if (p.contains(x, y)) p.hover(x, y) else hidePicker() }; hideZones() }
                }
            }
            else -> {
                if (phase == 1) {
                    zonesView?.hot?.let { snap(task, zones(layout)[it]) }
                    picker?.takeIf { !it.interactive }?.hot?.let { (l, z) -> layout = l; snap(task, zones(l)[z]) }
                }
                if (picker?.interactive != true) hide()
            }
        }
    }

    // ---------- Super+Z ----------

    /** The picker for the window in front on this display. */
    fun showPickerForFocused() {
        val t = runCatching { ActivityTaskManager.getService().getTasks(10, false, false, displayId) }.getOrNull()
            ?.firstOrNull { it.isVisible && it.configuration.windowConfiguration.windowingMode == WindowConfiguration.WINDOWING_MODE_FREEFORM &&
                it.topActivity?.packageName != ctx.packageName } ?: return
        if (picker?.interactive == true) { hidePicker(); return }
        hidePicker()
        showPicker(interactive = true).onPick = { l, z -> layout = l; snap(t.taskId, zones(l)[z]); hidePicker() }
    }

    // ---------- the views ----------

    private var zonesView: ZonesView? = null
    private var picker: PickerView? = null

    private fun hide() { hideZones(); hidePicker() }
    private fun hideZones() { zonesView?.let { runCatching { wm.removeView(it) } }; zonesView = null }
    private fun hidePicker() { picker?.let { runCatching { wm.removeView(it) } }; picker = null }

    private fun params(touchable: Boolean, w: Int, h: Int) = WindowManager.LayoutParams(w, h,
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun showZones(): ZonesView = zonesView ?: ZonesView(zones(layout)).also { v ->
        zonesView = v
        runCatching { wm.addView(v, params(false, -1, -1).apply { title = "EtesianSnapZones" }) }.onFailure { Log.w(TAG, "zones", it) }
    }

    private fun showPicker(interactive: Boolean): PickerView = picker?.takeIf { it.interactive == interactive } ?: run {
        hidePicker()
        val v = PickerView(interactive)
        picker = v
        val w = dp(640f).toInt(); val h = v.wantHeight()
        val a = area()
        runCatching {
            wm.addView(v, params(interactive, w, h).apply {
                title = "EtesianSnapLayouts"
                x = a.left + (a.width() - w) / 2; y = a.top + dp(10f).toInt()
            })
            v.x0 = a.left + (a.width() - w) / 2f; v.y0 = a.top + dp(10f)
            if (interactive) v.requestFocus()
        }.onFailure { Log.w(TAG, "picker", it) }
        v
    }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    /** XZones: the layout's zones, numbered, the hot one in the accent colour with "Release to snap here". */
    private inner class ZonesView(val rects: List<Rect>) : View(ctx) {
        var hot: Int? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        fun hover(x: Float, y: Float) {
            val h = rects.indexOfFirst { it.contains(x.toInt(), y.toInt()) }.takeIf { it >= 0 }
            if (h != hot) { hot = h; invalidate() }
        }

        override fun onDraw(c: Canvas) {
            val r = dp(8f)
            rects.forEachIndexed { i, z ->
                val f = RectF(z)
                val isHot = i == hot
                fill.color = if (isHot) 0x6B0067BC else 0x73000000
                c.drawRoundRect(f, r, r, fill)
                line.strokeWidth = dp(if (isHot) 3f else 2f)
                line.color = if (isHot) ACCENT else 0x8C0067BC.toInt()
                c.drawRoundRect(f, r, r, line)
                text.textAlign = Paint.Align.CENTER
                text.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                text.textSize = dp(120f); text.alpha = 190
                c.drawText("${i + 1}", f.centerX(), f.centerY() + dp(40f), text)
                text.alpha = 255
                if (isHot) {
                    text.typeface = Typeface.DEFAULT_BOLD; text.textSize = dp(13f)
                    val cap = "Release to snap here · ${z.width()} × ${z.height()}"
                    val tw = text.measureText(cap) + dp(28f)
                    fill.color = 0x8C000000.toInt()
                    c.drawRoundRect(f.centerX() - tw / 2, f.centerY() + dp(70f), f.centerX() + tw / 2, f.centerY() + dp(102f), dp(16f), dp(16f), fill)
                    c.drawText(cap, f.centerX(), f.centerY() + dp(91f), text)
                }
            }
        }
    }

    /** XLayoutPicker: the six layouts as small cards of zones; the zone under the pointer lit. */
    private inner class PickerView(val interactive: Boolean) : View(ctx) {
        var x0 = 0f; var y0 = 0f
        var hot: Pair<Int, Int>? = null
        var onPick: ((Int, Int) -> Unit)? = null
        private var typedLayout = -1
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pad = dp(18f); private val head = dp(46f); private val cellH = dp(90f); private val lab = dp(26f); private val gapY = dp(14f)
        private val foot = if (interactive) dp(34f) else 0f

        init { isFocusable = interactive; isFocusableInTouchMode = interactive }

        fun wantHeight() = (pad + head + 2 * (cellH + lab) + gapY + foot + pad).toInt()

        private fun cell(i: Int): RectF {
            val cols = 3; val gx = dp(16f)
            val w = (width.takeIf { it > 0 } ?: dp(640f).toInt()) - 2 * pad
            val cw = (w - gx * (cols - 1)) / cols
            val l = pad + (i % cols) * (cw + gx); val t = pad + head + (i / cols) * (cellH + lab + gapY)
            return RectF(l, t, l + cw, t + cellH)
        }

        private fun mini(l: Int, z: Int): RectF {
            val c = cell(l); val q = LAYOUTS[l].zones[z]; val inset = dp(3f)
            return RectF(c.left + q.left * c.width() + inset, c.top + q.top * c.height() + inset,
                c.left + q.right * c.width() - inset, c.top + q.bottom * c.height() - inset)
        }

        private fun at(x: Float, y: Float): Pair<Int, Int>? {
            for (l in LAYOUTS.indices) for (z in LAYOUTS[l].zones.indices) if (mini(l, z).contains(x, y)) return l to z
            return null
        }

        fun contains(sx: Float, sy: Float) = sx >= x0 && sy >= y0 && sx <= x0 + width && sy <= y0 + height + dp(40f)

        /** Pointer at screen (sx, sy) while dragging. */
        fun hover(sx: Float, sy: Float) {
            val h = at(sx - x0, sy - y0)
            if (h != hot) { hot = h; invalidate() }
        }

        override fun onHoverEvent(e: MotionEvent): Boolean {
            val h = at(e.x, e.y); if (h != hot) { hot = h; invalidate() }; return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { hidePicker(); return true }
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val h = at(e.x, e.y)
                if (h != null) onPick?.invoke(h.first, h.second)
                else if (e.x < 0 || e.y < 0 || e.x > width || e.y > height) hidePicker()
            }
            return true
        }

        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.action != KeyEvent.ACTION_UP) return true
            when {
                e.keyCode == KeyEvent.KEYCODE_ESCAPE || e.keyCode == KeyEvent.KEYCODE_BACK -> hidePicker()
                e.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    val n = e.keyCode - KeyEvent.KEYCODE_1
                    if (typedLayout < 0) { if (n <= LAYOUTS.lastIndex) { typedLayout = n; hot = n to 0; invalidate() } }
                    else if (n < LAYOUTS[typedLayout].zones.size) onPick?.invoke(typedLayout, n)
                }
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            fill.color = 0xF51E1E1E.toInt()
            c.drawRoundRect(0f, 0f, w, h, dp(8f), dp(8f), fill)
            fill.color = 0x29FFFFFF
            c.drawRoundRect(0f, 0f, w, h, dp(8f), dp(8f), Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = 1f })
            text.textAlign = Paint.Align.LEFT; text.color = Color.WHITE
            text.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); text.textSize = dp(24f)
            c.drawText("Snap layouts", pad, pad + dp(24f), text)
            text.typeface = Typeface.DEFAULT; text.textSize = dp(12f); text.color = 0x99FFFFFF.toInt()
            text.textAlign = Paint.Align.RIGHT
            c.drawText("Super+Z", w - pad, pad + dp(20f), text)
            text.textAlign = Paint.Align.LEFT
            LAYOUTS.forEachIndexed { l, lay ->
                val cell = cell(l)
                if (hot?.first == l) { fill.color = 0x14FFFFFF; c.drawRoundRect(cell.left - dp(8f), cell.top - dp(8f), cell.right + dp(8f), cell.bottom + lab, dp(8f), dp(8f), fill) }
                lay.zones.indices.forEach { z ->
                    fill.color = if (hot == l to z) ACCENT else 0x38FFFFFF
                    c.drawRoundRect(mini(l, z), dp(5f), dp(5f), fill)
                }
                text.color = 0x99FFFFFF.toInt(); text.textSize = dp(11f)
                c.drawText("${l + 1}  ${lay.label}", cell.left, cell.bottom + dp(18f), text)
            }
            if (interactive) {
                text.color = 0x99FFFFFF.toInt(); text.textSize = dp(11f)
                c.drawText("1–6 layout, then zone number  ·  Shift while dragging: show zones  ·  Esc cancel", pad, h - pad, text)
            }
            text.color = Color.WHITE
        }
    }
}
