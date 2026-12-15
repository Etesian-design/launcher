package com.bompotis.etesian.launcher.platform

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.hardware.input.InputManagerGlobal
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.bompotis.etesian.launcher.HomeActivity
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * The phone's screen as a laptop touchpad for the desktop on a plugged-in monitor: a pad, a left and a right button
 * under it, and a scroll wheel strip beside it. Holding a button while another finger moves on the pad drags. On the
 * pad, a tap clicks, two taps and a hold drag, a two-finger tap right-clicks, two fingers scroll and three fingers
 * swiped up open the Overview, down show the desktop. Settings (the gear) tune it, as Windows' touchpad page does.
 * The events are mouse events injected on the monitor; Android draws no cursor for those, so its own arrow is shown
 * there in a window of ours.
 */
class PhoneTouchpad : Activity() {

    companion object {
        const val EXTRA_DISPLAY = "display"
        private const val TAP_MS = 250L
        private const val DOUBLE_MS = 250L
        private const val ACCENT = 0xFF3B82F6.toInt()

        // Settings.Secure, so they follow the user and survive a launcher update.
        const val SPEED_KEY = "etesian_touchpad_speed"            // 1..10, 5
        const val SCROLL_KEY = "etesian_touchpad_scroll_speed"    // 1..10, 5
        const val TAP_KEY = "etesian_touchpad_tap"                // tap to click, on
        const val RIGHT_TAP_KEY = "etesian_touchpad_two_finger_tap" // two-finger tap right-clicks, on
        const val NATURAL_KEY = "etesian_touchpad_natural"        // content follows the fingers, on
        const val SWAP_KEY = "etesian_touchpad_swap"              // right button is the primary one, off
        const val WHEEL_KEY = "etesian_touchpad_wheel"            // the wheel strip, on
        const val TAP_DRAG_KEY = "etesian_touchpad_tap_drag"      // tap twice and slide to drag, off (the buttons drag)

        fun intent(ctx: Context, displayId: Int) = Intent(ctx, PhoneTouchpad::class.java)
            .putExtra(EXTRA_DISPLAY, displayId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private var target = Display.INVALID_DISPLAY
    private var cursor: Cursor? = null
    private val main = Handler(Looper.getMainLooper())
    private val dm by lazy { getSystemService(DisplayManager::class.java) }
    private val cr by lazy { contentResolver }
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun setting(key: String, def: Int) = Settings.Secure.getInt(cr, key, def)
    private fun on(key: String, def: Int = 1) = setting(key, def) == 1

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (id == target) cursor?.bounds() }
        override fun onDisplayRemoved(id: Int) { if (id == target) finish() }
    }

    private lateinit var root: FrameLayout
    private lateinit var wheel: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The pad never takes the focus from the monitor: a text field there keeps its keyboard while the pad is used.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        // The system bars' insets go on an outer frame so the pad keeps its own margins.
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); addView(FrameLayout(this@PhoneTouchpad).apply {
            fitsSystemWindows = true; addView(layout()) }) }
        setContentView(root)
        dm.registerDisplayListener(displays, main)
        attach(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        attach(intent)
    }

    private fun attach(intent: Intent) {
        val id = intent.getIntExtra(EXTRA_DISPLAY, Display.INVALID_DISPLAY)
            .takeIf { it != Display.INVALID_DISPLAY && dm.getDisplay(it) != null }
            ?: dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && DesktopDock.isDesktopDisplay(it.displayId) }?.displayId
        if (id == null) { finish(); return }
        if (id == target && cursor != null) return
        cursor?.remove()
        target = id
        cursor = runCatching { Cursor(this, dm.getDisplay(id)) }.getOrNull()
        if (cursor == null) finish()
    }

    override fun onPause() {
        super.onPause()
        // Nothing stays pressed on the monitor once the pad is gone.
        if (held != 0) { inject(MotionEvent.ACTION_BUTTON_RELEASE, 0, action = held); inject(MotionEvent.ACTION_UP, 0); held = 0 }
        dragging = false
    }

    override fun onDestroy() {
        dm.unregisterDisplayListener(displays)
        main.removeCallbacksAndMessages(null)
        cursor?.remove()
        cursor = null
        super.onDestroy()
    }

    // ---- the screen ----

    private fun text(s: String, sp: Float, color: Int = Color.WHITE, light: Boolean = false) = TextView(this).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = if (light) N9.FONT_LIGHT else N9.FONT
    }

    private fun surface(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun layout(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(12f))
        }
        // Title and the settings gear.
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), 0, 0, 0) }
        top.addView(text(getString(R.string.touchpad_title), 22f, light = true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(keys, LinearLayout.LayoutParams(1, 1))
        top.addView(text(getString(R.string.touchpad_keyboard), 14f, 0xCCFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16f), 0, dp(16f), 0)
            background = GradientDrawable().apply { cornerRadius = dp(18f).toFloat(); setStroke(dp(1f), 0x40FFFFFF) }
            setOnClickListener { toggleKeyboard() }
        }, LinearLayout.LayoutParams(-2, dp(36f)).apply { marginEnd = dp(4f) })
        top.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_hd_settings)
            imageTintList = ColorStateList.valueOf(0xCCFFFFFF.toInt())
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            contentDescription = getString(R.string.touchpad_settings)
            setOnClickListener { showSettings() }
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        col.addView(top, LinearLayout.LayoutParams(-1, dp(56f)))

        // The pad and, beside it, the wheel.
        val row = LinearLayout(this)
        val pad = object : FrameLayout(this) {
            override fun onTouchEvent(e: MotionEvent): Boolean { touch(e); return true }
        }.apply {
            background = surface(0xFF1C1C1F.toInt(), 18f)
            addView(text(getString(R.string.touchpad_hint), 13f, 0x59FFFFFF).apply {
                gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f); setPadding(dp(24f), 0, dp(24f), 0)
            }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        }
        row.addView(pad, LinearLayout.LayoutParams(0, -1, 1f))
        wheel = object : FrameLayout(this) {
            override fun onTouchEvent(e: MotionEvent): Boolean { wheelTouch(this, e); return true }
        }.apply {
            background = surface(0xFF26262A.toInt(), 18f)
            contentDescription = getString(R.string.touchpad_wheel)
        }
        row.addView(wheel, LinearLayout.LayoutParams(dp(56f), -1).apply { marginStart = dp(10f) })
        wheel.visibility = if (on(WHEEL_KEY)) View.VISIBLE else View.GONE
        col.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))

        // The buttons, as on a laptop: held, they stay pressed while another finger moves on the pad.
        val buttons = LinearLayout(this)
        buttons.addView(button(left = true), LinearLayout.LayoutParams(0, -1, 1f))
        buttons.addView(button(left = false), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(10f) })
        col.addView(buttons, LinearLayout.LayoutParams(-1, dp(96f)).apply { topMargin = dp(10f) })
        return col
    }

    private fun button(left: Boolean): View {
        val idle = 0xFF26262A.toInt()
        val down = 0xFF3A3A40.toInt()
        val bg = surface(idle, 18f)
        return object : FrameLayout(this) {
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val which = if (left xor (setting(SWAP_KEY, 0) == 1)) MotionEvent.BUTTON_PRIMARY else MotionEvent.BUTTON_SECONDARY
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        awaken(); bg.setColor(down); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        main.removeCallbacks(pendingClick); press(which)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        bg.setColor(idle); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY_RELEASE); release(which)
                    }
                }
                return true
            }
        }.apply {
            background = bg
            contentDescription = getString(if (left) R.string.touchpad_left else R.string.touchpad_right)
            addView(text(getString(if (left) R.string.touchpad_left else R.string.touchpad_right), 13f, 0x66FFFFFF),
                FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
    }

    // ---- the keyboard: the phone's own, typing on the monitor ----

    /**
     * Text from the phone's keyboard, sent as key presses to whatever has the focus on the monitor. Each display
     * keeps its own focus on Etesian (config_perDisplayFocusEnabled), so the pad can hold the keyboard while the
     * monitor's window keeps the focus that the keys go to.
     */
    private val keys by lazy { object : View(this) {
        init { isFocusable = true; isFocusableInTouchMode = true }
        override fun onCheckIsTextEditor() = true
        // Keys that come as keys (a keyboard's Enter, arrows; a hardware keyboard) go on to the monitor too.
        override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
            if (e.keyCode == android.view.KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
            sendKey(e); return true
        }
        override fun onCreateInputConnection(out: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection {
            out.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            out.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
            return Typing(this)
        }
    } }

    private inner class Typing(v: View) : android.view.inputmethod.BaseInputConnection(v, false) {
        private var composing = ""

        /** The keyboard's word in progress: only what changed is typed or rubbed out. */
        private fun compose(now: String) {
            val same = composing.commonPrefixWith(now).length
            repeat(composing.length - same) { key(android.view.KeyEvent.KEYCODE_DEL) }
            type(now.substring(same))
            composing = now
        }

        override fun setComposingText(text: CharSequence?, pos: Int): Boolean { compose(text?.toString() ?: ""); return true }
        override fun finishComposingText(): Boolean { composing = ""; return true }
        override fun commitText(text: CharSequence?, pos: Int): Boolean { compose(text?.toString() ?: ""); composing = ""; return true }
        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            if (composing.isNotEmpty()) { compose(""); return true }
            repeat(before) { key(android.view.KeyEvent.KEYCODE_DEL) }
            repeat(after) { key(android.view.KeyEvent.KEYCODE_FORWARD_DEL) }
            return true
        }
        override fun sendKeyEvent(event: android.view.KeyEvent): Boolean { sendKey(event); return true }
        override fun performEditorAction(action: Int): Boolean { key(android.view.KeyEvent.KEYCODE_ENTER); return true }
        // Nothing is kept here: the text lives in the app on the monitor.
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = composing
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""
    }

    private val keyMap by lazy { android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD) }

    private fun type(text: String) {
        if (text.isEmpty()) return
        awaken()
        val events = keyMap.getEvents(text.toCharArray())
        if (events != null) { events.forEach { sendKey(it) }; return }
        // Letters the key map doesn't have (Greek, emoji…): through the clipboard and Ctrl+V.
        runCatching {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("", text))
            val now = SystemClock.uptimeMillis()
            val meta = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
            sendKey(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_V, 0, meta))
            sendKey(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_V, 0, meta))
        }
    }

    private fun key(code: Int) {
        val now = SystemClock.uptimeMillis()
        sendKey(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
        sendKey(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
    }

    private fun sendKey(e: android.view.KeyEvent) {
        val ev = android.view.KeyEvent(e.downTime, e.eventTime, e.action, e.keyCode, e.repeatCount, e.metaState,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, e.flags, android.view.InputDevice.SOURCE_KEYBOARD)
        ev.displayId = target
        runCatching { InputManagerGlobal.getInstance().injectInputEvent(ev, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC) }
            .onFailure { android.util.Log.w("EtesianTouchpad", "key", it) }
    }

    private var typing = false

    /** The pad takes the focus only while its keyboard is up; otherwise the monitor's own text fields keep theirs. */
    private fun toggleKeyboard() {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        if (typing) {
            imm.hideSoftInputFromWindow(keys.windowToken, 0); keys.clearFocus()
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            typing = false
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            typing = true
            // Once the window has the focus.
            main.postDelayed({ keys.requestFocus(); imm.restartInput(keys); imm.showSoftInput(keys, 0) }, 100)
        }
    }

    // ---- settings, as on Windows' touchpad page ----

    private var panel: View? = null

    private fun header(s: String) = text(s.uppercase(), 11f, 0x99FFFFFF.toInt()).apply {
        typeface = android.graphics.Typeface.create(N9.FONT, android.graphics.Typeface.BOLD)
        letterSpacing = 0.04f
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f); bottomMargin = dp(8f) }
    }

    private fun segmented(labels: List<String>, chosen: Int, onPick: (Int) -> Unit) = LinearLayout(this).apply {
        background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat(); setStroke(1, 0x29FFFFFF) }
        clipToOutline = true
        val row = this
        fun paint(sel: Int) = labels.indices.forEach { i ->
            (row.getChildAt(i) as TextView).apply {
                background = if (i == sel) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF6FA2F8.toInt(), ACCENT)) else null
                typeface = android.graphics.Typeface.create(N9.FONT, if (i == sel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        }
        labels.forEachIndexed { i, l ->
            addView(text(l, 13f).apply { gravity = Gravity.CENTER; setOnClickListener { paint(i); onPick(i) } },
                LinearLayout.LayoutParams(0, dp(40f), 1f))
        }
        paint(chosen)
    }

    private fun slider(key: String) = SeekBar(this).apply {
        max = 9; progress = setting(key, 5).coerceIn(1, 10) - 1
        progressTintList = ColorStateList.valueOf(ACCENT)
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) Settings.Secure.putInt(cr, key, p + 1) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    private fun toggle(title: Int, key: String, def: Int, onLabel: Int, offLabel: Int, card: LinearLayout, after: () -> Unit = {}) {
        card.addView(header(getString(title)))
        card.addView(segmented(listOf(getString(onLabel), getString(offLabel)), if (setting(key, def) == 1) 0 else 1) {
            Settings.Secure.putInt(cr, key, if (it == 0) 1 else 0); after()
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun showSettings() {
        if (panel != null) return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(18f), dp(20f), dp(14f))
            background = GradientDrawable().apply { setColor(0xF7141414.toInt()); cornerRadius = dp(12f).toFloat(); setStroke(1, 0x29FFFFFF) }
            isClickable = true
        }
        card.addView(text(getString(R.string.touchpad_settings), 26f, light = true))
        card.addView(header(getString(R.string.touchpad_speed)))
        card.addView(slider(SPEED_KEY), LinearLayout.LayoutParams(-1, dp(40f)))
        card.addView(header(getString(R.string.touchpad_scroll_speed)))
        card.addView(slider(SCROLL_KEY), LinearLayout.LayoutParams(-1, dp(40f)))
        toggle(R.string.touchpad_tap, TAP_KEY, 1, R.string.touchpad_on, R.string.touchpad_off, card)
        toggle(R.string.touchpad_tap_drag, TAP_DRAG_KEY, 0, R.string.touchpad_on, R.string.touchpad_off, card)
        toggle(R.string.touchpad_two_finger_tap, RIGHT_TAP_KEY, 1, R.string.touchpad_on, R.string.touchpad_off, card)
        toggle(R.string.touchpad_scroll_direction, NATURAL_KEY, 1, R.string.touchpad_natural, R.string.touchpad_traditional, card)
        card.addView(header(getString(R.string.touchpad_primary)))
        card.addView(segmented(listOf(getString(R.string.touchpad_left), getString(R.string.touchpad_right)), setting(SWAP_KEY, 0)) {
            Settings.Secure.putInt(cr, SWAP_KEY, it)
        }, LinearLayout.LayoutParams(-1, -2))
        toggle(R.string.touchpad_wheel, WHEEL_KEY, 1, R.string.touchpad_show, R.string.touchpad_hide, card) {
            wheel.visibility = if (on(WHEEL_KEY)) View.VISIBLE else View.GONE
        }
        card.addView(text(getString(R.string.dock_settings_done), 14f).apply {
            typeface = android.graphics.Typeface.create(N9.FONT, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(22f), 0, dp(22f), 0)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF6FA2F8.toInt(), ACCENT)).apply { cornerRadius = dp(6f).toFloat() }
            setOnClickListener { closeSettings() }
        }, LinearLayout.LayoutParams(-2, dp(40f)).apply { gravity = Gravity.END; topMargin = dp(18f) })
        val scrim = object : FrameLayout(this) {
            override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) closeSettings(); return true }
        }.apply {
            setBackgroundColor(0xB3000000.toInt())
            fitsSystemWindows = true
            addView(ScrollView(this@PhoneTouchpad).apply { addView(card) },
                FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(16f), dp(16f), dp(16f), dp(16f)) })
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        panel = scrim
    }

    private fun closeSettings() { panel?.let { root.removeView(it) }; panel = null }

    @Deprecated("Back closes the settings first")
    override fun onBackPressed() { if (panel != null) closeSettings() else @Suppress("DEPRECATION") super.onBackPressed() }

    // ---- the pad ----

    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var fingers = 0
    private var moved = false
    private var dragging = false
    private var secondTap = false
    private var lastTapAt = 0L
    private var scrollX = 0f
    private var scrollY = 0f
    private var swipeY = 0f
    private var swipeX = 0f
    private var span = 0f         // distance between two fingers, for pinching
    private var pinch = 0f
    private var twoFinger = 0     // 0 undecided, 1 scrolling, 2 pinching
    private var held = 0          // mouse buttons down on the monitor
    private var pressAt = 0L
    private val pendingClick = Runnable { click(MotionEvent.BUTTON_PRIMARY) }

    private fun cx(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getX(i); return s / e.pointerCount }
    private fun cy(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getY(i); return s / e.pointerCount }

    private fun touch(e: MotionEvent) {
        val c = cursor ?: return
        awaken()
        val slop = 8 * resources.displayMetrics.density
        val taps = on(TAP_KEY)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = e.eventTime; fingers = 1; moved = false
                startX = e.x; startY = e.y; lastX = e.x; lastY = e.y; lastT = e.eventTime
                scrollX = 0f; scrollY = 0f; swipeY = 0f; swipeX = 0f; twoFinger = 0; pinch = 0f
                // A finger back down just after a tap: a double click if it lifts again, a drag if it moves and tap
                // to drag is on. Otherwise moving drops the tap: a finger landing and sliding is pointing, and the
                // screen sometimes reports a landing finger as a quick tap first.
                secondTap = taps && held == 0 && e.eventTime - lastTapAt < DOUBLE_MS
                if (secondTap && on(TAP_DRAG_KEY, 0)) main.removeCallbacks(pendingClick)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = maxOf(fingers, e.pointerCount)
                if (e.pointerCount == 2) { span = spread(e); twoFinger = 0 }
                lastX = cx(e); lastY = cy(e); lastT = e.eventTime
                if (secondTap && !dragging) { main.removeCallbacks(pendingClick); secondTap = false }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Centre of the fingers that stay, so the cursor doesn't jump.
                var sx = 0f; var sy = 0f; var n = 0
                for (i in 0 until e.pointerCount) if (i != e.actionIndex) { sx += e.getX(i); sy += e.getY(i); n++ }
                if (n > 0) { lastX = sx / n; lastY = sy / n }
            }
            MotionEvent.ACTION_MOVE -> {
                val x = cx(e); val y = cy(e)
                val dx = x - lastX; val dy = y - lastY
                val dt = (e.eventTime - lastT).coerceAtLeast(1)
                lastX = x; lastY = y; lastT = e.eventTime
                if (!moved && hypot(e.x - startX, e.y - startY) > slop) {
                    moved = true
                    if (secondTap && !on(TAP_DRAG_KEY, 0)) { main.removeCallbacks(pendingClick); secondTap = false }
                }
                if (!moved && e.pointerCount == 1) return
                moved = true
                when (e.pointerCount) {
                    1 -> if (fingers == 1) {
                        if (secondTap && !dragging) { dragging = true; press(MotionEvent.BUTTON_PRIMARY) }
                        val g = gain(dx, dy, dt)
                        c.move(g * dx, g * dy)
                        // A held button (here or on the soft keys) makes it a drag.
                        if (held != 0) inject(MotionEvent.ACTION_MOVE, held) else inject(MotionEvent.ACTION_HOVER_MOVE, 0)
                    }
                    2 -> twoFingers(e, dx, dy, slop)
                    else -> { swipeY += dy; swipeX += dx }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val quick = e.eventTime - downAt < TAP_MS * 2 && !moved
                when {
                    dragging -> { release(MotionEvent.BUTTON_PRIMARY); dragging = false }
                    e.actionMasked == MotionEvent.ACTION_CANCEL -> {}
                    fingers >= 3 -> {
                        val far = 60 * resources.displayMetrics.density
                        if (abs(swipeX) > abs(swipeY)) { if (abs(swipeX) > far) previousWindow() }
                        else if (swipeY < -far) open(overview = true) else if (swipeY > far) open(overview = false)
                    }
                    held != 0 -> {}
                    fingers == 2 && quick && on(RIGHT_TAP_KEY) -> click(MotionEvent.BUTTON_SECONDARY)
                    fingers == 1 && quick && taps && secondTap -> {
                        main.removeCallbacks(pendingClick); click(MotionEvent.BUTTON_PRIMARY); click(MotionEvent.BUTTON_PRIMARY) }
                    fingers == 1 && quick && taps -> { lastTapAt = e.eventTime; main.postDelayed(pendingClick, DOUBLE_MS); secondTap = false; return }
                }
                lastTapAt = 0L
                secondTap = false
            }
        }
    }

    /** Slow moves are precise, fast ones cross the monitor: phone dp to monitor px, faster with speed. */
    private fun gain(dx: Float, dy: Float, dt: Long): Float {
        val phone = resources.displayMetrics.density
        val speed = hypot(dx, dy) / phone / dt  // dp per ms
        val user = 0.4f + setting(SPEED_KEY, 5).coerceIn(1, 10) * 0.12f
        return (cursor?.density ?: phone) / phone * (1.4f + min(speed * 1.6f, 3f)) * user
    }

    private fun spread(e: MotionEvent) = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))

    /** Two fingers either scroll or pinch, decided by the first clear movement and kept for the gesture. */
    private fun twoFingers(e: MotionEvent, dx: Float, dy: Float, slop: Float) {
        val now = spread(e)
        val ds = now - span
        span = now
        if (twoFinger == 0) {
            pinch += ds; scrollX += dx; scrollY += dy
            val pan = hypot(scrollX, scrollY)
            if (abs(pinch) > slop * 2 && abs(pinch) > pan * 1.5f) { twoFinger = 2; scrollX = 0f; scrollY = 0f; pinch = 0f }
            else if (pan > slop) { twoFinger = 1; pinch = 0f }
            return
        }
        if (twoFinger == 1) { scroll(dx, dy); return }
        // Pinch to zoom: Ctrl and the wheel, as desktop browsers and viewers zoom.
        pinch += ds
        val step = 40 * resources.displayMetrics.density
        if (abs(pinch) < step) return
        val notches = pinch / step
        pinch = 0f
        inject(MotionEvent.ACTION_SCROLL, held, v = notches, meta = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON)
    }

    /** Three fingers to the side: the window before the one in front on this monitor. */
    private fun previousWindow() = runCatching {
        val atm = android.app.ActivityTaskManager.getService()
        val tasks = atm.getTasks(20, false, false, target)
            .filter { it.displayId == target && it.topActivity?.packageName != packageName }
        tasks.getOrNull(if (tasks.firstOrNull()?.isVisible == true) 1 else 0)?.let {
            com.bompotis.etesian.launcher.SystemTasks.start(it.taskId, null)
        }
    }.onFailure { android.util.Log.w("EtesianTouchpad", "previous window", it) }

    private fun scroll(dx: Float, dy: Float) {
        // Natural: the content follows the fingers, as on the phone; traditional: as a mouse wheel.
        val sign = if (on(NATURAL_KEY)) 1f else -1f
        val step = 40 * resources.displayMetrics.density / (0.4f + setting(SCROLL_KEY, 5).coerceIn(1, 10) * 0.12f)
        scrollY += dy; scrollX += dx
        val v = sign * scrollY / step; val h = -sign * scrollX / step
        if (abs(v) < 0.1f && abs(h) < 0.1f) return
        scrollY = 0f; scrollX = 0f
        inject(MotionEvent.ACTION_SCROLL, held, v = v, h = h)
    }

    private var wheelY = 0f
    private var wheelTick = 0f

    /** The wheel strip: up and down scroll, with a tick felt each notch. */
    private fun wheelTouch(v: View, e: MotionEvent) {
        awaken()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { wheelY = e.y; wheelTick = 0f }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - wheelY; wheelY = e.y
                scroll(0f, dy)
                wheelTick += dy
                if (abs(wheelTick) > dp(24f)) { wheelTick = 0f; v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
        }
    }

    private var pokedAt = 0L

    /** Touching the pad is using the monitor: it wakes it if it slept and keeps it on, on the phone's own timeout. */
    private fun awaken() {
        val now = SystemClock.uptimeMillis()
        if (now - pokedAt < 1000) return
        pokedAt = now
        runCatching {
            val pm = getSystemService(android.os.PowerManager::class.java)
            if (dm.getDisplay(target)?.state != Display.STATE_ON)
                pm.wakeUp(now, android.os.PowerManager.WAKE_REASON_APPLICATION, "etesian:touchpad", target)
            android.os.IPowerManager.Stub.asInterface(android.os.ServiceManager.getService(Context.POWER_SERVICE))
                .userActivity(target, now, android.os.PowerManager.USER_ACTIVITY_EVENT_TOUCH, 0)
        }.onFailure { android.util.Log.w("EtesianTouchpad", "wake monitor", it) }
    }

    private fun open(overview: Boolean) = runCatching {
        startActivity(HomeActivity.homeIntent(this, target, overview),
            ActivityOptions.makeBasic().setLaunchDisplayId(target).toBundle())
    }

    // ---- mouse events on the monitor ----

    /**
     * What a real click does and an injected one doesn't: the window under the cursor (or the desktop) takes the
     * focus, which also makes the monitor the focused display, so its text fields get the keyboard.
     */
    private fun focusUnderCursor() = runCatching {
        val c = cursor ?: return@runCatching
        val x = c.x.toInt(); val y = c.y.toInt()
        val atm = android.app.ActivityTaskManager.getService()
        // Root tasks come top first; a desk's windows come bottom first.
        var hit = -1
        for (root in atm.getAllRootTaskInfosOnDisplay(target)) {
            if (!root.visible) continue
            val kids = root.childTaskIds
            if (kids != null && kids.size > 1) {
                for (i in kids.indices.reversed()) if (root.childTaskBounds[i].contains(x, y)) { hit = kids[i]; break }
            } else if (root.bounds.contains(x, y)) hit = kids?.firstOrNull() ?: root.taskId
            if (hit != -1) break
        }
        if (hit == -1) { atm.focusTopTask(target); return@runCatching }
        val focused = atm.focusedRootTaskInfo
        if (focused?.displayId != target || (focused.taskId != hit && focused.childTaskIds?.lastOrNull() != hit)) atm.setFocusedTask(hit)
    }.onFailure { android.util.Log.w("EtesianTouchpad", "focus", it) }

    private fun press(button: Int) {
        if (held and button != 0) return
        if (held == 0) focusUnderCursor()
        if (held == 0) { pressAt = SystemClock.uptimeMillis(); held = button; inject(MotionEvent.ACTION_DOWN, held) }
        else held = held or button
        inject(MotionEvent.ACTION_BUTTON_PRESS, held, action = button)
    }

    private fun release(button: Int) {
        if (held and button == 0) return
        held = held and button.inv()
        inject(MotionEvent.ACTION_BUTTON_RELEASE, held, action = button)
        if (held == 0) { inject(MotionEvent.ACTION_UP, 0); inject(MotionEvent.ACTION_HOVER_MOVE, 0) }
    }

    private fun click(button: Int) { press(button); release(button) }

    private fun inject(kind: Int, buttons: Int, action: Int = 0, v: Float = 0f, h: Float = 0f, meta: Int = 0) {
        val c = cursor ?: return
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            x = c.x; y = c.y; pressure = if (buttons != 0) 1f else 0f; size = 1f
            if (v != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, v)
            if (h != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, h)
        }
        val down = if (kind == MotionEvent.ACTION_DOWN || kind == MotionEvent.ACTION_MOVE || kind == MotionEvent.ACTION_UP ||
            kind == MotionEvent.ACTION_BUTTON_PRESS || kind == MotionEvent.ACTION_BUTTON_RELEASE) pressAt else now
        val ev = MotionEvent.obtain(down, now, kind, 1, arrayOf(props), arrayOf(coords), meta, buttons, 1f, 1f,
            0, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
        if (action != 0) ev.actionButton = action
        ev.displayId = target
        runCatching { InputManagerGlobal.getInstance().injectInputEvent(ev, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC) }
            .onFailure { android.util.Log.w("EtesianTouchpad", "inject", it) }
        ev.recycle()
    }

    /** Android's own arrow, in a window on the monitor that never takes input. */
    private class Cursor(ctx: Context, display: Display) {
        private val wctx = ctx.createWindowContext(display, WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY, null)
        private val wm = wctx.getSystemService(WindowManager::class.java)
        private val disp = display
        val density = wctx.resources.displayMetrics.density
        var x = 0f; private set
        var y = 0f; private set
        private var w = 0
        private var h = 0
        private val hotX: Float
        private val hotY: Float
        private val view = ImageView(wctx)
        private val lp: WindowManager.LayoutParams

        init {
            // The vector arrow takes its fill and outline from the theme, as the system's own pointer does.
            val theme = wctx.resources.newTheme().apply {
                setTo(wctx.theme)
                applyStyle(PointerIcon.vectorFillStyleToResource(PointerIcon.POINTER_ICON_VECTOR_STYLE_FILL_BLACK), true)
                applyStyle(PointerIcon.vectorStrokeStyleToResource(PointerIcon.POINTER_ICON_VECTOR_STYLE_STROKE_WHITE), true)
            }
            val icon = PointerIcon.getLoadedSystemIcon(android.view.ContextThemeWrapper(wctx, theme), PointerIcon.TYPE_ARROW, false, 1f)
            view.setImageBitmap(icon.bitmap)
            hotX = field(icon, "mHotSpotX"); hotY = field(icon, "mHotSpotY")
            bounds()
            x = w / 2f; y = h / 2f
            lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                title = "EtesianCursor"
                setTrustedOverlay()
            }
            place()
            wm.addView(view, lp)
        }

        private fun field(o: Any, name: String) = runCatching {
            PointerIcon::class.java.getDeclaredField(name).apply { isAccessible = true }.getFloat(o)
        }.getOrDefault(0f)

        fun bounds() {
            val p = Point(); @Suppress("DEPRECATION") disp.getRealSize(p); w = p.x; h = p.y
            x = x.coerceIn(0f, (w - 1).toFloat()); y = y.coerceIn(0f, (h - 1).toFloat())
        }

        fun move(dx: Float, dy: Float) {
            x = (x + dx).coerceIn(0f, (w - 1).toFloat()); y = (y + dy).coerceIn(0f, (h - 1).toFloat())
            place()
            runCatching { wm.updateViewLayout(view, lp) }
        }

        private fun place() { lp.x = (x - hotX).toInt(); lp.y = (y - hotY).toInt() }

        fun remove() { runCatching { wm.removeView(view) } }
    }
}
