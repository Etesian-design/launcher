package com.bompotis.etesian.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** The phone's status menu: [StatusMenu] in an activity of its own, dropping over the dimmed screen. */
class StatusMenuActivity : Activity(), StatusMenu.Host {
    private lateinit var menu: StatusMenu

    override val hostIntent: Intent get() = intent
    override val hostWindow get() = window
    override fun hostFinish() = finish()
    @Suppress("DEPRECATION") override fun noAnimation() = overridePendingTransition(0, 0)
    override fun onBack(back: () -> Unit) =
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
    override fun hideToolbar() {
        if (SystemToolbar.available(this)) SystemToolbar(this).set(back = false, items = emptyList(), style = "dark", hidden = true) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // N9: the menu leaves the way it came, up; no system close animation may slide the window down after it.
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        menu = StatusMenu(this, this)
        menu.create()
        setContentView(menu.root)
    }

    override fun onResume() { super.onResume(); menu.resume() }
    override fun onPause() { menu.pause(); super.onPause() }
    override fun onDestroy() { menu.dispose(); super.onDestroy() }

    companion object {
        const val EXTRA_DRAG = StatusMenu.EXTRA_DRAG
        const val EXTRA_DESKTOP = StatusMenu.EXTRA_DESKTOP
        fun beginDrag(y: Float) = StatusMenu.beginDrag(y)
        fun follow(y: Float) = StatusMenu.follow(y)
        fun release(velocityY: Float) = StatusMenu.release(velocityY)
    }
}
