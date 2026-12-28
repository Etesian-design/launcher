package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Adding widgets to a view of the home screen, the same for the Widgets views ([WidgetsPage]) and the Home views
 * ([HomePanePage]): the picker, Android's permission to add one, the widget's own setup, and the card a widget shows
 * while it waits for the user after a restore. [owner] is the view: what it holds and where a new one goes.
 */
internal class WidgetHosting(private val activity: Activity, private val owner: Owner) {
    interface Owner {
        /** The provider of a widget that came back from a backup and still needs the user, else null. */
        fun waiting(id: Int): ComponentName?
        /** The view holds this widget already (a card that waits). */
        fun holds(id: Int): Boolean
        /** The card of [id] gives way to the widget itself, in the same place and size. */
        fun restore(id: Int)
        /** A new widget takes its place; false when the view has no room for it. */
        fun add(id: Int, info: AppWidgetProviderInfo): Boolean
    }

    val awm: AppWidgetManager = AppWidgetManager.getInstance(activity)
    val host: AppWidgetHost = host(activity)
    var pendingId = -1

    fun pick() = WidgetPicker(activity) { bind(it) }.show()

    fun view(id: Int, info: AppWidgetProviderInfo?): View = host.createView(activity, id, info)

    /** Whether the widget [id] can be set up again once it is on a view. */
    fun canSetUp(id: Int): Boolean = awm.getAppWidgetInfo(id)?.let {
        it.configure != null && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
    } == true

    fun setUp(id: Int) {
        pendingId = id
        runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, WidgetsPage.REQ_CONFIGURE, null) }.onFailure { pendingId = -1 }
    }

    /** A widget the user picked: allowed, set up, and on the view. */
    fun bind(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingId = id
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) configureOrAdd(id) else askToBind(id, info.provider)
    }

    private fun askToBind(id: Int, provider: ComponentName) {
        @Suppress("DEPRECATION")
        activity.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider), WidgetsPage.REQ_BIND)
    }

    /** A restored widget that waits for the user: its name and what a tap does, in its place on the grid. */
    fun placeholder(id: Int, provider: ComponentName, bound: Boolean): View = TextView(activity).apply {
        val name = awm.installedProviders.firstOrNull { it.provider == provider }?.loadLabel(context.packageManager) ?: "Widget"
        text = "$name\n${if (bound) "Tap to set up" else "Tap to allow"}"
        contentDescription = "$name: ${if (bound) "tap to set up" else "tap to allow"}"
        setTextColor(N9.TEXT_SECONDARY); textSize = N9.SUMMARY_SP; typeface = N9.FONT; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(N9.CARD); cornerRadius = dp(14f).toFloat() }
        setOnClickListener {
            pendingId = id
            if (awm.getAppWidgetInfo(id) != null || awm.bindAppWidgetIdIfAllowed(id, provider)) configureOrAdd(id)
            else askToBind(id, provider)
        }
    }

    private fun configureOrAdd(id: Int) {
        val info = awm.getAppWidgetInfo(id)
        // The launcher's own widgets came back from a backup with their setup: no need to ask again.
        val restored = owner.holds(id) && info?.provider?.packageName == activity.packageName
        if (info?.configure != null && !restored) {
            runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, WidgetsPage.REQ_CONFIGURE, null) }
                .onFailure { commit(id) }
        } else commit(id)
    }

    /** [id] is bound and set up: a card of the view's becomes the widget, a new one is added. */
    fun commit(id: Int) {
        if (owner.holds(id)) { pendingId = -1; if (awm.getAppWidgetInfo(id) != null) owner.restore(id); return }
        pendingId = -1
        val info = awm.getAppWidgetInfo(id) ?: run { host.deleteAppWidgetId(id); return }
        if (!owner.add(id, info)) {
            host.deleteAppWidgetId(id)
            android.widget.Toast.makeText(activity, "No room on this screen", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** Returns true if the result was a widget's (this view's, when it has one pending). */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != WidgetsPage.REQ_BIND && requestCode != WidgetsPage.REQ_CONFIGURE) return false
        val id = pendingId
        if (id == -1) return true
        if (resultCode != Activity.RESULT_OK) {
            // A placeholder keeps its id: it waits for another tap.
            if (!owner.holds(id)) host.deleteAppWidgetId(id)
            pendingId = -1
        } else if (requestCode == WidgetsPage.REQ_BIND) configureOrAdd(id) else commit(id)
        return true
    }

    private class Host(ctx: Context) : AppWidgetHost(ctx, WidgetsPage.HOST_ID)

    companion object {
        /** One host for every widget view: a second host with the same id would take the updates from the first. */
        private var sharedHost: AppWidgetHost? = null
        fun host(ctx: Context): AppWidgetHost = sharedHost ?: Host(ctx.applicationContext).also { sharedHost = it }

        fun cellsFor(px: Int, cell: Int) = max(1, ceil(px / cell.toFloat()).toInt())

        /** A new widget's size in cells: what it asks for (Android 12), else what its smallest size needs. */
        fun defaultCols(info: AppWidgetProviderInfo, cell: Int, maxCols: Int) =
            if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0) min(maxCols, info.targetCellWidth)
            else min(maxCols, cellsFor(info.minWidth, cell))

        fun defaultRows(info: AppWidgetProviderInfo, cell: Int, maxRows: Int) =
            if (Build.VERSION.SDK_INT >= 31 && info.targetCellHeight > 0) min(maxRows, info.targetCellHeight)
            else min(maxRows, cellsFor(info.minHeight, cell))
    }
}

/**
 * One thing on a grid of the home screen plus its edit-mode chrome: a widget with its outline, ✕ badge and resize
 * handles ([WidgetsPage], [HomePanePage]), or ([chrome] false) an icon cell of a Home view, which brings its own ✕.
 * [neutral]: a folder of a Home view, whose ✕ is grey: its applications stay installed.
 * In edit mode the content is inert: a hold picks the frame up and it follows the finger; a tap picks it.
 */
@SuppressLint("ViewConstructor")
internal open class WidgetFrame(
    ctx: Context, val widgetId: Int, private val info: AppWidgetProviderInfo?, val hostView: View, private val grid: Grid,
    private val chrome: Boolean = true, neutral: Boolean = false,
    private val resizable: Boolean = info != null && info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE,
) : FrameLayout(ctx) {

    /** The grid the frame is on. */
    interface Grid {
        /** A cell's size in pixels (0 until measured), and the most cells a widget may take. */
        val cellW: Int
        val cellH: Int
        val maxCols: Int
        val maxRows: Int
        fun cols(frame: WidgetFrame): Int
        fun rows(frame: WidgetFrame): Int
        /** Picked in edit mode: by a [tap], or by the hold that picks it up. */
        fun pick(frame: WidgetFrame, tap: Boolean)
        fun remove(frame: WidgetFrame)
        /** While it is dragged: its middle, in the grid's coordinates. */
        fun dragOver(frame: WidgetFrame, x: Float, y: Float)
        /** Let go, before it slides back into its place; [dragged]: it had moved. */
        fun dropped(frame: WidgetFrame, dragged: Boolean)
        /** A handle asks for [cols] × [rows]; [sx], [sy]: the corner it is (-1: the left, the top). */
        fun resize(frame: WidgetFrame, cols: Int, rows: Int, sx: Int, sy: Int)
        /** The handle is let go. */
        fun resized(frame: WidgetFrame)
    }

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f).toFloat(); color = N9.ACCENT }
    private val shade = Paint().apply { color = 0x33000000 }
    private val bounds = RectF()
    private val folderLine by lazy { FieldDrawable(0, N9.ACCENT, dp(2f).toFloat(), dp(HomeFolder.TRAY_CORNER_DP).toFloat()) }
    var editing = false
        private set
    /** True while a gesture that started on the ✕ badge or resize handle is in progress. */
    private var chromeTouch = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var startLeft = 0
    private var startTop = 0
    var dragging = false
        private set
    private var longPressed = false

    /** The page's hold started edit mode on this frame: it is held already. */
    fun pickUp() {
        grid.pick(this, tap = false)
        longPressed = true
        hold.run()
    }
    /**
     * The page's hold opened a menu on this frame instead of edit mode: the frame keeps the gesture, so its content
     * does not take the finger lifting for a tap, and [pickUp] carries on from here if the finger moves on.
     */
    fun holdForMenu() { longPressed = true }
    /** That finger lifted with nothing picked up. */
    fun letGo() { if (!editing) longPressed = false }
    /** In edit mode a frame moves only after a short hold; moving sooner scrolls the page. */
    private var held = false
    private val hold = Runnable {
        held = true
        parent?.requestDisallowInterceptTouchEvent(true)
        N9Sounds.longPress(this)
        bringToFront()
        animate().scaleX(1.04f).scaleY(1.04f).setDuration(100).start()
    }

    /** The app grid's red ✕ squircle, at the top right; [neutral]: the grey one. */
    private val close = CloseBadge(ctx, neutral).apply {
        visibility = GONE
        contentDescription = if (neutral) "Remove folder from this view" else "Remove widget"
        setOnClickListener { grid.remove(this@WidgetFrame) }
    }

    private var isPicked = false
    /**
     * Resize handles on every corner but the top right (the ✕): 44dp touch targets around a
     * 22dp dot. [sx]/[sy]: which way a drag grows the widget (left/top corners grow it outwards
     * too).
     */
    private fun handle(gravity: Int, sx: Int, sy: Int) = FrameLayout(context).apply {
        addView(View(context).apply {
            background = SquircleDot()
        }, LayoutParams(dp(22f), dp(22f), gravity))
        visibility = GONE
        setOnTouchListener(ResizeTouch(sx, sy))
    }
    private val handleGravities = listOf(
        Triple(Gravity.BOTTOM or Gravity.END, 1, 1),
        Triple(Gravity.BOTTOM or Gravity.START, -1, 1),
        Triple(Gravity.TOP or Gravity.START, -1, -1),
    )
    private val handles = handleGravities.map { (g, sx, sy) -> handle(g, sx, sy) }

    init {
        setWillNotDraw(false)
        clipChildren = false
        hostView.setPadding(0, 0, 0, 0)
        addView(hostView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (chrome) {
            addView(close, LayoutParams(dp(30f), dp(30f), Gravity.TOP or Gravity.END))
            handles.forEachIndexed { i, h -> addView(h, LayoutParams(dp(44f), dp(44f), handleGravities[i].first)) }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // A folder's lower handles are on its glass, over its name.
        val up = (hostView as? HomeFolderTray)?.let { it.trayHeight - height } ?: return
        handles.forEachIndexed { i, h -> h.translationY = if (handleGravities[i].third > 0) up.toFloat() else 0f }
    }

    open fun setEditing(on: Boolean) {
        editing = on
        close.visibility = if (on) VISIBLE else GONE
        showHandles()
    }

    fun setPicked(on: Boolean) {
        isPicked = on
        showHandles()
    }

    private fun showHandles() {
        handles.forEach { it.visibility = if (editing && isPicked && resizable) VISIBLE else GONE }
        invalidate()
    }

    /** Tells the widget its size (in dp) so it can adapt its layout. */
    fun reportSize() {
        val d = resources.displayMetrics.density
        val w = (grid.cols(this) * grid.cellW / d).toInt()
        val h = (grid.rows(this) * grid.cellH / d).toInt()
        @Suppress("DEPRECATION")
        (hostView as? AppWidgetHostView)?.updateAppWidgetSize(null, w, h, w, h)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!editing || !chrome) return
        val folder = hostView as? HomeFolderTray
        if (folder != null) {
            // Along the glass itself, its name outside.
            folderLine.setBounds(0, 0, width, folder.trayHeight)
            folderLine.draw(canvas)
        } else {
            val inset = outline.strokeWidth / 2
            bounds.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(bounds, dp(14f).toFloat(), dp(14f).toFloat(), shade)
            canvas.drawRoundRect(bounds, dp(14f).toFloat(), dp(14f).toFloat(), outline)
        }
        // Keep the badges above the outline.
        drawChild(canvas, close, drawingTime)
        handles.forEach { drawChild(canvas, it, drawingTime) }
    }

    private fun hits(v: View, x: Float, y: Float) =
        v.visibility == VISIBLE && x >= v.x && x < v.x + v.width && y >= v.y && y < v.y + v.height

    /** A touch at ([x], [y]) is on the edit-mode chrome, which keeps it: the ✕ badge, a resize handle. */
    protected open fun onChrome(x: Float, y: Float) = chrome && (hits(close, x, y) || handles.any { hits(it, x, y) })

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (editing) {
            // Badge and handle keep the whole gesture; elsewhere a hold picks the widget up.
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                chromeTouch = onChrome(ev.x, ev.y)
                if (chromeTouch) parent?.requestDisallowInterceptTouchEvent(true)
            }
            // The hold that started edit mode was on something of the content's (a widget's button, an icon), and
            // the finger lifts without moving: taken from the content here, the frame never sees it lift.
            if (!chromeTouch && held && (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL)) release(tap = false)
            // The widget's own content is inert while editing: the frame takes every touch.
            return !chromeTouch
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            startTouch(ev)
            longPressed = false
            chromeTouch = false
        }
        // After the page's long-press, keep the gesture so the user can drag straight away.
        return longPressed
    }

    private fun startTouch(ev: MotionEvent) {
        downRawX = ev.rawX
        downRawY = ev.rawY
        startLeft = left
        startTop = top
        dragging = false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // Takes the down so the gesture stays here and can become a drag after the hold.
        if (!editing) return ev.actionMasked == MotionEvent.ACTION_DOWN || longPressed
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startTouch(ev)
                held = longPressed
                // Straight after the long-press that started edit mode the widget is already held.
                if (held) post(hold) else postDelayed(hold, MOVE_HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!held) {
                    // Moved before the hold: a scroll; the scroll view takes it from here.
                    if (abs(dx) > slop || abs(dy) > slop) removeCallbacks(hold)
                    return true
                }
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                if (dragging) {
                    // Follow the finger even when a reorder moves our layout slot.
                    translationX = dx + startLeft - left
                    translationY = dy + startTop - top
                    grid.dragOver(this, left + translationX + width / 2f, top + translationY + height / 2f)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(tap = ev.actionMasked == MotionEvent.ACTION_UP && !dragging)
        }
        return true
    }

    /** The finger lifts. A [tap] (no drag) picks the frame: a widget's resize handles show, the others' hide. */
    private fun release(tap: Boolean) {
        removeCallbacks(hold)
        if (tap) grid.pick(this, tap = !held)
        if (held || dragging) {
            grid.dropped(this, dragging)
            animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(180).start()
        }
        dragging = false
        held = false
        longPressed = false
    }

    /** Drag a corner handle; the size snaps to whole grid cells within the widget's limits. */
    private inner class ResizeTouch(private val sx: Int, private val sy: Int) : OnTouchListener {
        private var x0 = 0f
        private var y0 = 0f
        private var cols0 = 0
        private var rows0 = 0

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val cell = grid.cellW.takeIf { it > 0 } ?: return false
            val cellH = grid.cellH.takeIf { it > 0 } ?: cell
            val frame = this@WidgetFrame
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX; y0 = e.rawY; cols0 = grid.cols(frame); rows0 = grid.rows(frame)
                    frame.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    // A folder takes any size; a widget what it says.
                    val horizontal = info == null || info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0
                    val vertical = info == null || info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0
                    val minCols = if (info == null) 1 else min(grid.maxCols, WidgetHosting.cellsFor(info.minResizeWidth.takeIf { it > 0 } ?: info.minWidth, cell))
                    val minRows = if (info == null) 1 else min(grid.maxRows, WidgetHosting.cellsFor(info.minResizeHeight.takeIf { it > 0 } ?: info.minHeight, cellH))
                    val cols = if (horizontal) (cols0 + (sx * (e.rawX - x0) / cell).roundToInt()).coerceIn(min(minCols, cols0), grid.maxCols) else grid.cols(frame)
                    val rows = if (vertical) (rows0 + (sy * (e.rawY - y0) / cellH).roundToInt()).coerceIn(min(minRows, rows0), grid.maxRows) else grid.rows(frame)
                    if (cols != grid.cols(frame) || rows != grid.rows(frame)) {
                        grid.resize(frame, cols, rows, sx, sy)
                        // the widget lays itself out for each new cell count while the finger moves, not only on lift
                        reportSize()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    grid.resized(frame)
                    post { reportSize() }
                }
            }
            return true
        }
    }

    companion object {
        /** In edit mode, hold this long before a frame follows the finger. */
        const val MOVE_HOLD_MS = 300L
    }
}

/** The resize handle's dot: an accent squircle with a white rim (no circles in the N9 shape rules). */
private class SquircleDot : android.graphics.drawable.Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun path(x: Float, y: Float, size: Float) = android.graphics.Path().apply {
        for (i in 0 until 64) {
            val t = i / 64.0 * 2 * Math.PI
            val cx = Math.cos(t); val sy = Math.sin(t)
            val px = x + size / 2 + size / 2 * (Math.signum(cx) * Math.pow(Math.abs(cx), 0.5)).toFloat()
            val py = y + size / 2 + size / 2 * (Math.signum(sy) * Math.pow(Math.abs(sy), 0.5)).toFloat()
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }
    override fun draw(c: Canvas) {
        val b = bounds; val size = minOf(b.width(), b.height()).toFloat(); val rim = size / 11
        paint.color = N9.TEXT; c.drawPath(path(b.left.toFloat(), b.top.toFloat(), size), paint)
        paint.color = N9.ACCENT; c.drawPath(path(b.left + rim, b.top + rim, size - 2 * rim), paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
