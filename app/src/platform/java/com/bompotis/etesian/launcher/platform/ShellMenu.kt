package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.bompotis.etesian.launcher.N9

/**
 * The desktop's menus (etesian-design XContextMenu): a dark card of 32 dp rows with an icon, a label and dividers, for
 * the menu bar, the dock and right-clicks. A full-screen window of its own over the shell, so a click outside closes it.
 */
class ShellMenu private constructor(private val ctx: Context, private val items: List<Item>, private val atX: Float, private val atY: Float,
    private val anchor: Anchor = Anchor.TOP_START) {
    /** Which corner of the menu sits at the point it is opened at. */
    enum class Anchor { TOP_START, TOP_END, BOTTOM_START }

    /** One row; [divider] draws a line above it. */
    class Item(val label: String, val icon: Drawable? = null, val destructive: Boolean = false, val divider: Boolean = false,
        val enabled: Boolean = true, val action: () -> Unit)

    companion object {
        private var open: ShellMenu? = null

        /** Opens a menu with its top-left corner at ([x], [y]) on [ctx]'s display (pixels), closing any other. */
        val isOpen get() = open != null

        fun show(ctx: Context, x: Float, y: Float, items: List<Item>, anchor: Anchor = Anchor.TOP_START) {
            open?.close()
            ShellTooltip.hideAll()
            if (items.isEmpty()) return
            open = ShellMenu(ctx, items, x, y, anchor).also { it.add() }
        }

        fun dismiss() { open?.close() }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val view = MenuView()

    private fun add() = runCatching {
        wm.addView(view, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "EtesianMenu"
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        })
        view.requestFocus()
    }

    private fun close() {
        if (open === this) open = null
        runCatching { wm.removeView(view) }
    }

    private inner class MenuView : View(ctx) {
        private val row = dp(32f); private val pad = dp(4f); private val divGap = dp(9f)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = N9.FONT; textSize = dp(13f) }
        private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF7141414.toInt() }       // --hd-surface-overlay
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x29FFFFFF }
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x47000000; maskFilter = BlurMaskFilter(dp(16f), BlurMaskFilter.Blur.NORMAL) }
        private val hoverPaint = Paint().apply { color = 0x1FFFFFFF }
        private val divPaint = Paint().apply { color = 0x29FFFFFF }
        private val box = RectF()
        private val tops = FloatArray(items.size)
        private var hover = -1

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)     // the blurred shadow
            isFocusable = true; isFocusableInTouchMode = true
            val hasIcons = items.any { it.icon != null }
            val w = maxOf(dp(220f), (items.maxOf { text.measureText(it.label) }) + dp(24f) + if (hasIcons) dp(26f) else 0f)
            var y = pad
            items.forEachIndexed { i, it -> if (it.divider && i > 0) y += divGap; tops[i] = y; y += row }
            val h = y + pad
            val dm = ctx.resources.displayMetrics
            val ax = if (anchor == Anchor.TOP_END) atX - w else atX
            val ay = if (anchor == Anchor.BOTTOM_START) atY - h else atY
            val x = ax.coerceAtMost(dm.widthPixels - w - dp(4f)).coerceAtLeast(dp(4f))
            val top = ay.coerceAtMost(dm.heightPixels - h - dp(4f)).coerceAtLeast(0f)
            box.set(x, top, x + w, top + h)
        }

        override fun onDraw(c: Canvas) {
            val r = dp(8f)
            c.save(); c.translate(0f, dp(8f)); c.drawRoundRect(box, r, r, shadow); c.restore()
            c.drawRoundRect(box, r, r, card)
            c.drawRoundRect(box, r, r, ring)
            val hasIcons = items.any { it.icon != null }
            items.forEachIndexed { i, it ->
                val t = box.top + tops[i]
                if (it.divider && i > 0) c.drawRect(box.left, t - divGap / 2 - 0.5f, box.right, t - divGap / 2 + 0.5f, divPaint)
                if (i == hover && it.enabled) c.drawRect(box.left, t, box.right, t + row, hoverPaint)
                val alpha = if (it.enabled) 255 else 97
                var x = box.left + dp(12f)
                if (hasIcons) {
                    it.icon?.apply {
                        val s = dp(16f).toInt()
                        setBounds(x.toInt(), (t + (row - s) / 2).toInt(), x.toInt() + s, (t + (row + s) / 2).toInt())
                        setTint(if (it.destructive) 0xFFFF6B69.toInt() else Color.WHITE); this.alpha = alpha; draw(c)
                    }
                    x += dp(26f)
                }
                text.color = if (it.destructive) 0xFFFF6B69.toInt() else Color.WHITE
                text.alpha = alpha
                c.drawText(it.label, x, t + row / 2 - (text.ascent() + text.descent()) / 2, text)
            }
        }

        private fun rowAt(x: Float, y: Float): Int {
            if (!box.contains(x, y)) return -1
            return tops.indices.firstOrNull { y - box.top in tops[it]..(tops[it] + row) } ?: -1
        }

        override fun onHoverEvent(e: MotionEvent): Boolean {
            val i = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1 else rowAt(e.x, e.y)
            if (i != hover) { hover = i; invalidate() }
            return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (!box.contains(e.x, e.y)) close()
                MotionEvent.ACTION_UP -> {
                    val i = rowAt(e.x, e.y)
                    if (i >= 0 && items[i].enabled) { close(); items[i].action() }
                }
            }
            return true
        }

        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode == KeyEvent.KEYCODE_ESCAPE || e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) close(); return true }
            return super.dispatchKeyEvent(e)
        }
    }
}
