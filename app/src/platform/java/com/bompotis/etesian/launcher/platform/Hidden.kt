package com.bompotis.etesian.launcher.platform

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.MediaRouter
import android.net.ConnectivityManager
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.UserHandle
import android.provider.Settings
import android.service.dreams.DreamService
import android.service.notification.ZenModeConfig
import android.telecom.TelecomManager
import android.telephony.ims.ImsMmTelManager

/**
 * The system-internal calls the launcher's shared code (app/src/main) makes, as the ROM build makes them: directly.
 * The Gradle build can't see these APIs and has the same functions in app/src/standalone.
 */
object Hidden {
    const val ROUTE_TYPE_REMOTE_DISPLAY: Int = MediaRouter.ROUTE_TYPE_REMOTE_DISPLAY

    fun imsOn(sub: Int, volte: Boolean): Boolean {
        val m = ImsMmTelManager.createForSubscriptionId(sub)
        return if (volte) m.isAdvancedCallingSettingEnabled else m.isVoWiFiSettingEnabled
    }

    fun flipIms(sub: Int, volte: Boolean) {
        val m = ImsMmTelManager.createForSubscriptionId(sub)
        if (volte) m.setAdvancedCallingSettingEnabled(!m.isAdvancedCallingSettingEnabled) else m.setVoWiFiSettingEnabled(!m.isVoWiFiSettingEnabled)
    }

    fun setAirplaneMode(cm: ConnectivityManager, on: Boolean) = cm.setAirplaneMode(on)

    fun emergencyDialerIntent(tm: TelecomManager): Intent = tm.createLaunchEmergencyDialerIntent(null)

    fun goToSleep(pm: PowerManager, time: Long) = pm.goToSleep(time)

    /** The real (manual) Do Not Disturb, as the system's own toggle sets it. */
    fun setZenMode(n: NotificationManager, dnd: Boolean) =
        n.setZenMode(if (dnd) Settings.Global.ZEN_MODE_IMPORTANT_INTERRUPTIONS else Settings.Global.ZEN_MODE_OFF, null, "Etesian")

    /** A schedule rule's start hour, start minute, end hour and end minute; null when the rule isn't a schedule. */
    fun scheduleTimes(conditionId: Uri?): IntArray? =
        ZenModeConfig.tryParseScheduleConditionId(conditionId)?.let { intArrayOf(it.startHour, it.startMinute, it.endHour, it.endMinute) }

    fun userId(u: UserHandle): Int = u.getIdentifier()

    fun setDozeScreenState(d: DreamService, state: Int) = d.setDozeScreenState(state)

    fun setDozeScreenBrightness(d: DreamService, brightness: Float) = d.setDozeScreenBrightness(brightness)

    fun startDozing(d: DreamService) = d.startDozing()

    fun setSilent(b: Notification.Builder): Notification.Builder = b.setSilent(true)

    fun putBinder(i: Intent, name: String, b: IBinder): Intent = i.putExtra(name, b)
}
