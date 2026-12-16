package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The menu bar's panels (etesian-design XStatusPanel, XEventsPanel): a card that drops from the bar, in a shell window
 * of the bar's own, over the windows and not dimming them. Not an activity: the launcher is the home app, and Android
 * opens a home app's activities full screen with its own transitions. A click outside, Esc or the bar again closes it.
 */
class ShellPanel(private val ctx: Context, private val onClosed: () -> Unit = {}) {
    companion object {
        private var open: ShellPanel? = null
        private var openKind: String? = null

        /** Opens the [kind] panel, or closes it when it is the one open (the bar's item clicked again). */
        fun toggle(ctx: Context, kind: String, build: (ShellPanel) -> Unit) {
            val was = openKind
            open?.close()
            if (was == kind) return
            ShellMenu.dismiss(); ShellTooltip.hideAll()
            open = ShellPanel(ctx).also { openKind = kind; build(it) }
        }

        fun dismiss() { open?.close() }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private var onClose: () -> Unit = {}

    private val root = object : FrameLayout(ctx) {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode == KeyEvent.KEYCODE_ESCAPE || e.keyCode == KeyEvent.KEYCODE_BACK) {
                if (e.action == KeyEvent.ACTION_UP) close(); return true
            }
            return super.dispatchKeyEvent(e)
        }
    }.apply { setOnClickListener { close() } }

    /**
     * Shows [content] as the panel: [card] true draws the dark card round it (Events); false when the content draws its
     * own (the status menu). [height] is the card's, or wraps the content. [closing] runs when it goes.
     */
    fun show(content: View, card: Boolean, height: Int = FrameLayout.LayoutParams.WRAP_CONTENT, closing: () -> Unit = {}) {
        onClose = closing
        val bar = ctx.resources.getDimensionPixelSize(ctx.resources.getIdentifier("status_bar_height", "dimen", "android"))
        val holder: View = if (!card) content else FrameLayout(ctx).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF7141414.toInt()); cornerRadius = 8 * density; setStroke(1, 0x29FFFFFF)
            }
            clipToOutline = true
            elevation = 16 * density
            isClickable = true
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
        if (card) root.addView(holder, FrameLayout.LayoutParams(dp(380f), height, Gravity.TOP or Gravity.END).apply {
            topMargin = bar + dp(4f); rightMargin = dp(8f)
        }) else root.addView(holder, FrameLayout.LayoutParams(-1, -1))
        runCatching {
            wm.addView(root, WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                title = "EtesianPanel"
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            })
            root.requestFocus()
        }.onFailure { android.util.Log.w("EtesianPanel", "add", it); close() }
        // Drops from the bar: a short fade and an 8 dp slide down, as the web shell's menus.
        if (card) { holder.alpha = 0f; holder.translationY = -8 * density; holder.animate().alpha(1f).translationY(0f).setDuration(150).start() }
    }

    fun close() {
        if (open === this) { open = null; openKind = null }
        if (root.parent == null) return
        onClose()
        runCatching { wm.removeView(root) }
        onClosed()
    }
}
