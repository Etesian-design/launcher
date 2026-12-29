package com.bompotis.etesian.launcher.platform

import android.app.ActivityTaskManager
import android.app.KeyguardManager
import android.app.WindowConfiguration
import android.content.Context
import android.hardware.input.InputManager
import android.hardware.input.InputManagerGlobal
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.InputMonitor
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowManagerGlobal
import com.bompotis.etesian.launcher.AppPanes
import com.bompotis.etesian.launcher.Platform
import com.bompotis.etesian.launcher.GestureDeck
import com.bompotis.etesian.launcher.Prefs
import kotlin.math.abs

/**
 * N9 swipe gestures, read straight from the input system: swiping in from the left, right or
 * bottom edge minimises the application into Open applications with the window following the
 * finger; swiping down from the top edge closes it. Letting go early cancels.
 *
 * Android has no N9-style back, so Back is a shortcut a hook can have (Etesian settings → Gestures, [GestureDeck]).
 * A shortcut is the swipe itself (2026-11-27, owner): its squircle ([ShortcutHint]) or the lock screen's dark
 * ([LockCurtain]) comes in with the finger at once, and backing out before letting go cancels it. Two and three
 * fingers each have their own hooks ([Prefs.gestureDeck]): fingers joining just after the first make it their swipe.
 */
class EdgeGestures(private val ctx: Context) {

    enum class Edge { LEFT, RIGHT, TOP, BOTTOM }
    enum class Action { MINIMISE, CLOSE, BACK, PEEK, NONE }

    /** Latest SystemUI state flags (notification shade, keyguard, ...). */
    @Volatile var systemUiState = 0L

    private val density = ctx.resources.displayMetrics.density
    private val edgeWidth = 18 * density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()

    private var monitor: InputMonitor? = null
    private var receiver: InputEventReceiver? = null

    // Current gesture.
    private var edge: Edge? = null
    private var downX = 0f
    private var downY = 0f
    private var velocity: VelocityTracker? = null
    private var drag: WindowDrag? = null
    private var taskId = -1
    private var started = false

    // Bottom swipe: like the sides, the application goes to the background. Swipe up and hold still for half a
    // second, anywhere on the way, and the first row of applications comes up under the window instead (N9).
    private val main = android.os.Handler(Looper.getMainLooper())
    private var peek: AppPeek? = null
    private var stillX = 0f
    private var stillY = 0f
    private val peekHold = Runnable {
        if (!started || edge != Edge.BOTTOM || peek != null || drag == null) return@Runnable
        // Not while the on-screen keyboard is up: then a bottom swipe only minimises (user, 2026-11-18).
        if (android.provider.Settings.Secure.getInt(ctx.contentResolver, "etesian_ime_shown", 0) == 1) return@Runnable
        peek = AppPeek(ctx).takeUnless { it.isEmpty }?.also {
            it.show()
            // N9: the application drops by itself to just above the row and falls into shadow behind it.
            drag?.behindRow(it.rowHeight / screenH.toFloat())
            runCatching {
                ctx.getSystemService(android.os.Vibrator::class.java)
                    .vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK))
            }
        }
    }
    /** The application rests on the row, waiting for a tap (true: an icon was tapped). */
    private var parked: ((Float, Float) -> Unit)? = null

    private val sideBar = SideBar(ctx) { perform(it) }
    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        updateSideBar()
    }
    private fun updateSideBar() {
        if (Prefs.breeze(ctx)) sideBar.show() else sideBar.hide()
    }

    /** An action picked in settings, run from the edge bar. */
    private fun perform(action: String) {
        val top = runCatching { ActivityTaskManager.getService().focusedRootTaskInfo }.getOrNull()
        val inApp = top != null && top.activityType != WindowConfiguration.ACTIVITY_TYPE_HOME
        val id = top?.childTaskIds?.lastOrNull() ?: top?.taskId ?: -1
        when (action) {
            Prefs.ACTION_BACK -> sendBack()
            // An application with a home view of its own goes back into it (from the bottom: the row stays there).
            Prefs.ACTION_MINIMISE -> if (inApp) AppPanes.of(ctx, id).let { v ->
                WindowDrag(ctx, if (v != null) Edge.BOTTOM else Edge.RIGHT, id, closing = false, pane = v).apply { begin(); commit() }
            }
            Prefs.ACTION_CLOSE -> if (inApp) WindowDrag(ctx, Edge.TOP, id, closing = true, pane = AppPanes.of(ctx, id)).apply { begin(); commit() }
            Prefs.ACTION_SWITCHER -> ctx.startActivity(com.bompotis.etesian.launcher.HomeActivity.switcherIntent(ctx))
            Prefs.ACTION_SINGLE_HAND -> com.bompotis.etesian.launcher.SingleHand.toggle(ctx)
        }
    }

    fun start() {
        Prefs.of(ctx).registerOnSharedPreferenceChangeListener(prefsListener)
        updateSideBar()
        val im = ctx.getSystemService(InputManager::class.java)
        monitor = im.monitorGestureInput("etesian-edges", Display.DEFAULT_DISPLAY).also { m ->
            receiver = object : InputEventReceiver(m.inputChannel, Looper.getMainLooper()) {
                override fun onInputEvent(event: InputEvent) {
                    if (event is MotionEvent) onMotion(event)
                    finishInputEvent(event, false)
                }
            }
        }
    }

    fun stop() {
        Prefs.of(ctx).unregisterOnSharedPreferenceChangeListener(prefsListener)
        sideBar.hide()
        receiver?.dispose(); receiver = null
        monitor?.dispose(); monitor = null
    }

    private var onBar = false
    /** The stream started while Breeze's menu was open: it is the menu's (or closes it), nothing else. */
    private var onMenu = false

    private fun onMotion(e: MotionEvent) {
        // Streams that start on the edge bar belong to the bar.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            onMenu = sideBar.menuShowing
            if (onMenu) { onBar = false; sideBar.onOutsideDown(e.rawX, e.rawY) }
        }
        if (onMenu) return
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            onBar = sideBar.bounds.contains(e.rawX.toInt(), e.rawY.toInt())
            if (!onBar) sideBar.onOutsideDown(e.rawX, e.rawY)
            if (onBar) monitor?.pilferPointers()
        }
        if (onBar) { sideBar.onTouch(e); return }
        // Parked on the app row: every touch is the row's, and the tap ends it.
        parked?.let { tap ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) monitor?.pilferPointers()
            if (e.actionMasked == MotionEvent.ACTION_UP) { parked = null; tap(e.rawX, e.rawY) }
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(e)
            MotionEvent.ACTION_MOVE -> if (edge != null) onMove(e)
            MotionEvent.ACTION_UP -> if (edge != null) onUp(e, cancelled = false)
            MotionEvent.ACTION_CANCEL -> if (edge != null) onUp(e, cancelled = true)
            MotionEvent.ACTION_POINTER_DOWN -> if (edge != null && !started) {
                // Two or three fingers landing together (the first one at the edge): that count's own hooks.
                if (e.pointerCount in 2..3 && e.eventTime - downTime < MULTI_MS) refinger(e.pointerCount) else reset()
            }
        }
    }

    private val statusBarHeight = ctx.resources.getDimensionPixelSize(
        ctx.resources.getIdentifier("status_bar_height", "dimen", "android"))

    /**
     * The screen as it is now, in the input monitor's coordinates. Not our resources: home is
     * portrait-only and its process keeps a portrait configuration, so with the phone in landscape
     * (2026-11-04) a swipe down measured against 2160 px never got past half way and nothing closed.
     */
    private fun screen(): Pair<Int, Int> {
        val mode = ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY).mode
        val a = mode.physicalWidth; val b = mode.physicalHeight
        val rot = runCatching { WindowManagerGlobal.getWindowManagerService()!!.defaultDisplayRotation }.getOrDefault(0)
        return if (rot % 2 == 1) maxOf(a, b) to minOf(a, b) else minOf(a, b) to maxOf(a, b)
    }
    private var screenW = 0
    private var screenH = 0

    /** The band under the status bar where a swipe down still closes the application. */
    private val topBand = 24 * density
    /** The touch started in that band (not on the status bar itself). */
    private var belowBar = false

    /** True while a touch on the status bar might still turn out to be a tap. */
    private var statusTap = false
    private var downTime = 0L
    /** Home is in front: a status bar swipe is swallowed (no shade) but closes nothing. */
    private var onHome = false
    /** The launcher's screens that are home, not applications: home itself, and the status menu over it. */
    private val HOME_LIKE = setOf(com.bompotis.etesian.launcher.HomeActivity::class.java.name,
        com.bompotis.etesian.launcher.StatusMenuActivity::class.java.name)

    private fun onDown(e: MotionEvent) {
        reset()
        screen().let { screenW = it.first; screenH = it.second }
        val w = screenW
        val h = screenH
        val x = e.rawX
        val y = e.rawY
        // The edge swipes are the gesture deck's hooks (Etesian settings → Gestures, 2026-11-25). Status menu on the top
        // hook: it comes with a swipe down instead of a tap, and the top swipe closes nothing. Never Android's shade.
        fingers = 1
        deck = Prefs.gestureDeck(ctx, 1)
        statusSwipe = deck.statusOnTop
        val candidate = when {
            // N9: the whole status bar belongs to Etesian; no notification shade.
            y < statusBarHeight -> Edge.TOP
            // A thumb coming in from the top bezel is often first seen just under the status
            // bar: a clearly downward swipe from there still closes the application.
            y < statusBarHeight + topBand && x >= edgeWidth && x <= w - edgeWidth -> Edge.TOP
            x < edgeWidth -> Edge.LEFT
            x > w - edgeWidth -> Edge.RIGHT
            y > h - edgeWidth -> Edge.BOTTOM
            else -> return
        }
        // Android mode keeps its own back gesture and shade; Etesian still answers the bottom edge.
        if (ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            // N9: no shade on the lock screen either.
            if (candidate == Edge.TOP) monitor?.pilferPointers()
            // Unlocking is SystemUI's sideways swipe (EtesianKeyguardSwipe); edges stay its.
            return
        }
        val top = runCatching { ActivityTaskManager.getService().focusedRootTaskInfo }.getOrNull()
        // Home by type, or the launcher itself in an ordinary task (started by name, e.g. from a shortcut or a test):
        // either way it is the home screen, not an application to leave (2026-11-25). Only the home screen itself: the
        // launcher's other screens (its Settings) are applications like any other, so Back and leaving work there
        // (2026-11-26).
        onHome = top == null || top.activityType == WindowConfiguration.ACTIVITY_TYPE_HOME ||
            top.topActivity?.className in HOME_LIKE
        // On the home screen, an edge with a view of its own ("Only from …") brings that view in; the touch is seen here
        // because the bottom bar's window covers the bottom edge, so the home screen never gets it (2026-11-22).
        // While such a view is in, every other edge leads back too (HomeActivity.dragBegin).
        // Nothing for one finger here (on the home screen): kept only if two or three fingers have something, and then
        // it does nothing unless they come.
        idle = !evaluate(candidate, y)
        if (idle && (2..3).none { !Prefs.gestureDeck(ctx, it).hook(deckEdge(candidate)).empty }) return
        taskId = top?.childTaskIds?.lastOrNull() ?: top?.taskId ?: -1
        edge = candidate
        // Under the status bar the touch stays the app's (a tap, a sideways scroll) until it
        // turns out to be a swipe down (onMove).
        belowBar = candidate == Edge.TOP && y >= statusBarHeight
        statusTap = candidate == Edge.TOP && !belowBar && !statusSwipe
        // N9: nothing on the status bar reaches Android's shade, not even a long press.
        if (candidate == Edge.TOP && !belowBar) monitor?.pilferPointers()
        downTime = e.eventTime
        downX = x
        downY = y
        velocity = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    /**
     * What a swipe from [candidate] does with the deck in use; false when, on the home screen, it does nothing at all.
     */
    private fun evaluate(candidate: Edge, y: Float): Boolean {
        val hook = deckEdge(candidate)
        homeEdgeView = onHome && !(candidate == Edge.TOP && statusSwipe) &&
            (hook in deck.swipeOnly || com.bompotis.etesian.launcher.HomeActivity.sheetShowing())
        // The hook's shortcut (Status menu is the status-menu swipe itself); Back has nothing to go back from on home.
        shortcut = deck.hook(hook).shortcut?.takeIf {
            it != GestureDeck.Action.STATUS && !(onHome && (homeEdgeView || it == GestureDeck.Action.BACK))
        }
        // On the home screen itself an edge does something only with a view of its own, a shortcut or actions to run.
        homeActions = onHome && !homeEdgeView && shortcut == null && deck.actions(hook, inApp = false).any { !it.shortcut }
        return !(onHome && !homeEdgeView && !homeActions && shortcut == null && (candidate != Edge.TOP || y >= statusBarHeight))
    }

    /** More fingers joined before the swipe began: [n] fingers' hooks from here on. */
    private fun refinger(n: Int) {
        fingers = n
        deck = Prefs.gestureDeck(ctx, n)
        statusSwipe = deck.statusOnTop
        // A tap on the status bar is one finger's.
        statusTap = false
        idle = !evaluate(edge!!, downY)
        if (idle) { reset(); return }
        if (edge == Edge.TOP && !belowBar) monitor?.pilferPointers()
    }

    /** N9 status menu: a tap on the status bar opens Etesian's status menu, never notifications. */
    private fun openStatusMenu(drag: Boolean = false) {
        // A tap is a press and sounds like one; a swipe the finger carries makes no sound (2026-11-24, user).
        if (!drag) com.bompotis.etesian.launcher.N9Sounds.play(ctx, com.bompotis.etesian.launcher.N9Sounds.PRESS)
        // While recording, the red dot sits on the right of the status bar (with the system
        // icons): a tap there asks "Stop recording?" instead (approved "Recording dot").
        if (!drag && com.bompotis.etesian.launcher.Recorder.on(ctx) && downX > screenW / 2f) {
            com.bompotis.etesian.launcher.Recorder.askToStop(ctx)
            return
        }
        ctx.startActivity(android.content.Intent(ctx, com.bompotis.etesian.launcher.StatusMenuActivity::class.java)
            .putExtra(com.bompotis.etesian.launcher.StatusMenuActivity.EXTRA_DRAG, drag)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    /** How far the finger has travelled inward from its edge. */
    private fun inward(e: MotionEvent) = when (edge!!) {
        Edge.LEFT -> e.rawX - downX
        Edge.RIGHT -> downX - e.rawX
        Edge.TOP -> e.rawY - downY
        Edge.BOTTOM -> downY - e.rawY
    }

    private fun across(e: MotionEvent) = when (edge!!) {
        Edge.LEFT, Edge.RIGHT -> e.rawY - downY
        Edge.TOP, Edge.BOTTOM -> e.rawX - downX
    }

    /**
     * What finishing this edge's swipe does in an application (a hook without a shortcut): Close app closes it;
     * otherwise it leaves (minimises) to where the hook lands (bottom: with the N9's peek).
     */
    private fun edgeAction(): Action {
        val acts = deck.hook(deckEdge(edge!!)).actions
        return when {
            GestureDeck.Action.CLOSE in acts -> Action.CLOSE
            edge == Edge.BOTTOM -> Action.PEEK
            else -> Action.MINIMISE
        }
    }

    private fun deckEdge(e: Edge) = when (e) {
        Edge.TOP -> GestureDeck.Edge.TOP; Edge.LEFT -> GestureDeck.Edge.LEFT
        Edge.RIGHT -> GestureDeck.Edge.RIGHT; Edge.BOTTOM -> GestureDeck.Edge.BOTTOM
    }

    /** The hook's other actions (torch, screenshot…), once the swipe has gone through. */
    private fun runHookActions(e: Edge, inApp: Boolean) {
        val acts = deck.actions(deckEdge(e), inApp)
        if (acts.isNotEmpty()) main.post { com.bompotis.etesian.launcher.GestureActions.run(ctx, acts, inApp) }
    }

    private fun onMove(e: MotionEvent) {
        velocity?.addMovement(e)
        val d = inward(e)
        if (started && edge == Edge.TOP && statusSwipe) {
            val y = e.rawY
            main.post { com.bompotis.etesian.launcher.StatusMenuActivity.follow(y) }
            return
        }
        if (statusTap && (abs(d) > slop || abs(across(e)) > slop)) statusTap = false
        if (!started) {
            if (d > slop && d > abs(across(e))) {
                // One finger with nothing here; it was only kept for two or three.
                if (idle) { reset(); return }
                val sc = shortcut
                if (sc != null) {
                    // A shortcut is the swipe: it answers the finger at once, over the app or the home screen.
                    monitor?.pilferPointers()
                    started = true
                    if (!onHome) Platform.edgeGestureActive = true
                    if (sc == GestureDeck.Action.LOCK) curtain = LockCurtain(ctx, edge!!, screenW, screenH).also { it.show() }
                    else hint = ShortcutHint(ctx, edge!!, sc).also { it.show(downX, downY); it.update(d) }
                    return
                }
                if (edge == Edge.TOP && statusSwipe) {
                    monitor?.pilferPointers()
                    started = true
                    // The menu follows the finger down (not a tap's drop): it hangs from it until it lets go.
                    val y = e.rawY
                    main.post { com.bompotis.etesian.launcher.StatusMenuActivity.beginDrag(y); openStatusMenu(drag = true) }
                    return
                }
                if (onHome && homeEdgeView) {
                    // The edge view moves with the finger, in or out, as an application window does (2026-11-24, user).
                    monitor?.pilferPointers()
                    started = true
                    val name = edge!!.name.lowercase()
                    main.post { com.bompotis.etesian.launcher.HomeActivity.edgeDragBegin(name) }
                    return
                }
                if (onHome) {
                    // Swallow it so the shade doesn't open; there's no application to close (its actions run on letting go).
                    monitor?.pilferPointers()
                    started = true
                    return
                }
                val action = edgeAction()
                if (action == Action.NONE) { reset(); return }
                started = true
                Platform.edgeGestureActive = true
                // From here on the gesture is ours: the app gets a cancel.
                monitor?.pilferPointers()
                // An edge with a view of its own brings that view in over the application, with the finger, instead
                // of minimising it first and switching views afterwards (2026-11-24, user).
                // An application with a home view of its own goes back into it: from the sides always (the row moves on),
                // from the top and bottom unless their hook has a view.
                val side = edge == Edge.LEFT || edge == Edge.RIGHT
                val pane = if (side || deck.hook(deckEdge(edge!!)).card == null) AppPanes.of(ctx, taskId) else null
                viewIn = pane == null && action != Action.BACK && deckEdge(edge!!) in deck.swipeOnly
                drag = WindowDrag(ctx, edge!!, taskId, closing = action == Action.CLOSE, viewIn = viewIn, pane = pane).also { it.begin() }
                if (action == Action.PEEK && !viewIn) { stillX = e.rawX; stillY = e.rawY; main.postDelayed(peekHold, PEEK_HOLD_MS) }
            } else if (abs(across(e)) > slop * 2 && (edge != Edge.TOP || belowBar)) {
                reset()
            }
            return
        }
        val travel = if (edge == Edge.LEFT || edge == Edge.RIGHT) screenW else screenH
        val progress = (d / travel).coerceIn(0f, 1f)
        hint?.let { it.update(d); return }
        curtain?.let { it.update(progress); return }
        if (onHome && homeEdgeView) { main.post { com.bompotis.etesian.launcher.HomeActivity.edgeDragMove(progress) }; return }
        drag?.update(progress, across(e))
        if (viewIn) return
        if (edge == Edge.BOTTOM) {
            peek?.hover(e.rawX, e.rawY)
            // Still moving: the half-second hold starts again from here.
            if (peek == null && kotlin.math.hypot(e.rawX - stillX, e.rawY - stillY) > slop) {
                stillX = e.rawX; stillY = e.rawY
                main.removeCallbacks(peekHold)
                main.postDelayed(peekHold, PEEK_HOLD_MS)
            }
        }
    }

    /** The finger's speed away from the edge, in px/s. */
    private fun inwardVelocity(): Float {
        val vt = velocity ?: return 0f
        vt.computeCurrentVelocity(1000)
        return when (edge!!) {
            Edge.LEFT -> vt.xVelocity
            Edge.RIGHT -> -vt.xVelocity
            Edge.TOP -> vt.yVelocity
            Edge.BOTTOM -> -vt.yVelocity
        }
    }

    private fun onUp(e: MotionEvent, cancelled: Boolean) {
        main.removeCallbacks(peekHold)
        if (!started) {
            if (!cancelled && statusTap && e.eventTime - downTime < ViewConfiguration.getLongPressTimeout()) openStatusMenu()
            reset(); return
        }
        val sh = hint; val cu = curtain
        if (sh != null || cu != null) {
            val sc = shortcut!!
            val inApp = !onHome
            hint = null; curtain = null
            if (cu != null) {
                val travel = if (edge == Edge.LEFT || edge == Edge.RIGHT) screenW else screenH
                val go = !cancelled && cu.shouldCommit((inward(e) / travel).coerceIn(0f, 1f), inwardVelocity() / density)
                cu.release(go) { com.bompotis.etesian.launcher.GestureActions.run(ctx, listOf(sc), inApp) }
            } else {
                // Letting go where it is blue runs it; backed out (grey again) nothing happens.
                val go = !cancelled && sh!!.armed
                sh!!.hide(ran = go)
                if (go) {
                    if (sc == GestureDeck.Action.BACK) sendBack()
                    // A screenshot waits for the squircle to be gone, so it is not in it.
                    else main.postDelayed({ com.bompotis.etesian.launcher.GestureActions.run(ctx, listOf(sc), inApp) },
                        if (sc == GestureDeck.Action.SCREENSHOT) 300L else 0L)
                }
            }
            reset(); return
        }
        if (edge == Edge.TOP && statusSwipe) {
            val v = if (cancelled) -Float.MAX_VALUE else inwardVelocity()
            main.post { com.bompotis.etesian.launcher.StatusMenuActivity.release(v) }
            reset(); return
        }
        if (onHome && homeEdgeView) {
            val v = if (cancelled) -Float.MAX_VALUE else inwardVelocity() / density
            main.post { com.bompotis.etesian.launcher.HomeActivity.edgeDragEnd(v) }
            reset(); return
        }
        if (onHome) {
            // Actions on the home screen: past the same distance as leaving an app.
            if (!cancelled && homeActions && inward(e) / (if (edge == Edge.LEFT || edge == Edge.RIGHT) screenW else screenH) > 0.15f) runHookActions(edge!!, inApp = false)
            reset(); return
        }
        val v = inwardVelocity()
        val window = drag
        val peeked = peek
        when {
            cancelled -> window?.cancel()
            peeked != null && window != null -> when {
                // Let go over an icon: open it.
                peeked.launchAt(e.rawX, e.rawY) -> window.commitQuiet()
                // N9: the application drops onto the row and stays there; the user has to tap an
                // icon or the application (back to it). 2026-11-04: it sprang back instead.
                else -> {
                    peek = null
                    window.settle(peeked.rowHeight / screenH.toFloat())
                    parked = { x, y -> if (peeked.tap(x, y)) window.commitQuiet() else window.cancel() }
                }
            }
            window != null -> when {
                window.shouldCommit(v / density, Prefs.closeDistance(ctx)) -> {
                    window.commit(); runHookActions(edge!!, inApp = true)
                }
                else -> window.cancel()
            }
        }
        // The drag finishes its own animation.
        drag = null
        reset()
    }

    /** The swipe started on the home screen at an edge with its own view. */
    private var homeEdgeView = false
    /** In an application, from an edge with its own view: that view comes in over it (WindowDrag.viewIn). */
    private var viewIn = false
    /** The top edge opens the status menu with a swipe down (Status menu on the top hook), not a tap; it closes nothing. */
    private var statusSwipe = false
    /** On the home screen, an edge whose hook has actions to run (no view of its own). */
    private var homeActions = false
    /** The gesture deck, read at each touch down (and again for two or three fingers). */
    private var deck = GestureDeck.N9
    /** Fingers on this swipe: 1, or 2 or 3 when they joined just after the first. */
    private var fingers = 1
    /** One finger has nothing to do here; the touch is kept in case two or three fingers follow. */
    private var idle = false
    /** The hook's shortcut, when it has one: the swipe is that shortcut. */
    private var shortcut: GestureDeck.Action? = null
    private var hint: ShortcutHint? = null
    private var curtain: LockCurtain? = null

    private fun reset() {
        fingers = 1
        idle = false
        shortcut = null
        hint?.hide(); hint = null
        curtain?.hideNow(); curtain = null
        homeEdgeView = false
        homeActions = false
        viewIn = false
        statusSwipe = false
        main.removeCallbacks(peekHold)
        Platform.edgeGestureActive = false
        statusTap = false
        belowBar = false
        onHome = false
        peek?.hide()
        peek = null
        edge = null
        started = false
        velocity?.recycle()
        velocity = null
        drag?.cancel()
        drag = null
    }

    companion object {
        /** Held this long on a swipe up from the bottom, the row of applications comes up. */
        const val PEEK_HOLD_MS = 500L
        /** Fingers joining within this of the first make a two or three finger swipe. */
        const val MULTI_MS = 200L
    }

    private fun sendBack() {
        val now = SystemClock.uptimeMillis()
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            val ev = KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_VIRTUAL_HARD_KEY,
                InputDevice.SOURCE_KEYBOARD)
            InputManagerGlobal.getInstance().injectInputEvent(ev, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC)
        }
    }
}
