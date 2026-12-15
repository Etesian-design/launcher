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

    fun options(displayId: Int?, fadeNew: Boolean): Bundle =
        ActivityOptions.makeRemoteTransition(RemoteTransition(Runner(fadeNew), "EtesianDesk")).apply {
            displayId?.let { setLaunchDisplayId(it) }
            // A new app is a window. While the Overview is up the desk is put away, and Android would otherwise
            // open the app full screen, with no title bar.
            if (fadeNew) launchWindowingMode = android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM
        }.toBundle()

    private class Runner(private val fadeNew: Boolean) : IRemoteTransition.Stub() {
        override fun startAnimation(token: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                    finishCallback: IRemoteTransitionFinishedCallback) {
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

        override fun mergeAnimation(transition: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                    mergeTarget: IBinder, finishCallback: IRemoteTransitionFinishedCallback) {}

        override fun takeOverAnimation(transition: IBinder, info: TransitionInfo, t: SurfaceControl.Transaction,
                                       finishCallback: IRemoteTransitionFinishedCallback,
                                       states: Array<WindowAnimationState>) {}

        override fun onTransitionConsumed(transition: IBinder, aborted: Boolean) {}
    }
}
