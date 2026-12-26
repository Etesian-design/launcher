package com.bompotis.etesian.launcher

import android.view.KeyEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The AI workspace in the desktop menu, on a display of its own, with real drags of the mouse. Messaging and the system's workspaces are stand-ins
 * ([FakeMessaging], [FakeDesks]).
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.AiDesktopDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class AiDesktopDeviceTest : AiDesktopKit() {
    @After fun over() = leave()

    private fun ready(windows: Boolean = true, size: String = "1920x1080/160") { fakes(windows); desktop(size); menu() }
    private fun open() { click(card); until("the page is open") { panel.isShown } }
    private fun window(name: String): View = main { views(windowsPane).first { it.isShown && (it as? android.widget.TextView)?.text?.toString() == name } }.let { it.parent as View }
    private val windowsPane get() = home!!.field<SwitcherPage>("switcher")
    /** The windows that are seen in the middle. */
    private fun windows() = main { views(windowsPane).filter { it.isShown }.mapNotNull { (it as? android.widget.TextView)?.text?.toString() }.filter { it in setOf("Contacts", "Chrome", "Clock") } }
    /** One of the applications in the pane at the end. */
    private fun app(name: String): View = main { views(root).filter { it.isShown && it.contentDescription?.toString() == name }.maxBy { v -> IntArray(2).also { v.getLocationOnScreen(it) }[0] } }

    @Test fun offTheMenuIsAsItWas() {
        messaging.on = false; ready()
        assertFalse(main { views(root).any { it is AiCard } }); assertTrue(has("Desktop 1") && has("Desktop 2"))
        menu(false); menu(); menu(false); menu()
        // it said no, and is not asked again until it says something else
        assertEquals(1, messaging.of("state").size)
        messaging.on = true; main { messaging.tell() }; until("the card comes") { main { views(root).any { it is AiCard } } }
        // and turned off with the page open there is the menu as ever
        open(); messaging.on = false; main { messaging.tell() }; until("it is gone") { main { views(root).none { it is AiCard || it is AiPanel } } }; assertTrue(has("Contacts") && has("Clock"))
    }

    @Test fun withoutMessagingOrWithOneThatIsTooOld() {
        messaging.there = false; ready(windows = false); assertTrue(messaging.calls.isEmpty()); assertFalse(has("AI workspace")); assertFalse(has("Desktop"))
        messaging.there = true; messaging.errors["workspace/state"] = -32601; menu(false); menu(); menu(false); menu()
        assertFalse(has("AI workspace")); assertEquals(1, messaging.of("state").size)
        // updated
        messaging.errors.clear(); messaging.stamp = 2; menu(false); menu(); until("the card comes") { has("AI workspace") }
    }

    @Test fun aWindowGoesIntoItAndOut() {
        ready(); until("the card") { has("AI workspace") }; assertTrue(main { card.contentDescription }.contains("Drag agents"))
        drag(window("Contacts"), card)
        // it had no workspace of the system yet
        assertEquals(listOf(101), desks.desks[3]); assertEquals(listOf(102, 103), desks.desks[1])
        open(); until("its window alone") { windows() == listOf("Contacts") }; assertFalse(has("Desktop 3"))
        // onto another workspace's card, as from any other
        drag(window("Contacts"), main { views(root).first { it.contentDescription == "Current workspace" || it.contentDescription == "Workspace" } })
        until("moved out") { desks.desks[1]!!.contains(101) }; until("nothing is left") { windows().isEmpty() }; assertTrue(desks.desks[3]!!.isEmpty())
    }

    @Test fun severalThingsAtOnce() {
        ready(); until("the card") { has("AI workspace") }
        pick(window("Contacts")); pick(window("Clock")); pick(app("Calculator".takeIf { has(it) } ?: "Chrome"))
        drag(window("Clock"), card)
        assertEquals(setOf(101, 103), desks.desks[3]!!.toSet()); assertEquals(listOf(102), desks.desks[1])
        // the application without a smart feature is opened there, with no question
        until("opened there") { desks.opened == listOf(3) }
    }

    @Test fun anAppWithAFeatureAsks() {
        ready(); until("the card") { has("AI workspace") }
        main { home!!.field<AiDesktop>("aiDesktop").drop(listOf(DeskThing.App(messagingApp()))) }
        see("Which agents should work here?"); assertFalse(main { see("Add agents").isEnabled })
        click(see("Anna, On this device")); click(see("Ben, api.example.com")); click(see("Add 2 agents"))
        until("they are in") { messaging.agents == listOf("a", "b") }; assertEquals(1, messaging.of("add").size); assertFalse(has("Which agents should work here?"))
        until("their names") { main { card.contentDescription } == "AI workspace, Anna, Ben" }
    }

    private fun messagingApp() = AppInfo(android.content.ComponentName("com.bompotis.etesian.launcher.test", "x"), "Messages", android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), false, android.os.Process.myUserHandle())

    @Test fun escTakesTheQuestionFirst() {
        ready(); until("the card") { has("AI workspace") }
        main { home!!.field<AiDesktop>("aiDesktop").drop(listOf(DeskThing.App(messagingApp()))) }; see("Which agents should work here?")
        key(KeyEvent.KEYCODE_ESCAPE); assertFalse(has("Which agents should work here?")); assertTrue(has("AI workspace")); assertTrue(messaging.of("add").isEmpty())
        key(KeyEvent.KEYCODE_ESCAPE); assertFalse(main { home!!.field<DesktopHome>("desktop").shown })
    }

    @Test fun askingAndTheAnswer() {
        messaging.agents = listOf("a", "b"); ready(); until("the card") { has("AI workspace") }; open()
        type("When is lunch"); assertEquals("When is lunch", main { panel.field.text.toString() }); key(KeyEvent.KEYCODE_ENTER)
        until("asked") { messaging.of("ask").map { it.getString("text") } == listOf("When is lunch") }; until("the field is empty") { main { panel.field.text.isEmpty() } }
        see("Writing…"); assertFalse(main { see("Send").isEnabled })
        messaging.answered("When is lunch", Triple("a", "At one.", "done"), Triple("b", "I am not su", "writing"), state = "writing"); main { messaging.tell("answer") }
        see("At one."); see("I am not su"); click(see("Stop")); until("stopped") { messaging.of("stop").size == 1 }; see("Stopped")
        messaging.answered("When is lunch", Triple("a", "At one.", "done"), Triple("b", "Yes, at one.", "done"), button = true); main { messaging.tell("answer") }
        see("Yes, at one."); see("New event: Lunch"); assertTrue(main { see("Send").isEnabled }); assertFalse(has("Stop"))
        // it is on the screen, and then it is not
        assertTrue(messaging.shown.last() > 0); assertTrue(messaging.of("hide").isEmpty()); menu(false); until("said so") { messaging.of("hide").size == 1 }
    }

    @Test fun notSentTheWordsStay() {
        messaging.agents = listOf("a"); ready(); until("the card") { has("AI workspace") }; open(); messaging.errors["workspace/ask"] = -32603
        type("Hello"); key(KeyEvent.KEYCODE_ENTER); see("It was not sent. Try again."); assertEquals("Hello", main { panel.field.text.toString() }); assertEquals(1, messaging.of("ask").size)
    }

    @Test fun messagingIsSilent() {
        messaging.agents = listOf("a"); ready(); until("the card") { has("AI workspace") }; open(); messaging.hangs = true; main { messaging.tell() }
        until("it says so", 9000) { main { views(panel).any { (it as? android.widget.TextView)?.text?.contains("does not answer") == true } } }; assertTrue(has("Anna"))
        messaging.hangs = false; until("and no more", 12000) { main { views(panel).none { it.isShown && (it as? android.widget.TextView)?.text?.contains("does not answer") == true } } }
        messaging.there = false; main { AiClient.get(ctx).installed() }; until("removed") { !has("AI workspace") }
    }

    @Test fun outWithEachOfThem() {
        messaging.agents = listOf("a", "b"); messaging.apps = listOf(FakeMessaging.CALENDAR); ready(); until("the card") { has("AI workspace") }; open()
        click(see("Take Fake calendar out")); until("out") { messaging.apps.isEmpty() && !has("Fake calendar") }; click(see("Take Anna out")); until("out") { messaging.agents == listOf("b") }
        until("the field says who") { main { panel.field.hint } == "Write to Ben" }; click(see("Take Ben out")); until("nobody") { !has("Send") }; assertNull(view("In this workspace"))
    }

    /** What was in it is in a workspace like any other then, and not the agents' again without the user's hand. */
    @Test fun turnedOffAndOnItHasNoWindows() {
        ready(); until("the card") { has("AI workspace") }; drag(window("Contacts"), card); assertEquals(listOf(101), desks.desks[3])
        messaging.on = false; main { messaging.tell() }; until("an ordinary one") { has("Desktop 3") && !has("AI workspace") }
        messaging.on = true; main { messaging.tell() }; until("the card") { has("AI workspace") }; assertTrue(has("Desktop 3")); assertEquals(listOf(101), desks.desks[3])
        open(); until("without windows") { windows().isEmpty() }
    }

    /** Without the system's workspaces nothing can be opened in it. */
    @Test fun anAppThatOffersNothingIsNotLostWithoutAWord() {
        messaging.agents = listOf("a"); ready(windows = false); until("the card") { has("AI workspace") }; open()
        main { home!!.field<AiDesktop>("aiDesktop").drop(listOf(DeskThing.Event("e", "Lunch", null) { AiText("Lunch", "At one", "", "") }, DeskThing.App(AppInfo(android.content.ComponentName("com.android.chrome", "x"), "Chrome", android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), false, android.os.Process.myUserHandle())))) }
        see("Chrome offers agents nothing now"); until("the rest is in") { messaging.of("add").size == 1 }
    }

    @Test fun droppedIntoTheOpenPage() {
        ready(); until("the card") { has("AI workspace") }; open()
        drag(app("Chrome"), windowsPane); until("opened there") { desks.opened == listOf(3) }; assertTrue(messaging.of("add").isEmpty())
    }

    @Test fun everythingWithTheKeyboard() {
        messaging.agents = listOf("a", "b"); messaging.apps = listOf(FakeMessaging.CALENDAR); messaging.answered("Hi", Triple("a", "Hello.", "done"), button = true)
        ready(); until("the card") { has("AI workspace") }; open(); see("Hello.")
        val left = mutableSetOf("New event: Lunch", "Open in Messages", "Take Anna out", "Take Ben out", "Take Fake calendar out", "Send", "the field", "the card")
        // the panes before and after it are on the way
        for (i in 0 until 150) {
            if (left.isEmpty()) break
            val f = main { root.findFocus() }
            if (f is AiCard || f != null && main { generateSequence(f.parent) { it.parent }.any { it is AiCard } }) left -= "the card"
            if (f != null && f === panel.field) left -= "the field"
            main { (f as? android.widget.TextView)?.text?.toString()?.let { if (it.startsWith("Open in ")) left -= "Open in Messages"; left -= it }; f?.contentDescription?.toString()?.let { left -= it } }
            shell("input -d $display keyevent ${KeyEvent.KEYCODE_TAB}")
        }
        assertEquals(emptySet<String>(), left)
    }

    @Test fun manyThingsAndLongNames() = many("1920x1080/160")
    @Test fun inANarrowWindow() = many("1024x768/160")
    @Test fun withLargeText() { shell("settings put system font_scale 2.0"); try { many("1920x1080/160") } finally { shell("settings put system font_scale 1.0") } }

    private fun many(size: String) {
        messaging.agents = listOf("a", "b"); messaging.all = listOf("a" to "Anna", "b" to "The one with a very long name that goes on and on for no good reason at all, as people do")
        repeat(38) { i -> messaging.items += org.json.JSONObject().put("item", "i$i").put("name", "Thing number $i with a rather long name to go with it").put("kind", "text").put("note", "Event, today") }
        messaging.answered("A long question. ".repeat(40), Triple("a", "A long answer, line after line. ".repeat(120), "done"), Triple("b", "Short.", "done"), button = true)
        ready(size = size); until("the card") { has("AI workspace") }; open(); settle()
        val field = main { panel.field }; val at = main { IntArray(2).also { field.getLocationOnScreen(it) } }
        assertTrue(field.isShown); assertTrue("the field is on the screen", at[1] > 0 && at[1] + field.height <= main { root.height }); assertTrue(main { field.width } > ctx.dp(120f)); assertTrue(main { see("Send").height } > 0)
        // the workspaces above it are whole, and so is the line below it
        val above = main { views(root).first { it is WorkspaceRow } }; val top = main { IntArray(2).also { panel.getLocationOnScreen(it) }[1] }
        assertTrue("it leaves the workspaces alone", main { IntArray(2).also { above.getLocationOnScreen(it) }[1] + above.height } <= top + ctx.dp(8f))
    }
}
