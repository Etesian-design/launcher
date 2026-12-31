package com.bompotis.etesian.launcher

import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The phone's own wallpaper behind the home views (a live one is drawn the same way), and black without it. */
@RunWith(AndroidJUnit4::class)
class PhoneWallpaperDeviceTest : DeviceKit() {
    private val keys = listOf(Backgrounds.SETTING_HOME_MODE, Backgrounds.SETTING_HOME_DIM)
    private val before = keys.associateWith { EventsOptions.get(ctx, it) }

    @After fun putBack() {
        home?.let { h -> inst.runOnMainSync { h.finish() } }
        // back to what they are without a choice, where there was none
        EventsOptions.set(ctx, keys[0], before[keys[0]] ?: "0"); EventsOptions.set(ctx, keys[1], before[keys[1]] ?: "30")
    }
    private fun choose(mode: Int, dim: Int = 0) {
        EventsOptions.set(ctx, Backgrounds.SETTING_HOME_MODE, "$mode"); EventsOptions.set(ctx, Backgrounds.SETTING_HOME_DIM, "$dim")
        // As a user does it: from the settings, and back to home.
        if (home != null) {
            ctx.startActivity(android.content.Intent(ctx, SettingsActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            until("the settings are in front") { !home!!.hasWindowFocus() }; settle()
            start(HomeActivity.PAGE_APPS); settle()
        }
    }
    private fun shows() = main { home!!.window.attributes.flags and WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER != 0 }
    /** The screen's bottom left corner, clear of icons. */
    private fun corner(): Int = inst.uiAutomation.takeScreenshot().let { it.copy(android.graphics.Bitmap.Config.ARGB_8888, false).getPixel(6, it.height * 3 / 4) }

    @Test fun itShowsBehindTheViewsAndGoesAgain() {
        choose(Backgrounds.HOME_SAME); start(HomeActivity.PAGE_APPS); settle()
        assertEquals(false, shows())
        val black = corner()
        choose(Backgrounds.HOME_PHONE); shot("wallpaper_phone")
        assertEquals(true, shows()); assertNotEquals(black, corner())
        choose(Backgrounds.HOME_PHONE, 50); shot("wallpaper_dim")
        choose(Backgrounds.HOME_SAME)
        assertEquals(false, shows()); assertEquals(black, corner())
    }
}
