package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.platform.EdgeGestures.Edge

/**
 * The Lock screen shortcut (2026-11-27, owner): the dark of the locked screen comes in from the edge with the finger.
 * Let go far enough in (or flick in) and it closes over the screen and the phone locks; back out and it goes away.
 */
class LockCurtain(private val ctx: Context, private val edge: Edge, private val screenW: Int, private val screenH: Int) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: View? = null

    fun show() {
        val v = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            val s = (48 * ctx.resources.displayMetrics.density).toInt()
            addView(ImageView(ctx).apply {
                runCatching { setImageDrawable(ctx.getDrawable(R.drawable.ic_set_lock)?.mutate()?.apply { setTint(0x99FFFFFF.toInt()) }) }
            }, FrameLayout.LayoutParams(s, s, Gravity.CENTER))
        }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "EtesianLockCurtain"
        }
        runCatching { wm.addView(v, lp); view = v }
        update(0f)
    }

    private fun w() = view?.width?.takeIf { it > 0 } ?: screenW
    private fun h() = view?.height?.takeIf { it > 0 } ?: screenH

    /** [p]: 0 at the edge, 1 closed over the whole screen. */
    fun update(p: Float) {
        val v = view ?: return
        val f = p.coerceIn(0f, 1f)
        when (edge) {
            Edge.LEFT -> v.translationX = -w() * (1 - f)
            Edge.RIGHT -> v.translationX = w() * (1 - f)
            Edge.TOP -> v.translationY = -h() * (1 - f)
            Edge.BOTTOM -> v.translationY = h() * (1 - f)
        }
        v.alpha = 0.6f + 0.4f * f
    }

    /** Whether letting go at [p] with [velocityDp] (dp/s, inward positive) locks. */
    fun shouldCommit(p: Float, velocityDp: Float) = velocityDp > 1000f || (p > 0.35f && velocityDp > -300f)

    /** Closes over the screen and then runs [locked]; or ([commit] false) goes back out to its edge. */
    fun release(commit: Boolean, locked: () -> Unit = {}) {
        val v = view ?: return
        view = null
        val a = v.animate().setDuration(180)
        if (commit) {
            a.translationX(0f).translationY(0f).alpha(1f).withEndAction {
                locked()
                // The screen is off by now; the curtain goes once it has.
                v.postDelayed({ runCatching { wm.removeView(v) } }, 700)
            }.start()
        } else {
            when (edge) {
                Edge.LEFT -> a.translationX(-w().toFloat())
                Edge.RIGHT -> a.translationX(w().toFloat())
                Edge.TOP -> a.translationY(-h().toFloat())
                Edge.BOTTOM -> a.translationY(h().toFloat())
            }
            a.withEndAction { runCatching { wm.removeView(v) } }.start()
        }
    }

    fun hideNow() {
        val v = view ?: return
        view = null
        runCatching { wm.removeView(v) }
    }
}
