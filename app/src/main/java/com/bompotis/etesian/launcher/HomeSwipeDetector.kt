package com.bompotis.etesian.launcher

import android.view.MotionEvent

/**
 * Two and three finger swipes inside the Applications view or the task list ([HomeSwipes], 2026-11-27, owner). Sits in
 * front of the home screen's own touch handling ([HomeActivity.dispatchTouchEvent]).
 *
 * Only while the view has something on that finger count: then from the second finger on the touch is held back from
 * the view (cancelled there) until it is clear what it is. Every finger moving the same way, apart by about as much as
 * they started, is the swipe: its action runs and the rest of the touch is ours. Anything else (a pinch: fingers moving
 * apart or together; fingers going different ways) is handed back to the view as if the fingers had just come down,
 * so pinching the task list and scrolling work as before. Nothing assigned: the touch is never seen here.
 *
 * Pinch in and pinch out ([HomeGestures]) are told apart here too, so one touch is never both: with a pinch assigned
 * on the view shown, two fingers are held back the same way, and a clear pinch (the fingers' distance changing by
 * [HomeTouch.PINCH_DP], far more than they travel together) runs it. The telling apart itself is [HomeTouch.fingers].
 */
class HomeSwipeDetector(
    private val density: Float,
    /** The view the touch is on, or null when it is neither the Applications view nor the task list. */
    private val view: () -> HomeSwipes.View?,
    private val assigned: (HomeSwipes.View, Int, HomeSwipes.Dir) -> HomeTarget?,
    /** A pinch is assigned, and the view the touch is on has no pinch of its own. */
    private val pinch: () -> Boolean,
    /** The view's own handling (the activity's super.dispatchTouchEvent). */
    private val forward: (MotionEvent) -> Boolean,
    private val run: (HomeTarget) -> Unit,
    /** Runs the pinch in or out; false when that one has nothing assigned. */
    private val runPinch: (out: Boolean) -> Boolean,
) {
    private enum class State { IDLE, HOLDING, TAKEN }
    private var state = State.IDLE
    private var on: HomeSwipes.View? = null
    private var fingers = 0
    private val start = HashMap<Int, Pair<Float, Float>>()
    /** Two fingers held back with a pinch assigned. */
    private var pinching = false

    /** True when the event is ours (the view must not see it). */
    fun onTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { reset(); on = view(); return false }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val v = on
                val n = ev.pointerCount
                if (state == State.TAKEN) return true
                pinching = n == 2 && pinch()
                if (!pinching && (v == null || n > 3 || HomeSwipes.Dir.entries.none { assigned(v, n, it) != null })) {
                    // more fingers than a swipe has, or nothing on this count: the view's (handed back if held)
                    if (state == State.HOLDING) { handBack(ev); return true }   // handed back with every finger
                    return false
                }
                if (state == State.IDLE) {
                    // the view lets go of the touch until it is clear what it is
                    forward(MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL })
                    state = State.HOLDING
                }
                baseline(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (state == State.TAKEN) return true
                if (state != State.HOLDING) return false
                decide(ev)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (state == State.TAKEN) return true
                if (state != State.HOLDING) return false
                // a finger lifted before it was a swipe: the rest is the view's, from here
                handBack(ev, lifting = ev.actionIndex)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val mine = state != State.IDLE
                reset()
                return mine
            }
        }
        return state != State.IDLE
    }

    private fun reset() { state = State.IDLE; start.clear(); fingers = 0; pinching = false }

    private fun baseline(ev: MotionEvent) {
        fingers = ev.pointerCount
        start.clear()
        for (i in 0 until ev.pointerCount) start[ev.getPointerId(i)] = ev.getX(i) to ev.getY(i)
    }

    private fun decide(ev: MotionEvent) {
        if (ev.pointerCount != fingers) return
        val from = ArrayList<HomeTouch.Pt>(fingers); val now = ArrayList<HomeTouch.Pt>(fingers)
        for (i in 0 until ev.pointerCount) {
            val (x0, y0) = start[ev.getPointerId(i)] ?: return
            from += HomeTouch.Pt(x0, y0); now += HomeTouch.Pt(ev.getX(i), ev.getY(i))
        }
        when (val f = HomeTouch.fingers(from, now, density, pinching)) {
            HomeTouch.Fingers.Wait -> Unit
            HomeTouch.Fingers.HandBack -> handBack(ev)
            is HomeTouch.Fingers.Pinch -> if (runPinch(f.out)) state = State.TAKEN else handBack(ev)
            is HomeTouch.Fingers.Swipe -> {
                val v = on ?: return handBack(ev)
                val a = assigned(v, fingers, f.dir) ?: return handBack(ev)
                state = State.TAKEN
                run(a)
            }
        }
    }

    /**
     * Gives the touch back to the view as though its fingers came down now, where they are: a down for the first,
     * then one pointer down for each other (but [lifting], the finger going up).
     */
    private fun handBack(ev: MotionEvent, lifting: Int = -1) {
        state = State.IDLE
        val idx = (0 until ev.pointerCount).filter { it != lifting }
        if (idx.isEmpty()) return
        val props = idx.map { i -> MotionEvent.PointerProperties().also { ev.getPointerProperties(i, it) } }
        val coords = idx.map { i -> MotionEvent.PointerCoords().also { ev.getPointerCoords(i, it) } }
        val t = ev.eventTime
        for (k in 1..idx.size) {
            val action = if (k == 1) MotionEvent.ACTION_DOWN
                else MotionEvent.ACTION_POINTER_DOWN or ((k - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            val e = MotionEvent.obtain(t, t, action, k, props.take(k).toTypedArray(), coords.take(k).toTypedArray(),
                ev.metaState, ev.buttonState, ev.xPrecision, ev.yPrecision, ev.deviceId, ev.edgeFlags, ev.source, ev.flags)
            forward(e)
            e.recycle()
        }
    }
}
