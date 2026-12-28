package com.bompotis.etesian.launcher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** In the ROM Etesian settings is an app of its own: a page it opens in the launcher must be open to it, and only to it. */
class SettingsAppTest {
    @Test fun pagesOpenedInTheLauncherAreOpenToTheSettings() {
        val pages = File("src/main/java").walk().filter { it.extension == "kt" }
            .flatMap { Regex("""launcherIntent\(\w+, (\w+)::class""").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSortedSet()
        assertTrue("$pages", "BreezeWidgetActivity" in pages)
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val shut = pages.filter { page ->
            val tag = Regex("""<activity\s[^>]*android:name="\.$page"[^>]*>""").find(manifest)?.value.orEmpty()
            "android:exported=\"true\"" !in tag || "android:permission=\"com.bompotis.etesian.launcher.permission." !in tag
        }
        assertEquals("pages the settings can't open", emptyList<String>(), shut)
    }
}
