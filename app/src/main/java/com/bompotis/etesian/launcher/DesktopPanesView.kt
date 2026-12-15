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
    private val tray = LinearLayout(ctx)
    private val trayNote = TextView(ctx)

    init {
        orientation = VERTICAL
        setPadding(px(16f), px(4f), px(16f), px(20f))
        contentDescription = "Desktop panes"
        addView(note("The desktop menu (Super, or the dock's first button), left to right. Hold a pane to move it; tap it for more."),
            LayoutParams(-1, -2).apply { bottomMargin = px(8f) })
        screen.orientation = HORIZONTAL
        screen.setPadding(px(6f), px(6f), px(6f), px(6f))
        screen.background = GradientDrawable().apply { setColor(0xFF000000.toInt()); cornerRadius = px(12f).toFloat(); setStroke(px(2f), 0xFF47484C.toInt()) }
        addView(screen, LayoutParams(-1, px(150f)))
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
            screen.addView(column(p, i), LayoutParams(if (wide) 0 else px(96f), -1, if (wide) 1f else 0f).apply {
                if (i > 0) marginStart = px(4f)
            })
        }
        tray.removeAllViews()
        val absent = DesktopPanes.all(context).filter { it.id !in order }
        absent.forEach { p -> tray.addView(chip(p), LayoutParams(-2, -2).apply { marginEnd = px(8f) }) }
        trayNote.text = if (absent.isEmpty()) "Every pane is on the desktop menu. Drag one here to take it away."
            else "Drag a pane into the screen above, or tap it to add it at the end."
    }

    /** A pane on the small screen: its icon and name, lit like the shell's columns. */
    private fun column(p: DesktopPanes.Pane, index: Int) = LinearLayout(context).apply {
        orientation = VERTICAL; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(0xFF1C1D20.toInt()); cornerRadius = px(6f).toFloat(); setStroke(px(1f), 0xFF3A3B40.toInt()) }
        contentDescription = "${p.title}, pane ${index + 1} of ${order.size}"
        addView(ImageView(context).apply { setImageResource(p.icon); setColorFilter(N9.TEXT) }, LayoutParams(px(22f), px(22f)))
        addView(TextView(context).apply {
            text = p.title; textSize = 11f; setTextColor(N9.TEXT); typeface = N9.FONT; gravity = Gravity.CENTER
            maxLines = 2; setPadding(px(2f), px(4f), px(2f), 0)
        }, LayoutParams(-1, -2))
        setOnLongClickListener { startDrag(it, p.id) }
        setOnClickListener { options(p, index) }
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
}
