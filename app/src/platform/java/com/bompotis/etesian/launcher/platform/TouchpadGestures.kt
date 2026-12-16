package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.hardware.input.InputManager
import android.os.Looper
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.InputMonitor
import android.view.MotionEvent
import kotlin.math.abs

/**
 * A touchpad's three-finger swipes on a desktop display (the shell's): up opens or closes the Overview, down shows the
 * desktop, sideways goes back to the window before. Android hands such swipes to Quickstep's recents only, so they are
 * watched here through an input monitor; apps never see them anyway (the system takes multi-finger swipes off them).
 */
class TouchpadGestures(
    private val ctx: Context,
    private val displayId: Int,
    private val onUp: () -> Unit,
    private val onDown: () -> Unit,
    private val onSide: (right: Boolean) -> Unit,
    /** Four fingers sideways: the next or previous workspace (21-desktop.md). */
    private val onFourSide: (right: Boolean) -> Unit = {},
) {
    private var monitor: InputMonitor? = null
    private var receiver: InputEventReceiver? = null
    private var dx = 0f
    private var dy = 0f
    private var fingers = 0

    fun start() {
        if (monitor != null) return
        monitor = runCatching { ctx.getSystemService(InputManager::class.java).monitorGestureInput("etesian-touchpad", displayId) }
            .getOrNull()?.also { m ->
                receiver = object : InputEventReceiver(m.inputChannel, Looper.getMainLooper()) {
                    override fun onInputEvent(event: InputEvent) {
                        if (event is MotionEvent) onMotion(event)
                        finishInputEvent(event, false)
                    }
                }
            }
    }

    fun stop() {
        receiver?.dispose(); receiver = null
        monitor?.dispose(); monitor = null
    }

    private fun onMotion(e: MotionEvent) {
        if (e.classification != MotionEvent.CLASSIFICATION_MULTI_FINGER_SWIPE) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx = 0f; dy = 0f; fingers = e.getAxisValue(MotionEvent.AXIS_GESTURE_SWIPE_FINGER_COUNT).toInt() }
            // The offsets are each event's movement, as a share of the touchpad's size.
            MotionEvent.ACTION_MOVE -> {
                dx += e.getAxisValue(MotionEvent.AXIS_GESTURE_X_OFFSET)
                dy += e.getAxisValue(MotionEvent.AXIS_GESTURE_Y_OFFSET)
            }
            MotionEvent.ACTION_UP -> {
                val far = 0.12f
                if (fingers == 4) { if (abs(dx) > abs(dy) && abs(dx) > far) onFourSide(dx > 0); return }
                if (fingers != 3) return
                when {
                    abs(dy) >= abs(dx) && dy < -far -> onUp()
                    abs(dy) >= abs(dx) && dy > far -> onDown()
                    abs(dx) > far -> onSide(dx > 0)
                }
            }
        }
    }
}
