package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.RecyclerView

/**
 * Settings rows the user puts in order by dragging: at once by the handle at a row's end, or anywhere on it after a
 * hold. The row follows the finger and the others make way. [tap] is a plain tap on a row; [moved] hears of a new
 * order once the row is let go. A screen reader has Move up and Move down.
 */
@SuppressLint("ViewConstructor")
class DragRows(ctx: Context, private val tap: (key: String) -> Unit, private val moved: (keys: List<String>) -> Unit) : LinearLayout(ctx) {
    /** [on]: the row has a switch too, which its tap turns; null for none. */
    class Item(val key: String, val title: String, val summary: String?, val on: Boolean? = null)

    private var items = mutableListOf<Item>()
    private var dragged: View? = null
    private var settling = false
    private var grab = 0f
    private var fingerY = 0f
    private var to = 0

    init { orientation = VERTICAL; clipChildren = false }

    fun show(list: List<Item>) {
        stop()
        items = list.toMutableList()
        removeAllViews()
        list.forEach { addView(row(it)) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun row(item: Item): View {
        // The very row the page's other settings have, with the handle where a switch would be.
        val v = LayoutInflater.from(context).inflate(Preference(context).layoutResource, this, false) as ViewGroup
        v.findViewById<TextView>(android.R.id.title).text = item.title
        v.findViewById<TextView>(android.R.id.summary)?.apply { text = item.summary; visibility = if (item.summary.isNullOrEmpty()) GONE else VISIBLE }
        v.findViewById<View>(android.R.id.icon)?.let { (it.parent as? View)?.visibility = GONE }
        val handle = ImageView(context).apply {
            setImageDrawable(Glyphs.drawable("drag", N9.TEXT_SECONDARY))
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            contentDescription = "Move ${item.title}"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) start(v); true }
        }
        v.findViewById<ViewGroup>(android.R.id.widget_frame).apply {
            visibility = VISIBLE; removeAllViews()
            item.on?.let { on ->
                (this as? LinearLayout)?.let { it.orientation = HORIZONTAL; it.gravity = android.view.Gravity.CENTER_VERTICAL }
                LayoutInflater.from(context).inflate(R.layout.pref_n9_switch_widget, this, true)
                findViewById<androidx.appcompat.widget.SwitchCompat>(androidx.preference.R.id.switchWidget).isChecked = on
            }
            addView(handle, LayoutParams(dp(48f), dp(48f)))
        }
        v.isClickable = true
        v.setOnClickListener { tap(item.key) }
        v.setOnLongClickListener { start(v); true }
        for ((label, by) in listOf("Move up" to -1, "Move down" to 1))
            ViewCompat.replaceAccessibilityAction(v, if (by < 0) UP else DOWN, label) { _, _ ->
                val i = indexOfChild(v); val t = i + by
                (t in 0 until childCount).also { if (it) place(v, i, t) }
            }
        return v
    }

    private fun start(v: View) {
        if (dragged != null || childCount < 2) return
        dragged = v
        to = indexOfChild(v)
        grab = localY() - v.top
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        v.setBackgroundColor(N9.TILE)
        v.animate().translationZ(dp(8f).toFloat()).setDuration(120).start()
        parent?.requestDisallowInterceptTouchEvent(true)
        postOnAnimation(scroll)
    }

    /** The finger, in this view: which moves under it as the page scrolls. */
    private fun localY() = fingerY - IntArray(2).also { getLocationOnScreen(it) }[1]

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        fingerY = e.rawY
        if (settling) return true
        val was = dragged != null
        if (!was) {
            val r = super.dispatchTouchEvent(e)
            // Just picked up by its handle: the touch is this view's from here on.
            return r || dragged != null
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> follow()
            MotionEvent.ACTION_UP -> { cancelChild(e); drop() }
            MotionEvent.ACTION_CANCEL -> { cancelChild(e); to = indexOfChild(dragged); drop() }
        }
        return true
    }

    /** The row under the finger is neither tapped nor left looking pressed. */
    private fun cancelChild(e: MotionEvent) {
        val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun follow() {
        val v = dragged ?: return
        val from = indexOfChild(v)
        val top = (localY() - grab).coerceIn(0f, (height - v.height).coerceAtLeast(0).toFloat())
        v.translationY = top - v.top
        val now = target((0 until childCount).map { getChildAt(it).top to getChildAt(it).height }, from, top)
        if (now == to) return
        to = now
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for (i in 0 until childCount) if (i != from) {
            val shift = if (i in (from + 1)..to) -v.height else if (i in to until from) v.height else 0
            getChildAt(i).animate().translationY(shift.toFloat()).setDuration(150).start()
        }
    }

    private fun drop() {
        val v = dragged ?: return
        val from = indexOfChild(v)
        val rest = if (to > from) (from + 1..to).sumOf { getChildAt(it).height } else -(to until from).sumOf { getChildAt(it).height }
        settling = true
        v.animate().translationY(rest.toFloat()).translationZ(0f).setDuration(150).withEndAction { place(v, from, to) }.start()
    }

    private fun place(v: View, from: Int, to: Int) {
        stop()
        if (from == to) return
        items.add(to, items.removeAt(from))
        removeViewAt(from); addView(v, to)
        moved(items.map { it.key })
    }

    /** Everything back where the layout has it. */
    private fun stop() {
        removeCallbacks(scroll)
        for (i in 0 until childCount) getChildAt(i).apply { animate().cancel(); translationY = 0f; translationZ = 0f }
        dragged?.background = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a -> a.getDrawable(0).also { a.recycle() } }
        dragged = null; settling = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    /** Held near the page's top or bottom edge, the page scrolls on under the row. */
    private val scroll = object : Runnable {
        override fun run() {
            if (dragged == null || settling) return
            val page = generateSequence(parent) { it.parent }.firstOrNull { it is RecyclerView } as? RecyclerView ?: return
            val top = IntArray(2).also { page.getLocationOnScreen(it) }[1]
            val edge = dp(64f)
            val by = when {
                fingerY < top + edge -> -dp(6f)
                fingerY > top + page.height - edge -> dp(6f)
                else -> 0
            }
            if (by != 0 && page.canScrollVertically(by)) { page.scrollBy(0, by); follow() }
            postOnAnimation(this)
        }
    }

    /** The rows as one entry of a settings page. */
    class Row(ctx: Context, private val rows: DragRows) : Preference(ctx) {
        init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; layoutResource = R.layout.pref_preview }
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val root = holder.itemView as ViewGroup
            if (rows.parent === root) return
            root.removeAllViews()
            (rows.parent as? ViewGroup)?.removeView(rows)
            root.addView(rows, ViewGroup.LayoutParams(-1, -2))
        }
    }

    companion object {
        private val UP = AccessibilityActionCompat(R.id.drag_up, null)
        private val DOWN = AccessibilityActionCompat(R.id.drag_down, null)

        /** The place a row dragged from [from] would take with its top at [top]: past a row once over its middle. [rows]: top and height of each. */
        fun target(rows: List<Pair<Int, Int>>, from: Int, top: Float): Int {
            val bottom = top + rows[from].second
            var to = from
            for (i in from + 1 until rows.size) if (bottom > rows[i].first + rows[i].second / 2f) to = i
            for (i in from - 1 downTo 0) if (top < rows[i].first + rows[i].second / 2f) to = i
            return to
        }
    }
}
