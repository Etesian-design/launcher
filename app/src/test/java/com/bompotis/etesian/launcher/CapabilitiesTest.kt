package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.Capabilities.Can
import com.bompotis.etesian.launcher.GestureDeck.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the launcher shows for what an install can do ([Capabilities], [Offered]): an ordinary phone with nothing
 * granted, the same with the accessibility service on, and the ROM, where every list is the whole one it was before
 * anything was hidden.
 */
class CapabilitiesTest {
    private val phone = Capabilities.NONE
    private val service = Capabilities.of(Can.SWIPE_SERVICE)
    private val rom = Capabilities.ALL

    // ----- the answers themselves -----

    @Test fun aFakeAnswersOnlyWhatItWasGiven() {
        val c = Capabilities.of(Can.SILENCE, Can.FEEDS_APP)
        assertTrue(c.can(Can.SILENCE)); assertTrue(c.all(Can.SILENCE, Can.FEEDS_APP))
        assertFalse(c.can(Can.SLEEP)); assertFalse(c.all(Can.SILENCE, Can.SLEEP))
        Can.entries.forEach { assertFalse(phone.can(it)); assertTrue(rom.can(it)) }
    }

    @Test fun everyInstallTimeCapabilityNamesTheManifestPermissionBehindIt() {
        // The ones a user can change are asked of the system instead (accessibility, special access, installed apps).
        val asked = setOf(Can.WIFI_SWITCH, Can.SILENCE, Can.SYSTEM_SETTINGS, Can.SWIPE_SERVICE, Can.FEEDS_APP)
        assertEquals(Can.entries.toSet() - asked, Capabilities.PERMISSIONS.keys)
        Capabilities.PERMISSIONS.values.flatten().forEach { assertTrue(it, it.startsWith("android.permission.")) }
        assertEquals(listOf("android.permission.MANAGE_ACTIVITY_TASKS"), Capabilities.PERMISSIONS[Can.SYSTEM_GESTURES])
    }

    // ----- the ROM: exactly what was shown before (2026-12-23, pinned) -----

    @Test fun theRomListsEveryPageInItsOrder() {
        assertEquals(listOf("gestures", "desktop", "apps", "events", "status", "open", "wallpapers", "singlehand", "sidesense",
            "lock", "emergency", "sharing", "toolbar", "system", "backup"), Offered.sections(rom))
        listOf("priority", "dismissed", "feeds", "hidden").forEach { assertTrue(it, Offered.section(rom, it)) }
    }

    @Test fun theRomShowsEveryCategoryOfEveryPage() {
        assertEquals(50, Offered.OWNER.size)
        Offered.OWNER.keys.forEach { assertTrue(it, Offered.category(rom, it)) }
        assertEquals(setOf("Notifications on the lock screen", "Standby screen", "Under the clock"), Offered.categories(rom, "lock"))
        assertEquals(setOf("Events view", "Notifications", "Today", "Over apps"), Offered.categories(rom, "events"))
    }

    @Test fun theRomHasEveryQuickRowSwitchAndSingleRow() {
        assertEquals(listOf("quick_flight", "quick_internet", "quick_mobile", "quick_brightness"), Offered.quickRows(rom, shareNetwork = false))
        assertEquals(listOf("quick_flight", "quick_internet", "quick_wifi_share", "quick_mobile", "quick_brightness"),
            Offered.quickRows(rom, shareNetwork = true))
        assertEquals(listOf("status_menu", "actions", "inline_reply", "music", "modes", "share_people", "privacy", "pinning",
            "live_updates", "glance", "lock_weather", "share", "card_actions", "split_merge", "private_space", "priority", "today",
            "wifi_qr", "copied", "emergency", "ghost_rows", "status_notifications"), Offered.extras(rom))
        assertTrue(Offered.row(rom, "feeds_app"))
    }

    @Test fun aPagesLineSaysOnlyWhatThePageHas() {
        val gestures = "Views, edge swipes, swipes with two and three fingers, taps and pinches"
        assertEquals(gestures, Offered.summary(rom, "gestures", gestures))
        assertEquals("Grid, icons, search, private space", Offered.summary(rom, "apps", "Grid, icons, search, private space"))
        assertEquals("Ad blocking, firewall, permissions", Offered.summary(rom, "system", "Ad blocking, firewall, permissions"))
        assertEquals("Ad blocking, firewall, permissions", Offered.summary(rom, "system", "Ad blocking, firewall, permissions", shield = false))
        assertEquals("Views, taps and pinches", Offered.summary(phone, "gestures", gestures))
        assertEquals("Grid, icons, search", Offered.summary(phone, "apps", "Grid, icons, search, private space"))
        assertEquals("Permissions, default home app", Offered.summary(phone, "system", "Ad blocking, firewall, permissions", shield = false))
        assertEquals("Feeds, weather, notifications", Offered.summary(phone, "events", "Feeds, weather, notifications"))
    }

    @Test fun theRomsSystemPageHasNotificationAccessOnly() {
        assertEquals(listOf(Offered.GRANT_NOTIFICATIONS), Offered.grants(rom, usageAccess = true).map { it.id })
    }

    @Test fun theRomRunsEveryActionAndSwitchesEverything() {
        assertEquals(listOf(Action.STATUS, Action.PREVIOUS, Action.LOCK, Action.SCREENSHOT, Action.TORCH, Action.SILENT,
            Action.ONE_HAND, Action.ROTATION, Action.MEDIA), Offered.homeActions(rom))
        assertEquals(HomeSwipes.CHOICES, Offered.homeActions(rom))
        Action.entries.forEach { assertTrue(it.id, Offered.action(rom, it)) }
        assertEquals(listOf("wifi", "data", "bt", "flight", "torch", "rotate", "location", "record"), Offered.statusToggles(rom))
        assertEquals(listOf("Split view", "Pop-up", "Screenshot", "App info", "Pin"), Offered.cardActions(rom))
        listOf("wifi", "bluetooth", "data", "silent", "flight", "vpn", "5g", "4g", "volte", "wfc").forEach { assertTrue(it, Offered.switch(rom, it)) }
        assertEquals(Offered.Swipes.SYSTEM, Offered.swipes(rom)); assertFalse(Offered.servicePrompt(rom))
    }

    @Test fun theRomKeepsEveryComponent() {
        val all = Offered.components(rom)
        assertEquals(7, all.size)
        assertTrue(all.values.all { it })
    }

    // ----- an ordinary phone, nothing granted -----

    @Test fun anOrdinaryPhoneListsOnlyThePagesItCanUse() {
        assertEquals(listOf("gestures", "apps", "events", "open", "wallpapers", "system", "backup"), Offered.sections(phone))
        assertTrue(Offered.section(phone, "priority")); assertTrue(Offered.section(phone, "dismissed")); assertTrue(Offered.section(phone, "sections"))
        assertFalse(Offered.section(phone, "emergency"))
        assertTrue(Offered.section(phone, "feeds")); assertTrue(Offered.section(phone, "hidden"))
    }

    @Test fun anOrdinaryPhonesPagesKeepOnlyWhatWorksThere() {
        assertEquals(setOf("Gestures", "Home screen views", "Taps and pinches on the home screen", "Swipes on a Home view"),
            Offered.categories(phone, "gestures"))
        assertEquals(setOf("Appearance", "App grid", "Row of applications", "Search"), Offered.categories(phone, "apps"))
        assertEquals(setOf("Events view", "Notifications", "Today"), Offered.categories(phone, "events"))
        assertEquals(setOf("Notifications shown as feeds"), Offered.categories(phone, "feeds"))
        assertEquals(setOf("System"), Offered.categories(phone, "system"))
        assertEquals(setOf("Backup and restore"), Offered.categories(phone, "backup"))
        for (gone in listOf("desktop", "status", "singlehand", "sidesense", "lock", "emergency", "sharing", "toolbar"))
            assertEquals(gone, emptySet<String>(), Offered.categories(phone, gone))
    }

    @Test fun anOrdinaryPhoneHasNoFlightSwitchNoSystemStoreSwitchAndNoFeedsLink() {
        assertEquals(listOf("quick_internet", "quick_mobile", "quick_brightness"), Offered.quickRows(phone, shareNetwork = false))
        assertEquals("the switch may be left on in a restored setup", listOf("quick_internet", "quick_mobile", "quick_brightness"),
            Offered.quickRows(phone, shareNetwork = true))
        // Only the launcher obeys these: it keeps them itself where Android's store is closed to it.
        assertEquals(Extras.OWN, Offered.extras(phone).toSet())
        assertFalse(Offered.row(phone, "feeds_app"))
    }

    @Test fun anOrdinaryPhonesSystemPageLeadsToEverythingTheUserCanAllow() {
        assertEquals(listOf(Offered.GRANT_SWIPES, Offered.GRANT_NOTIFICATIONS, Offered.GRANT_SYSTEM_SETTINGS, Offered.GRANT_SILENCE,
            Offered.GRANT_USAGE), Offered.grants(phone, usageAccess = false).map { it.id })
        assertEquals(listOf(Offered.GRANT_CALENDAR, Offered.GRANT_CONTACTS), Offered.grants(phone, usageAccess = true, calendar = false, contacts = false)
            .map { it.id }.filter { it == Offered.GRANT_CALENDAR || it == Offered.GRANT_CONTACTS })
        // Each goes once it is allowed.
        val allowed = Capabilities.of(Can.SYSTEM_SETTINGS, Can.SILENCE)
        assertEquals(listOf(Offered.GRANT_SWIPES, Offered.GRANT_NOTIFICATIONS), Offered.grants(allowed, usageAccess = true).map { it.id })
    }

    @Test fun anOrdinaryPhoneOffersTorchAndPlayPauseAndRunsNothingElse() {
        assertEquals(listOf(Action.TORCH, Action.MEDIA), Offered.homeActions(phone))
        // A choice kept from the ROM (a restored setup) is nothing there; places and applications stay.
        assertNull(Offered.target(phone, HomeTarget.Act(Action.LOCK)))
        assertNull(Offered.target(phone, HomeTarget.Act(Action.STATUS)))
        assertEquals(HomeTarget.Act(Action.TORCH), Offered.target(phone, HomeTarget.Act(Action.TORCH)))
        assertEquals(HomeTarget.Search, Offered.target(phone, HomeTarget.Search))
        assertNull(Offered.target(phone, null))
    }

    @Test fun whatTheUserAllowsAddsItsActions() {
        assertEquals(listOf(Action.TORCH, Action.SILENT, Action.MEDIA), Offered.homeActions(Capabilities.of(Can.SILENCE)))
        assertEquals(listOf(Action.TORCH, Action.ROTATION, Action.MEDIA), Offered.homeActions(Capabilities.of(Can.SYSTEM_SETTINGS)))
    }

    @Test fun anOrdinaryPhonesStatusMenuTaskListAndSwitchWidget() {
        assertEquals(listOf("torch"), Offered.statusToggles(phone))
        assertEquals(listOf("torch", "rotate"), Offered.statusToggles(Capabilities.of(Can.SYSTEM_SETTINGS)))
        assertEquals(emptyList<String>(), Offered.cardActions(phone))
        assertEquals(listOf("vpn"), listOf("wifi", "bluetooth", "data", "silent", "flight", "vpn", "5g", "4g", "volte", "wfc").filter { Offered.switch(phone, it) })
        assertTrue(Offered.switch(Capabilities.of(Can.SILENCE), "silent"))
        assertEquals(Offered.Swipes.NONE, Offered.swipes(phone)); assertTrue(Offered.servicePrompt(phone))
    }

    @Test fun anOrdinaryPhoneSwitchesOffTheComponentsItCannotBack() {
        val p = "com.bompotis.etesian.launcher."
        assertEquals(mapOf(p + "BelleWifiSwitchWidget" to false, p + "BelleTogglesWidget" to false, p + "BelleFeedsWidget" to false,
            p + "BelleRssWidget" to false, p + "SingleHandActivity" to false, p + "EmergencyCardActivity" to false,
            p + "standby.StandbyDream" to false), Offered.components(phone))
        // The feeds widgets come back with the Feeds application.
        val feeds = Offered.components(Capabilities.of(Can.FEEDS_APP))
        assertTrue(feeds.getValue(p + "BelleFeedsWidget")); assertTrue(feeds.getValue(p + "BelleRssWidget"))
        assertFalse(feeds.getValue(p + "BelleTogglesWidget"))
    }

    // ----- the same phone with the accessibility service on -----

    @Test fun theAccessibilityServiceSwipesApplicationsAwayAndChangesNothingElse() {
        assertEquals(Offered.Swipes.SERVICE, Offered.swipes(service)); assertFalse(Offered.servicePrompt(service))
        assertEquals(Offered.sections(phone), Offered.sections(service))
        Offered.MAIN.forEach { assertEquals(it, Offered.categories(phone, it), Offered.categories(service, it)) }
        assertEquals(Offered.homeActions(phone), Offered.homeActions(service))
        assertEquals(Offered.statusToggles(phone), Offered.statusToggles(service))
        assertEquals(Offered.cardActions(phone), Offered.cardActions(service))
        assertEquals(Offered.components(phone), Offered.components(service))
        assertEquals(Offered.extras(phone), Offered.extras(service))
        // Its row stays on the System page: it is how the service is switched off again.
        assertEquals(Offered.grants(phone, false).map { it.id }, Offered.grants(service, false).map { it.id })
    }

    // ----- the pieces between: one capability each -----

    @Test fun aSwitchKeptInTheSystemStoreNeedsThatStoreAndWhatItDrives() {
        assertFalse(Offered.extra(Capabilities.of(Can.PRIVATE_SPACE), Extras.PRIVATE))
        assertFalse(Offered.extra(Capabilities.of(Can.ETESIAN_SETTINGS), Extras.PRIVATE))
        assertTrue(Offered.extra(Capabilities.of(Can.ETESIAN_SETTINGS, Can.PRIVATE_SPACE), Extras.PRIVATE))
        assertTrue(Offered.extra(Capabilities.of(Can.ETESIAN_SETTINGS), Extras.ACTIONS))
        assertFalse(Offered.extra(Capabilities.of(Can.ETESIAN_SETTINGS, Can.SYSTEM_GESTURES), Extras.MODES))
        assertFalse(Offered.extra(Capabilities.of(Can.ETESIAN_SETTINGS), Extras.SHARE))
    }

    @Test fun thePagesOfTheEditorFollowTheSystemGestures() {
        assertEquals(DeckEditor.parts(rom = true), DeckEditor.parts(rom.can(Can.SYSTEM_GESTURES)))
        assertEquals(DeckEditor.parts(rom = false), DeckEditor.parts(phone.can(Can.SYSTEM_GESTURES)))
        assertTrue(DeckEditor.parts(phone.can(Can.SYSTEM_GESTURES)).serviceRow)
    }
}
