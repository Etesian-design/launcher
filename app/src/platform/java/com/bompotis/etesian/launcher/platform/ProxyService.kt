package com.bompotis.etesian.launcher.platform

import android.app.Service
import android.app.contextualsearch.ContextualSearchConfig
import android.content.Intent
import android.graphics.Region
import android.os.Bundle
import android.os.IBinder
import android.os.IRemoteCallback
import android.util.Log
import com.android.systemui.shared.recents.ILauncherProxy
import com.android.systemui.shared.recents.ISystemUiProxy
import com.android.systemui.shared.system.smartspace.ISysuiUnlockAnimationController
import com.android.wm.shell.recents.IRecentTasks
import com.android.wm.shell.splitscreen.ISplitScreen
import com.bompotis.etesian.launcher.Platform
import com.bompotis.etesian.launcher.R

/**
 * Etesian's side of the Recents connection: SystemUI binds this (as it binds Launcher3's
 * TouchInteractionService) and hands over the shell interfaces that let us drive app windows
 * during gestures. Owning this connection is what makes Etesian the system Recents provider.
 */
class ProxyService : Service() {

    companion object {
        private const val TAG = "EtesianProxy"
        private const val TOUCHPAD_CHANNEL = "etesian_monitor"
        private const val TOUCHPAD_NOTE = 0x7e7a
        @Volatile var systemUi: ISystemUiProxy? = null
        @Volatile var splitScreen: ISplitScreen? = null
        @Volatile var desktopMode: com.android.wm.shell.desktopmode.api.IDesktopMode? = null
        @Volatile var recentTasks: IRecentTasks? = null
    }

    private var gestures: EdgeGestures? = null
    private val docks = mutableMapOf<Int, DesktopDock>()
    private val bars = mutableMapOf<Int, MenuBar>()

    /** The dock's icon size changed: each dock is built again at the new size. */
    private val dockSize by lazy {
        object : android.database.ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                docks.keys.toList().forEach { id -> docks.remove(id)?.stop(); syncDock(id) }
            }
        }
    }

    private val pads = mutableMapOf<Int, TouchpadGestures>()
    private val snaps = mutableMapOf<Int, SnapZones>()

    private fun showDesktop(displayId: Int) = runCatching {
        startActivity(com.bompotis.etesian.launcher.HomeActivity.homeIntent(this, displayId),
            com.bompotis.etesian.launcher.DeskMotion.still(this, displayId))
    }

    /** The window before the one in front (a quick Alt+Tab); with the desktop in front, the last window. */
    private fun previousWindow() {
        val front = runCatching { android.app.ActivityTaskManager.getService().focusedRootTaskInfo?.topActivity?.packageName }.getOrNull()
        com.bompotis.etesian.launcher.SystemTasks.recent(this, 3).filter { it.pkg != packageName }
            .getOrNull(if (front == packageName) 0 else 1)?.let { com.bompotis.etesian.launcher.SystemTasks.start(it.id, com.bompotis.etesian.launcher.DeskMotion.still(this)) }
    }

    private val later = android.os.Handler(android.os.Looper.getMainLooper())

    private fun hasHome(displayId: Int): Boolean = runCatching {
        android.app.ActivityTaskManager.getService().getAllRootTaskInfosOnDisplay(displayId)
            // Whether it exists, not whether it shows: windows over the desktop hide it, and starting it again then
            // would send every window to the back.
            .any { it.configuration.windowConfiguration.activityType == android.app.WindowConfiguration.ACTIVITY_TYPE_HOME }
    }.getOrDefault(true)

    private fun syncDock(id: Int) {
        val want = DesktopDock.isDesktopDisplay(id)
        val fresh = want && id !in docks
        if (fresh) runCatching { DesktopDock(this, id).also { it.start() } }.getOrNull()?.let { docks[id] = it }
        // A monitor whose desktop went (the launcher restarted, say) gets it back; Android only starts it on connect.
        // Only when the desktop is set up here, never on a later display change: starting home then sends every
        // window to the back.
        if (fresh && id != android.view.Display.DEFAULT_DISPLAY && !hasHome(id)) showDesktop(id)
        if (want && id !in bars) runCatching { MenuBar(this, id, onFullScreen = { docks[id]?.setAway(it) }) { toggleOverview(id) }.also { it.start() } }.getOrNull()?.let { bars[id] = it }
        if (want && id !in pads) pads[id] = TouchpadGestures(this, id, onUp = { toggleOverview(id) }, onDown = { showDesktop(id) },
            onSide = { previousWindow() }, onFourSide = { right -> workspaces.step(id, right) }).also { it.start() }
        if (want && id !in snaps) runCatching { SnapZones(this, id) }.onFailure { android.util.Log.w("EtesianSnap", "start", it) }.getOrNull()?.let { snaps[id] = it }
        if (!want) { docks.remove(id)?.stop(); bars.remove(id)?.stop(); pads.remove(id)?.stop(); snaps.remove(id)?.stop() }
        syncKeys()
        syncTouchpadNote()
    }

    /** The phone's screen coming on wakes its monitors too: one press of the power button for both. */
    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            val pm = getSystemService(android.os.PowerManager::class.java)
            docks.keys.filter { it != android.view.Display.DEFAULT_DISPLAY }.forEach { id ->
                runCatching { pm.wakeUp(android.os.SystemClock.uptimeMillis(), android.os.PowerManager.WAKE_REASON_POWER_BUTTON, "etesian:phone on", id) }
                    .onFailure { Log.w(TAG, "wake monitor", it) }
            }
            // The lock screen's line with the next event, also when the phone was locked from inside an application.
            if (com.bompotis.etesian.launcher.Extras.on(context, com.bompotis.etesian.launcher.Extras.GLANCE))
                Thread { com.bompotis.etesian.launcher.Agenda.publishGlance(applicationContext) }.start()
        }
    }
    private var screenOnRegistered = false

    /** A phone with a monitor's desktop offers its own screen as the touchpad (a PC has a mouse). */
    private fun syncTouchpadNote() = runCatching {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        val monitor = docks.keys.firstOrNull { it != android.view.Display.DEFAULT_DISPLAY }
        if (monitor == null || DesktopDock.isDesktopBuild()) { nm.cancel(TOUCHPAD_NOTE); return@runCatching }
        nm.createNotificationChannel(android.app.NotificationChannel(TOUCHPAD_CHANNEL, getString(R.string.touchpad_channel),
            android.app.NotificationManager.IMPORTANCE_LOW))
        // On the phone's own screen, whichever display had the focus.
        val tap = android.app.PendingIntent.getActivity(this, 0, PhoneTouchpad.intent(this, monitor),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            android.app.ActivityOptions.makeBasic().setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY).toBundle())
        nm.notify(TOUCHPAD_NOTE, android.app.Notification.Builder(this, TOUCHPAD_CHANNEL)
            .setSmallIcon(R.drawable.ic_hd_window)
            .setContentTitle(getString(R.string.touchpad_notify_title))
            .setContentText(getString(R.string.touchpad_notify_text))
            .setContentIntent(tap)
            .setOngoing(true)
            .setShowWhen(false)
            .build())
    }.onFailure { Log.w(TAG, "touchpad note", it) }

    /**
     * Super tapped alone (All apps) and Super+Tab (Recents) come to the recents app, which this launcher is. While a
     * desktop is shown they open its Overview on the display the key was pressed on; a phone alone keeps Android's.
     */
    private val keys = android.hardware.input.InputManager.KeyGestureEventHandler { event, _ ->
        val d = event.displayId.takeIf { it in docks } ?: docks.keys.firstOrNull()
        val start = event.action == android.hardware.input.KeyGestureEvent.ACTION_GESTURE_START
        val back = event.modifierState and android.view.KeyEvent.META_SHIFT_ON != 0
        if (d != null) main.post {
            val sw = switcher(d)
            when (event.keyGestureType) {
                // Super+Z: the snap layouts for the window in front.
                SnapZones.GESTURE_SNAP_LAYOUTS -> if (!start) snaps[d]?.showPickerForFocused()
                // Super alone: the Overview; while the switcher is up it picks the card instead.
                android.hardware.input.KeyGestureEvent.KEY_GESTURE_TYPE_ALL_APPS ->
                    if (!start) { if (sw.isShown) sw.close(true) else toggleOverview(d) }
                // Alt+Tab (and Super+Tab on Etesian's PC builds): starts on the first Tab, ends when the key is let go.
                android.hardware.input.KeyGestureEvent.KEY_GESTURE_TYPE_RECENT_APPS_SWITCHER ->
                    if (start) sw.step(back) else sw.close(true)
                // Super+Tab where the system has no release for it: each one steps; Super, Enter or a click picks.
                else -> if (!start) sw.step(back)
            }
        }
    }
    private var keysOn = false

    private val switchers = mutableMapOf<Int, ShellSwitcher>()
    private fun switcher(displayId: Int) = switchers.getOrPut(displayId) {
        ShellSwitcher(createWindowContext(getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId),
            android.view.WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL, null))
    }

    private fun syncKeys() {
        val im = getSystemService(android.hardware.input.InputManager::class.java) ?: return
        val want = docks.isNotEmpty()
        if (want == keysOn) return
        runCatching {
            if (want) im.registerKeyGestureEventHandler(listOf(
                android.hardware.input.KeyGestureEvent.KEY_GESTURE_TYPE_ALL_APPS,
                android.hardware.input.KeyGestureEvent.KEY_GESTURE_TYPE_RECENT_APPS,
                android.hardware.input.KeyGestureEvent.KEY_GESTURE_TYPE_RECENT_APPS_SWITCHER,
                SnapZones.GESTURE_SNAP_LAYOUTS), keys)
            else im.unregisterKeyGestureEventHandler(keys)
            keysOn = want
        }.onFailure { android.util.Log.w("EtesianDock", "key gestures", it) }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun toggleOverview(displayId: Int) = runCatching {
        startActivity(com.bompotis.etesian.launcher.HomeActivity.homeIntent(this, displayId, overview = true),
            com.bompotis.etesian.launcher.DeskMotion.still(this, displayId))
    }

    private val displays = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {
            syncDock(id)
            // A monitor is announced before the system gives it decorations: look again while that settles.
            if (id !in docks) listOf(500L, 1500L, 4000L).forEach { later.postDelayed({ syncDock(id) }, it) }
        }
        override fun onDisplayChanged(id: Int) = syncDock(id)
        override fun onDisplayRemoved(id: Int) { docks.remove(id)?.stop(); bars.remove(id)?.stop(); switchers.remove(id)?.close(false); pads.remove(id)?.stop(); snaps.remove(id)?.stop(); syncKeys(); syncTouchpadNote() }
    }
    private val unlockAnimation by lazy { UnlockAnimation(this) }

    /** Starts once the user's storage is unlocked; settings and the app list live there. */
    private val unlocked = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) = startForUser()
    }

    override fun onCreate() {
        super.onCreate()
        Platform.workspaces = workspaces
        workspaces.onDrag = { d, t, x, y, m, p -> snaps[d]?.onDrag(t, x, y, m, p) }
        Platform.restoreOptions = { RestoreTransition.options() }
        Platform.deskOptions = { display, fade -> DeskTransition.options(display, fade) }
        Platform.deskFrom = { display, from -> DeskTransition.from(display, from) }
        Platform.zoomOptions = { r -> RestoreTransition.zoomOptions(r) }
        Platform.zoomLaunch = { r, onReady -> RestoreTransition.zoomLaunch(r, onReady) }
        Platform.launchOptions = { onReady -> RestoreTransition.launchOptions(onReady) }
        Platform.splitTasks = { first, second -> MultiWindow.split(first, second) }
        Platform.popupTask = { taskId -> MultiWindow.popup(this, taskId) }
        contentResolver.registerContentObserver(android.provider.Settings.Secure.getUriFor(DesktopDock.SIZE_KEY), false, dockSize)
        contentResolver.registerContentObserver(android.provider.Settings.Secure.getUriFor(DesktopDock.HIDE_KEY), false, dockSize)
        contentResolver.registerContentObserver(android.provider.Settings.Secure.getUriFor(DesktopDock.POS_KEY), false, dockSize)
        Platform.shellMenu = { activity, x, y, rows ->
            ShellMenu.show(activity, x, y, rows.map { r ->
                ShellMenu.Item(r.label, if (r.icon != 0) activity.getDrawable(r.icon) else null, destructive = r.destructive) { r.action() }
            })
        }
        Platform.desktopMenu = { activity, x, y, addWidget ->
            val d = { id: Int -> activity.getDrawable(id) }
            val here = { com.bompotis.etesian.launcher.DeskMotion.open(activity) }
            fun open(i: Intent) = runCatching { activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), here()) }
            ShellMenu.show(activity, x, y, listOf(
                ShellMenu.Item(getString(R.string.desktop_overview), d(R.drawable.ic_hd_grid)) {
                    open(Intent(activity, com.bompotis.etesian.launcher.HomeActivity::class.java)
                        .putExtra(com.bompotis.etesian.launcher.HomeActivity.EXTRA_OVERVIEW, true)) },
                ShellMenu.Item(getString(R.string.desktop_add_widget), null, divider = true) { addWidget() },
                ShellMenu.Item(getString(R.string.desktop_wallpaper), d(R.drawable.ic_hd_window)) {
                    open(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null)) },
                ShellMenu.Item(getString(R.string.desktop_display_settings), d(R.drawable.ic_hd_settings)) {
                    open(Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)) },
            ))
        }
        Platform.splitPair = { MultiWindow.pair() }
        Platform.unsplit = { top -> MultiWindow.unsplit(top) }
        // SystemUI binds us before the user unlocks (hence directBootAware); wait for the unlock.
        if (getSystemService(android.os.UserManager::class.java).isUserUnlocked) startForUser()
        else registerReceiver(unlocked, android.content.IntentFilter(Intent.ACTION_USER_UNLOCKED))
    }

    private fun startForUser() {
        if (gestures != null) return
        runCatching { unregisterReceiver(unlocked) }
        // The N9's gestures are the only ones (2026-11-26, owner): the system reads the old "Etesian mode" switch
        // (etesian_gestures) no more, but apps built with an older toolbar library know the system toolbar by it, so it
        // stays 1 for them (deleting it lost the Store's tabs from the bottom bar, 2026-11-27). The library now reads
        // etesian_bottom_bar alone (unset is off, as on any other ROM): a phone that never set it has it on.
        runCatching {
            val cr = contentResolver
            if (android.provider.Settings.Secure.getInt(cr, "etesian_gestures", 0) != 1)
                android.provider.Settings.Secure.putInt(cr, "etesian_gestures", 1)
            // A PC has no N9 back bar: windows have their own title bars, and the dock is the way around.
            if (DesktopDock.isDesktopBuild())
                android.provider.Settings.Secure.putInt(cr, "etesian_bottom_bar", 0)
            else if (android.provider.Settings.Secure.getString(cr, "etesian_bottom_bar") == null)
                android.provider.Settings.Secure.putInt(cr, "etesian_bottom_bar", 1)
        }
        // The bottom-hold peek needs the app list even before home is first shown.
        if (com.bompotis.etesian.launcher.AppRepository.apps.isEmpty()) {
            com.bompotis.etesian.launcher.AppRepository.loadAsync(this) {}
        }
        // The phone's edge swipes (Events, status menu, minimise) have no place on a PC: the dock and menu bar do that.
        if (!DesktopDock.isDesktopBuild()) gestures = EdgeGestures(this).also { it.start() }
        // Desktops: a dock on every display that is one (a PC's screen, a monitor plugged into a phone).
        val dm = getSystemService(android.hardware.display.DisplayManager::class.java)
        dm.displays.forEach { syncDock(it.displayId) }
        dm.registerDisplayListener(displays, android.os.Handler(mainLooper))
        if (!DesktopDock.isDesktopBuild()) {
            registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
            screenOnRegistered = true
        }
    }

    override fun onDestroy() {
        later.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(unlocked) }
        if (screenOnRegistered) runCatching { unregisterReceiver(screenOn) }
        gestures?.stop()
        runCatching { getSystemService(android.hardware.display.DisplayManager::class.java).unregisterDisplayListener(displays) }
        docks.values.forEach { it.stop() }
        docks.clear()
        bars.values.forEach { it.stop() }
        bars.clear()
        pads.values.forEach { it.stop() }
        pads.clear()
        snaps.values.forEach { it.stop() }
        snaps.clear()
        syncKeys()
        runCatching { getSystemService(android.app.NotificationManager::class.java).cancel(TOUCHPAD_NOTE) }
        gestures = null
        super.onDestroy()
    }

    private val workspaces by lazy { Workspaces(this) }

    override fun onBind(intent: Intent?): IBinder = proxy

    private val proxy = object : LauncherProxyBase() {
        override fun onInitialize(params: Bundle) {
            systemUi = ISystemUiProxy.Stub.asInterface(params.getBinder(ISystemUiProxy.DESCRIPTOR))
            recentTasks = IRecentTasks.Stub.asInterface(params.getBinder(IRecentTasks.DESCRIPTOR))
            splitScreen = ISplitScreen.Stub.asInterface(params.getBinder(ISplitScreen.DESCRIPTOR))
            desktopMode = com.android.wm.shell.desktopmode.api.IDesktopMode.Stub.asInterface(
                params.getBinder(com.android.wm.shell.desktopmode.api.IDesktopMode.DESCRIPTOR))
            // The desktop's workspaces follow the shell's desks.
            runCatching { desktopMode?.setTaskListener(workspaces.listener) }.onFailure { Log.w(TAG, "desk listener", it) }
            // N9 unlock: SystemUI drives home's zoom-in when the keyguard goes away over it.
            runCatching {
                ISysuiUnlockAnimationController.Stub.asInterface(
                    params.getBinder(ISysuiUnlockAnimationController.DESCRIPTOR)
                )?.setLauncherUnlockController(
                    com.bompotis.etesian.launcher.HomeActivity::class.java.name, unlockAnimation)
            }.onFailure { Log.w(TAG, "unlock animation controller", it) }
            Log.i(TAG, "connected to SystemUI (recents=${recentTasks != null})")
        }

        // The Recents key and Alt+Tab open Open applications.
        override fun onOverviewToggle() = showSwitcher()
        override fun onOverviewShown(triggeredFromAltTab: Boolean) = showSwitcher()

        override fun onUnbind(reply: IRemoteCallback?) {
            systemUi = null
            recentTasks = null
            runCatching { reply?.sendResult(null) }
        }

        // Nothing else from SystemUI matters to Etesian.
        override fun onActiveNavBarRegionChanges(activeRegion: Region?) {}
        override fun onOverviewHidden(triggeredFromAltTab: Boolean, triggeredFromHomeKey: Boolean) {}
        override fun onAssistantAvailable(available: Boolean, longPressHomeEnabled: Boolean) {}
        override fun onAssistantVisibilityChanged(visibility: Float) {}
        override fun onAssistantOverrideInvoked(invocationType: Int) {}
        override fun onSystemUiStateChanged(stateFlags: Long, displayId: Int) {
            gestures?.systemUiState = stateFlags
        }
        override fun onRotationProposal(rotation: Int, isValid: Boolean) {}
        override fun disable(displayId: Int, state1: Int, state2: Int, animate: Boolean) {}
        override fun onSystemBarAttributesChanged(displayId: Int, behavior: Int) {}
        override fun onTransitionModeUpdated(barMode: Int, checkBarModes: Boolean) {}
        override fun onNavButtonsDarkIntensityChanged(darkIntensity: Float) {}
        override fun onNavigationBarLumaSamplingEnabled(displayId: Int, enable: Boolean) {}
        override fun enterStageSplitFromRunningApp(displayId: Int, leftOrTop: Boolean) {}
        // Super tapped alone: on a desktop, the Overview opens (or closes) on the display in front.
        override fun onTaskbarToggled() { main.post { docks.keys.firstOrNull()?.let(::toggleOverview) } }
        override fun updateWallpaperVisibility(displayId: Int, visible: Boolean) {}
        override fun checkNavBarModes(displayId: Int) {}
        override fun finishBarAnimations(displayId: Int) {}
        override fun touchAutoDim(displayid: Int, reset: Boolean) {}
        override fun transitionTo(displayId: Int, barMode: Int, animate: Boolean) {}
        override fun appTransitionPending(pending: Boolean) {}
        override fun onDisplayAddSystemDecorations(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayRemoveSystemDecorations(displayId: Int) {}
        override fun onActionCornerActivated(action: Int, displayId: Int) {}
        override fun invokeContextualSearch(entryPoint: Int, config: ContextualSearchConfig?) {}
    }

    private fun showSwitcher() {
        startActivity(com.bompotis.etesian.launcher.HomeActivity.switcherIntent(this))
    }
}
