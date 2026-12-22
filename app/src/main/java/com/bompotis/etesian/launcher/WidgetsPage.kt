package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Optional Widgets view: widgets flow on a 4-column grid.
 * Long-press anywhere on the page enters edit mode (resize handles on three corners, Belle-style ✕
 * badges, drag to rearrange).
 */
@SuppressLint("ViewConstructor")
/**
 * A view of widgets. As one scrolling list ([fixed] false) it holds every widget; as one of the fixed
 * screens ([fixed] true, numbered by [screen]) it is cut to the display and never scrolls, so vertical
 * drags reach the widgets themselves (lists in mail or feed widgets) instead of moving the view.
 */
class WidgetsPage(private val activity: Activity, private val screen: Int = 0, private val fixed: Boolean = false) :
    FrameLayout(activity), HomePage {

    companion object {
        const val HOST_ID = 0x4E39
        const val REQ_BIND = 0x4E01
        const val REQ_CONFIGURE = 0x4E02
        private const val COLUMNS = 4
        private const val MAX_ROWS = 8
        private const val KEY_ITEMS = "widget_items"
        private const val KEY_LEGACY_IDS = "widget_ids"
        /** Hold to enter edit mode: twice the system long-press, so a slow scroll never triggers it. */
        private const val EDIT_HOLD_MS = 800L

        /** For the on-device tests (TestNotifyReceiver): the list, or the first fixed screen. */
        var current: WidgetsPage? = null
            private set

        private fun key(screen: Int) = if (screen == 0) KEY_ITEMS else "${KEY_ITEMS}_$screen"

        /**
         * Before the views are built: as a list, every fixed screen's widgets join the list (in screen
         * order); as [screens] fixed screens, the widgets of screens beyond them join the last one.
         */
        fun arrange(ctx: Context, fixed: Boolean, screens: Int) {
            val prefs = ctx.getSharedPreferences("widgets", Context.MODE_PRIVATE)
            val keep = if (fixed) screens.coerceAtLeast(1) else 1
            val extra = prefs.all.keys.mapNotNull { k -> k.removePrefix("${KEY_ITEMS}_").takeIf { it != k }?.toIntOrNull() }
                .filter { it >= keep }.sorted()
            if (extra.isEmpty()) return
            val into = key(keep - 1)
            val merged = (listOf(prefs.getString(into, "")) + extra.map { prefs.getString(key(it), "") })
                .filterNot { it.isNullOrEmpty() }.joinToString(",")
            prefs.edit().putString(into, merged).apply { extra.forEach { remove(key(it)) } }.apply()
        }
    }

    /** The next fixed screen (further left), which takes the widgets that do not fit on this one. */
    var next: WidgetsPage? = null

    /** One placed widget: its id and size in grid cells. */
    private class Item(val id: Int, var cols: Int, var rows: Int)

    /** Picking, binding and setting up widgets, shared with the Home views ([WidgetHosting]). */
    private val hosting = WidgetHosting(activity, object : WidgetHosting.Owner {
        override fun waiting(id: Int) = this@WidgetsPage.waiting(id)
        override fun holds(id: Int) = items.any { it.id == id }
        override fun restore(id: Int) { items.firstOrNull { it.id == id }?.let { this@WidgetsPage.restore(it) } }
        override fun add(id: Int, info: AppWidgetProviderInfo) = this@WidgetsPage.add(id, info)
    })
    private val awm get() = hosting.awm
    private val host get() = hosting.host
    private val itemsKey = key(screen)
    private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    private val items = mutableListOf<Item>()
    /** Restored from a backup for a widget whose app is not installed: kept in the data, not shown. */
    private val absent = mutableListOf<Item>()
    private val frames = mutableMapOf<Int, WidgetFrame>()
    private var editMode = false
    /** The widget whose resize handles show (Belle: only the picked one; on every widget they crowd the gaps). */
    private var picked: Int? = null

    private fun pick(id: Int) {
        picked = id
        frames.forEach { (k, f) -> f.setPicked(k == id) }
    }

    private val grid = WidgetGrid(context)
    private val scroll = Scroller(context).apply { clipToPadding = false; isVerticalScrollBarEnabled = false }

    /** Scrolls as a list; a fixed screen scrolls only if it still holds more than fits (its last screen). */
    private inner class Scroller(ctx: Context) : ScrollView(ctx) {
        private fun can() = !fixed || overflowing
        /** A scrolling list inside a widget (a feed, the agenda) under the finger: it keeps the drag while it can still move. */
        private var inner: View? = null
        private var downY = 0f
        private fun scrollableAt(v: View, x: Int, y: Int): View? {
            if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                if (c.visibility != VISIBLE) continue
                val r = android.graphics.Rect(); c.getGlobalVisibleRect(r)
                if (r.contains(x, y)) scrollableAt(c, x, y)?.let { return it }
            }
            return if (v !== this && (v.canScrollVertically(1) || v.canScrollVertically(-1))) v else null
        }
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!can()) return false
            when (ev.actionMasked) {
                // Editing, a widget's content is inert: its list doesn't keep the drag, the page scrolls.
                MotionEvent.ACTION_DOWN -> { downY = ev.rawY; inner = if (editMode) null else getChildAt(0)?.let { scrollableAt(it, ev.rawX.toInt(), ev.rawY.toInt()) } }
                MotionEvent.ACTION_MOVE -> inner?.let { // finger up = content moves down the list
                    if (it.canScrollVertically(if (ev.rawY < downY) 1 else -1)) return false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent) = can() && super.onTouchEvent(ev)
    }

    /** Rows that fit on a fixed screen (0 until measured). */
    private var rowsFit = 0
    private var overflowing = false
    private val maxRows get() = if (fixed && rowsFit > 0) rowsFit else MAX_ROWS

    /** On the page only while it has no widgets; otherwise Add widget lives in the edit bar. */
    private val addButton = N9.editButton(context, "Add widget") { pick() }
    /** The app grid's edit bar (n9-grid-edit.png): Done and Add widget, stuck to the bottom. */
    private val editBar = N9.editBar(context,
        N9.editButton(context, "Done") { exitModes() },
        N9.editButton(context, "Add widget") { pick() }).apply { visibility = GONE }
    private var insetBottom = 0

    /**
     * The edit-mode hold is timed here, on the page, so it covers empty space too and is cancelled
     * by any movement or by the pager taking the swipe (which sends this page a cancel). Timed on a
     * widget it kept running after the swipe moved to the next view and fired there.
     */
    private val pageSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var holdX = 0f
    private var holdY = 0f
    private var holdFrame: WidgetFrame? = null
    private val editHold = Runnable {
        enterEdit()
        // The same finger keeps the widget it is on: drag straight on without lifting.
        holdFrame?.pickUp()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(editHold)
                if (!editMode) {
                    holdX = ev.rawX; holdY = ev.rawY
                    holdFrame = frameAt(ev.rawX, ev.rawY)
                    postDelayed(editHold, EDIT_HOLD_MS)
                }
            }
            MotionEvent.ACTION_MOVE ->
                if (abs(ev.rawX - holdX) > pageSlop || abs(ev.rawY - holdY) > pageSlop) removeCallbacks(editHold)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(editHold)
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Takes the down so the rest of the gesture reaches the page (and its hold timer). */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = event.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)

    override fun onDetachedFromWindow() {
        removeCallbacks(editHold)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != VISIBLE) removeCallbacks(editHold)
        super.onWindowVisibilityChanged(visibility)
    }

    /** Empty space: off every widget and the Add widget button, while not editing. */
    override fun emptyAt(rawX: Float, rawY: Float): Boolean {
        if (editMode || frameAt(rawX, rawY) != null) return false
        if (addButton.visibility != VISIBLE) return true
        val at = IntArray(2).also { addButton.getLocationOnScreen(it) }
        return !(rawX >= at[0] && rawX < at[0] + addButton.width && rawY >= at[1] && rawY < at[1] + addButton.height)
    }

    /** Widgets take no pinch, and the view has none of its own. */
    override fun pinchFree() = !editMode

    private fun frameAt(rawX: Float, rawY: Float): WidgetFrame? {
        val loc = IntArray(2)
        return frames.values.firstOrNull { f ->
            f.getLocationOnScreen(loc)
            rawX >= loc[0] && rawX < loc[0] + f.width && rawY >= loc[1] && rawY < loc[1] + f.height
        }
    }

    init {
        val buttons = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(addButton, LinearLayout.LayoutParams(dp(N9.EDIT_BUTTON_W), dp(N9.EDIT_BUTTON_H)))
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(16f), 0, dp(16f))
            })
        }
        scroll.addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(editBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        load()
        updateAddButton()
        if (screen == 0) current = this
    }

    /** Tests only: binds and places this app's widget [cls] without the picker or its setup screen. */
    fun addForTest(cls: String) {
        val provider = android.content.ComponentName(context, "${context.packageName}.$cls")
        val id = host.allocateAppWidgetId()
        if (awm.bindAppWidgetIdIfAllowed(id, provider)) hosting.commit(id) else host.deleteAppWidgetId(id)
    }

    // ---- persistence ----

    private fun load() {
        val saved = prefs.getString(itemsKey, null)
        val loaded = if (saved != null) {
            saved.split(',').mapNotNull { e ->
                val p = e.split(':').mapNotNull { it.toIntOrNull() }
                if (p.size == 3) Item(p[0], p[1], p[2]) else null
            }
        } else if (screen != 0) emptyList() else {
            // Widgets from the first version were full-width.
            prefs.getString(KEY_LEGACY_IDS, "")!!.split(',').mapNotNull { it.toIntOrNull() }
                .map { id -> Item(id, COLUMNS, awm.getAppWidgetInfo(id)?.let { defaultRows(it) } ?: 2) }
        }
        loaded.forEach { item ->
            val waiting = waiting(item.id)
            if (waiting != null && awm.installedProviders.none { it.provider == waiting }) absent += item
            else if (waiting == null && awm.getAppWidgetInfo(item.id) == null) host.deleteAppWidgetId(item.id)
            else { items += item; createFrame(item) }
        }
        save()
    }

    /**
     * Backup and restore: the provider of a widget that came back from a backup and still needs the user (Android's
     * permission to add it, or its own setup). Its id, place and size are kept; it shows as a card to tap.
     */
    private fun waiting(id: Int) =
        prefs.getString("${LauncherBackup.WIDGET_PENDING}$id", null)?.let(android.content.ComponentName::unflattenFromString)

    private fun save() = prefs.edit()
        .putString(itemsKey, (items + absent).joinToString(",") { "${it.id}:${it.cols}:${it.rows}" })
        .apply { if (screen == 0) remove(KEY_LEGACY_IDS) }
        .apply()

    fun startListening() = runCatching { host.startListening() }
    fun stopListening() = runCatching { host.stopListening() }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insetBottom = bottom
        editBar.setPadding(dp(8f), dp(10f), dp(8f), dp(10f) + bottom)
        padScroll(left, top, right)
    }

    private fun padScroll(left: Int = scroll.paddingLeft - dp(8f), top: Int = scroll.paddingTop, right: Int = scroll.paddingRight - dp(8f)) =
        // Room for the edit bar while it shows, so the last widget can scroll above it. A fixed screen
        // always keeps that room, so its rows stay put when edit mode starts.
        scroll.setPadding(left + dp(8f), top, right + dp(8f), insetBottom + dp(16f) + if (editMode || fixed) dp(64f) else 0)

    private fun updateAddButton() { addButton.visibility = if (items.isEmpty() && !editMode) VISIBLE else GONE }

    // ---- fixed screens ----

    /** Height in rows of [list] packed on the grid; fills [out] with each widget's cells. */
    private fun pack(list: List<Item>, out: MutableMap<Int, Rect>? = null): Int {
        val taken = mutableListOf<BooleanArray>()
        fun free(r: Int, c: Int): Boolean { while (taken.size <= r) taken += BooleanArray(COLUMNS); return !taken[r][c] }
        var height = 0
        for (item in list) {
            val cols = item.cols.coerceIn(1, COLUMNS)
            var row = 0
            search@ while (true) {
                for (col in 0..COLUMNS - cols) {
                    val fits = (row until row + item.rows).all { r -> (col until col + cols).all { c -> free(r, c) } }
                    if (fits) {
                        for (r in row until row + item.rows) for (c in col until col + cols) taken[r][c] = true
                        out?.put(item.id, Rect(col, row, col + cols, row + item.rows))
                        height = max(height, row + item.rows)
                        break@search
                    }
                }
                row++
            }
        }
        return height
    }

    /** True if [list] fits on this screen (always, as a list or before the screen is measured). */
    private fun fits(list: List<Item>) = !fixed || rowsFit == 0 || pack(list) <= rowsFit

    /** Moves the widgets that do not fit on to the next screen; with none left, this screen scrolls. */
    private fun spill() {
        val target = next
        val moved = mutableListOf<Item>()
        while (target != null && items.size > 1 && !fits(items)) moved.add(0, items.removeAt(items.lastIndex))
        moved.forEach { frames.remove(it.id)?.let(grid::removeView) }
        if (moved.isNotEmpty()) { save(); updateAddButton(); target?.adopt(moved.map { Triple(it.id, it.cols, it.rows) }) }
        overflowing = !fits(items)
    }

    /** Takes widgets spilled from the previous screen, in front of this screen's own. */
    private fun adopt(moved: List<Triple<Int, Int, Int>>) {
        val list = moved.map { Item(it.first, it.second, it.third) }
        items.addAll(0, list)
        list.forEach { createFrame(it) }
        save(); updateAddButton()
        grid.requestLayout()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (fixed) post { grid.requestLayout() }
    }

    // ---- edit mode ----

    private fun enterEdit() {
        if (editMode) return
        editMode = true
        frames.values.forEach { it.setEditing(true) }
        N9Sounds.play(context, N9Sounds.EDIT)
        editBar.visibility = VISIBLE
        updateAddButton(); padScroll()
    }

    override fun exitModes(): Boolean {
        if (!editMode) return false
        editMode = false
        frames.values.forEach { it.setEditing(false) }
        editBar.visibility = GONE
        updateAddButton(); padScroll()
        save()
        return true
    }

    private fun remove(item: Item) {
        val frame = frames.remove(item.id) ?: return
        frame.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(150).withEndAction {
            TransitionManager.beginDelayedTransition(grid, ChangeBounds().setDuration(200))
            grid.removeView(frame)
            items.remove(item)
            host.deleteAppWidgetId(item.id)
            prefs.edit().remove("${LauncherBackup.WIDGET_PENDING}${item.id}").apply()
            save()
            updateAddButton()
            if (items.isEmpty()) exitModes()
        }.start()
    }

    /** Moves the dragged item to the slot under (x, y) in grid coordinates. */
    private fun dragOver(item: Item, x: Float, y: Float) {
        val target = items.firstOrNull { it !== item && frames[it.id]?.let { f -> x >= f.left && x < f.right && y >= f.top && y < f.bottom } == true }
            ?: return
        val from = items.indexOf(item)
        val to = items.indexOf(target)
        if (from == to) return
        val order = items.toMutableList().apply { add(to, removeAt(from)) }
        if (!fits(order)) return
        TransitionManager.beginDelayedTransition(grid, ChangeBounds().setDuration(180).excludeTarget(frames[item.id], true))
        items.add(to, items.removeAt(from))
        grid.requestLayout()
    }

    private fun resize(item: Item, cols: Int, rows: Int) {
        if (cols == item.cols && rows == item.rows) return
        val old = item.cols to item.rows
        item.cols = cols; item.rows = rows
        val ok = fits(items)
        item.cols = old.first; item.rows = old.second
        if (!ok) return
        TransitionManager.beginDelayedTransition(grid, ChangeBounds().setDuration(140))
        item.cols = cols
        item.rows = rows
        grid.requestLayout()
    }

    // ---- sizes ----

    private val cellEstimate get() = resources.displayMetrics.widthPixels / COLUMNS

    private fun defaultCols(info: AppWidgetProviderInfo) = WidgetHosting.defaultCols(info, cellEstimate, COLUMNS)
    private fun defaultRows(info: AppWidgetProviderInfo) = WidgetHosting.defaultRows(info, cellEstimate, maxRows)

    // ---- adding ----

    private fun createFrame(item: Item): Boolean {
        val waiting = waiting(item.id)
        val info = awm.getAppWidgetInfo(item.id)
        if (info == null && waiting == null) return false
        val hostView = if (waiting != null) hosting.placeholder(item.id, waiting, bound = info != null) else hosting.view(item.id, info)
        val frame = WidgetFrame(context, item.id, info, hostView, grid)
        frames[item.id] = frame
        grid.addView(frame)
        frame.setPicked(picked == item.id)
        if (editMode) frame.setEditing(true)
        grid.post { frame.reportSize() }
        return true
    }

    /** The placeholder of [id] gives way to the widget itself, in the same place and size. */
    private fun restore(item: Item) {
        prefs.edit().remove("${LauncherBackup.WIDGET_PENDING}${item.id}").apply()
        frames.remove(item.id)?.let(grid::removeView)
        createFrame(item)
        grid.requestLayout()
    }

    private fun pick() = hosting.pick()

    /** A new widget at the end; false when this screen has no room for it. */
    private fun add(id: Int, info: AppWidgetProviderInfo): Boolean {
        val item = Item(id, defaultCols(info), defaultRows(info))
        if (!fits(items + item)) return false
        items += item
        createFrame(item)
        if (editMode) frames[id]?.setEditing(true)
        updateAddButton()
        save()
        scroll.post { scroll.fullScroll(FOCUS_DOWN) }
        return true
    }

    /** Returns true if the result belonged to this page. */
    fun onActivityResult(requestCode: Int, resultCode: Int) = hosting.onActivityResult(requestCode, resultCode)

    /** Packs widgets top-to-bottom on a 4-column grid, each into the first gap it fits. */
    private inner class WidgetGrid(ctx: Context) : ViewGroup(ctx), WidgetFrame.Grid {
        var cell = 0
            private set
        /** A fixed screen stretches its rows to fill the display; a list keeps square cells. */
        override var cellH = 0
            private set
        override val cellW get() = cell
        override val maxCols get() = COLUMNS
        override val maxRows get() = this@WidgetsPage.maxRows
        private fun item(frame: WidgetFrame) = items.first { it.id == frame.widgetId }
        override fun cols(frame: WidgetFrame) = item(frame).cols
        override fun rows(frame: WidgetFrame) = item(frame).rows
        override fun pick(frame: WidgetFrame, tap: Boolean) = this@WidgetsPage.pick(frame.widgetId)
        override fun remove(frame: WidgetFrame) = this@WidgetsPage.remove(item(frame))
        override fun dragOver(frame: WidgetFrame, x: Float, y: Float) = this@WidgetsPage.dragOver(item(frame), x, y)
        override fun dropped(frame: WidgetFrame, dragged: Boolean) { if (dragged) save() }
        override fun resize(frame: WidgetFrame, cols: Int, rows: Int, sx: Int, sy: Int) = this@WidgetsPage.resize(item(frame), cols, rows)
        override fun resized(frame: WidgetFrame) { save() }
        private val gap = dp(6f)
        private val placed = mutableMapOf<Int, Rect>()
        private val tap = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean { exitModes(); return true }
        })

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            cell = width / COLUMNS
            cellH = cell
            if (fixed && cell > 0) {
                val avail = scroll.height - scroll.paddingTop - scroll.paddingBottom
                if (avail > 0) {
                    rowsFit = max(1, avail / cell)
                    cellH = avail / rowsFit
                }
            }
            placed.clear()
            val rows = pack(items, placed)
            for (item in items) {
                val f = frames[item.id] ?: continue
                val r = placed[item.id] ?: continue
                f.measure(
                    MeasureSpec.makeMeasureSpec(r.width() * cell - 2 * gap, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(r.height() * cellH - 2 * gap, MeasureSpec.EXACTLY),
                )
            }
            setMeasuredDimension(width, max(rows * cellH, if (editMode) cellH else 0))
            // Too many rows for the screen (or no longer): pass the rest on, or let the screen scroll.
            if (fixed && rowsFit > 0 && (rows > rowsFit) != overflowing) post { spill() }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (item in items) {
                val f = frames[item.id] ?: continue
                val p = placed[item.id] ?: continue
                f.layout(p.left * cell + gap, p.top * cellH + gap, p.right * cell - gap, p.bottom * cellH - gap)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Tapping empty space between widgets leaves edit mode.
            if (!editMode) return false
            tap.onTouchEvent(event)
            return true
        }
    }
}
