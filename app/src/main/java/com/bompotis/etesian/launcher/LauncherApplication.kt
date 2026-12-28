package com.bompotis.etesian.launcher

import android.app.Application
import com.bompotis.etesian.controls.EtesianControls

class LauncherApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The N9's switches, sliders, fields and dialog buttons on the settings pages and in the dialogs, on any phone.
        EtesianControls.install(this, 0xFF1885DE.toInt())
    }
}
