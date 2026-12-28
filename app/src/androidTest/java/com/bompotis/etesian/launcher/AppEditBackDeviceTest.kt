package com.bompotis.etesian.launcher

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Back on an application's page: from a pack's icons to the page, and only from there out of it. */
@RunWith(AndroidJUnit4::class)
class AppEditBackDeviceTest : DeviceKit() {
    @Test fun backLeavesTheIconsForThePage() {
        val page = inst.startActivitySync(Intent(ctx, AppEditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppEditActivity.EXTRA_COMPONENT, "com.android.settings/com.android.settings.Settings")) as AppEditActivity
        until("the page has the focus") { page.hasWindowFocus() }
        val choosing = AppEditActivity::class.java.getDeclaredField("choosing").apply { isAccessible = true }
        main { choosing.setBoolean(page, true) }
        shell("input keyevent KEYCODE_BACK")
        until("the page is shown again") { !choosing.getBoolean(page) }
        assertFalse("still on the application's page", page.isFinishing)
        shell("input keyevent KEYCODE_BACK")
        until("the page is closed") { page.isFinishing }
    }
}
