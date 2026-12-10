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
import android.view.GestureDetector
import android.view.MotionEvent
import com.bompotis.etesian.launcher.EventItem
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
    // Always rescheduled, even when the update fails, so it can never end the minute updates (2026-11-22: the clock
    // stuck); after the update, which decides whether a night with the screen off has begun or ended.
    private val tick = AlarmManager.OnAlarmListener {
        wake.acquire(3_000)
        sample {
            if (!running) { if (wake.isHeld) wake.release(); return@sample }
            if (!covered) runCatching { update(move = true) }.onFailure { Log.w(TAG, "update failed", it) }
            schedule()
            main.postDelayed({ if (wake.isHeld) wake.release() }, 500)
        }
    }
    // New notifications' icons as they come, unless the user keeps them for the slower updates.
    private val events: () -> Unit = { main.post { if (::view.isInitialized) runCatching { view.icons = icons(); alerts(animate = true) } } }

    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    // The non-wake-up proximity sensor, read once a minute (2026-12-10: the wake-up one, held all night, reported
    // continuously on the Pro1-X and woke the CPU 12 times a second; it never slept: 1,951 mAh in 18 hours).
    private val prox by lazy { sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY, false) ?: sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY) }
    private val light by lazy { sensors?.getDefaultSensor(Sensor.TYPE_LIGHT) }
    private var covered = false
    private var running = false   // between onDreamingStarted and onDreamingStopped
    private var dozing = false
    // Light, read with the proximity once a minute while the screen shows; dark rooms get the dim screen.
    private var lux = -1f

    /**
     * One reading of the proximity (and the light, when the brightness follows it), then both sensors off again, and
     * [then] on the main thread: no sensor stays on between the minute's wake-ups. At most 400 ms; a sensor that
     * doesn't answer keeps its last value.
     */
    private fun sample(then: () -> Unit) {
        val wantLight = !nightOff && StandbyConfig.load(this).brightness == 0 && light != null
        var waiting = (if (prox != null) 1 else 0) + (if (wantLight) 1 else 0)
        if (waiting == 0 || sensors == null) { then(); return }
        var done = false
        lateinit var listener: SensorEventListener
        fun finish() {
            if (done) return
            done = true
            sensors?.unregisterListener(listener)
            then()
        }
        listener = object : SensorEventListener {
            private val seen = HashSet<Int>()
            override fun onSensorChanged(e: SensorEvent) {
                if (!seen.add(e.sensor.type)) return
                when (e.sensor.type) {
                    Sensor.TYPE_PROXIMITY -> {
                        val near = e.values[0] < (e.sensor.maximumRange.coerceAtMost(5f))
                        if (near != covered) { covered = near; main.post { screen() } }
                    }
                    Sensor.TYPE_LIGHT -> { lux = e.values[0]; main.post { brightness() } }
                }
                if (--waiting <= 0) main.post { finish() }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        prox?.let { sensors?.registerListener(listener, it, SensorManager.SENSOR_DELAY_FASTEST, main) }
        if (wantLight) light?.let { sensors?.registerListener(listener, it, SensorManager.SENSOR_DELAY_FASTEST, main) }
        main.postDelayed({ finish() }, 400)
    }

    /** Night hours with the screen off (the minute's tick still runs, to end them). */
    private var nightOff = false

    /** Covered, or a night with the screen off: the screen off; otherwise the low-power doze screen with the last frame. */
    private fun screen() {
        if (!dozing) return
        runCatching { setDozeScreenState(if (covered || nightOff) Display.STATE_OFF else Display.STATE_DOZE) }
            .onFailure { Log.w(TAG, "doze state", it) }
        if (!covered) runCatching { update(move = false) }
    }

    private fun brightness() {
        if (!dozing) return
        val set = StandbyConfig.load(this).brightness
        if (set > 0) { runCatching { setDozeScreenBrightness(set / 100f) }; return }
        if (lux < 0) return
        runCatching { setDozeScreenBrightness(if (lux < 3f) 0.05f else if (lux < 50f) 0.2f else 0.5f) }
    }

    /** Everything but the clock, as last read, and when (the user's interval keeps the device asleep in between). */
    private var data: Map<String, String> = emptyMap()
    private var dataAt = 0L

    /**
     * Double tap to wake. While the standby screen shows, the panel is on and the touch controller is not in its
     * low-power gesture mode, so the controller's own double tap can't fire: the taps reach this window instead.
     */
    private val taps by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (android.provider.Settings.Secure.getInt(contentResolver, "double_tap_to_wake", 0) != 1) return false
                runCatching {
                    val pm = getSystemService(android.os.PowerManager::class.java)
                    pm.javaClass.getMethod("wakeUp", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
                        .invoke(pm, android.os.SystemClock.uptimeMillis(), 4 /* WAKE_REASON_GESTURE */, "etesian:standby double tap")
                }.onFailure { Log.w(TAG, "could not wake", it) }
                return true
            }
        })
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean { taps.onTouchEvent(event); return true }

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
        running = true
        dataAt = 0L; alertCount = -1; nightOff = false; shownPicture = null
        runCatching { update(move = true) }.onFailure { Log.w(TAG, "update failed", it) }
        covered = false; lux = -1f
        runCatching {
            setDozeScreenState(Display.STATE_DOZE)
            startDozing()
            dozing = true
            screen()     // night hours with the screen off were decided before dozing began
        }.onFailure { Log.w(TAG, "could not doze", it) }
        brightness()
        sample { schedule() }
        if (StandbyConfig.load(this).liveIcons) EventsStore.addListener(events)
        Log.i(TAG, "standby on")
    }

    override fun onDreamingStopped() {
        dozing = false
        running = false
        alarms?.cancel(tick)
        if (wake.isHeld) wake.release()
        EventsStore.removeListener(events)
        super.onDreamingStopped()
    }

    /**
     * The next wake-up: the next whole minute (covered too: that minute's proximity reading notices the uncovering); the
     * end of the night while the screen is off for the night. Battery (2026-12-08): each wake-up is the CPU and the
     * doze screen's refresh, 1,440 a day.
     */
    private fun schedule() {
        alarms?.cancel(tick)
        if (!running) return
        val now = System.currentTimeMillis()
        val at = if (nightOff) nightEnd(now) else now - now % 60_000 + 60_000
        alarms?.setExact(AlarmManager.RTC_WAKEUP, at, "etesian:standby", tick, main)
    }

    /** When tonight's hours end (the start of their last minute's next minute), for a night with the screen off. */
    private fun nightEnd(now: Long): Long {
        val c = StandbyConfig.load(this)
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = now; set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            set(java.util.Calendar.HOUR_OF_DAY, c.nightTo / 60); set(java.util.Calendar.MINUTE, c.nightTo % 60)
        }
        if (cal.timeInMillis <= now) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        return cal.timeInMillis
    }

    /** The clock every minute; the rest (and the notification icons, unless live) at the user's interval, so most
     *  minutes only format the time: no media, network, battery or system reads. */
    private fun update(move: Boolean) {
        val saved = StandbyConfig.load(this)
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val night = saved.isNight(cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE))
        val c = if (night) saved.nightLook() else saved
        if ((night && saved.nightOff) != nightOff) { nightOff = night && saved.nightOff; screen() }
        view.config = c
        // one picture a minute, in turn
        val pics = c.pictures
        val pic = if (pics.isEmpty()) null else pics[((now / 60_000) % pics.size).toInt()]
        if (pic != shownPicture) { shownPicture = pic; view.picture = pic?.let { StandbyArt.load(this, it) } }
        // the picture drifts up to 16 dp each minute, so no dot stays lit on the same pixels
        if (move) view.pictureShift = (Random.nextFloat() * 32 - 16) to (Random.nextFloat() * 32 - 16)
        if (c.alerts) alerts(animate = true, minute = true) else view.alert = null
        val due = dataAt == 0L || (c.refresh > 0 && now - dataAt >= c.refresh * 60_000L - 5_000)
        if (due) { data = StandbyItems.values(this, now); dataAt = now; view.icons = icons() }
        view.values = data + StandbyItems.clock(this, now)
        if (move) { view.fx = Random.nextFloat(); view.fy = Random.nextFloat() }
        view.invalidate()
    }

    private var shownPicture: String? = null
    private var alertCount = -1

    /**
     * New messages and missed calls (by the notifications' category, or the default SMS and phone apps): the newest
     * kind as a big glyph with its count. A new one plays the rings' animation for six seconds, awake; then they rest.
     * On the [minute], while any are unread, a half-second pulse reminds (owner 2026-12-08: was two), as Symbian's dotted icons did (owner 2026-12-04).
     */
    private fun alerts(animate: Boolean, minute: Boolean = false) {
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull()
        val dialer = runCatching { getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage }.getOrNull()
        val also = StandbyConfig.load(this).alertApps
        fun kind(e: EventItem) = when {
            e.category == android.app.Notification.CATEGORY_MISSED_CALL || (e.pkg == dialer && e.category != android.app.Notification.CATEGORY_CALL) ->
                StandbyArt.AlertKind.CALL
            e.pkg == sms || e.pkg in also -> StandbyArt.AlertKind.MESSAGE
            else -> null
        }
        val hits = EventsStore.items.mapNotNull { e -> kind(e)?.let { it to e.time } }
        val count = hits.size
        if (count == 0) { view.alert = null; alertCount = 0; return }
        val newest = hits.maxBy { it.second }.first
        val n = hits.count { it.first == newest }
        val grew = alertCount in 0 until count
        alertCount = count
        val cfg = StandbyConfig.load(this)
        val remind = minute && !grew && animate && cfg.alerts && cfg.alertRemind && System.currentTimeMillis() - animStart > 6_000
        if (!(animate && (grew || remind) && cfg.alerts)) { if (view.alert?.third == null) view.alert = Triple(newest, n, null); return }
        val length = if (grew) 6_000L else 500L
        android.util.Log.i(TAG, "alert pulse ${length}ms")
        animStart = System.currentTimeMillis()
        wake.acquire(length + 1_000)
        val frame = object : Runnable {
            override fun run() {
                val t = System.currentTimeMillis() - animStart
                if (t > length || !dozing) { view.alert = Triple(newest, n, null); if (wake.isHeld) wake.release(); return }
                view.alert = Triple(newest, n, (if (grew) (t % 1500) / 1500f else t / 500f))
                main.postDelayed(this, 50)
            }
        }
        main.post(frame)
    }
    private var animStart = 0L

    /** One icon per notifying app, with its count (the N9's missed calls, messages, email...). */
    private fun icons() = icons(this)

    companion object {
        private const val TAG = "EtesianStandby"

        /** The notification icons with their counts, one per app, as the standby screen and its preview show them. */
        fun icons(ctx: android.content.Context) = EventsStore.items.groupBy { it.pkg }.mapNotNull { (_, list) ->
            list.firstNotNullOfOrNull { it.smallIcon }?.loadDrawable(ctx)?.mutate()?.let { it to list.size }
        }.take(6)
    }
}
