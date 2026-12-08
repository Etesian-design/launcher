package com.bompotis.etesian.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The setup wizard's "Weather for where you are": it finds the phone's place once (it may; the launcher can't while it
 * isn't on screen) and hands it over here. Only the system can send it (WRITE_SECURE_SETTINGS).
 */
class WeatherFixReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (!intent.hasExtra("lat") || !intent.hasExtra("lon")) return
        Weather.setFix(ctx, intent.getDoubleExtra("lat", 0.0), intent.getDoubleExtra("lon", 0.0))
    }
}
