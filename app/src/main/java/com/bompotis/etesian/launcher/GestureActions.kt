package com.bompotis.etesian.launcher

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import com.bompotis.etesian.launcher.platform.Hidden
import org.json.JSONObject

/**
 * What the gesture deck's actions and shortcuts do ([GestureDeck.Action]). Actions run when a swipe ends and never
 * change where it lands; a shortcut runs here when its swipe is let go past its line (platform EdgeGestures shows it
 * with the finger). Close app, Back and Status menu are the swipe itself (EdgeGestures); the rest run here, most
 * through the toolbar's own steps ([ToolbarActions]).
 */
object GestureActions {

    fun run(ctx: Context, actions: List<GestureDeck.Action>, inApp: Boolean) {
        val caps = Capabilities.of(ctx)
        // An action this install cannot do (kept from a restored setup) does nothing.
        for (a in actions.filter { Offered.action(caps, it) || it in SWIPE_ITSELF }) when (a) {
            GestureDeck.Action.SCREENSHOT -> ToolbarActions.run(ctx, step("key").put("k", KeyEvent.KEYCODE_SYSRQ))
            GestureDeck.Action.TORCH -> ToolbarActions.run(ctx, step("torch"))
            GestureDeck.Action.ROTATION -> ToolbarActions.run(ctx, step("rotation"))
            GestureDeck.Action.ONE_HAND -> ToolbarActions.run(ctx, step("singlehand"))
            GestureDeck.Action.MEDIA -> ToolbarActions.run(ctx, step("key").put("k", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            GestureDeck.Action.SILENT -> runCatching { silent(ctx) }
            GestureDeck.Action.LOCK -> runCatching {
                Hidden.goToSleep(ctx.getSystemService(PowerManager::class.java), SystemClock.uptimeMillis())
            }
            GestureDeck.Action.PREVIOUS -> runCatching { previous(ctx, inApp) }
            GestureDeck.Action.CLOSE, GestureDeck.Action.BACK, GestureDeck.Action.STATUS -> Unit
        }
    }

    /** The actions that are the swipe itself (platform EdgeGestures): never run here. */
    private val SWIPE_ITSELF = setOf(GestureDeck.Action.CLOSE, GestureDeck.Action.BACK, GestureDeck.Action.STATUS)

    /** Opens an application by its launcher activity ("package/class"), as a toolbar button does ([HomeTarget.App]). */
    fun openApp(ctx: Context, component: String) = ToolbarActions.run(ctx, step("app").put("c", component))

    private fun step(t: String) = JSONObject().put("t", t)

    /** Silent and back: the N9's profile switch between Silent and the ringing profile. */
    private fun silent(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java)
        audio.ringerMode = if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_SILENT
            else AudioManager.RINGER_MODE_NORMAL
    }

    /** The application used before: from an app, the one before it; from home, the last one. */
    private fun previous(ctx: Context, inApp: Boolean) {
        val tasks = SystemTasks.recent(ctx, 3)
        val t = tasks.getOrNull(if (inApp) 1 else 0) ?: return
        SystemTasks.start(t.id, null)
    }
}
