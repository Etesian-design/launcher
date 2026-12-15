package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder

/**
 * Etesian settings → Desktop: the desktop menu as a small screen of its panes, as the home screen's deck is for the
 * phone. Hold a pane and drag it to another place; drag one from Add a pane into the screen, or tap it to add it at
 * the end. Tap a pane to move it or take it away. Open windows always stays; it takes the room the others leave.
 * Every change is saved at once ([DesktopPanes]).
 */
class DesktopPanesView(ctx: Context) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private fun px(v: Float) = (v * d).toInt()
    private var order = DesktopPanes.order(ctx)
    private val screen = LinearLayout(ctx)
    /** The monitor's size in dp: a connected one, else this display (a PC's). */
    private val monitorDp: Pair<Float, Float> = run {
        val dm = ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
        val disp = dm.displays.firstOrNull { it.displayId != android.view.Display.DEFAULT_DISPLAY && it.isValid }
            ?: dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics().also { disp.getRealMetrics(it) }
        val w = maxOf(m.widthPixels, m.heightPixels) / m.density; val h = minOf(m.widthPixels, m.heightPixels) / m.density
        w to h
    }
    private val monitor = object : android.widget.FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w).coerceAtMost(px(720f))
            val height = (width * monitorDp.second / monitorDp.first).toInt()
            setMeasuredDimension(width, height)
            val bar = (height * 28f / monitorDp.second).toInt().coerceAtLeast(px(6f))
            screen.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height - bar, MeasureSpec.EXACTLY))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // Under the menu bar, as the menu opens.
            val bar = (height * 28f / monitorDp.second).toInt().coerceAtLeast(px(6f))
            screen.layout(0, bar, r - l, b - t)
            if (screen.paddingTop != 0) screen.setPadding(0, 0, 0, 0)
        }
        private val bp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        init { setWillNotDraw(false); setBackgroundColor(0xFF000000.toInt()); clipToOutline = true
            background = GradientDrawable().apply { setColor(0xFF000000.toInt()); cornerRadius = px(6f).toFloat(); setStroke(px(2f), 0xFF47484C.toInt()) } }
        override fun dispatchDraw(c: android.graphics.Canvas) {
            super.dispatchDraw(c)
            // The menu bar over the top and the dock floating on the left, as on the monitor.
            val bar = (height * 28f / monitorDp.second)
            bp.color = 0xFF000000.toInt(); c.drawRect(0f, 0f, width.toFloat(), bar, bp)
            bp.color = 0xFFDDDDDD.toInt(); c.drawRoundRect(bar * 0.6f, bar * 0.35f, bar * 2.2f, bar * 0.65f, 2f, 2f, bp)
            c.drawRoundRect(width - bar * 3f, bar * 0.35f, width - bar * 0.6f, bar * 0.65f, 2f, 2f, bp)
            val s = width / monitorDp.first
            val dw = 56 * s; val dh = 9 * 46 * s; val dx = 8 * s; val dy = (height - dh) / 2
            bp.color = 0xCC3A3B40.toInt(); c.drawRoundRect(dx, dy, dx + dw, dy + dh, 12 * s, 12 * s, bp)
            for (i in 0 until 9) { bp.color = PaneArt.ICON[i % 8]; val y = dy + 6 * s + i * 46 * s; c.drawRoundRect(dx + 8 * s, y, dx + dw - 8 * s, y + 40 * s, 10 * s, 10 * s, bp) }
            // The monitor's frame.
            bp.style = android.graphics.Paint.Style.STROKE; bp.strokeWidth = px(2f).toFloat(); bp.color = 0xFF47484C.toInt()
            c.drawRoundRect(1f, 1f, width - 1f, height - 1f, px(6f).toFloat(), px(6f).toFloat(), bp)
            bp.style = android.graphics.Paint.Style.FILL
        }
    }
    private val tray = LinearLayout(ctx)
    private val trayNote = TextView(ctx)

    init {
        orientation = VERTICAL
        setPadding(px(16f), px(4f), px(16f), px(20f))
        contentDescription = "Desktop panes"
        addView(note("The desktop menu (Super, or the dock's first button), left to right. Hold a pane to move it; tap it for more."),
            LayoutParams(-1, -2).apply { bottomMargin = px(8f) })
        screen.orientation = HORIZONTAL
        // The monitor's own shape: its menu bar, its dock, and the panes at their real widths.
        monitor.addView(screen, android.widget.FrameLayout.LayoutParams(-1, -1).apply { topMargin = 0 })
        addView(monitor, LayoutParams(-1, -2))
        dropZone(screen, toScreen = true)
        addView(header("Add a pane"), LayoutParams(-1, -2).apply { topMargin = px(16f) })
        trayNote.apply { textSize = 12f; setTextColor(DIM); typeface = N9.FONT }
        addView(trayNote, LayoutParams(-1, -2).apply { bottomMargin = px(6f) })
        tray.orientation = HORIZONTAL
        tray.setPadding(px(6f), px(8f), px(6f), px(8f))
        tray.minimumHeight = px(56f)
        tray.background = GradientDrawable().apply { cornerRadius = px(12f).toFloat(); setStroke(px(1f), 0xFF47484C.toInt(), px(6f).toFloat(), px(4f).toFloat()) }
        addView(tray, LayoutParams(-1, -2))
        dropZone(tray, toScreen = false)
        addView(TextView(ctx).apply {
            text = "Back to defaults"; textSize = 14f; setTextColor(N9.TEXT); typeface = N9.FONT
            setPadding(px(16f), px(8f), px(16f), px(8f))
            background = GradientDrawable().apply { setColor(0xFF26272A.toInt()); cornerRadius = px(99f).toFloat(); setStroke(px(1f), 0xFF47484C.toInt()) }
            setOnClickListener { save(listOf(DesktopPanes.EVENTS, DesktopPanes.WINDOWS, DesktopPanes.APPS)) }
        }, LayoutParams(-2, -2).apply { topMargin = px(14f) })
        refresh()
    }

    private fun note(t: String) = TextView(context).apply { text = t; textSize = 12f; setTextColor(DIM); typeface = N9.FONT }
    private fun header(t: String) = TextView(context).apply { text = t; textSize = 15f; setTextColor(N9.TEXT); typeface = N9.FONT; setPadding(0, 0, 0, px(4f)) }

    private fun save(list: List<String>) {
        order = list.let { if (DesktopPanes.WINDOWS in it) it else it + DesktopPanes.WINDOWS }
        DesktopPanes.set(context, order)
        refresh()
    }

    private fun refresh() {
        screen.removeAllViews()
        order.forEachIndexed { i, id ->
            val p = DesktopPanes.pane(context, id) ?: return@forEachIndexed
            val wide = id == DesktopPanes.WINDOWS
            screen.addView(PaneArt(context, p, i, order.size).apply {
                setOnLongClickListener { startDrag(it, p.id) }
                setOnClickListener { options(p, i) }
            }, LayoutParams(0, -1, if (wide) 0f else DesktopHome.SIDE_DP).apply {
                if (wide) weight = maxOf(1f, monitorDp.first - DesktopHome.SIDE_DP * (order.size - 1))
                if (i > 0) marginStart = maxOf(1, px(1f) / 2)
            })
        }
        tray.removeAllViews()
        val absent = DesktopPanes.all(context).filter { it.id !in order }
        absent.forEach { p -> tray.addView(chip(p), LayoutParams(-2, -2).apply { marginEnd = px(8f) }) }
        trayNote.text = if (absent.isEmpty()) "Every pane is on the desktop menu. Drag one here to take it away."
            else "Drag a pane into the screen above, or tap it to add it at the end."
    }

    private fun chip(p: DesktopPanes.Pane) = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(px(10f), px(6f), px(12f), px(6f))
        background = GradientDrawable().apply { setColor(0xFF26272A.toInt()); cornerRadius = px(99f).toFloat(); setStroke(px(1f), 0xFF47484C.toInt()) }
        contentDescription = "Add ${p.title}"
        addView(ImageView(context).apply { setImageResource(p.icon); setColorFilter(N9.TEXT) }, LayoutParams(px(18f), px(18f)))
        addView(TextView(context).apply { text = p.title; textSize = 13f; setTextColor(N9.TEXT); typeface = N9.FONT; setPadding(px(6f), 0, 0, 0) })
        setOnLongClickListener { startDrag(it, p.id) }
        setOnClickListener { save(order + p.id) }
    }

    private fun options(p: DesktopPanes.Pane, i: Int) {
        val items = ArrayList<N9Sheet.Item>()
        if (i > 0) items += N9Sheet.Item("Move left") { save(order.toMutableList().apply { add(i - 1, removeAt(i)) }) }
        if (i < order.size - 1) items += N9Sheet.Item("Move right") { save(order.toMutableList().apply { add(i + 1, removeAt(i)) }) }
        if (p.id != DesktopPanes.WINDOWS) items += N9Sheet.Item("Remove") { save(order - p.id) }
        N9Sheet.show(context, items, title = p.title)
    }

    private fun startDrag(v: View, id: String): Boolean {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        return v.startDragAndDrop(null, View.DragShadowBuilder(v), id, 0)
    }

    /** Where in the screen a drop at [x] lands: before the first pane whose middle is right of it. */
    private fun slotAt(x: Float): Int {
        for (i in 0 until screen.childCount) {
            val c = screen.getChildAt(i)
            if (x < c.left + c.width / 2f) return i
        }
        return screen.childCount
    }

    private fun dropZone(z: ViewGroup, toScreen: Boolean) = z.setOnDragListener { _, e ->
        val id = e.localState as? String ?: return@setOnDragListener false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> toScreen || (id in order && id != DesktopPanes.WINDOWS)
            DragEvent.ACTION_DROP -> {
                if (toScreen) {
                    val list = order.toMutableList()
                    var at = slotAt(e.x)
                    val from = list.indexOf(id)
                    if (from >= 0) { list.removeAt(from); if (from < at) at-- }
                    list.add(at.coerceIn(0, list.size), id)
                    save(list)
                } else save(order - id)
                true
            }
            else -> true
        }
    }

    /** As a row of the settings page. */
    class Row(ctx: Context) : Preference(ctx) {
        private var view: DesktopPanesView? = null
        init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = "desktop_panes_page"; layoutResource = R.layout.pref_preview }
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val root = holder.itemView as ViewGroup
            root.removeAllViews()
            val v = view ?: DesktopPanesView(context).also { view = it }
            (v.parent as? ViewGroup)?.removeView(v)
            root.addView(v, ViewGroup.LayoutParams(-1, -2))
        }
    }

    private companion object { const val DIM = 0xFF8C8C8C.toInt() }

    /** A pane drawn as it looks on the monitor, scaled down (as the phone's deck draws the home views). */
    private class PaneArt(ctx: Context, val pane: DesktopPanes.Pane, index: Int, count: Int) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        init {
            isClickable = true; isLongClickable = true
            contentDescription = "${pane.title}, pane ${index + 1} of $count"
            setBackgroundColor(0xFF0B0B0C.toInt())
        }
        override fun setPressed(pressed: Boolean) { super.setPressed(pressed); invalidate() }
        private fun rr(c: android.graphics.Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {
            p.style = android.graphics.Paint.Style.FILL; p.color = color; c.drawRoundRect(x, y, x + w, y + h, r, r, p)
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val u = w / 38f   // a side pane is 38 units wide
            val m = 2.5f * minOf(u, w / 38f)
            when (pane.id) {
                DesktopPanes.EVENTS -> {
                    rr(c, m, m, w * 0.45f, u * 1.6f, u * 0.4f, WHITE)
                    var y = m + u * 4f; var i = 0
                    while (y + u * 3 < h - u * 3) { rr(c, m, y, u * 3, u * 3, u * 0.8f, ICON[(i * 3) % 8]); rr(c, m + u * 4.5f, y + u * 0.3f, w * 0.55f, u, u * 0.4f, WHITE); rr(c, m + u * 4.5f, y + u * 1.8f, w * 0.4f, u * 0.8f, u * 0.4f, GREY); y += u * 4.6f; i++ }
                }
                DesktopPanes.GLANCE -> {
                    rr(c, m, m, w - 2 * m, u * 3, u * 1.5f, 0xFF26272A.toInt())
                    var y = m + u * 5f; var i = 0
                    while (y + u * 14 < h) { rr(c, m, y, w - 2 * m, u * 9, u * 0.6f, ICON[(i * 2 + 1) % 8]); rr(c, m, y + u * 10, w * 0.7f, u * 1.2f, u * 0.5f, WHITE); rr(c, m, y + u * 12f, w * 0.4f, u * 0.8f, u * 0.4f, GREY); y += u * 15f; i++ }
                }
                DesktopPanes.APPS -> {
                    rr(c, m, m, w - 2 * m, u * 2.6f, u * 1.3f, 0xFF26272A.toInt())
                    val cell = (w - 2 * m) / 5f; var i = 0
                    var y = m + u * 5f
                    while (y + cell < h) { for (k in 0 until 5) rr(c, m + k * cell + cell * 0.2f, y, cell * 0.6f, cell * 0.6f, cell * 0.16f, ICON[(i++ * 3) % 8]); y += cell * 1.05f }
                }
                else -> {   // Open windows: the windows as thumbnails, two per row
                    val gap = u * 2f; val tw = (w - gap * 3) / 2f; val th = tw * 0.6f
                    var i = 0
                    for (r in 0 until 3) for (k in 0 until 2) {
                        val x = gap + k * (tw + gap); val y = gap + r * (th + gap * 1.6f)
                        if (y + th > h || i > 4) continue
                        rr(c, x, y, tw, th, u * 0.5f, 0xFFE9E9EC.toInt()); rr(c, x, y, tw, th * 0.12f, u * 0.5f, ICON[i % 8]); i++
                    }
                }
            }
            // Its name, so the drawing reads.
            p.textSize = 11 * resources.displayMetrics.scaledDensity; p.typeface = N9.FONT
            val tw = p.measureText(pane.title); val tx = (w - tw) / 2; val ty = h - 8 * d
            rr(c, tx - 6 * d, ty - p.textSize, tw + 12 * d, p.textSize + 7 * d, 8 * d, 0xCC000000.toInt())
            p.color = 0xFFFFFFFF.toInt(); c.drawText(pane.title, tx, ty, p)
            if (isPressed) rr(c, 0f, 0f, w, h, 0f, 0x33FFFFFF)
        }
        companion object {
            const val WHITE = 0xFFDDDDDD.toInt(); const val GREY = 0xFF6E6E6E.toInt()
            val ICON = intArrayOf(0xFF0082C9.toInt(), 0xFFE36F1E.toInt(), 0xFF3B8C5A.toInt(), 0xFF8A5AD6.toInt(),
                0xFFC23B5A.toInt(), 0xFFD6A21E.toInt(), 0xFF2AA7A0.toInt(), 0xFF6C7A89.toInt())
        }
    }
}
