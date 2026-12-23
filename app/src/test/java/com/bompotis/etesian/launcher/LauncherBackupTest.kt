package com.bompotis.etesian.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup and restore's file ([LauncherBackup]) against a fake launcher: no Android, only streams. */
class LauncherBackupTest {
    private val default = "com.bompotis.etesian.launcher_preferences"
    private val clock = "com.example.clock/com.example.clock.Widget"
    private val own = "com.bompotis.etesian.launcher/com.bompotis.etesian.launcher.BelleShortcutsWidget"

    /** A launcher of either edition. [mayBind]: the providers Android lets it add without asking. */
    private class Fake(
        override val edition: String,
        val prefs: MutableMap<String, Map<String, Any>> = mutableMapOf(),
        val secure: MutableMap<String, String> = mutableMapOf(),
        val providers: Map<Int, String> = emptyMap(),
        val files: MutableMap<String, ByteArray> = mutableMapOf(),
        val mayBind: (String) -> Boolean = { true },
    ) : LauncherBackup.Source, LauncherBackup.Target {
        override val appVersion = if (edition == LauncherBackup.EDITION_ROM) "rom" else "1.2.3"
        override val canWriteSecure = edition == LauncherBackup.EDITION_ROM
        val calls = mutableListOf<String>()
        val bound = mutableMapOf<Int, String>()
        private var nextId = 100
        private val staged = mutableMapOf<String, ByteArrayOutputStream>()

        override fun prefsFiles() = prefs.keys.toList()
        override fun prefs(name: String): Map<String, Any?> = prefs.getValue(name)
        override fun secure(): Map<String, String> = secure
        override fun widgetProvider(id: Int) = providers[id]
        override fun files() = files.keys.toList()
        override fun open(path: String): InputStream = ByteArrayInputStream(files.getValue(path))

        override fun writePrefs(name: String, values: Map<String, Any>) { calls += "prefs:$name"; prefs[name] = values }
        override fun writeSecure(values: Map<String, String>) { calls += "secure"; secure.clear(); secure.putAll(values) }
        override fun clearWidgets() { calls += "clearWidgets"; bound.clear() }
        override fun bindWidget(widget: LauncherBackup.Widget): LauncherBackup.Bound {
            val id = nextId++
            val ok = mayBind(widget.provider)
            if (ok) bound[id] = widget.provider
            return LauncherBackup.Bound(id, ok)
        }
        override fun stageFile(path: String): OutputStream = ByteArrayOutputStream().also { staged[path] = it }
        override fun commitFiles(ok: Boolean) {
            calls += "files:$ok"
            if (ok) { files.clear(); staged.forEach { (k, v) -> files[k] = v.toByteArray() } }
            staged.clear()
        }
    }

    private fun setup(edition: String) = Fake(
        edition,
        prefs = mutableMapOf(
            default to mapOf(
                "grid_columns" to "5", "icon_pack" to "org.example.pack", "search_enabled" to true, "breeze_height" to 120,
                "gesture_deck" to "{\"cards\":[]}", "hidden_feeds" to setOf("b", "a"), "last" to 1234567890123L, "ratio" to 0.1f,
                "breeze_widgets" to "7", "a_setting_of_a_later_version" to "kept",
            ),
            "apps" to mapOf(
                "order" to "com.a/com.a.Main\nfolder:f1\ncom.gone/com.gone.Main",
                "folders" to "{\"f1\":{\"name\":\"Games\",\"apps\":[\"com.b/com.b.Main\",\"com.gone/com.gone.Two\"]}}",
            ),
            "widgets" to mapOf("widget_items" to "5:4:2,6:2:2", "widget_items_1" to "9:4:3"),
            "belle_shortcuts" to mapOf("w6_0" to "com.a/com.a.Main", "w6_2" to "com.b/com.b.Main", "w77_0" to "com.old/com.old.Gone"),
            "belle_classic" to mapOf("notes" to "[]", "sw5" to "wifi"),
            "a_file_of_a_later_version" to mapOf("x" to 1),
            "running" to mapOf("list" to "com.a"),
            "n9_defaults" to mapOf("tones" to true),
        ),
        secure = mutableMapOf(
            "etesian_toolbar_style" to "1", "etesian_standby" to "{}", "etesian_weather_now" to "12", "etesian_emergency_name" to "A Person",
            "etesian_emergency_show" to "name", "lock_screen_owner_info" to "not ours",
        ),
        providers = mapOf(5 to clock, 6 to own, 7 to clock, 9 to "com.gone/com.gone.Widget"),
        files = mutableMapOf("backgrounds/dark.png" to byteArrayOf(1, 2, 3), "standby/a.png" to ByteArray(70000) { it.toByte() }),
    )

    private fun backup(of: LauncherBackup.Source) = ByteArrayOutputStream().also { LauncherBackup.write(of, it, now = 1_800_000_000_000L) }.toByteArray()

    private fun entries(zip: ByteArray): Map<String, ByteArray> = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.associate { it.name to z.readBytes() }
    }

    private fun zip(entries: Map<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun theFileHoldsAManifestAndEveryPartOfTheSetup() {
        val e = entries(backup(setup(LauncherBackup.EDITION_STANDALONE)))
        val m = JSONObject(String(e.getValue("manifest.json")))
        assertEquals(LauncherBackup.FORMAT, m.getInt("format"))
        assertEquals("1.2.3", m.getString("appVersion"))
        assertEquals("standalone", m.getString("edition"))
        assertEquals(1_800_000_000_000L, m.getLong("created"))
        assertEquals(
            setOf("manifest.json", "secure.json", "widgets.json", "prefs/$default.json", "prefs/apps.json", "prefs/widgets.json",
                "prefs/belle_shortcuts.json", "prefs/belle_classic.json", "prefs/a_file_of_a_later_version.json",
                "files/backgrounds/dark.png", "files/standby/a.png"),
            e.keys)
    }

    @Test
    fun whatIsThisPhonesStateOrPrivateStaysOut() {
        val e = entries(backup(setup(LauncherBackup.EDITION_ROM)))
        assertFalse("prefs/running.json" in e)
        assertFalse("prefs/n9_defaults.json" in e)
        val secure = JSONObject(String(e.getValue("secure.json")))
        assertEquals(setOf("etesian_toolbar_style", "etesian_standby"), secure.keys().asSequence().toSet())
        assertFalse(e.values.any { "A Person" in String(it) })
    }

    /** Applications → Notification badges is one of the default file's settings: saved and brought back with the rest. */
    @Test
    fun notificationBadgesAreInTheBackup() {
        val from = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf(Prefs.NOTE_BADGES to Badges.NUMBER)))
        val saved = JSONObject(String(entries(backup(from)).getValue("prefs/$default.json")))
        assertTrue(Prefs.NOTE_BADGES in saved.toString())
        for (edition in listOf(LauncherBackup.EDITION_STANDALONE, LauncherBackup.EDITION_ROM)) {
            val to = Fake(edition, prefs = mutableMapOf(default to mapOf(Prefs.NOTE_BADGES to Badges.DOT)))
            LauncherBackup.restore(ByteArrayInputStream(backup(from)), to)
            assertEquals(Badges.NUMBER, to.prefs.getValue(default)[Prefs.NOTE_BADGES])
        }
        // never chosen: not in the file, and a restore leaves the phone at Off
        val fresh = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf("grid_columns" to "4")))
        val to = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf(Prefs.NOTE_BADGES to Badges.DOT)))
        LauncherBackup.restore(ByteArrayInputStream(backup(fresh)), to)
        assertNull(to.prefs.getValue(default)[Prefs.NOTE_BADGES])
    }

    /** Applications → Shortcuts on long press, a switch of the default file: saved and brought back as a switch. */
    @Test
    fun shortcutsOnLongPressIsInTheBackup() {
        val from = Fake(LauncherBackup.EDITION_ROM, prefs = mutableMapOf(default to mapOf(Prefs.APP_MENUS to true)))
        for (edition in listOf(LauncherBackup.EDITION_STANDALONE, LauncherBackup.EDITION_ROM)) {
            val to = Fake(edition, prefs = mutableMapOf(default to mapOf(Prefs.APP_MENUS to false)))
            LauncherBackup.restore(ByteArrayInputStream(backup(from)), to)
            assertEquals(true, to.prefs.getValue(default)[Prefs.APP_MENUS])
        }
        val off = Fake(LauncherBackup.EDITION_ROM, prefs = mutableMapOf(default to mapOf(Prefs.APP_MENUS to false)))
        val to = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf(Prefs.APP_MENUS to true)))
        LauncherBackup.restore(ByteArrayInputStream(backup(off)), to)
        assertEquals(false, to.prefs.getValue(default)[Prefs.APP_MENUS])
    }

    @Test
    fun aRestoreBringsBackEveryValueWithItsType() {
        val from = setup(LauncherBackup.EDITION_STANDALONE)
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(from)), to)
        val d = to.prefs.getValue(default)
        assertEquals("5", d["grid_columns"])
        assertEquals(true, d["search_enabled"])
        assertEquals(120, d["breeze_height"])
        assertEquals(setOf("a", "b"), d["hidden_feeds"])
        assertEquals(1234567890123L, d["last"])
        assertEquals(0.1f, d["ratio"])
        assertEquals(from.prefs.getValue("apps"), to.prefs.getValue("apps"))
        assertEquals(listOf<Byte>(1, 2, 3), to.files.getValue("backgrounds/dark.png").toList())
        assertTrue(from.files.getValue("standby/a.png").contentEquals(to.files.getValue("standby/a.png")))
        assertEquals(1, result.summary.folders)
        assertEquals(2, result.summary.apps)
        assertEquals(4, result.summary.widgets)
        assertEquals(2, result.summary.pictures)
    }

    @Test
    fun unknownKeysAndFilesAreKept() {
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_STANDALONE))), to)
        assertEquals("kept", to.prefs.getValue(default)["a_setting_of_a_later_version"])
        assertEquals(mapOf("x" to 1), to.prefs.getValue("a_file_of_a_later_version"))
    }

    @Test
    fun applicationsThatAreNotInstalledStayInTheData() {
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_STANDALONE))), to)
        assertTrue("com.gone/com.gone.Main" in (to.prefs.getValue("apps")["order"] as String).split('\n'))
        assertTrue("com.gone/com.gone.Two" in to.prefs.getValue("apps")["folders"] as String)
    }

    @Test
    fun aRestoreReplacesTheCurrentSetup() {
        val to = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(
            default to mapOf("only_here" to true), "switcher" to mapOf("span" to 3), "running" to mapOf("list" to "com.z")),
            files = mutableMapOf("backgrounds/light.png" to byteArrayOf(9)))
        LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_STANDALONE))), to)
        assertNull(to.prefs.getValue(default)["only_here"])
        assertEquals(emptyMap<String, Any>(), to.prefs.getValue("switcher"))
        // This phone's own state is not the backup's to touch.
        assertEquals(mapOf("list" to "com.z"), to.prefs.getValue("running"))
        assertFalse("backgrounds/light.png" in to.files)
        assertTrue("clearWidgets" in to.calls)
    }

    @Test
    fun aNewerFormatIsRefusedAndNothingChanges() {
        val e = entries(backup(setup(LauncherBackup.EDITION_STANDALONE))).toMutableMap()
        e["manifest.json"] = JSONObject(String(e.getValue("manifest.json"))).put("format", LauncherBackup.FORMAT + 1).put("appVersion", "9.0.0").toString().toByteArray()
        val to = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf("mine" to 1)), files = mutableMapOf("backgrounds/light.png" to byteArrayOf(9)))
        try {
            LauncherBackup.restore(ByteArrayInputStream(zip(e)), to); fail("restored a newer format")
        } catch (x: LauncherBackup.BackupException) {
            assertTrue(x.message!!.contains("newer")); assertTrue(x.message!!.contains("9.0.0"))
        }
        assertEquals(mapOf("mine" to 1), to.prefs.getValue(default))
        assertEquals(listOf("files:false"), to.calls)
        assertTrue("backgrounds/light.png" in to.files)
        try { LauncherBackup.inspect(ByteArrayInputStream(zip(e))); fail("read a newer format") } catch (_: LauncherBackup.BackupException) {}
    }

    @Test
    fun theCurrentFormatIsRead() {
        val s = LauncherBackup.inspect(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_ROM))))
        assertEquals(LauncherBackup.FORMAT, s.format)
        assertEquals("rom", s.edition)
        assertEquals(2, s.secure)
    }

    @Test
    fun whatIsNotABackupIsRefused() {
        val good = entries(backup(setup(LauncherBackup.EDITION_STANDALONE)))
        val bad = listOf(
            "not a zip at all".toByteArray(),
            ByteArray(0),
            zip(good - "manifest.json"),
            zip(good + ("manifest.json" to "{\"format\":1,\"app\":\"something-else\"}".toByteArray())),
            zip(good + ("manifest.json" to "{\"app\":\"etesian-launcher\"}".toByteArray())),
            zip(good + ("manifest.json" to "{{{".toByteArray())),
            zip(good + ("prefs/apps.json" to "[1,2".toByteArray())),
        )
        bad.forEachIndexed { i, b ->
            val to = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf("mine" to 1)))
            try { LauncherBackup.restore(ByteArrayInputStream(b), to); fail("restored bad file $i") } catch (_: LauncherBackup.BackupException) {}
            assertEquals(mapOf("mine" to 1), to.prefs.getValue(default))
            assertFalse("clearWidgets" in to.calls)
        }
    }

    @Test
    fun entriesThatWouldLeaveTheLaunchersFoldersAreIgnored() {
        val good = entries(backup(setup(LauncherBackup.EDITION_STANDALONE)))
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(zip(good + mapOf(
            "files/../shared_prefs/evil.xml" to byteArrayOf(1), "files/backgrounds/../../x" to byteArrayOf(1), "files/other/a.png" to byteArrayOf(1),
            "files/backgrounds/sub/a.png" to byteArrayOf(1), "prefs/../evil.json" to "{}".toByteArray(), "prefs/running.json" to "{}".toByteArray(),
            "something/of/a/later/version.bin" to byteArrayOf(1)))), to)
        assertEquals(setOf("backgrounds/dark.png", "standby/a.png"), to.files.keys)
        assertFalse(to.prefs.keys.any { "evil" in it || it == "running" })
    }

    @Test
    fun aRomBackupRestoresInTheStandaloneEdition() {
        val rom = setup(LauncherBackup.EDITION_ROM)
        rom.prefs[default] = rom.prefs.getValue(default) + mapOf("side_sense" to true, "sidebar_tap" to "menu")
        rom.prefs["dock"] = mapOf("pinned" to "com.a/com.a.Main")
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(rom)), to)
        // The secure settings are skipped without a word; the ROM-only preferences are kept as they are.
        assertFalse(result.secureWritten)
        assertFalse("secure" in to.calls)
        assertTrue(to.secure.isEmpty())
        assertEquals(true, to.prefs.getValue(default)["side_sense"])
        assertEquals(mapOf("pinned" to "com.a/com.a.Main"), to.prefs.getValue("dock"))
        assertEquals("5", to.prefs.getValue(default)["grid_columns"])
    }

    @Test
    fun aStandaloneBackupRestoresInTheRomAndLeavesItsSecureSettingsAlone() {
        val alone = setup(LauncherBackup.EDITION_STANDALONE).apply { secure.clear() }
        val to = Fake(LauncherBackup.EDITION_ROM, secure = mutableMapOf("etesian_toolbar_style" to "0"))
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(alone)), to)
        assertFalse(result.secureWritten)
        assertEquals(mapOf("etesian_toolbar_style" to "0"), to.secure)
        assertEquals("5", to.prefs.getValue(default)["grid_columns"])
    }

    @Test
    fun aRomBackupRestoresItsSecureSettingsInTheRom() {
        val to = Fake(LauncherBackup.EDITION_ROM, secure = mutableMapOf("etesian_toolbar_style" to "0"))
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_ROM))), to)
        assertTrue(result.secureWritten)
        assertEquals(mapOf("etesian_toolbar_style" to "1", "etesian_standby" to "{}"), to.secure)
    }

    @Test
    fun widgetsAreSavedByProviderAndComeBackUnderNewIds() {
        val e = entries(backup(setup(LauncherBackup.EDITION_STANDALONE)))
        val w = JSONObject(String(e.getValue("widgets.json")))
        assertEquals(clock, w.getJSONObject("5").getString("provider"))
        assertEquals("page", w.getJSONObject("6").getString("host"))
        assertEquals("breeze", w.getJSONObject("7").getString("host"))

        val to = Fake(LauncherBackup.EDITION_ROM)
        val result = LauncherBackup.restore(ByteArrayInputStream(zip(e)), to)
        // Ids 5, 6, 7, 9 became 100..103, each in its place with its size.
        assertEquals("100:4:2,101:2:2", to.prefs.getValue("widgets")["widget_items"])
        assertEquals("103:4:3", to.prefs.getValue("widgets")["widget_items_1"])
        assertEquals("102", to.prefs.getValue(default)["breeze_widgets"])
        assertEquals(mapOf(100 to clock, 101 to own, 102 to clock, 103 to "com.gone/com.gone.Widget"), to.bound)
        assertFalse(to.prefs.getValue("widgets").keys.any { it.startsWith(LauncherBackup.WIDGET_PENDING) })
        assertEquals(4, result.widgetsReady)
        assertEquals(0, result.widgetsWaiting)
        // The launcher's own widgets keep their setup under the new id; one of a widget long gone is dropped.
        assertEquals(mapOf("w101_0" to "com.a/com.a.Main", "w101_2" to "com.b/com.b.Main"), to.prefs.getValue("belle_shortcuts"))
        assertEquals(mapOf("notes" to "[]", "sw100" to "wifi"), to.prefs.getValue("belle_classic"))
    }

    @Test
    fun aWidgetAndroidDoesNotAllowKeepsItsPlaceAsAPlaceholder() {
        val to = Fake(LauncherBackup.EDITION_STANDALONE, mayBind = { it == own })
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_STANDALONE))), to)
        val widgets = to.prefs.getValue("widgets")
        assertEquals("100:4:2,101:2:2", widgets["widget_items"])
        assertEquals(clock, widgets["${LauncherBackup.WIDGET_PENDING}100"])
        assertNull(widgets["${LauncherBackup.WIDGET_PENDING}101"])
        assertEquals("com.gone/com.gone.Widget", widgets["${LauncherBackup.WIDGET_PENDING}103"])
        // Breeze's menu has no placeholders: a widget it can't have back is left out.
        assertEquals("", to.prefs.getValue(default)["breeze_widgets"])
        assertEquals(1, result.widgetsReady)
        assertEquals(2, result.widgetsWaiting)
    }

    @Test
    fun aPlaceholderIsSavedAgainWithItsProvider() {
        val first = Fake(LauncherBackup.EDITION_STANDALONE, mayBind = { false })
        LauncherBackup.restore(ByteArrayInputStream(backup(setup(LauncherBackup.EDITION_STANDALONE))), first)
        // Saved again before the user allowed anything: no widget has a provider Android knows of.
        val second = Fake(LauncherBackup.EDITION_ROM)
        LauncherBackup.restore(ByteArrayInputStream(backup(first)), second)
        assertEquals(setOf(clock, own, "com.gone/com.gone.Widget"), second.bound.values.toSet())
        assertEquals(3, second.bound.size)
    }

    @Test
    fun preferenceValuesKeepTheirTypes() {
        val values = mapOf<String, Any>("s" to "text\nwith \"quotes\"", "b" to false, "i" to -3, "l" to Long.MAX_VALUE, "f" to 1.5f, "ss" to setOf("x"))
        val json = JSONObject(LauncherBackup.encodePrefs(values).toString())
        json.put("later", JSONObject().put("t", "a-type-of-a-later-version").put("v", 1))
        assertEquals(values, LauncherBackup.decodePrefs(json))
    }

    /** The choices about single applications live in the launcher's preferences: they come back as they were saved. */
    private fun appChoices(extra: Map<String, Any>): Pair<Map<String, Any>, Map<String, Any>> {
        val from = setup(LauncherBackup.EDITION_STANDALONE)
        from.prefs["apps"] = from.prefs.getValue("apps") + extra
        val to = Fake(LauncherBackup.EDITION_ROM, prefs = mutableMapOf("apps" to mapOf("hidden" to "com.other/com.other.Main")))
        LauncherBackup.restore(ByteArrayInputStream(backup(from)), to)
        return from.prefs.getValue("apps") to to.prefs.getValue("apps")
    }

    @Test
    fun customNamesAndIconsComeBack() {
        var custom = AppTweaks.withName(emptyMap(), "com.a/com.a.Main", "Web \"browser\"", "Chrome")
        custom = AppTweaks.withIcon(custom, "com.a/com.a.Main", AppTweaks.packIcon("org.example.pack", "ic_browser"))
        // a picture is kept whole, in the preferences themselves
        val picture = java.util.Base64.getEncoder().encodeToString(ByteArray(20000) { (it * 7).toByte() })
        custom = AppTweaks.withIcon(custom, "com.b/com.b.Main", AppTweaks.imageIcon(picture))
        val (saved, restored) = appChoices(mapOf("custom" to AppTweaks.storeCustom(custom)))
        assertEquals(saved, restored)
        val back = AppTweaks.parseCustom(restored["custom"] as String)
        assertEquals(custom, back)
        assertEquals("Web \"browser\"", AppTweaks.label(back, "com.a/com.a.Main", "Chrome"))
        assertEquals(picture, AppTweaks.imageOf(AppTweaks.icon(back, "com.b/com.b.Main")))
    }

    @Test
    fun hiddenApplicationsComeBack() {
        val hidden = AppTweaks.joinSet(setOf("com.a/com.a.Main", "com.b/com.b.Main"))
        val (saved, restored) = appChoices(mapOf("hidden" to hidden))
        assertEquals(saved, restored)
        assertEquals(setOf("com.a/com.a.Main", "com.b/com.b.Main"), AppTweaks.parseSet(restored["hidden"] as String))
    }

    // ---------------------------------------------------------------- Home views

    private val pane0 = """{"label":"of a later version","items":[
        {"id":"1","type":"app","col":0,"row":0,"app":"com.a/com.a.Main","up":"torch","down":"view:home#1"},
        {"id":"2","type":"folder","col":1,"row":0,"name":"Games","apps":["com.b/com.b.Main","com.gone/com.gone.Main"],"up":"search"},
        {"id":"3","type":"widget","col":0,"row":1,"cols":4,"rows":2,"widget":21},
        {"id":"4","type":"widget","col":0,"row":3,"cols":2,"rows":2,"widget":22,"tint":"kept"},
        {"id":"5","type":"widget","col":2,"row":3,"cols":2,"rows":2,"widget":23,"pending":"com.wait/com.wait.Widget"},
        {"id":"6","type":"widget","col":0,"row":5,"widget":24},
        {"id":"7","type":"app","col":3,"row":0,"app":"com.gone/com.gone.Main"},
        {"id":"8","type":"sticker","col":2,"row":0,"art":"x"}]}"""
    private val pane1 = """{"items":[{"id":"1","type":"app","col":2,"row":2,"app":"com.c/com.c.Main"}]}"""
    private val ask = "com.ask/com.ask.Widget"

    /** Two Home views: applications with swipes, a folder, widgets (one still waiting, one whose provider is gone). */
    private fun withPanes(edition: String) = Fake(edition, prefs = mutableMapOf(
        default to mapOf("gesture_deck" to "home#0,events,apps,tasks,home#1;|close;;;", "home_pane_swipes" to "up=search,down=torch"),
        HomePane.PREFS to mapOf(HomePane.key(0) to pane0, HomePane.key(1) to pane1, "a_key_of_a_later_version" to "kept"),
        "widgets" to mapOf("widget_items" to "5:4:2"),
    ), providers = mapOf(5 to clock, 21 to clock, 22 to ask))

    @Test
    fun theSmartspacerViewIsInTheBackupWithGlanceBesideIt() {
        val deck = "glance,smartspacer,events,apps,tasks;|close;|;|;|"
        val from = Fake(LauncherBackup.EDITION_STANDALONE, prefs = mutableMapOf(default to mapOf("gesture_deck" to deck)))
        val to = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(backup(from)), to)
        val restored = to.prefs.getValue(default)["gesture_deck"] as String
        assertEquals(deck, restored)
        val d = GestureDeck.parse(restored)
        // the backup carries the string as stored; read, Smartspacer is the first view and Glance is beside it
        assertEquals(listOf(GestureDeck.Type.SMARTSPACER, GestureDeck.Type.GLANCE), d.cards.take(2).map { it.type })
        // on a phone without Smartspacer the view is not shown, and the restored deck still has it
        assertFalse(Smartspacer.only(d, here = false).placed(GestureDeck.Type.SMARTSPACER))
        assertTrue(d.placed(GestureDeck.Type.SMARTSPACER))
    }

    @Test
    fun homeViewsAreInTheBackupWithTheirWidgets() {
        val e = entries(backup(withPanes(LauncherBackup.EDITION_STANDALONE)))
        assertTrue("prefs/${HomePane.PREFS}.json" in e)
        val w = JSONObject(String(e.getValue("widgets.json")))
        // 24's provider is gone and it never waited: nothing to bring back
        assertEquals(setOf("5", "21", "22", "23"), w.keys().asSequence().toSet())
        assertEquals(ask, w.getJSONObject("22").getString("provider")); assertEquals("page", w.getJSONObject("22").getString("host"))
        assertEquals("com.wait/com.wait.Widget", w.getJSONObject("23").getString("provider"))
        assertEquals(4, LauncherBackup.inspect(ByteArrayInputStream(backup(withPanes(LauncherBackup.EDITION_ROM)))).widgets)
    }

    @Test
    fun aRestoreBringsHomeViewsBackWithWidgetsBoundOrLeftAsCards() {
        val to = Fake(LauncherBackup.EDITION_STANDALONE, mayBind = { it == clock })
        val result = LauncherBackup.restore(ByteArrayInputStream(backup(withPanes(LauncherBackup.EDITION_STANDALONE))), to)
        val d = to.prefs.getValue(default)
        assertEquals("home#0,events,apps,tasks,home#1;|close;;;", d["gesture_deck"])
        assertEquals("up=search,down=torch", d["home_pane_swipes"])
        val stored = to.prefs.getValue(HomePane.PREFS)
        assertEquals("kept", stored["a_key_of_a_later_version"])
        assertEquals(HomePane.parse(pane1), HomePane.parse(stored[HomePane.key(1)] as String))

        val p = HomePane.parse(stored[HomePane.key(0)] as String)
        val was = HomePane.parse(pane0)
        // applications (one not installed), the folder, their swipes and what a later version added: as they were
        for (id in listOf("1", "2", "7", "8")) assertEquals(was.item(id)!!.copy(raw = ""), p.item(id)!!.copy(raw = ""))
        assertEquals(HomeTarget.View(GestureDeck.Card(GestureDeck.Type.HOME, 1)), p.item("1")!!.down)
        assertEquals("x", JSONObject(p.item("8")!!.raw).getString("art"))
        assertEquals("of a later version", JSONObject(stored[HomePane.key(0)] as String).getString("label"))
        // every widget has a new id and its place and size; the old ids are nowhere
        val ids = to.bound.entries.associate { it.value to it.key }
        val w3 = p.item("3")!!
        assertEquals(clock, to.bound[w3.widget]); assertNull(w3.pending)
        assertEquals(listOf(0, 1, 4, 2), listOf(w3.col, w3.row, w3.cols, w3.rows))
        // Android did not let this one be added without asking: a card to tap, its provider noted on the item
        val w4 = p.item("4")!!
        assertEquals(ask, w4.pending); assertTrue(w4.widget >= 100); assertFalse(w4.widget in to.bound)
        assertEquals("kept", JSONObject(w4.raw).getString("tint"))
        // one that was already waiting when the backup was made still waits
        val w5 = p.item("5")!!
        assertEquals("com.wait/com.wait.Widget", w5.pending); assertTrue(w5.widget >= 100)
        assertEquals(listOf(2, 3, 2, 2), listOf(w5.col, w5.row, w5.cols, w5.rows))
        // the one with nothing to bring back is gone
        assertNull(p.item("6"))
        assertEquals(4, listOf(w3.widget, w4.widget, w5.widget, (to.prefs.getValue("widgets")["widget_items"] as String).substringBefore(':').toInt()).toSet().size)
        assertTrue(ids.isNotEmpty())
        assertEquals(2, result.widgetsReady); assertEquals(2, result.widgetsWaiting)
    }

    @Test
    fun aRestoredHomeViewBacksUpTheSameAgain() {
        val first = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(backup(withPanes(LauncherBackup.EDITION_STANDALONE))), first)
        // the restored launcher, as a source: its widgets by their new ids
        val again = Fake(LauncherBackup.EDITION_STANDALONE, prefs = first.prefs, providers = first.bound)
        val second = Fake(LauncherBackup.EDITION_STANDALONE)
        LauncherBackup.restore(ByteArrayInputStream(backup(again)), second)
        fun shape(f: Fake) = HomePane.parse(f.prefs.getValue(HomePane.PREFS)[HomePane.key(0)] as String).items.map { it.copy(raw = "", widget = if (it.widget >= 0) 0 else -1) }
        assertEquals(shape(first), shape(second))
        assertEquals(7, shape(second).size)
    }
}
