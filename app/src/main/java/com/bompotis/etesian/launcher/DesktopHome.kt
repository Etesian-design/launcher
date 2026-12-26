package com.bompotis.etesian.launcher

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Home on a desktop display (a PC's screen, or a monitor a phone is plugged into): the desktop itself, with the
 * Overview over it on request. The Overview is the shell's (etesian-design XShell): Events on the left, the open windows
 * in the middle, the apps on the right, in the N9 home's order. Its columns are home's own views, so the phone and the
 * desktop share one launcher and one set of views.
 */
class DesktopHome(context: Context, panes: List<View>, widgets: View? = null) : FrameLayout(context) {
    companion object {
        /** The shell's Overview side columns (XShell OV_SIDE). */
        const val SIDE_DP = 380f

        /** True on a desktop display: the PC's own screen, or any display home is started on besides the phone's. */
        fun isDesktop(activity: Activity): Boolean {
            val id = activity.display?.displayId ?: Display.DEFAULT_DISPLAY
            return id != Display.DEFAULT_DISPLAY || activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PC)
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    /** Fires when the Overview opens or closes. */
    var onShownChanged: ((Boolean) -> Unit)? = null
    /** The Overview was put away (Super, Esc) rather than left for an app: the windows come back as they were. */
    var onDismissed: (() -> Unit)? = null

    fun dismiss() { if (shown) { show(false); onDismissed?.invoke() } }

    private val overview = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(Color.BLACK)          // --hd-surface-home
        visibility = View.GONE
        isClickable = true
        defaultFocusHighlightEnabled = false     // a key press would light up the whole screen
    }

    /** The panes in the user's order (Settings → Desktop); Open windows ([windows]) takes the room the others leave. */
    fun setPanes(panes: List<View>, windows: View) {
        overview.removeAllViews()
        panes.forEachIndexed { i, v ->
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            if (i > 0) overview.addView(View(context).apply { setBackgroundColor(0x29FFFFFF) }, LinearLayout.LayoutParams(1, -1))   // --hd-c-divider on dark
            overview.addView(v, if (v === windows) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(dp(SIDE_DP), -1))
        }
    }

    /** A right-click on the desktop itself (not the Overview). */
    var onContextMenu: ((x: Float, y: Float) -> Unit)? = null

    init {
        // The widgets lie on the wallpaper, under the Overview.
        widgets?.let { addView(it, LayoutParams(-1, -1)) }
        addView(overview, LayoutParams(-1, -1))
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (!shown && e.actionMasked == android.view.MotionEvent.ACTION_DOWN &&
            e.isButtonPressed(android.view.MotionEvent.BUTTON_SECONDARY)) { onContextMenu?.invoke(e.rawX, e.rawY); return true }
        return super.onTouchEvent(e)
    }

    override fun onGenericMotionEvent(e: android.view.MotionEvent): Boolean {
        if (!shown && e.actionMasked == android.view.MotionEvent.ACTION_BUTTON_PRESS &&
            e.actionButton == android.view.MotionEvent.BUTTON_SECONDARY) { onContextMenu?.invoke(e.rawX, e.rawY); return true }
        return super.onGenericMotionEvent(e)
    }

    /** Puts [v] over the whole Overview, which then has neither the keyboard nor a screen reader until it is gone again (null). */
    fun over(v: View?) {
        while (childCount > 0 && getChildAt(childCount - 1) !== overview) removeViewAt(childCount - 1)
        overview.descendantFocusability = if (v == null) FOCUS_BEFORE_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
        overview.importantForAccessibility = if (v == null) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        v?.let { addView(it, LayoutParams(-1, -1)) }
    }

    /** Esc is first for what lies over the Overview: true when something did. */
    var onEscape: (() -> Boolean)? = null

    val shown get() = overview.visibility == View.VISIBLE

    fun show(on: Boolean) {
        if (on == shown) return
        overview.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            overview.alpha = 0f
            overview.animate().alpha(1f).setDuration(150).start()
        }
        onShownChanged?.invoke(on)
    }

    /** Keeps the Overview clear of the dock and bars (the desktop behind still runs edge to edge). */
    fun setBars(left: Int, right: Int) = overview.setPadding(left, 0, right, 0)

    /** Super went down with no other key yet: released alone, it closes the Overview (while it has the focus, the key
     *  comes here, not to the system's Super gesture). */
    private var superAlone = false

    /** Home's keys first (see HomeActivity.dispatchKeyEvent): true when the Overview took the key. */
    fun handleKey(event: android.view.KeyEvent): Boolean {
        val k = event.keyCode
        val isSuper = k == android.view.KeyEvent.KEYCODE_META_LEFT || k == android.view.KeyEvent.KEYCODE_META_RIGHT
        if (event.action == android.view.KeyEvent.ACTION_DOWN) superAlone = isSuper && event.repeatCount == 0 || (superAlone && isSuper)
        if (shown && isSuper) {
            if (event.action == android.view.KeyEvent.ACTION_UP && superAlone) dismiss()
            return true
        }
        // Esc closes the Overview, as Super does.
        if (shown && k == android.view.KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == android.view.KeyEvent.ACTION_UP && onEscape?.invoke() != true) dismiss()
            return true
        }
        return false
    }
}
