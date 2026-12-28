package com.bompotis.etesian.launcher

import android.text.InputType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsToolsTest {
    private class There : WindowsTools.There {
        var all = listOf(WindowsTools.Window(7, "Contacts", "Eleni", true))
        var words: () -> String? = { "Eleni\nAthens" }
        var asked = 0
        override fun windows() = all
        override fun text(task: Int): String? { asked++; return words() }
        override val unreadable = "This window can't be read"
        override val gone = "Gone"
    }
    private val there = There()
    private val tools = WindowsTools(there)
    private fun said(o: JSONObject) = o.getJSONArray("content").getJSONObject(0).getString("text")
    private fun read(id: String, part: Int? = null) = tools.call("read_window", JSONObject().put("id", id).apply { part?.let { put("part", it) } })
    private fun refused(why: String, o: JSONObject) { assertTrue(o.optBoolean("isError")); assertEquals(why, said(o)) }

    @Test fun itListsAndReads() {
        val w = JSONObject(said(tools.call("list_windows", JSONObject()))).getJSONArray("windows").getJSONObject(0)
        assertEquals("7", w.getString("id")); assertEquals("Contacts", w.getString("app")); assertEquals("Eleni", w.getString("title"))
        val r = JSONObject(said(read("7")))
        assertEquals("Eleni\nAthens", r.getString("text")); assertEquals(1, r.getInt("parts"))
    }

    @Test fun onlyWindowsThatAreInItNow() {
        refused("Gone", read("8")); refused("Gone", read(""))
        there.all = emptyList()
        refused("Gone", read("7"))
        assertEquals(0, there.asked)
    }

    @Test fun oneThatIsTakenOutWhileItIsReadIsNotGiven() {
        there.words = { there.all = emptyList(); "secret" }
        refused("Gone", read("7"))
    }

    @Test fun oneOfAnotherUserIsNeitherReadNorNamed() {
        there.all = listOf(WindowsTools.Window(9, "Bank", "Account", false))
        val l = said(tools.call("list_windows", JSONObject()))
        assertFalse("Bank" in l || "Account" in l)
        refused(there.unreadable, read("9"))
        assertEquals(0, there.asked)
    }

    @Test fun oneThatDoesNotLetItselfBeRead() { there.words = { null }; refused(there.unreadable, read("7")) }

    @Test fun longOnesComeInParts() {
        val text = (1..9000).joinToString("\n") { "line $it" }
        assertEquals(text, WindowsTools.parts(text).joinToString(""))
        assertTrue(WindowsTools.parts(text).all { it.length <= WindowsTools.PART } && WindowsTools.parts(text).dropLast(1).all { it.endsWith("\n") })
        val faces = "\uD83D\uDE00".repeat(WindowsTools.PART) .let { "a$it" }
        assertEquals(faces, WindowsTools.parts(faces).joinToString(""))
        assertTrue(WindowsTools.parts(faces).none { it.last().isHighSurrogate() })
        there.words = { text }
        val n = JSONObject(said(read("7"))).getInt("parts")
        assertTrue(n > 1 && JSONObject(said(read("7", n))).getString("text").endsWith("line 9000"))
        assertTrue(read("7", n + 1).getBoolean("isError")); assertTrue(read("7", 0).getBoolean("isError"))
    }

    @Test fun everyToolOnlyReads() {
        val l = tools.list().getJSONArray("tools")
        assertEquals(2, l.length())
        for (i in 0 until 2) assertTrue(l.getJSONObject(i).getJSONObject("annotations").getBoolean("readOnlyHint"))
        assertTrue(tools.call("close_window", JSONObject()).getBoolean("isError"))
    }

    @Test fun withoutAWindowThereIsNoFeature() {
        fun ask(m: String, a: String? = null) = WindowsTools.answer(tools, m, a, "Windows", "Their text")
        assertEquals("Windows", ask("feature/describe").first!!.getString("title"))
        assertNotNull(ask("tools/list").first)
        assertEquals(-32601, ask("resources/list").second!!.getInt("code")); assertEquals(-32700, ask("tools/call", "{").second!!.getInt("code"))
        there.all = emptyList()
        assertNull(ask("feature/describe").first)
    }

    @Test fun whoMayAsk() {
        assertTrue(AiCallers.may(true, false, "com.bompotis.etesian.messaging")); assertTrue(AiCallers.may(false, true, "com.android.messaging"))
        assertTrue("the released app, in the ROM", AiCallers.may(false, true, "com.bompotis.etesian.messaging"))
        assertFalse(AiCallers.may(false, true, "com.android.settings")); assertFalse(AiCallers.may(false, false, "com.android.messaging"))
    }

    private class N(override val text: String = "", vararg val under: N, override val about: String = "", override val seen: Boolean = true, override val blocked: Boolean = false, override val secret: Boolean = false) : WindowText.Node {
        override val children get() = under.size
        override fun child(i: Int) = under[i]
    }

    @Test fun theWordsFromTheTop() = assertEquals("Title\nA ferry\nBody", WindowText.of(listOf(N("", N("Title"), N("", N(about = "A ferry"), N("Body"), N("Body"))))))
    @Test fun whatIsNotSeenBlockedOrAPasswordIsLeftOut() =
        assertEquals("yes", WindowText.of(listOf(N("", N("no", N("no"), seen = false), N("no", N("no"), blocked = true), N("no", N("no"), secret = true), N("yes")))))
    @Test fun aWindowThatIsBlockedMakesAllOfItUnreadable() { assertNull(WindowText.of(listOf(N("fine"), N(blocked = true)))); assertNull(WindowText.of(emptyList())) }
    @Test fun howDeepItGoesDoesNotMatter() { var n = N("end"); repeat(100_000) { n = N("", n) }; assertEquals("end", WindowText.of(listOf(n))) }

    @Test fun passwords() {
        val text = InputType.TYPE_CLASS_TEXT
        listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD).forEach { assertTrue(WindowText.secret(text or it, emptyList(), null)) }
        assertTrue(WindowText.secret(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, emptyList(), null))
        assertTrue(WindowText.secret(text, listOf(null, "new_password"), null)); assertTrue(WindowText.secret(0, emptyList(), "password"))
        assertFalse(WindowText.secret(text, listOf("name"), "text")); assertFalse(WindowText.secret(0, listOf("password_title"), null))
        assertFalse(WindowText.secret(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, emptyList(), null))
    }
}
