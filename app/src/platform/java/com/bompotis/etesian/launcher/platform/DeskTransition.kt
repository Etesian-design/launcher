package com.bompotis.etesian.launcher.platform

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.SurfaceControl
import android.view.WindowManager
import android.window.IRemoteTransition
import android.window.IRemoteTransitionFinishedCallback
import android.window.RemoteTransition
import android.window.TransitionInfo
import android.window.WindowAnimationState

/**
 * Window changes on a desktop. Android's own animations there are the phone's: a desk sliding down and away when
 * home or the Overview comes up, and every window sliding back up when one is chosen. Custom animations are ignored
 * for tasks that already exist, so the launcher runs these transitions itself: what leaves goes at once, what was
 * already open is simply there, and only a newly opened window fades in.
 */
object DeskTransition {
    private const val TAG = "EtesianDesk"
    private const val FADE = 150L
    private val main = Handler(Looper.getMainLooper())

    private const val GROW = 260L

    /** A window coming out of [from] (an Overview thumbnail, a dock icon, in display pixels): it grows into its place. */
    fun from(displayId: Int?, from: android.graphics.Rect): Bundle =
        ActivityOptions.makeRemoteTransition(RemoteTransition(Runner(false, android.graphics.Rect(from)), "EtesianDeskGrow")).apply {
            displayId?.let { setLaunchDisplayId(it) }
        }.toBundle()

    fun options(displayId: Int?, fadeNew: Boolean): Bundle =
        ActivityOptions.makeRemoteTransition(RemoteTransition(Runner(fadeNew), "EtesianDesk")).apply {
            displayId?.let { setLaunchDisplayId(it) }
            // A new app is a window. While the Overview is up the desk is put away, and Android would otherwise
            // open the app full screen, with no title bar.
            if (fadeNew) launchWindowingMode = android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM
        }.toBundle()

    private class Runner(private val fadeNew: Boolean, private val from: android.graphics.Rect? = null) : IRemoteTransition.Stub() {
        override fun startAnimation(token: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                    finishCallback: IRemoteTransitionFinishedCallback) {
            if (from != null) {
                val grow = info.changes.firstOrNull {
                    it.taskInfo != null && it.mode in intArrayOf(WindowManager.TRANSIT_OPEN, WindowManager.TRANSIT_TO_FRONT, WindowManager.TRANSIT_CHANGE)
                }
                if (grow != null && !grow.endAbsBounds.isEmpty) { grow(info, grow, from, t, finishCallback); return }
            }
            val fresh = mutableListOf<SurfaceControl>()
            info.changes.forEach { c ->
                when (c.mode) {
                    WindowManager.TRANSIT_CLOSE, WindowManager.TRANSIT_TO_BACK -> t.hide(c.leash)
                    else -> {
                        t.show(c.leash)
                        val new = fadeNew && c.mode == WindowManager.TRANSIT_OPEN && c.taskInfo != null
                        t.setAlpha(c.leash, if (new) 0f else 1f)
                        if (new) fresh += c.leash
                    }
                }
            }
            t.apply()
            fun finish() = runCatching { finishCallback.onTransitionFinished(null, null) }.onFailure { Log.w(TAG, "finish", it) }
            if (fresh.isEmpty()) { finish(); return }
            main.post {
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = FADE
                    addUpdateListener { a ->
                        SurfaceControl.Transaction().apply { fresh.forEach { setAlpha(it, a.animatedFraction) } }.apply()
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) = finish().let { }
                    })
                    start()
                }
            }
        }

        /** The chosen window grows from [from] into its bounds, fading up from half; the rest is still. */
        private fun grow(info: TransitionInfo, c: TransitionInfo.Change, from: android.graphics.Rect, t: SurfaceControl.Transaction,
                         finishCallback: IRemoteTransitionFinishedCallback) {
            info.changes.forEach {
                when (it.mode) {
                    WindowManager.TRANSIT_CLOSE, WindowManager.TRANSIT_TO_BACK -> t.hide(it.leash)
                    else -> { t.show(it.leash); t.setAlpha(it.leash, 1f) }
                }
            }
            val end = c.endAbsBounds
            val off = c.endRelOffset
            fun frame(tx: SurfaceControl.Transaction, f: Float) {
                val l = from.left + (end.left - from.left) * f
                val tp = from.top + (end.top - from.top) * f
                val w = from.width() + (end.width() - from.width()) * f
                val h = from.height() + (end.height() - from.height()) * f
                tx.setMatrix(c.leash, w / end.width(), 0f, 0f, h / end.height())
                tx.setPosition(c.leash, off.x + (l - end.left), off.y + (tp - end.top))
                tx.setAlpha(c.leash, 0.5f + 0.5f * f)
            }
            frame(t, 0f)
            t.apply()
            fun finish() = runCatching { finishCallback.onTransitionFinished(null, null) }.onFailure { Log.w(TAG, "finish", it) }
            main.post {
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = GROW
                    interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                    addUpdateListener { a -> SurfaceControl.Transaction().also { frame(it, a.animatedValue as Float) }.apply() }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            SurfaceControl.Transaction().also { frame(it, 1f) }.apply()
                            finish()
                        }
                    })
                    start()
                }
            }
        }

        override fun mergeAnimation(transition: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                    mergeTarget: IBinder, finishCallback: IRemoteTransitionFinishedCallback) {}

        override fun takeOverAnimation(transition: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                       finishCallback: IRemoteTransitionFinishedCallback,
                                       states: Array<WindowAnimationState>) {}

        override fun onTransitionConsumed(transition: IBinder, aborted: Boolean) {}
    }
}
