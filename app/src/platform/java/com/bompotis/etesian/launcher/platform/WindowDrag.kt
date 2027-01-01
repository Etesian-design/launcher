package com.bompotis.etesian.launcher.platform

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.ActivityThread
import android.app.PendingIntent
import android.app.WindowConfiguration
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.RemoteAnimationTarget
import android.view.SurfaceControl
import android.view.animation.DecelerateInterpolator
import android.window.TaskSnapshot
import android.window.TransitionInfo
import com.android.wm.shell.recents.IRecentsAnimationController
import com.android.wm.shell.recents.IRecentsAnimationRunner
import com.bompotis.etesian.launcher.AppPanes
import com.bompotis.etesian.launcher.HomeActivity
import com.bompotis.etesian.launcher.N9Sounds
import com.bompotis.etesian.launcher.SystemTasks
import com.bompotis.etesian.launcher.platform.EdgeGestures.Edge
import kotlin.math.abs

/**
 * Holds the foreground app's window during an edge swipe, the way Launcher3 does for its
 * swipe-up: a recents transition gives us the window's surface, which follows the finger
 * sideways (or down for close), with Open applications coming out of the dark behind it.
 */
class WindowDrag(
    private val ctx: Context,
    private val edge: Edge,
    private val taskId: Int,
    private val closing: Boolean,
    /**
     * The edge has a view of its own (Settings → Gestures, "Only by this swipe"): instead of the application leaving, home
     * comes in over it with that view, from the edge, following the finger, and the application goes back into the dark
     * behind it, as home does behind a leaving application (2026-11-24, user: the old minimise ran first, the view later).
     */
    private val viewIn: Boolean = false,
    /**
     * The application has a home view of its own ([AppPanes], its variant): it goes back into it, and from the left or
     * right edge the row of views moves on with the finger (2026-12-29, owner).
     */
    pane: Int? = null,
) {
    companion object {
        private const val TAG = "EtesianDrag"
        /** Fraction of the screen past which letting go minimises/closes. */
        const val COMMIT = 0.5f
        /** How home looks behind the application before the swipe starts. */
        const val HOME_SCALE = 0.9f
        const val HOME_LIGHT = 0.25f
        /** The darkest a window gets: closing at the bottom of the screen, and behind the app row. */
        private const val CLOSE_DARKEST = 0.7f
        private const val PEEK_DARKEST = 0.55f
        private const val FLING_DP_PER_S = 900f
        /** Two frames: home has drawn the application's picture. */
        private const val PANE_DRAWN_MS = 40L
        private val main = Handler(Looper.getMainLooper())
    }


    private var controller: IRecentsAnimationController? = null
    private var apps: List<RemoteAnimationTarget> = emptyList()
    private var homes: List<RemoteAnimationTarget> = emptyList()
    private var progress = 0f
    private var across = 0f
    private var ended = false
    private var finishWhenReady: Boolean? = null
    private var animator: ValueAnimator? = null
    /** A black layer over each application window: the N9's shadow on a window that is going away. */
    private val dims = HashMap<SurfaceControl, SurfaceControl>()
    /** The shadow over the window while the app row is up in front of it (0..1, animated). */
    private var peekShadow = 0f
    private var shadowAnimator: ValueAnimator? = null
    /** False when SystemUI isn't connected: then letting go just switches views, unanimated. */
    private var running = false
    /** The display's corner radius in px; never less than the 9 dp SystemUI's EtesianScreenFrame rounds applications by (square screens). */
    private val cornerRadius: Float = maxOf(9f * ctx.resources.displayMetrics.density, ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
        ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        ?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f)

    /** Which way the row moves on: -1 to the view before, 1 to the one after, 0 not at all. */
    private var side = if (closing) 0 else when (edge) { Edge.LEFT -> -1; Edge.RIGHT -> 1; else -> 0 }
    /** The page an application with a view of its own ends on; -1: it leaves as any other. */
    private val paneTo = pane?.let { v ->
        val own = HomeActivity.PAGE_APP_BASE + v
        HomeActivity.paneDragBegin(v, taskId, side, closing).also { if (it == own) side = 0 }
    } ?: -1

    fun begin() {
        val tasks = ProxyService.recentTasks ?: return
        if (viewIn) HomeActivity.prepareEdgeView(edge.name.lowercase())
        // Home is started (re-delivered) with this: it must ask for the edge's own view, or home switches back to Open
        // applications under the finger.
        val intent = HomeActivity.switcherIntent(ctx).apply {
            putExtra(HomeActivity.EXTRA_PAGE, landing())
        }
        val pending = PendingIntent.getActivity(ctx, 0, Intent().setPackage(ctx.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT or
                Intent.FILL_IN_COMPONENT or PendingIntent.FLAG_CANCEL_CURRENT,
            ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())
        val options = ActivityOptions.makeBasic().apply {
            setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
            setTransientLaunch()
        }
        running = runCatching {
            tasks.startRecentsTransition(pending, intent, options.toBundle(), null,
                ActivityThread.currentActivityThread().applicationThread, runner)
        }.onFailure { Log.w(TAG, "startRecentsTransition", it) }.isSuccess
    }

    private val runner = object : IRecentsAnimationRunner.Stub() {
        override fun onAnimationStart(
            controller: IRecentsAnimationController, apps: Array<RemoteAnimationTarget>,
            wallpapers: Array<RemoteAnimationTarget>?, homeContentInsets: Rect?, extras: Bundle?,
            info: TransitionInfo?,
        ) {
            Log.d(TAG, "start apps=${apps.map { "${it.taskId}/${it.mode}/${it.windowConfiguration.activityType}" }} " +
                "changes=${info?.changes?.map { "${it.taskInfo?.taskId}/${it.mode}/${it.taskInfo?.topActivityType}" }}")
            main.post {
                this@WindowDrag.controller = controller
                this@WindowDrag.apps = apps.filter { it.mode == RemoteAnimationTarget.MODE_CLOSING }
                homes = apps.filter { it.mode == RemoteAnimationTarget.MODE_OPENING }
                SurfaceControl.Transaction().apply {
                    apps.forEach { show(it.leash) }
                    apply()
                }
                apply()
                finishWhenReady?.let { if (it) commit() else cancel() }
            }
        }

        override fun onAnimationCanceled(taskIds: IntArray?, taskSnapshots: Array<TaskSnapshot>?) {
            main.post { ended = true; controller = null; if (paneTo >= 0) HomeActivity.paneDragEnd(left = true) }
        }

        override fun onTasksAppeared(app: Array<RemoteAnimationTarget>?, transitionInfo: TransitionInfo?) {}
    }

    fun update(progress: Float, across: Float) {
        if (ended || held) return
        this.progress = progress
        this.across = across
        apply()
    }

    /**
     * As on the N9: past half the screen, or a quick flick inward. Moving back towards the edge
     * when letting go (the user changed their mind) always slides the application back.
     */
    fun shouldCommit(inwardVelocityDp: Float, distance: Float = COMMIT) = when {
        inwardVelocityDp < -FLING_DP_PER_S / 3 -> false
        inwardVelocityDp > FLING_DP_PER_S -> progress > 0.08f
        else -> progress > distance
    }

    /**
     * Places everything for the current progress, as on the N9: the application only slides
     * along with the finger, while home behind it comes out of the dark, brightening from a
     * quarter and zooming in slightly to full size.
     */
    private fun apply(p: Float = progress) {
        val t = SurfaceControl.Transaction()
        if (viewIn) { applyViewIn(t, p); t.apply(); return }
        if (paneTo >= 0 && !closing) { applyPane(t, p); t.apply(); return }
        apps.forEach { target ->
            val b = target.screenSpaceBounds
            // The screen's own rounded corners, which the window keeps while it moves. The radius
            // only applies within a crop (Android 17 no longer falls back to the window's bounds).
            t.setWindowCrop(target.leash, b.width(), b.height())
            t.setCornerRadius(target.leash, cornerRadius)
            // N9: closing from the top, the window darkens the further it goes down (it is being closed);
            // with the app row up (a bottom swipe held), it falls into shadow behind the row.
            val shade = maxOf(if (closing && edge == Edge.TOP) CLOSE_DARKEST * p else 0f, PEEK_DARKEST * peekShadow)
            dim(t, target, shade)
            val distance = p * (if (edge == Edge.LEFT || edge == Edge.RIGHT) b.width() else b.height())
            when (edge) {
                Edge.LEFT -> t.setPosition(target.leash, b.left + distance, b.top.toFloat())
                Edge.RIGHT -> t.setPosition(target.leash, b.left - distance, b.top.toFloat())
                Edge.TOP -> t.setPosition(target.leash, b.left.toFloat(), b.top + distance)
                Edge.BOTTOM -> t.setPosition(target.leash, b.left.toFloat(), b.top - distance)
            }
        }
        homes.forEach { target ->
            val b = target.screenSpaceBounds
            val scale = HOME_SCALE + (1 - HOME_SCALE) * p
            t.setScale(target.leash, scale, scale)
            t.setPosition(target.leash, b.left + b.width() * (1 - scale) / 2, b.top + b.height() * (1 - scale) / 2)
            t.setWindowCrop(target.leash, b.width(), b.height())
            t.setCornerRadius(target.leash, cornerRadius / scale)
            t.setAlpha(target.leash, HOME_LIGHT + (1 - HOME_LIGHT) * p)
        }
        t.apply()
    }

    /**
     * An application going back into its view: it shrinks to where it stands there while the row, fully lit behind it,
     * moves along with it. With the app row up ([behindRow]) it drops into the shadow as any application does.
     */
    private fun applyPane(t: SurfaceControl.Transaction, p: Float) {
        val k = peekShadow
        val scale = AppPanes.scaleAt(p, side != 0).let { it + (1 - it) * k }
        apps.forEach { target ->
            val b = target.screenSpaceBounds
            t.setWindowCrop(target.leash, b.width(), b.height())
            t.setScale(target.leash, scale, scale)
            t.setPosition(target.leash, b.left + b.width() * ((1 - scale) / 2 - side * p),
                b.top + b.height() * ((1 - scale) / 2 - p * k))
            val back = (1 - scale) / (1 - AppPanes.SCALE)
            t.setCornerRadius(target.leash, cornerRadius + (AppPanes.CORNER - cornerRadius) * back)
            dim(t, target, PEEK_DARKEST * k)
        }
        homes.forEach { target ->
            val b = target.screenSpaceBounds
            val s = 1 - (1 - HOME_SCALE) * (1 - p) * k
            t.setScale(target.leash, s, s)
            t.setPosition(target.leash, b.left + b.width() * (1 - s) / 2, b.top + b.height() * (1 - s) / 2)
            t.setAlpha(target.leash, 1 - (1 - HOME_LIGHT) * (1 - p) * k)
        }
        HomeActivity.paneDragMove(side * p)
    }

    /** [viewIn]: home, with the edge's view, slides in over the application, which falls back into the dark. */
    private fun applyViewIn(t: SurfaceControl.Transaction, p: Float) {
        val behind = 1 - (1 - HOME_SCALE) * p
        apps.forEach { target ->
            val b = target.screenSpaceBounds
            t.setLayer(target.leash, 0)
            t.setWindowCrop(target.leash, b.width(), b.height())
            t.setScale(target.leash, behind, behind)
            t.setPosition(target.leash, b.left + b.width() * (1 - behind) / 2, b.top + b.height() * (1 - behind) / 2)
            t.setCornerRadius(target.leash, cornerRadius / behind)
            dim(t, target, (1 - HOME_LIGHT) * p)
        }
        homes.forEach { target ->
            val b = target.screenSpaceBounds
            val out = 1 - p
            t.setLayer(target.leash, Int.MAX_VALUE)
            t.setScale(target.leash, 1f, 1f)
            t.setAlpha(target.leash, 1f)
            t.setWindowCrop(target.leash, b.width(), b.height())
            t.setCornerRadius(target.leash, cornerRadius)
            when (edge) {
                Edge.LEFT -> t.setPosition(target.leash, b.left - b.width() * out, b.top.toFloat())
                Edge.RIGHT -> t.setPosition(target.leash, b.left + b.width() * out, b.top.toFloat())
                else -> t.setPosition(target.leash, b.left.toFloat(), b.top + b.height() * out)
            }
        }
    }

    /** Lets go past the threshold: the window slides on off screen, home comes fully into the light. */
    fun commit() {
        if (ended) return
        // Swiped in from the left edge, the window leaves to the right: the next one comes from there.
        if (paneTo < 0 && !closing && (edge == Edge.LEFT || edge == Edge.RIGHT)) RestoreTransition.fromRight = edge == Edge.LEFT
        // Close first, then show Open applications: 2026-11-04 it was the other way round, so the
        // closed application's card stayed there, full size, as if nothing had closed.
        if (!running) {
            ended = true
            if (closing) closeTask()
            showAfter()
            if (paneTo >= 0) HomeActivity.paneDragEnd(left = true)
            return
        }
        if (controller == null) { finishWhenReady = true; return }
        ended = true
        if (paneTo >= 0 && !closing) {
            animateTo(from = progress, to = 1f) {
                // Its picture first, in the same place, then the window goes from over it: nothing blinks.
                showAfter()
                HomeActivity.paneDragEnd(left = true)
                main.postDelayed({ finish(toHome = true) }, PANE_DRAWN_MS)
            }
            return
        }
        animateTo(from = progress, to = 1f) {
            finish(toHome = true)
            if (closing) closeTask()
            // The transient launch doesn't deliver our intent; make sure home shows Open applications
            // (or the view picked for this edge in Settings → Gestures).
            showAfter()
            if (paneTo >= 0) HomeActivity.paneDragEnd(left = true)
        }
    }

    /** Where the swipe lands, closing or not: its hook's view, or the N9's task list (Etesian settings → Gestures). */
    private fun showAfter() = HomeActivity.showStill(ctx, landing())
    private fun landing() = if (paneTo >= 0) paneTo else HomeActivity.pageAfterLeaving(ctx, edge.name.lowercase())

    private fun closeTask() {
        N9Sounds.play(ctx, N9Sounds.CLOSE)
        SystemTasks.remove(taskId)
    }

    /** Another application is opening on top: just end the transition with home underneath. */
    fun commitQuiet() {
        if (ended) return
        ended = true
        if (controller == null) { finishWhenReady = true; ended = false; return }
        if (paneTo >= 0) HomeActivity.paneDragEnd(left = true)
        finish(toHome = true)
    }

    /**
     * Rests the window at [to] (the app peek: just above the row of applications) and keeps the
     * transition open until [commitQuiet] (an icon opened) or [cancel] (back to the application).
     */
    fun settle(to: Float) {
        if (ended) return
        if (controller == null) { progress = to; return }
        animateTo(from = progress, to = to) { progress = to }
    }

    /**
     * The app row came up in front (a bottom swipe held, N9): the window slides by itself down to rest just above
     * the row, [to], and falls into shadow, so the row is in the foreground. The finger no longer moves it.
     */
    fun behindRow(to: Float) {
        if (ended) return
        held = true
        shadowAnimator?.cancel()
        shadowAnimator = ValueAnimator.ofFloat(peekShadow, 1f).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener { peekShadow = it.animatedValue as Float; if (animator?.isRunning != true) apply() }
            start()
        }
        if (controller == null) { progress = to; return }
        animateTo(from = progress, to = to) { progress = to }
    }

    /** True once the window rests behind the app row: finger moves no longer drag it. */
    var held = false
        private set

    /** Lets go early: the window springs back and the app carries on. */
    fun cancel() {
        if (ended || !running) {
            if (!ended && paneTo >= 0) HomeActivity.paneDragEnd(left = false)
            ended = true; return
        }
        if (controller == null) { finishWhenReady = false; return }
        ended = true
        animateTo(from = progress, to = 0f) {
            finish(toHome = false)
            if (paneTo >= 0) HomeActivity.paneDragEnd(left = false)
        }
    }

    private fun animateTo(from: Float, to: Float, end: () -> Unit) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (220 + 180 * abs(to - from)).toLong()
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val f = it.animatedFraction
                apply(from + (to - from) * f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = end()
            })
            start()
        }
    }

    /** The shadow layer of [target]'s window at [amount] (0: none). */
    private fun dim(t: SurfaceControl.Transaction, target: RemoteAnimationTarget, amount: Float) {
        val existing = dims[target.leash]
        if (amount <= 0f && existing == null) return
        val layer = existing ?: runCatching {
            SurfaceControl.Builder().setName("EtesianShadow").setColorLayer().setParent(target.leash)
                .setCallsite("WindowDrag.dim").build()
        }.onFailure { Log.w(TAG, "shadow layer", it) }.getOrNull()?.also {
            dims[target.leash] = it
            val b = target.screenSpaceBounds
            t.setColor(it, floatArrayOf(0f, 0f, 0f))
            t.setLayer(it, Int.MAX_VALUE)
            t.setWindowCrop(it, b.width(), b.height())
            t.setCornerRadius(it, cornerRadius)
            t.show(it)
        } ?: return
        t.setAlpha(layer, amount.coerceIn(0f, 1f))
    }

    private fun removeShadows() {
        if (dims.isEmpty()) return
        shadowAnimator?.cancel()
        val t = SurfaceControl.Transaction()
        dims.values.forEach { t.remove(it) }
        t.apply()
        dims.clear()
    }

    private fun finish(toHome: Boolean) {
        removeShadows()
        val c = controller ?: return
        controller = null
        runCatching { c.finish(toHome, toHome, null) }.onFailure { Log.w(TAG, "finish", it) }
    }
}
