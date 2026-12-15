package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.bompotis.etesian.launcher.N9

/**
 * The shell's tooltip (etesian-design HdTooltip): a small dark label beside what the pointer rests on, after a moment.
 * One untouchable window, moved and relabelled, never recreated while shown.
 */
class ShellTooltip(private val ctx: Context) {
    companion object {
        private val all = java.util.Collections.newSetFromMap(java.util.WeakHashMap<ShellTooltip, Boolean>())
        /** A menu opened: no tooltip stays over it. */
        fun hideAll() = all.toList().forEach { it.hide() }
    }
    init { all += this }
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private var label = ""
    private var added = false
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = N9.FONT; textSize = dp(12f) }
    /** Where the label goes from the point it is shown at. */
    enum class Side { RIGHT, LEFT, ABOVE }
    private val view = object : View(ctx) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2141414.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x29FFFFFF }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((text.measureText(label) + dp(20f)).toInt(), dp(26f).toInt())
        override fun onDraw(c: Canvas) {
            val r = dp(4f)
            c.drawRoundRect(0.5f, 0.5f, width - 0.5f, height - 0.5f, r, r, bg)
            c.drawRoundRect(0.5f, 0.5f, width - 0.5f, height - 0.5f, r, r, ring)
            c.drawText(label, dp(10f), height / 2f - (text.ascent() + text.descent()) / 2, text)
        }
    }
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; title = "EtesianTooltip"; setFitInsetsTypes(0) }

    private var pending: Runnable? = null

    /**
     * Shows [text] beside ([x], [y]) (screen pixels): to its [side], centred on the other axis. At once if one is
     * showing, else after 500 ms.
     */
    fun show(text: String, x: Float, y: Float, side: Side = Side.RIGHT) {
        if (ShellMenu.isOpen) return
        pending?.let { main.removeCallbacks(it) }
        val r = Runnable {
            label = text
            val w = this@ShellTooltip.text.measureText(text) + dp(20f)
            when (side) {
                Side.RIGHT -> { params.x = x.toInt(); params.y = (y - dp(13f)).toInt() }
                Side.LEFT -> { params.x = (x - w).toInt(); params.y = (y - dp(13f)).toInt() }
                Side.ABOVE -> { params.x = (x - w / 2).toInt(); params.y = (y - dp(26f)).toInt() }
            }
            runCatching { if (added) { view.requestLayout(); view.invalidate(); wm.updateViewLayout(view, params) } else { wm.addView(view, params); added = true } }
        }
        if (added) r.run() else { pending = r; main.postDelayed(r, 500) }
    }

    fun hide() {
        pending?.let { main.removeCallbacks(it) }; pending = null
        if (added) { added = false; runCatching { wm.removeView(view) } }
    }
}
