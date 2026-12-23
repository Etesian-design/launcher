package com.bompotis.etesian.launcher

import kotlin.math.abs

/**
 * Keeps Smartspacer's panel ([SmartspacerOverlay]: a window of Smartspacer's, over home) and the row of home views
 * together, so the Smartspacer view moves with the finger like the others.
 *
 * - The row moves (the finger is on one of our views): the panel is told how much of the Smartspacer view shows.
 * - The panel moves (the finger is on the panel): the row is put where the panel is, and rests on the next view when
 *   the panel has gone.
 * - The panel comes in from one side only, the one it was attached with. Whenever the row rests on a view beside
 *   Smartspacer's it is attached for that side, so it comes in from where the view is.
 * - Attached for the right, Smartspacer lays its page out right to left (that is how the side is chosen): once the
 *   row rests on it, it is attached for the left again, open, so the page reads the right way round. A finger on the
 *   panel therefore always takes it away to the left, on to the next view.
 *
 * Pure: the panel and the row are behind [Panel] and [Row].
 */
class SmartspacerPaging(private val panel: Panel, private val row: Row) {
    interface Panel {
        /** The side the panel comes in from: [LEFT], [RIGHT]; null while there is none. */
        val side: Int?
        fun attach(side: Int)
        fun startScroll()
        fun scroll(progress: Float)
        fun endScroll()
        fun open()
        fun close()
    }

    interface Row {
        /** Puts the row at [position] (in views, fractional); [settled]: it rests there. */
        fun follow(position: Float, settled: Boolean)
    }

    /** The Smartspacer view's place in the row of [count] views; -1: not there. */
    var index = -1
    var count = 0
    /** The row goes round ([HomePager.loops]). False: it stops at both ends, and nothing is beyond its first or last view. */
    var loops = true
    /** The panel covers the screen (or is on its way, under a finger of its own). */
    var open = false
        private set
    /** The row is moving the panel. */
    private var driving = false
    /** The row is being put where the panel is: its own moves then are not news for the panel. */
    private var following = false
    /** The panel was told to shut: what it says until it has is old news. */
    private var shutting = false
    /** The panel was told to open: a new one says "away" once before it does, which is not a finger taking it away. */
    private var opening = false
    /** The row has just let the panel rest open: until it says "open", its words are about the row's own moves. */
    private var resting = false
    /** The panel is being changed for one from the other side: the old one's words are old news. */
    private var swapping = false

    private fun wrap(d: Float): Float {
        if (!loops) return d
        val n = maxOf(count, 1).toFloat()
        return ((d + n / 2f) % n + n) % n - n / 2f
    }

    /** How much of the Smartspacer view shows with the row at [position], 0…1. */
    fun shown(position: Float) = if (index < 0) 0f else (1f - abs(wrap(index - position))).coerceIn(0f, 1f)

    /** The row is at [position] (dragged, animated or put there). */
    fun rowMoved(position: Float) {
        if (index < 0 || following) return
        val d = wrap(index - position)
        val p = (1f - abs(d)).coerceIn(0f, 1f)
        when {
            p <= 0f -> { stopDriving(0f); shut() }
            p >= 1f && !driving -> openNow()
            else -> {
                val side = if (d < 0f) LEFT else RIGHT
                if (!driving) {
                    shut()
                    // From the other side the panel cannot follow: the view's own face shows until the row rests.
                    if (panel.side != side || swapping) return
                    panel.startScroll(); driving = true; shutting = false; opening = false; resting = false
                } else if (panel.side != side && p < 1f) { stopDriving(0f); return }
                panel.scroll(p)
            }
        }
    }

    /** The row rests on view [i]. */
    fun rowSettled(i: Int) {
        if (index < 0) return
        if (!following) {
            if (driving && i == index && panel.side == RIGHT) {
                // Come in from the right, laid out right to left: the same page from the left takes its place, open
                // ([panelAttached]). The scroll is not ended first: Smartspacer would then be settling the old panel
                // while it is taken away, which it does not survive (1.11.6).
                driving = false; open = true; swapping = true
                panel.scroll(1f); panel.attach(LEFT)
            } else if (driving) { stopDriving(if (i == index) 1f else 0f); open = i == index }
            else if (i == index) openNow() else shut()
        }
        // Ready for the next swipe: Smartspacer is to the right of the view before it, to the left of the one after.
        // A row that does not loop has no view before its first or after its last (and with two views one side only).
        if (i != index && loops && count > 2) when (i) {
            Math.floorMod(index - 1, count) -> panel.attach(RIGHT)
            Math.floorMod(index + 1, count) -> panel.attach(LEFT)
        } else if (i != index && !loops) when (i) {
            index - 1 -> panel.attach(RIGHT)
            index + 1 -> panel.attach(LEFT)
        }
    }

    /**
     * The panel says where it is (0 away … 1 covering the screen). True: it moved by itself (a finger on it, or its
     * own settling after one), and the row went with it.
     */
    fun panelMoved(p: Float): Boolean {
        if (index < 0 || driving || swapping) return false
        if (shutting) { if (p <= 0f) shutting = false; return false }
        if (opening) { if (p <= 0f) return false; opening = false }
        if (resting) { if (p < 1f) return false; resting = false }
        if (!open) { if (p <= 0f) return false; open = true }
        val side = panel.side ?: return false
        following = true
        if (p <= 0f) {
            open = false
            val next = if (loops) Math.floorMod(index - side, maxOf(count, 1)) else (index - side).coerceIn(0, maxOf(count, 1) - 1)
            row.follow(next.toFloat(), settled = true)
        } else row.follow(index - side * (1f - p), settled = false)
        following = false
        return true
    }

    /** A panel is there (the first, or one for the other side): it starts shut. */
    fun panelAttached() {
        driving = false; shutting = false; swapping = false; resting = false
        if (index >= 0 && open) { opening = true; panel.open() }
    }

    /** The panel is gone (Smartspacer stopped, or was removed). */
    fun panelGone() { driving = false; open = false; shutting = false; opening = false; swapping = false; resting = false }

    /** Open at once, with no finger to follow: from the left, the way its page reads. */
    private fun openNow() {
        if (open) return
        open = true; shutting = false
        if (panel.side == RIGHT) { swapping = true; panel.attach(LEFT) } else { opening = true; panel.open() }
    }

    private fun stopDriving(at: Float) {
        if (!driving) return
        driving = false
        panel.scroll(at); panel.endScroll()
        if (at <= 0f) shutting = true else resting = true
    }

    private fun shut() {
        if (!open) return
        open = false; shutting = true; opening = false; resting = false
        panel.close()
    }

    companion object { const val LEFT = -1; const val RIGHT = 1 }
}
