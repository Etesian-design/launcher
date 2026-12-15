package com.bompotis.etesian.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Widgets on the desktop, under its windows: added from the desktop's right-click menu where the click was, moved by
 * holding and dragging, removed from their own right-click menu. Saved per display size in the "desktop" preferences as
 * "id:x:y:w:h" (pixels), apart from the phone home's widgets (a host of their own).
 */
class DesktopWidgets(private val activity: Activity) : FrameLayout(activity) {
    companion object {
        private const val HOST_ID = 0x4E3A
        private const val REQ_BIND = 0x4E31
        private const val REQ_CONFIGURE = 0x4E32
        private const val KEY = "widgets"
    }

    private class Item(val id: Int, var x: Int, var y: Int, val w: Int, val h: Int)

    private val awm = AppWidgetManager.getInstance(activity)
    private val host = AppWidgetHost(activity, HOST_ID)
    private val prefs = activity.getSharedPreferences("desktop", 0)
    private val items = mutableListOf<Item>()
    private var pendingId = -1
    private var pendingAt = 0 to 0

    /** A right-click on a widget: the shell's menu for it (Remove), at screen (x, y). */
    var onWidgetMenu: ((x: Float, y: Float, remove: () -> Unit) -> Unit)? = null

    init {
        prefs.getString(KEY, "")!!.split(';').filter { it.isNotBlank() }.forEach { s ->
            val p = s.split(':').mapNotNull { it.toIntOrNull() }
            if (p.size == 5 && awm.getAppWidgetInfo(p[0]) != null) items += Item(p[0], p[1], p[2], p[3], p[4])
            else p.firstOrNull()?.let { host.deleteAppWidgetId(it) }
        }
        items.forEach { addFrame(it) }
    }

    fun startListening() = runCatching { host.startListening() }
    fun stopListening() = runCatching { host.stopListening() }

    private fun save() = prefs.edit().putString(KEY, items.joinToString(";") { "${it.id}:${it.x}:${it.y}:${it.w}:${it.h}" }).apply()

    /** The picker, then the widget at ([x], [y]) on the screen. */
    fun add(x: Float, y: Float) {
        val loc = IntArray(2).also { getLocationOnScreen(it) }
        pendingAt = (x - loc[0]).toInt() to (y - loc[1]).toInt()
        WidgetPicker(activity) { bind(it) }.show()
    }

    private fun bind(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingId = id
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) configureOrAdd(id)
        else @Suppress("DEPRECATION") activity.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider), REQ_BIND)
    }

    private fun configureOrAdd(id: Int) {
        if (awm.getAppWidgetInfo(id)?.configure != null)
            runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQ_CONFIGURE, null) }.onFailure { commit(id) }
        else commit(id)
    }

    private fun commit(id: Int) {
        pendingId = -1
        val info = awm.getAppWidgetInfo(id) ?: run { host.deleteAppWidgetId(id); return }
        val d = resources.displayMetrics.density
        // The size it asks for in home-screen cells (80 dp each here), at least its minimum and a small card's.
        // Without a target, the cells its minimum fills, counted as the picker does.
        fun cells(target: Int, min: Int) = if (target > 0) target else maxOf(1, ((min / d) + 30).toInt() / 70)
        val w = maxOf(info.minWidth, (maxOf(cells(info.targetCellWidth, info.minWidth), 2) * 80 * d).toInt())
        val h = maxOf(info.minHeight, (cells(info.targetCellHeight, info.minHeight) * 80 * d).toInt())
        val item = Item(id, pendingAt.first.coerceIn(0, maxOf(0, width - w)), pendingAt.second.coerceIn(0, maxOf(0, height - h)), w, h)
        items += item
        addFrame(item)
        save()
    }

    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQ_BIND && requestCode != REQ_CONFIGURE) return false
        val id = pendingId
        if (id == -1) return true
        if (resultCode != Activity.RESULT_OK) { host.deleteAppWidgetId(id); pendingId = -1 }
        else if (requestCode == REQ_BIND) configureOrAdd(id) else commit(id)
        return true
    }

    private fun remove(item: Item) {
        items.remove(item)
        findViewWithTag<View>(item.id)?.let { removeView(it) }
        host.deleteAppWidgetId(item.id)
        save()
    }

    private fun addFrame(item: Item) {
        val info = awm.getAppWidgetInfo(item.id) ?: return
        val view = host.createView(activity, item.id, info)
        val frame = Frame(item).apply { tag = item.id; addView(view, LayoutParams(-1, -1)) }
        addView(frame, LayoutParams(item.w, item.h).apply { leftMargin = item.x; topMargin = item.y })
        val d = resources.displayMetrics.density
        runCatching { view.updateAppWidgetSize(android.os.Bundle(), listOf(android.util.SizeF(item.w / d, item.h / d))) }
    }

    /** Holds its widget; takes over the pointer for a right-click, or a hold and drag to move it. */
    private inner class Frame(private val item: Item) : FrameLayout(activity) {
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop
        private var downX = 0f; private var downY = 0f
        private var dragging = false
        private var held = false
        private val hold = Runnable { held = true; animate().scaleX(1.03f).scaleY(1.03f).alpha(0.85f).setDuration(120).start() }

        // A mouse's right button comes as a button press, before (or instead of) a touch.
        override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == MotionEvent.BUTTON_SECONDARY) {
                onWidgetMenu?.invoke(e.rawX, e.rawY) { remove(item) }
                return true
            }
            return super.dispatchGenericMotionEvent(e)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (e.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                        onWidgetMenu?.invoke(e.rawX, e.rawY) { remove(item) }
                        return true
                    }
                    downX = e.rawX; downY = e.rawY; held = false; dragging = false
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    if (held) { dragging = true; return true }
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) removeCallbacks(hold)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val lp = layoutParams as LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    lp.leftMargin = (item.x + (e.rawX - downX)).toInt().coerceIn(0, maxOf(0, this@DesktopWidgets.width - width))
                    lp.topMargin = (item.y + (e.rawY - downY)).toInt().coerceIn(0, maxOf(0, this@DesktopWidgets.height - height))
                    requestLayout()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    if (dragging || held) {
                        item.x = lp.leftMargin; item.y = lp.topMargin; save()
                        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
                    }
                    dragging = false; held = false
                }
            }
            return true
        }
    }
}
