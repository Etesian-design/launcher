package com.bompotis.etesian.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Android's own notification shade and quick settings are replaced by ours. Whatever asks SystemUI to open them (an app
 * with EXPAND_STATUS_BAR, accessibility's "Notifications" and "Quick settings", `cmd statusbar`, the notification key)
 * is sent here by SystemUI (EtesianShade), which never opens its own: notifications open the Events view (or, when
 * Events is not among the views, the status menu); quick settings open the status menu.
 * Only SystemUI can send it (STATUS_BAR_SERVICE).
 */
class ShadeReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "com.bompotis.etesian.launcher.SHADE"
        const val EXTRA_PANEL = "panel"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val deck = Prefs.gestureDeck(ctx)
        val events = (deck.cards + deck.swipeOnly.values).any { it.type == GestureDeck.Type.EVENTS }
        val i = if (intent.getStringExtra(EXTRA_PANEL) != "settings" && events)
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClass(ctx, HomeActivity::class.java)
                .putExtra(HomeActivity.EXTRA_PAGE, HomeActivity.PAGE_EVENTS)
        else Intent(ctx, StatusMenuActivity::class.java)
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
