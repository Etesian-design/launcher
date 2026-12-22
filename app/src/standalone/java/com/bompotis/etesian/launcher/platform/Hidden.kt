package com.bompotis.etesian.launcher.platform

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.UserHandle
import android.service.dreams.DreamService
import android.telecom.TelecomManager
import java.lang.reflect.InvocationTargetException

/**
 * The system-internal calls the launcher's shared code (app/src/main) makes, for the Gradle build, which can't see
 * those APIs: the same calls, looked up by name. The ROM build has them as direct calls (app/src/platform). On a phone
 * without Etesian, Android refuses most of them and they throw, as the direct calls would without the ROM's
 * permissions.
 */
object Hidden {
    /** MediaRouter.ROUTE_TYPE_REMOTE_DISPLAY */
    const val ROUTE_TYPE_REMOTE_DISPLAY: Int = 1 shl 2

    private val BOOL = Boolean::class.javaPrimitiveType!!
    private val INT = Int::class.javaPrimitiveType!!

    private fun call(cls: Class<*>, on: Any?, name: String, types: Array<Class<*>>, vararg args: Any?): Any? =
        try { cls.getMethod(name, *types).invoke(on, *args) } catch (e: InvocationTargetException) { throw e.targetException }

    private fun ims(sub: Int): Any = Class.forName("android.telephony.ims.ImsMmTelManager").let { call(it, null, "createForSubscriptionId", arrayOf(INT), sub)!! }
    private fun imsGet(m: Any, name: String) = call(m.javaClass, m, name, emptyArray()) as Boolean
    private fun imsSet(m: Any, name: String, on: Boolean) { call(m.javaClass, m, name, arrayOf(BOOL), on) }

    fun imsOn(sub: Int, volte: Boolean): Boolean {
        val m = ims(sub)
        return if (volte) imsGet(m, "isAdvancedCallingSettingEnabled") else imsGet(m, "isVoWiFiSettingEnabled")
    }

    fun flipIms(sub: Int, volte: Boolean) {
        val m = ims(sub)
        if (volte) imsSet(m, "setAdvancedCallingSettingEnabled", !imsGet(m, "isAdvancedCallingSettingEnabled"))
        else imsSet(m, "setVoWiFiSettingEnabled", !imsGet(m, "isVoWiFiSettingEnabled"))
    }

    fun setAirplaneMode(cm: ConnectivityManager, on: Boolean) { call(ConnectivityManager::class.java, cm, "setAirplaneMode", arrayOf(BOOL), on) }

    fun emergencyDialerIntent(tm: TelecomManager): Intent =
        call(TelecomManager::class.java, tm, "createLaunchEmergencyDialerIntent", arrayOf(String::class.java), null) as Intent

    fun goToSleep(pm: PowerManager, time: Long) { call(PowerManager::class.java, pm, "goToSleep", arrayOf(Long::class.javaPrimitiveType!!), time) }

    /** The real (manual) Do Not Disturb, as the system's own toggle sets it (Settings.Global.ZEN_MODE_IMPORTANT_INTERRUPTIONS = 1, ZEN_MODE_OFF = 0). */
    fun setZenMode(n: NotificationManager, dnd: Boolean) {
        call(NotificationManager::class.java, n, "setZenMode", arrayOf(INT, Uri::class.java, String::class.java), if (dnd) 1 else 0, null, "Etesian")
    }

    /** A schedule rule's start hour, start minute, end hour and end minute; null when the rule isn't a schedule. */
    fun scheduleTimes(conditionId: Uri?): IntArray? {
        val s = call(Class.forName("android.service.notification.ZenModeConfig"), null, "tryParseScheduleConditionId", arrayOf(Uri::class.java), conditionId) ?: return null
        fun f(name: String) = s.javaClass.getField(name).getInt(s)
        return intArrayOf(f("startHour"), f("startMinute"), f("endHour"), f("endMinute"))
    }

    fun userId(u: UserHandle): Int = call(UserHandle::class.java, u, "getIdentifier", emptyArray()) as Int

    fun setDozeScreenState(d: DreamService, state: Int) { call(DreamService::class.java, d, "setDozeScreenState", arrayOf(INT), state) }

    fun setDozeScreenBrightness(d: DreamService, brightness: Float) {
        call(DreamService::class.java, d, "setDozeScreenBrightness", arrayOf(Float::class.javaPrimitiveType!!), brightness)
    }

    fun startDozing(d: DreamService) { call(DreamService::class.java, d, "startDozing", emptyArray()) }

    fun setSilent(b: Notification.Builder): Notification.Builder =
        call(Notification.Builder::class.java, b, "setSilent", arrayOf(BOOL), true) as Notification.Builder

    fun putBinder(i: Intent, name: String, b: IBinder): Intent =
        call(Intent::class.java, i, "putExtra", arrayOf(String::class.java, IBinder::class.java), name, b) as Intent
}
