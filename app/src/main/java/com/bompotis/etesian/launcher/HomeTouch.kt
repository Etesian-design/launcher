package com.bompotis.etesian.launcher

import kotlin.math.abs
import kotlin.math.hypot

/**
 * What the fingers on the home screen are doing, from their positions alone (no Android classes: the unit tests feed
 * it made-up touches). [fingers] tells a two or three finger swipe from a pinch ([HomeSwipeDetector] acts on it);
 * [DoubleTap] finds a double tap ([HomeActivity] feeds it every touch).
 */
object HomeTouch {
    class Pt(val x: Float, val y: Float)

    sealed class Fingers {
        /** Not clear yet: keep holding the touch back. */
        object Wait : Fingers()
        /** Neither a swipe nor a pinch of ours: the view's own touch. */
        object HandBack : Fingers()
        data class Swipe(val dir: HomeSwipes.Dir) : Fingers()
        data class Pinch(val out: Boolean) : Fingers()
    }

    /** How far every finger travels together before it is a swipe, in dp. */
    const val SWIPE_DP = 40f
    /** How much the fingers' distance changes before they are no swipe, in dp. */
    const val SPREAD_DP = 24f
    /** How much it changes before it is a pinch of ours, in dp: twice what ends a swipe. */
    const val PINCH_DP = 48f
    /** A pinch changes the fingers' distance by at least this many times what they travel together. */
    const val PINCH_RATIO = 1.5f

    /**
     * [start]: where the fingers came down; [now]: where they are, in the same order. A swipe: every finger going the
     * same way, about as far apart as they started. A pinch ([pinch]: one is assigned here, two fingers only): their
     * distance changes by [PINCH_DP], far more than they travel together; with one finger still and the other moving
     * the distance changes twice as much as the middle moves, so that counts. Between the two nothing is ours.
     */
    fun fingers(start: List<Pt>, now: List<Pt>, density: Float, pinch: Boolean): Fingers {
        val n = start.size
        if (n < 2 || now.size != n) return Fingers.Wait
        val travel = SWIPE_DP * density
        var sx = 0f; var sy = 0f
        val dirs = HashSet<HomeSwipes.Dir>()
        var least = Float.MAX_VALUE
        for (i in 0 until n) {
            val dx = now[i].x - start[i].x; val dy = now[i].y - start[i].y
            sx += dx; sy += dy
            dirs += if (abs(dx) > abs(dy)) (if (dx > 0) HomeSwipes.Dir.RIGHT else HomeSwipes.Dir.LEFT)
                else (if (dy > 0) HomeSwipes.Dir.DOWN else HomeSwipes.Dir.UP)
            least = minOf(least, hypot(dx, dy))
        }
        val moved = hypot(sx, sy) / n
        val grown = span(now) - span(start)
        val spread = abs(grown)
        // The fingers' distance changes more than they travel together: no swipe.
        if (spread > SPREAD_DP * density && spread > moved * 0.5f) {
            if (!pinch || n != 2) return Fingers.HandBack
            if (spread >= PINCH_DP * density && spread >= moved * PINCH_RATIO) return Fingers.Pinch(out = grown > 0)
            // still more of a pinch than a move: it may become one; otherwise it is neither
            return if (spread >= moved) Fingers.Wait else Fingers.HandBack
        }
        // They go different ways.
        if (dirs.size > 1 && moved > travel / 2) return Fingers.HandBack
        if (moved < travel || least < travel / 2) return Fingers.Wait
        return Fingers.Swipe(dirs.single())
    }

    /** The widest distance between any two of the fingers. */
    fun span(p: List<Pt>): Float {
        var m = 0f
        for (i in p.indices) for (j in i + 1 until p.size) m = maxOf(m, hypot(p[i].x - p[j].x, p[i].y - p[j].y))
        return m
    }

    /**
     * A double tap on empty space: two short taps of one finger, each on empty space and without moving, the second
     * soon after the first and near it. Only watches: the view under the finger gets every touch as always, so a
     * single tap, a hold (edit mode) and a drag (scrolling, the views' swipe) are untouched. Times in milliseconds,
     * distances in pixels ([slop]: how far a tap may wander; [near]: how far apart the two taps may be).
     */
    class DoubleTap(private val slop: Float, private val near: Float) {
        private var tapping = false
        private var downAt = 0L
        private var downX = 0f
        private var downY = 0f
        /** The first tap, once it is one: when it lifted and where. */
        private var first: Triple<Long, Float, Float>? = null

        /** A finger comes down ([empty]: on nothing of the view's). */
        fun down(time: Long, x: Float, y: Float, empty: Boolean) {
            val f = first
            if (f != null && (time - f.first > GAP_MS || hypot(x - f.second, y - f.third) > near)) first = null
            tapping = empty
            if (!empty) first = null
            downAt = time; downX = x; downY = y
        }

        fun move(x: Float, y: Float) { if (tapping && hypot(x - downX, y - downY) > slop) cancel() }

        /** A second finger, or the touch taken away: no tap. */
        fun cancel() { tapping = false; first = null }

        /** The finger lifts. True: that was the second tap of a double tap. */
        fun up(time: Long): Boolean {
            if (!tapping || time - downAt > TAP_MS) { cancel(); return false }
            tapping = false
            if (first != null) { first = null; return true }
            first = Triple(time, downX, downY)
            return false
        }

        companion object {
            /** A tap is shorter than this (a hold, at 400 ms, is edit mode). */
            const val TAP_MS = 300L
            /** The second tap starts within this of the first one's end. */
            const val GAP_MS = 300L
        }
    }
}
