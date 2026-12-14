package com.bompotis.etesian.launcher

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout

/**
 * The desktop's Events panel (etesian-design XEventsPanel): home's Events view as a card dropping from the menu bar's
 * clock at the top right, over the windows. A click outside, Esc or the clock again closes it.
 */
class EventsPanelActivity : Activity() {
    private lateinit var events: EventsPage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        @Suppress("DEPRECATION") window.navigationBarColor = 0
        @Suppress("DEPRECATION") window.statusBarColor = 0
        window.isNavigationBarContrastEnforced = false
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val bar = resources.getDimensionPixelSize(resources.getIdentifier("status_bar_height", "dimen", "android"))
        events = EventsPage(this, onOpened = { finish() })
        val card = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF7141414.toInt()); cornerRadius = 8 * d; setStroke(1, 0x29FFFFFF)
            }
            clipToOutline = true
            elevation = 16 * d
            isClickable = true
            addView(events, FrameLayout.LayoutParams(-1, -1))
        }
        val root = FrameLayout(this).apply {
            addView(card, FrameLayout.LayoutParams(dp(380f), resources.displayMetrics.heightPixels - bar - dp(16f), Gravity.TOP or Gravity.END).apply {
                topMargin = bar + dp(4f); rightMargin = dp(8f)
            })
            setOnClickListener { finish() }
        }
        setContentView(root)
        events.applyInsets(0, dp(8f), 0, dp(8f))
        card.alpha = 0f; card.translationY = -8 * d
        card.animate().alpha(1f).translationY(0f).setDuration(150).start()
    }

    override fun onResume() { super.onResume(); events.onShown() }

    override fun onPause() { super.onPause(); finish() }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE) { if (event.action == android.view.KeyEvent.ACTION_UP) finish(); return true }
        return super.dispatchKeyEvent(event)
    }
}
