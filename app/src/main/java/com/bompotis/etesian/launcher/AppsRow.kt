package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * One or two rows of applications that stay in view above or below the Applications grid while it scrolls (Etesian
 * settings → Applications → Row of applications; 2026-12-28, owner): the pinned ones, the most used or the last opened.
 * The cells are the grid's. In edit mode the pinned ones have a grey ✕ (out of the row, never uninstalled), can be
 * dragged into another order, and an empty place adds more.
 */
@SuppressLint("ViewConstructor")
internal class AppsRow(ctx: Context, private val top: Boolean, private val owner: Owner) : LinearLayout(ctx) {

    interface Owner {
        fun launch(app: AppInfo, from: View)
        fun hold(app: AppInfo, cell: View)
        fun note(app: AppInfo): Int
        fun changed()
    }

    /** What the row looks like: the grid's columns, icon size, names, and badges ([Badges]). */
    data class Look(val cols: Int, val iconPx: Int, val nameSp: Float, val names: Boolean, val notes: String)

    private var look = Look(4, 0, 12f, true, Badges.OFF)
    private var apps: List<AppInfo> = emptyList()
    private var pinned = false
    private var editing = false
    private var room = 0
    /** The cells: the applications, and in edit mode the place that adds one. */
    private val count get() = apps.size + if (pinned && editing && apps.size < room) 1 else 0

    private val list = RecyclerView(ctx).apply {
        overScrollMode = OVER_SCROLL_NEVER
        isNestedScrollingEnabled = false
        itemAnimator = null
    }
    private val hint = TextView(ctx).apply {
        text = "Tap to pin applications here"
        setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT
        gravity = Gravity.CENTER
        minHeight = dp(64f)
        setOnClickListener { add() }
    }
    private val adapter = Adapter()
    private val drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT or ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
            val f = a.bindingAdapterPosition; val t = b.bindingAdapterPosition
            if (f !in apps.indices || t !in apps.indices) return false
            apps = apps.toMutableList().apply { add(t, removeAt(f)) }
            adapter.notifyItemMoved(f, t)
            return true
        }
        override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) {}
        override fun clearView(rv: RecyclerView, h: RecyclerView.ViewHolder) {
            super.clearView(rv, h)
            setPinned(context, reordered(pinned(context), apps.map { it.component.flattenToString() }))
        }
    })

    init {
        orientation = VERTICAL
        val rule = View(ctx).apply { setBackgroundColor(N9.DIVIDER) }
        val line = LayoutParams(LayoutParams.MATCH_PARENT, dp(1f)).apply { marginStart = dp(8f); marginEnd = dp(8f) }
        if (!top) addView(rule, line)
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = if (top) 0 else dp(6f) })
        if (top) addView(rule, line)
        list.layoutManager = GridLayoutManager(ctx, look.cols)
        list.adapter = adapter
        drag.attachToRecyclerView(list)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun bind(apps: List<AppInfo>, pinned: Boolean, room: Int, look: Look, editing: Boolean) {
        this.apps = apps; this.pinned = pinned; this.room = room; this.look = look; this.editing = editing
        (list.layoutManager as GridLayoutManager).spanCount = look.cols
        hint.visibility = if (apps.isEmpty() && pinned && !editing) VISIBLE else GONE
        adapter.notifyDataSetChanged()
    }

    /** The badges alone. */
    fun notes() = adapter.notifyItemRangeChanged(0, count, "note")

    private fun add() = choose(context) { owner.changed() }

    private inner class Holder(val cell: IconCell) : RecyclerView.ViewHolder(cell.root)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = count
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = Holder(IconCell(parent.context, neutral = true).apply {
            root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }).also { h ->
            fun app() = apps.getOrNull(h.bindingAdapterPosition)
            h.cell.root.setOnClickListener { val a = app(); if (a == null) add() else if (!editing) owner.launch(a, h.cell.root) }
            h.cell.root.setOnLongClickListener {
                val a = app() ?: return@setOnLongClickListener true
                if (editing && pinned) { N9Sounds.longPress(h.cell.root); drag.startDrag(h) } else if (!editing) owner.hold(a, h.cell.root)
                true
            }
            h.cell.badge.setOnClickListener {
                app()?.let { a -> setPinned(context, pinned(context) - a.component.flattenToString()); owner.changed() }
            }
        }

        override fun onBindViewHolder(h: Holder, position: Int, payloads: MutableList<Any>) {
            if ("note" in payloads) apps.getOrNull(position)?.let { h.cell.note(look.notes, owner.note(it)) } else onBindViewHolder(h, position)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val c = h.cell
            val app = apps.getOrNull(position)
            c.size(look.iconPx, look.nameSp, look.names, fixed = false)
            c.root.setPadding(0, 0, 0, dp(8f))
            if (app == null) {
                c.icon.setImageDrawable(EmptyPlace(context, plus = true))
                c.label.text = "Add"; c.root.contentDescription = "Pin an application"
                c.badge.visibility = View.GONE; c.dim(false); c.note(Badges.OFF, 0)
                return
            }
            c.icon.setImageBitmap(app.icon)
            c.label.text = app.label; c.root.contentDescription = app.label
            c.badge.visibility = if (editing && pinned) View.VISIBLE else View.GONE
            c.badge.contentDescription = "Remove ${app.label} from the row"
            c.dim(editing)
            c.note(look.notes, if (editing) 0 else owner.note(app))
        }
    }

    companion object {
        const val OFF = "off"
        const val TOP = "top"
        const val BOTTOM = "bottom"
        const val PINNED = "pinned"
        const val USED = "used"
        const val OPENED = "opened"
        /** The most applications that can be pinned: two rows of the widest grid. */
        const val MOST = 12

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
        /** The pinned applications' components, in their order. */
        fun pinned(ctx: Context): List<String> = prefs(ctx).getString("pinned", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        fun setPinned(ctx: Context, list: List<String>) = prefs(ctx).edit().putString("pinned", list.distinct().joinToString("\n")).apply()

        /** [stored] with the [shown] ones in their new order; the others (not installed now, no room) stay after them. */
        fun reordered(stored: List<String>, shown: List<String>) = shown + stored.filter { it !in shown }

        /**
         * What the row holds, at most [room]: the [pinned] in their order, else what is used most or was opened last,
         * without what was never used.
         */
        fun <T> pick(all: List<T>, shows: String, pinned: List<String>, room: Int, key: (T) -> String, used: (T) -> Long, opened: (T) -> Long): List<T> =
            when (shows) {
                USED -> all.filter { used(it) > 0 }.sortedByDescending(used)
                OPENED -> all.filter { opened(it) > 0 }.sortedByDescending(opened)
                else -> all.associateBy(key).let { m -> pinned.mapNotNull { m[it] } }
            }.take(room)

        /** The applications to tick; those already pinned keep their order, new ones go after them. */
        fun choose(ctx: Context, done: () -> Unit) =
            AppsPickPage(ctx, "Pinned applications", pinned(ctx), MOST) { setPinned(ctx, it); done() }.show()
    }
}

/** An empty place for an application: a thin squircle outline, with a plus where a tap adds one. */
internal class EmptyPlace(ctx: Context, private val plus: Boolean, color: Int = 0x66FFFFFF) : android.graphics.drawable.Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.5f * d; this.color = color
    }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds; val s = minOf(b.width(), b.height()).toFloat() - 4 * d
        c.save(); c.translate(b.exactCenterX() - s / 2, b.exactCenterY() - s / 2)
        c.drawPath(IconFactory.shape(s), line)
        if (plus) { val m = s / 2; val r = s * 0.14f; c.drawLine(m - r, m, m + r, m, line); c.drawLine(m, m - r, m, m + r, line) }
        c.restore()
    }
    override fun setAlpha(a: Int) { line.alpha = a }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { line.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
