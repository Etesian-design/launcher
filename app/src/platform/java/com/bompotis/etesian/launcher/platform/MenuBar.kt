package com.bompotis.etesian.launcher.platform

import android.app.ActivityTaskManager
import android.app.TaskStackListener
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import com.bompotis.etesian.launcher.EventsStore
import com.bompotis.etesian.launcher.HomeActivity
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.SystemTasks
import java.util.Date

/**
 * The desktop's global menu bar (etesian-design XMenuBar, docs/21-desktop.md): the focused app's name and its window
 * menu on the left; the Events count, the status icons and the clock at the far right. Drawn by one view in a system
 * panel window over SystemUI's status bar, at its height, so the insets stay the system's.
 */
class MenuBar(base: Context, private val displayId: Int, private val onFullScreen: (Boolean) -> Unit = {}, private val onOverview: () -> Unit) {
    companion object { private const val TAG = "EtesianMenuBar" }

    private val ctx: Context = base.createWindowContext(
        base.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId),
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL, null,
    )
    private val main = Handler(Looper.getMainLooper())
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val view = BarView()
    private var shown = false

    // ---------- what it shows ----------
    private var app = ""
    private var topTask = -1
    private var events = 0
    private var battery = -1          // percent, or -1 with no battery
    private var charging = false
    private var net = Net.NONE
    private var bluetooth = false

    private enum class Net { NONE, WIFI, WIRED }

    private val tasks = object : TaskStackListener() {
        override fun onTaskStackChanged() { main.post { refreshApp() } }
        override fun onTaskFocusChanged(taskId: Int, focused: Boolean) { main.post { refreshApp() } }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val present = i.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)
                    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    battery = if (present && level >= 0) level * 100 / scale else -1
                    charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> bluetooth = readBluetooth()
            }
            view.invalidate()
        }
    }
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
            val v = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Net.WIRED
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Net.WIFI
                else -> Net.WIRED
            }
            main.post { net = v; view.invalidate() }
        }
        override fun onLost(n: Network) { main.post { net = Net.NONE; view.invalidate() } }
    }
    private val eventsChanged: () -> Unit = { main.post { events = EventsStore.items.size; view.invalidate() } }
    private val tick = object : Runnable {
        override fun run() { view.invalidate(); main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000) }
    }

    fun start() {
        if (shown) return
        shown = true
        runCatching { wm.addView(view, layoutParams()) }.onFailure { Log.w(TAG, "add", it); shown = false; return }
        runCatching { ActivityTaskManager.getService().registerTaskStackListener(tasks) }
        ctx.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }, Context.RECEIVER_EXPORTED)
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback) }
        EventsStore.addListener(eventsChanged)
        events = EventsStore.items.size
        bluetooth = readBluetooth()
        refreshApp()
        tick.run()
    }

    fun stop() {
        if (!shown) return
        shown = false
        main.removeCallbacks(tick)
        runCatching { ActivityTaskManager.getService().unregisterTaskStackListener(tasks) }
        runCatching { ctx.unregisterReceiver(receiver) }
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        EventsStore.removeListener(eventsChanged)
        runCatching { wm.removeView(view) }
    }

    private fun readBluetooth() = runCatching {
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    /** The app in front on this display, by name; the desktop itself when home is in front. */
    private var topPkg: String? = null

    private fun refreshApp() {
        // The app's own task, not its root: on a desktop with workspaces the root is the desk, never full screen.
        val top = runCatching { ActivityTaskManager.getService().getTasks(1, false, false, displayId) }.getOrNull()?.firstOrNull()
            ?: runCatching { ActivityTaskManager.getService().focusedRootTaskInfo }.getOrNull()?.takeIf { it.displayId == displayId }
        val pkg = top?.topActivity?.packageName ?: top?.baseActivity?.packageName
        topPkg = pkg
        topTask = if (pkg != null && pkg != ctx.packageName && pkg != "com.android.systemui") top!!.taskId else -1
        app = when {
            pkg == null || pkg == ctx.packageName || pkg == "com.android.systemui" -> ctx.getString(R.string.desktop_name)
            else -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }
                .getOrDefault(pkg)
        }
        val full = topTask >= 0 && top?.configuration?.windowConfiguration?.windowingMode ==
            android.app.WindowConfiguration.WINDOWING_MODE_FULLSCREEN
        if (full != fullScreen) {
            Log.i(TAG, "display $displayId full screen: $full (task $topTask)")
            fullScreen = full
            onFullScreen(full)
            reveal(!full)
            if (shown) runCatching { wm.updateViewLayout(view, layoutParams()) }.onFailure { Log.w(TAG, "insets", it) }
        }
        view.invalidate()
    }

    /**
     * Full screen: the window covers the monitor, the bar slides up out of the way and comes back while the pointer
     * is at the top edge (Mac-like), with Exit full screen in the app's menu.
     */
    private var fullScreen = false
    private val hideBar = Runnable { if (fullScreen && !ShellMenu.isOpen) reveal(false) else if (fullScreen) later() }
    private fun later(ms: Long = 900) { main.removeCallbacks(hideBar); main.postDelayed(hideBar, ms) }
    private fun reveal(show: Boolean) {
        view.animate().cancel()
        view.animate().translationY(if (show) 0f else -(view.height - dp(2f))).setDuration(160).start()
    }

    private fun height(): Int {
        val top = runCatching { wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top }
            .getOrDefault(0)
        if (top > 0) return top
        // Before SystemUI's bar is up: its height from the framework, as SystemUI sizes it.
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) ctx.resources.getDimensionPixelSize(id) else dp(30f).toInt()
    }

    private val barHeight by lazy { height() }

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, barHeight,
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        title = "EtesianMenuBar"
        // A monitor has no status bar of its own (SystemUI leaves it to this bar): windows stay below it, except a full
        // screen one, which has the whole monitor.
        if (displayId != android.view.Display.DEFAULT_DISPLAY && !fullScreen) providedInsets = arrayOf(
            android.view.InsetsFrameProvider(this@MenuBar, 0, WindowInsets.Type.statusBars())
                .setSource(android.view.InsetsFrameProvider.SOURCE_DISPLAY)
                .setInsetsSize(android.graphics.Insets.of(0, barHeight, 0, 0)),
            android.view.InsetsFrameProvider(this@MenuBar, 0, WindowInsets.Type.tappableElement())
                .setSource(android.view.InsetsFrameProvider.SOURCE_DISPLAY)
                .setInsetsSize(android.graphics.Insets.of(0, barHeight, 0, 0)),
        )
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
    }

    // ---------- actions ----------

    private fun home() = runCatching {
        ctx.startActivity(HomeActivity.homeIntent(ctx, displayId),
            android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
    }

    /**
     * The app name's menu: the window's own commands (as its title bar's), then the desktop's. A window put in full
     * screen from its title bar's menu has no title bar left, so this is the way back (Mac-like: the menu bar stays).
     */
    private fun appMenu(x: Float, y: Float) {
        val items = listOf(
            ShellMenu.Item(ctx.getString(R.string.desktop_show_desktop), ctx.getDrawable(R.drawable.ic_hd_home)) { home() },
            ShellMenu.Item(ctx.getString(R.string.desktop_overview), ctx.getDrawable(R.drawable.ic_hd_grid)) { onOverview() },
        )
        ShellMenu.show(ctx, x, y, items)
    }

    /** Window: the window's commands, as its title bar's; a full screen window has no title bar, so this is its way out. */
    private fun windowMenu(x: Float, y: Float) {
        // The focused root can be the desk holding the windows: the window is its top task of the app shown.
        val info = if (topTask >= 0) runCatching { ActivityTaskManager.getService().getTasks(30, false, false, displayId) }
            .getOrNull()?.firstOrNull { it.taskId == topTask || (it.isVisible && it.topActivity?.packageName == topPkg) } else null
        val task = info?.taskId ?: -1
        val mode = info?.configuration?.windowConfiguration?.windowingMode
        val items = mutableListOf<ShellMenu.Item>()
        if (info != null) {
            if (mode == android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM) {
                items += ShellMenu.Item(ctx.getString(R.string.desktop_minimise_window), ctx.getDrawable(R.drawable.ic_hd_minimize)) {
                    runCatching { ProxyService.desktopMode!!.minimizeDesktopApp(task) }.onFailure { Log.w(TAG, "minimise", it) }
                }
                val b = info.configuration.windowConfiguration.bounds
                // Maximised: the whole work area, which leaves out the menu bar and a docked dock.
                val screen = wm.currentWindowMetrics.bounds
                val full = b.width() >= screen.width() * 0.9f && b.height() >= screen.height() - height() - dp(8f)
                items += ShellMenu.Item(ctx.getString(if (full) R.string.desktop_restore_window else R.string.desktop_maximise_window),
                    ctx.getDrawable(R.drawable.ic_hd_maximize)) { toggleMaximise(task, b, full) }
                items += ShellMenu.Item(ctx.getString(R.string.desktop_full_screen), ctx.getDrawable(R.drawable.ic_hd_fullscreen)) { fullScreen(task) }
            } else {
                items += ShellMenu.Item(ctx.getString(R.string.desktop_exit_full_screen), ctx.getDrawable(R.drawable.ic_hd_fullscreen_exit)) {
                    runCatching {
                        ProxyService.desktopMode!!.moveToDesktop(task,
                            com.android.wm.shell.shared.desktopmode.DesktopModeTransitionSource.KEYBOARD_SHORTCUT, null, null)
                    }.onFailure { Log.w(TAG, "exit full screen", it) }
                }
            }
            items += ShellMenu.Item(ctx.getString(R.string.desktop_close_window), ctx.getDrawable(R.drawable.ic_hd_close), divider = true) {
                SystemTasks.remove(task)
            }
        }
        ShellMenu.show(ctx, x, y, items)
    }

    /** Full screen: the window gets the whole monitor (Super+F). */
    fun fullScreen(task: Int = topTask) {
        if (task < 0) return
        runCatching {
            ProxyService.desktopMode!!.moveToFullscreen(task,
                com.android.wm.shell.shared.desktopmode.DesktopModeTransitionSource.KEYBOARD_SHORTCUT, null)
        }.onFailure { Log.w(TAG, "full screen", it) }
    }

    /** Window sizes before Maximise, for Restore. */
    private val restoreTo = HashMap<Int, android.graphics.Rect>()

    /** Maximise to the work area (between the menu bar and the dock), or back to the size it had. */
    private fun toggleMaximise(task: Int, bounds: android.graphics.Rect, full: Boolean) {
        val m = wm.currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() or WindowInsets.Type.statusBars())
        val area = android.graphics.Rect(m.bounds.left + i.left, m.bounds.top + maxOf(i.top, height()), m.bounds.right - i.right, m.bounds.bottom - i.bottom)
        val to = if (full) restoreTo.remove(task) ?: android.graphics.Rect(area).apply { inset(area.width() / 8, area.height() / 8) }
            else { restoreTo[task] = android.graphics.Rect(bounds); area }
        runCatching { ActivityTaskManager.getService().resizeTask(task, to, ActivityTaskManager.RESIZE_MODE_USER) }
            .onFailure { Log.w(TAG, "maximise", it) }
    }

    /** The clock and the Events count drop the Events panel; again, it closes. */
    private fun eventsPanel() = ShellPanel.toggle(ctx, "events") { p ->
        val events = com.bompotis.etesian.launcher.EventsPage(ctx, onOpened = { p.close() })
        val bar = ctx.resources.getDimensionPixelSize(ctx.resources.getIdentifier("status_bar_height", "dimen", "android"))
        p.show(events, card = true, height = ctx.resources.displayMetrics.heightPixels - bar - (16 * ctx.resources.displayMetrics.density).toInt())
        events.applyInsets(0, (8 * ctx.resources.displayMetrics.density).toInt(), 0, (8 * ctx.resources.displayMetrics.density).toInt())
        events.onShown()
    }

    /** The status icons drop Etesian's status menu as a card; again, it closes. */
    private fun statusMenu() = ShellPanel.toggle(ctx, "status") { p ->
        val intent = Intent().putExtra(com.bompotis.etesian.launcher.StatusMenu.EXTRA_DESKTOP, true)
        lateinit var menu: com.bompotis.etesian.launcher.StatusMenu
        menu = com.bompotis.etesian.launcher.StatusMenu(ctx, object : com.bompotis.etesian.launcher.StatusMenu.Host {
            override val hostIntent = intent
            override val hostWindow: android.view.Window? = null
            override fun hostFinish() = p.close()
        })
        menu.create()
        p.show(menu.root, card = false) { menu.pause(); menu.dispose() }
        menu.resume()
    }

    // ---------- the view ----------

    private inner class BarView : View(ctx) {
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = N9.FONT; textSize = dp(13f) }
        private val bold = Paint(text).apply { typeface = N9.FONT_BOLD }
        private val pressed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
        private val divider = Paint().apply { color = 0x29FFFFFF }
        private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() }   // count bubble, accent
        private val bubbleText = Paint(bold).apply { textSize = dp(11f); textAlign = Paint.Align.CENTER }
        private val icons = mapOf(
            "wifi" to ctx.getDrawable(R.drawable.ic_hd_wifi)!!, "globe" to ctx.getDrawable(R.drawable.ic_hd_globe)!!,
            "bt" to ctx.getDrawable(R.drawable.ic_hd_bluetooth)!!, "battery" to ctx.getDrawable(R.drawable.ic_hd_battery)!!,
            "speaker" to ctx.getDrawable(R.drawable.ic_hd_speaker)!!,
        )

        /** Hit areas laid out by the last draw: app name, status icons, events + clock. */
        private val appBox = RectF(); private val windowBox = RectF(); private val statusBox = RectF(); private val clockBox = RectF()
        private var hover: RectF? = null

        init { setBackgroundColor(Color.BLACK) }

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            c.drawRect(0f, h - 1, width.toFloat(), h, divider)
            val base = h / 2 - (text.ascent() + text.descent()) / 2
            val r = dp(4f)
            hover?.let { c.drawRoundRect(it, r, r, pressed) }

            // Left: the app's name (it opens the window menu).
            var x = dp(14f)
            val appW = bold.measureText(app)
            appBox.set(x - dp(8f), h / 2 - dp(12f), x + appW + dp(8f), h / 2 + dp(12f))
            c.drawText(app, x, base, bold)
            // Then Window: the window's own commands (etesian-design idea-fullscreen), when a window is in front.
            if (topTask >= 0) {
                val label = ctx.getString(R.string.desktop_window_menu)
                val wx = appBox.right + dp(10f)
                windowBox.set(wx - dp(8f), h / 2 - dp(12f), wx + text.measureText(label) + dp(8f), h / 2 + dp(12f))
                c.drawText(label, wx, base, text)
            } else windowBox.setEmpty()

            // Right, from the edge in: time, date, status icons, events count.
            x = width - dp(14f)
            val now = Date()
            val time = DateFormat.getTimeFormat(ctx).format(now)
            val date = DateFormat.format("EEE d MMM", now).toString()
            val tw = bold.measureText(time); val dw = text.measureText(date)
            c.drawText(time, x - tw, base, bold)
            c.drawText(date, x - tw - dp(8f) - dw, base, text)
            var right = x + dp(8f)
            x -= tw + dp(8f) + dw
            if (events > 0) {
                val s = if (events > 99) "99+" else events.toString()
                val bw = maxOf(dp(18f), bubbleText.measureText(s) + dp(10f))
                x -= dp(12f) + bw
                c.drawRoundRect(x, h / 2 - dp(9f), x + bw, h / 2 + dp(9f), dp(9f), dp(9f), bubble)
                c.drawText(s, x + bw / 2, h / 2 - (bubbleText.ascent() + bubbleText.descent()) / 2, bubbleText)
            }
            clockBox.set(x - dp(6f), h / 2 - dp(12f), right, h / 2 + dp(12f))

            // Status icons (they open the system's quick settings).
            right = x - dp(6f)
            x -= dp(12f)
            val size = dp(15f).toInt()
            fun icon(name: String, alpha: Int = 255) {
                x -= size
                icons[name]!!.apply { setBounds(x.toInt(), (h / 2 - size / 2).toInt(), x.toInt() + size, (h / 2 + size / 2).toInt()); this.alpha = alpha; draw(c) }
                x -= dp(10f)
            }
            if (battery >= 0) {
                val s = "$battery%"
                x -= text.measureText(s); c.drawText(s, x, base, text); x -= dp(3f)
                icon("battery")
            }
            icon("speaker")
            if (bluetooth) icon("bt")
            when (net) { Net.WIFI -> icon("wifi"); Net.WIRED -> icon("globe"); Net.NONE -> icon("wifi", 90) }
            statusBox.set(x + dp(2f), h / 2 - dp(12f), right, h / 2 + dp(12f))
        }

        private fun boxAt(x: Float, y: Float) = listOf(appBox, windowBox, statusBox, clockBox).firstOrNull { !it.isEmpty && it.contains(x, it.centerY()) }

        override fun onHoverEvent(e: MotionEvent): Boolean {
            if (fullScreen) {
                if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) later() else { main.removeCallbacks(hideBar); if (translationY < 0f) reveal(true) }
            }
            val b = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else boxAt(e.x, e.y)
            if (b !== hover) { hover = b; invalidate() }
            return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_UP) return true
            if (fullScreen) { if (translationY < 0f) reveal(true); later(3000) }
            when (boxAt(e.x, e.y)) {
                appBox -> appMenu(appBox.left, height.toFloat())
                windowBox -> windowMenu(windowBox.left, height.toFloat())
                statusBox -> statusMenu()
                clockBox -> eventsPanel()
            }
            return true
        }
    }
}
