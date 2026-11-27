package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.bompotis.etesian.launcher.GestureDeck
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.platform.EdgeGestures.Edge
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/**
 * A shortcut's squircle (Etesian settings → Home screen and gestures, 2026-11-27, owner): a shortcut replaces the
 * swipe, so its icon comes in from the edge with the finger at once, grows as it goes, and turns blue once letting go
 * would run it. Back past the line and it is grey again: letting go then does nothing.
 */
class ShortcutHint(private val ctx: Context, private val edge: Edge, action: GestureDeck.Action) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val size = (56 * density).toInt()
    /** How far in the finger must be for letting go to run it (Back as before: 40 dp). */
    private val arm = (if (action == GestureDeck.Action.BACK) 40 else 64) * density
    private val margin = 16 * density
    private var view: Squircle? = null
    private var lp: WindowManager.LayoutParams? = null
    private val icon: Drawable? = when (action) {
        GestureDeck.Action.BACK -> R.drawable.tb_back
        GestureDeck.Action.TORCH -> R.drawable.tb_torch
        GestureDeck.Action.SILENT -> R.drawable.bc_glyph_silent
        GestureDeck.Action.PREVIOUS -> R.drawable.tb_previous
        GestureDeck.Action.LOCK -> R.drawable.ic_set_lock
        else -> 0
    }.let { id -> if (id == 0) null else runCatching { ctx.getDrawable(id)?.mutate() }.getOrNull() }
    private val screenshot = action == GestureDeck.Action.SCREENSHOT

    /** True while letting go would run the shortcut. */
    var armed = false
        private set

    /** [x], [y]: where the finger came in (raw screen pixels). */
    fun show(x: Float, y: Float) {
        val v = Squircle(ctx)
        val p = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = when (edge) {
                Edge.LEFT -> Gravity.TOP or Gravity.LEFT
                Edge.RIGHT -> Gravity.TOP or Gravity.RIGHT
                Edge.TOP -> Gravity.TOP or Gravity.LEFT
                Edge.BOTTOM -> Gravity.BOTTOM or Gravity.LEFT
            }
            when (edge) {
                Edge.LEFT, Edge.RIGHT -> this.y = (y - size / 2).toInt()
                Edge.TOP, Edge.BOTTOM -> this.x = (x - size / 2).toInt()
            }
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "EtesianShortcut"
        }
        lp = p
        runCatching { wm.addView(v, p); view = v }
        update(0f)
    }

    /** [distance]: how far in from the edge the finger is now (back out: smaller). */
    fun update(distance: Float) {
        val v = view ?: return
        val p = lp ?: return
        val f = (distance / arm).coerceIn(0f, 1f)
        val now = distance >= arm
        if (now && !armed) runCatching {
            ctx.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
        armed = now
        // From half hidden under the edge to a margin in from it, with the finger.
        val off = (-size / 2f + f * (size / 2f + margin)).toInt()
        when (edge) {
            Edge.LEFT, Edge.RIGHT -> p.x = off
            Edge.TOP, Edge.BOTTOM -> p.y = off
        }
        runCatching { wm.updateViewLayout(v, p) }
        v.alpha = 0.4f + 0.6f * f
        v.scaleX = 0.7f + 0.3f * f; v.scaleY = v.scaleX
        v.invalidate()
    }

    /** [ran]: the shortcut went through (a short pop), or not (it fades). */
    fun hide(ran: Boolean = false) {
        val v = view ?: return
        view = null
        val a = v.animate().alpha(0f).setDuration(if (ran) 220 else 150)
        if (ran) a.scaleX(1.15f).scaleY(1.15f)
        a.withEndAction { runCatching { wm.removeView(v) } }.start()
    }

    private inner class Squircle(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.5f * density; strokeCap = Paint.Cap.ROUND; color = 0xFFFFFFFF.toInt()
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val s = width.toFloat()
            fill.color = if (armed) N9.ACCENT else 0xCC1C1C1C.toInt()
            squircle(path, s * 0.05f, s * 0.9f)
            canvas.drawPath(path, fill)
            val d = icon
            if (d != null) {
                val i = (s * 0.26f).toInt()
                d.setTint(0xFFFFFFFF.toInt())
                d.setBounds(i, i, width - i, height - i)
                d.draw(canvas)
            } else if (screenshot) {
                // A frame's four corners: the screen being taken.
                val a = s * 0.3f; val b = s * 0.7f; val k = s * 0.12f
                canvas.drawLines(floatArrayOf(a, a, a + k, a, a, a, a, a + k, b, a, b - k, a, b, a, b, a + k,
                    a, b, a + k, b, a, b, a, b - k, b, b, b - k, b, b, b, b, b - k), line)
            }
        }
    }

    companion object {
        /** An N9 squircle (superellipse, n = 4) at [o], [w] wide. */
        fun squircle(path: Path, o: Float, w: Float) {
            path.reset()
            val r = w / 2; val c = o + r
            for (i in 0..72) {
                val t = Math.toRadians(i * 5.0)
                val cs = Math.cos(t); val sn = Math.sin(t)
                val x = c + r * sign(cs).toFloat() * abs(cs).pow(0.5).toFloat()
                val y = c + r * sign(sn).toFloat() * abs(sn).pow(0.5).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
    }
}
