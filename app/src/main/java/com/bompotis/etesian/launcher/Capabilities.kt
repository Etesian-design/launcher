package com.bompotis.etesian.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * What this install can do, asked of the system as it runs: the one place that answers it (2026-12-23, owner).
 *
 * The launcher is one source tree in two editions. Built into the Etesian ROM it is signed with the platform key and
 * holds the system's own permissions; installed as an ordinary app on another phone it holds none of them, and the
 * system has none of Etesian's own screens (lock screen, toolbar, single hand mode). Nothing here asks which build it
 * is: each answer is a permission Android granted or not ([Context.checkSelfPermission]), or a state the user set
 * (the accessibility service, a special access). So the ROM answers yes exactly where it works, and an ordinary
 * install shows only what it can do ([Offered]).
 */
class Capabilities(private val has: (Can) -> Boolean) {

    /** A thing an install may or may not be able to do, named by what it enables. */
    enum class Can {
        /** Swipes from the screen edges over any application, the system's own task list (close, split, pop-up, pin),
         *  Breeze and the desktop. */
        SYSTEM_GESTURES,
        /** Keeping settings in the system's store, where the Etesian system reads them (the etesian_ keys). */
        ETESIAN_SETTINGS,
        /** The system's own screens are Etesian's: lock screen, toolbar, single hand mode, standby screen,
         *  notifications over apps, the screen recorder, the share sheet. */
        ETESIAN_SYSTEM,
        /** Switching flight mode. */
        FLIGHT_MODE,
        /** Switching mobile data, the network generations, VoLTE and Wi-Fi calling. */
        MOBILE_DATA,
        /** Switching Wi-Fi. */
        WIFI_SWITCH,
        /** Switching Bluetooth. */
        BLUETOOTH_SWITCH,
        /** Switching location. */
        LOCATION_SWITCH,
        /** Putting the phone to sleep: Lock screen as a gesture, the standby screen's doze. */
        SLEEP,
        /** Pressing keys for the user: Screenshot, Back, Home, Recent apps. */
        PRESS_KEYS,
        /** Stopping another application for good (force stop). */
        STOP_APPS,
        /** Seeing which application uses the camera or the microphone. */
        APP_USE,
        /** Reading the saved Wi-Fi password, for Share network. */
        WIFI_PASSWORD,
        /** Seeing and stopping a screen capture or cast. */
        SCREEN_CAPTURES,
        /** Checking the security code that opens the private space. */
        PRIVATE_SPACE,
        /** Seeing and switching Do Not Disturb and every mode. */
        MODES,
        /** Silencing the ringer. The user can allow it (Do Not Disturb access). */
        SILENCE,
        /** Changing the system's own settings: brightness, auto-rotate. The user can allow it (Modify system settings). */
        SYSTEM_SETTINGS,
        /** The accessibility service "Etesian swipe gestures" is on: swipes over applications and live previews where
         *  the system gestures are not Etesian's. The user turns it on. */
        SWIPE_SERVICE,
        /** The Feeds application is installed. */
        FEEDS_APP,
    }

    fun can(c: Can) = has(c)
    fun all(vararg c: Can) = c.all(has)

    companion object {
        /** No capability at all: an ordinary install, nothing granted by the user. For tests. */
        val NONE = Capabilities { false }
        /** Every capability: the ROM. For tests. */
        val ALL = Capabilities { true }
        fun of(vararg c: Can) = c.toSet().let { s -> Capabilities { it in s } }

        private const val P = "android.permission."

        /** The permission behind each capability that Android grants (or not) at install: none of them can be asked for. */
        val PERMISSIONS = mapOf(
            Can.SYSTEM_GESTURES to listOf(P + "MANAGE_ACTIVITY_TASKS"),
            Can.ETESIAN_SETTINGS to listOf(P + "WRITE_SECURE_SETTINGS"),
            // STATUS_BAR_SERVICE is granted only to what is signed as the system itself; Etesian's screens obey the
            // etesian_ settings, so writing those is part of it.
            Can.ETESIAN_SYSTEM to listOf(P + "STATUS_BAR_SERVICE", P + "WRITE_SECURE_SETTINGS"),
            Can.FLIGHT_MODE to listOf(P + "NETWORK_AIRPLANE_MODE"),
            Can.MOBILE_DATA to listOf(P + "MODIFY_PHONE_STATE"),
            Can.BLUETOOTH_SWITCH to listOf(P + "BLUETOOTH_PRIVILEGED"),
            Can.LOCATION_SWITCH to listOf(P + "WRITE_SECURE_SETTINGS"),
            Can.SLEEP to listOf(P + "DEVICE_POWER"),
            Can.PRESS_KEYS to listOf(P + "INJECT_EVENTS"),
            Can.STOP_APPS to listOf(P + "FORCE_STOP_PACKAGES"),
            Can.APP_USE to listOf(P + "GET_APP_OPS_STATS"),
            Can.WIFI_PASSWORD to listOf(P + "READ_WIFI_CREDENTIAL"),
            Can.SCREEN_CAPTURES to listOf(P + "MANAGE_MEDIA_PROJECTION"),
            Can.PRIVATE_SPACE to listOf(P + "ACCESS_KEYGUARD_SECURE_STORAGE"),
            Can.MODES to listOf(P + "MANAGE_NOTIFICATIONS"),
        )

        /** This install's answers, each asked when it is needed (a grant or the service may change while running). */
        fun of(ctx: Context): Capabilities {
            val app = ctx.applicationContext ?: ctx
            fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            return Capabilities { c ->
                runCatching {
                    when (c) {
                        // Android switches Wi-Fi only for applications that are part of the system.
                        Can.WIFI_SWITCH -> app.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
                        Can.SILENCE -> granted(P + "MANAGE_NOTIFICATIONS") ||
                            app.getSystemService(android.app.NotificationManager::class.java).isNotificationPolicyAccessGranted
                        Can.SYSTEM_SETTINGS -> Settings.System.canWrite(app)
                        Can.SWIPE_SERVICE -> GestureService.isEnabled(app)
                        Can.FEEDS_APP -> app.packageManager.getPackageInfo(Feeds.PACKAGE, 0) != null
                        else -> PERMISSIONS.getValue(c).all(::granted)
                    }
                }.getOrDefault(false)
            }
        }

        /**
         * Switches off the launcher's own components that this install cannot back ([Offered.components]), so nothing
         * else offers them: a widget in a widget picker, the standby screen among Android's screen savers. Called when
         * the launcher starts. A component is only ever written when its state is wrong: in the ROM, where everything
         * works, nothing is touched; one switched off comes back when its capability does.
         */
        fun syncComponents(ctx: Context) {
            // Etesian settings, an app of its own in the ROM, has none of these components.
            if (RemotePrefs.isSettingsApp(ctx)) return
            val pm = ctx.packageManager
            val caps = of(ctx)
            Offered.components(caps).forEach { (cls, works) ->
                runCatching {
                    val cn = ComponentName(ctx.packageName, cls)
                    val now = pm.getComponentEnabledSetting(cn)
                    val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    if (!works && now != off) pm.setComponentEnabledSetting(cn, off, PackageManager.DONT_KILL_APP)
                    else if (works && now == off)
                        pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
                }
            }
        }
    }
}
