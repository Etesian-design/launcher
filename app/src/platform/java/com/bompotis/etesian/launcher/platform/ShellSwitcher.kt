package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.bompotis.etesian.launcher.AppRepository
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.RunningApps
import com.bompotis.etesian.launcher.SystemTasks

/**
 * The desktop's window switcher (etesian-design XShell "Windows"): Super+Tab or Alt+Tab shows the open windows as cards,
 * newest first, on the next one; Tab again steps on (Shift back), and letting go of Super or Alt switches to the card
 * picked (the system reports that as the gesture's end: [close]). A click picks one too; Esc leaves things as they
 * were. One focused system window over the desktop: Tabs after the first come to it.
 */
class ShellSwitcher(private val ctx: Context) {
    private class Card(val taskId: Int, val label: String, val icon: Bitmap?, var thumb: Bitmap?)

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private var cards: List<Card> = emptyList()
    private var index = 0
    private var shown = false
    private val view = SwitcherView()

    val isShown get() = shown

    /** Super+Tab or Alt+Tab: opens on the window before the current one, or steps on when open. */
    fun step(back: Boolean = false) {
        if (!shown) open() else move(if (back) -1 else 1)
    }

    private fun open() {
        RunningApps.sync(ctx)
        val apps = AppRepository.apps.groupBy { it.component.packageName }
        val known = RunningApps.entries.associateBy { it.taskId }
        // Newest first, as the system keeps them (Open applications may be in the user's own order).
        cards = SystemTasks.recent(ctx, 24).filter { it.pkg != ctx.packageName }.map { t ->
            val e = known[t.id]
            Card(t.id, e?.label ?: apps[t.pkg]?.firstOrNull()?.label ?: t.pkg,
                apps[t.pkg]?.firstOrNull()?.icon ?: AppRepository.iconFor(ctx, t.pkg), e?.thumb)
        }
        if (cards.isEmpty()) return
        index = if (cards.size > 1) 1 else 0
        shown = true
        runCatching {
            wm.addView(view, WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START; title = "EtesianSwitcher"; setFitInsetsTypes(0) })
            view.requestFocus()
        }.onFailure { shown = false }
        // The live pictures, off the main thread.
        Thread {
            cards.forEach { c ->
                val b = SystemTasks.snapshot(c.taskId, dp(320f).toInt()) ?: return@forEach
                view.post { c.thumb = b; view.invalidate() }
            }
        }.start()
    }

    private fun move(d: Int) {
        if (cards.isEmpty()) return
        index = (index + d + cards.size) % cards.size
        view.invalidate()
    }

    fun close(pick: Boolean) {
        if (!shown) return
        shown = false
        runCatching { wm.removeView(view) }
        if (pick) cards.getOrNull(index)?.let { SystemTasks.start(it.taskId, null) }
    }

    private inner class SwitcherView : View(ctx) {
        private val backdrop = Paint().apply { color = 0x99000000.toInt() }
        private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF7141414.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(3f); color = 0xFF3B82F6.toInt() }
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x29FFFFFF }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = N9.FONT; textSize = dp(13f) }
        private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = N9.FONT_LIGHT; textSize = dp(28f) }
        private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val boxes = mutableListOf<RectF>()

        init { isFocusable = true; isFocusableInTouchMode = true }

        override fun onDraw(c: Canvas) {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backdrop)
            val n = cards.size
            // Cards in a row, as wide as fits: at most 320 dp each, 24 dp apart.
            val gap = dp(24f)
            val w = minOf(dp(320f), (width - dp(96f) - gap * (n - 1)) / n)
            val thumbH = w * 9f / 16f
            val h = thumbH + dp(52f)
            var x = (width - (w * n + gap * (n - 1))) / 2
            val y = (height - h) / 2
            c.drawText("Windows", x, y - dp(24f), head)
            boxes.clear()
            val r = dp(8f)
            cards.forEachIndexed { i, cd ->
                val box = RectF(x, y, x + w, y + h)
                boxes += box
                c.drawRoundRect(box, r, r, card)
                c.drawRoundRect(box, r, r, rim)
                val tb = RectF(box.left + dp(8f), box.top + dp(8f), box.right - dp(8f), box.top + dp(8f) + thumbH - dp(8f))
                cd.thumb?.let { b ->
                    // Fit the picture inside its place, keeping its shape.
                    val s = minOf(tb.width() / b.width, tb.height() / b.height)
                    val dw = b.width * s; val dh = b.height * s
                    c.drawBitmap(b, null, RectF(tb.centerX() - dw / 2, tb.centerY() - dh / 2, tb.centerX() + dw / 2, tb.centerY() + dh / 2), bmp)
                }
                val iy = box.bottom - dp(36f)
                cd.icon?.let { c.drawBitmap(it, null, RectF(box.left + dp(10f), iy, box.left + dp(34f), iy + dp(24f)), bmp) }
                var label = cd.label
                val max = w - dp(54f)
                while (text.measureText(label) > max && label.length > 1) label = label.dropLast(2) + "…"
                c.drawText(label, box.left + dp(42f), iy + dp(12f) - (text.ascent() + text.descent()) / 2, text)
                if (i == index) c.drawRoundRect(RectF(box.left - dp(4f), box.top - dp(4f), box.right + dp(4f), box.bottom + dp(4f)), r + dp(4f), r + dp(4f), ring)
                x += w + gap
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val i = boxes.indexOfFirst { it.contains(e.x, e.y) }
                if (i >= 0) { index = i; close(true) } else close(false)
            }
            return true
        }

        override fun onHoverEvent(e: MotionEvent): Boolean {
            val i = boxes.indexOfFirst { it.contains(e.x, e.y) }
            if (i >= 0 && i != index) { index = i; invalidate() }
            return true
        }

        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            val up = e.action == KeyEvent.ACTION_UP
            when (e.keyCode) {
                // Letting go of the key that holds the switcher open switches.
                KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT ->
                    if (up) close(true)
                KeyEvent.KEYCODE_TAB -> if (!up) move(if (e.isShiftPressed) -1 else 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!up) move(1)
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!up) move(-1)
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE -> if (up) close(true)
                KeyEvent.KEYCODE_ESCAPE -> if (up) close(false)
                else -> return super.dispatchKeyEvent(e)
            }
            return true
        }
    }
}
