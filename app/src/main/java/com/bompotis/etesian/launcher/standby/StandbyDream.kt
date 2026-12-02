package com.bompotis.etesian.launcher.standby

import android.app.AlarmManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.util.Log
import android.view.Display
import com.bompotis.etesian.launcher.EventsStore
import kotlin.random.Random

/**
 * The standby screen: Android's doze screen while the device is locked (the framework hands it this service instead
 * of SystemUI's while Etesian mode and the standby screen are on). The display stays in its low-power state with
 * only the block lit ([StandbyView]); once a minute, on an exact alarm (the CPU sleeps between, the display keeps
 * its last frame), the clock and items update and the block moves to a new place anywhere on the screen, so no
 * pixel stays lit. A tap or the power key wakes the device as usual (the service takes no touches).
 * It follows the sensors as SystemUI's always-on screen does: covered (a pocket, face down on a table) the screen goes off
 * and comes back when uncovered; in the dark it dims. Its window hides the status and navigation bars, so neither the
 * bottom bar nor the status icons show through it.
 */
class StandbyDream : DreamService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var view: StandbyView
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    // Awake until the frame is drawn: the alarm's own wakelock ends when onAlarm returns, before the draw.
    private val wake by lazy {
        getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "etesian:standby")
    }
    // Rescheduled first, so a failing update can never end the minute updates (2026-11-22: the clock stuck).
    private val tick = AlarmManager.OnAlarmListener {
        wake.acquire(3_000)
        schedule()
        if (!covered) runCatching { update(move = true) }.onFailure { Log.w(TAG, "update failed", it) }
        main.postDelayed({ if (wake.isHeld) wake.release() }, 500)
    }
    // New notifications' icons as they come, unless the user keeps them for the slower updates.
    private val events: () -> Unit = { main.post { if (::view.isInitialized) runCatching { view.icons = icons() } } }

    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    // The wake-up proximity sensor where there is one: its events reach the dream while the CPU sleeps.
    private val prox by lazy { sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY, true) ?: sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY) }
    private val light by lazy { sensors?.getDefaultSensor(Sensor.TYPE_LIGHT) }
    private var covered = false
    private var dozing = false
    private val proxListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val near = e.values[0] < (e.sensor.maximumRange.coerceAtMost(5f))
            if (near == covered) return
            covered = near
            main.post { screen() }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    // Light is read while the device is awake for the minute's update; dark rooms get the dim screen.
    private var lux = -1f
    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { lux = e.values[0]; main.post { brightness() } }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    /** Covered: the screen off; otherwise the low-power doze screen with the last frame. */
    private fun screen() {
        if (!dozing) return
        runCatching { setDozeScreenState(if (covered) Display.STATE_OFF else Display.STATE_DOZE) }
            .onFailure { Log.w(TAG, "doze state", it) }
        if (!covered) runCatching { update(move = false) }
    }

    private fun brightness() {
        if (!dozing || lux < 0) return
        runCatching { setDozeScreenBrightness(if (lux < 3f) 0.05f else if (lux < 50f) 0.2f else 0.5f) }
    }

    /** Everything but the clock, as last read, and when (the user's interval keeps the device asleep in between). */
    private var data: Map<String, String> = emptyMap()
    private var dataAt = 0L

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        view = StandbyView(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        setContentView(view)
        window?.let { w ->
            w.attributes = w.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
            w.setDecorFitsSystemWindows(false)
            w.insetsController?.let { c ->
                c.hide(android.view.WindowInsets.Type.systemBars())
                c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        // The standby screen doesn't turn with the phone.
        window?.let { w -> w.attributes = w.attributes.apply {
            screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT } }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        schedule()
        dataAt = 0L
        runCatching { update(move = true) }.onFailure { Log.w(TAG, "update failed", it) }
        covered = false; lux = -1f
        runCatching {
            setDozeScreenState(Display.STATE_DOZE)
            startDozing()
            dozing = true
        }.onFailure { Log.w(TAG, "could not doze", it) }
        prox?.let { sensors?.registerListener(proxListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        light?.let { sensors?.registerListener(lightListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        if (StandbyConfig.load(this).liveIcons) EventsStore.addListener(events)
        Log.i(TAG, "standby on")
    }

    override fun onDreamingStopped() {
        dozing = false
        sensors?.unregisterListener(proxListener); sensors?.unregisterListener(lightListener)
        alarms?.cancel(tick)
        if (wake.isHeld) wake.release()
        EventsStore.removeListener(events)
        super.onDreamingStopped()
    }

    /** The next whole minute. */
    private fun schedule() {
        val now = System.currentTimeMillis()
        alarms?.setExact(AlarmManager.RTC_WAKEUP, now - now % 60_000 + 60_000, "etesian:standby", tick, main)
    }

    /** The clock every minute; the rest (and the notification icons, unless live) at the user's interval, so most
     *  minutes only format the time: no media, network, battery or system reads. */
    private fun update(move: Boolean) {
        val c = StandbyConfig.load(this)
        view.config = c
        val now = System.currentTimeMillis()
        val due = dataAt == 0L || (c.refresh > 0 && now - dataAt >= c.refresh * 60_000L - 5_000)
        if (due) { data = StandbyItems.values(this, now); dataAt = now; view.icons = icons() }
        view.values = data + StandbyItems.clock(this, now)
        if (move) { view.fx = Random.nextFloat(); view.fy = Random.nextFloat() }
        view.invalidate()
    }

    /** One icon per notifying app, with its count (the N9's missed calls, messages, email...). */
    private fun icons() = EventsStore.items.groupBy { it.pkg }.mapNotNull { (_, list) ->
        list.firstNotNullOfOrNull { it.smallIcon }?.loadDrawable(this)?.mutate()?.let { it to list.size }
    }.take(6)

    companion object { private const val TAG = "EtesianStandby" }
}
