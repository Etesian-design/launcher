package com.bompotis.etesian.launcher

import android.graphics.Bitmap
import android.os.DeadObjectException
import java.util.PriorityQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiClientTest {
    /** The test's own main thread, with a clock that only [Main.pass] moves. */
    private class Main : AiMain {
        private class Later(val at: Long, val n: Int, val f: () -> Unit)
        private val posted = LinkedBlockingQueue<() -> Unit>()
        private val later = PriorityQueue<Later>(compareBy({ it.at }, { it.n }))
        private var n = 0
        var clock = 1000L
        override fun post(f: () -> Unit) { posted += f }
        override fun later(ms: Long, f: () -> Unit) { synchronized(later) { later += Later(clock + ms, n++, f) } }
        override fun now() = clock
        fun until(what: () -> Boolean) {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!what()) { check(System.nanoTime() < end) { "never" }; posted.poll(20, TimeUnit.MILLISECONDS)?.invoke() }
        }
        fun pass(ms: Long) {
            clock += ms
            while (true) (synchronized(later) { later.peek()?.takeIf { it.at <= clock }?.also { later.remove(it) } } ?: return).f()
        }
    }

    private class Way : AiWay {
        @Volatile var there: AiWay.Found? = AiWay.Found("m", "m.workspace", "1")
        @Volatile var on = true
        @Volatile var error: String? = null
        @Volatile var thrown: RuntimeException? = null
        @Volatile var dead = 0
        @Volatile var hang: CountDownLatch? = null
        @Volatile var writing = false
        val calls = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
        fun count(m: String) = synchronized(calls) { calls.count { it.first == m } }
        var told: ((String) -> Unit)? = null

        override fun find() = there
        override fun call(to: AiWay.Found, method: String, arg: String?, showing: Long): AiWay.Reply {
            calls += method to showing
            hang?.await()
            if (dead > 0) { dead--; throw DeadObjectException() }
            thrown?.let { throw it }
            error?.let { return AiWay.Reply(null, it) }
            return AiWay.Reply(when (method) {
                "workspace/state" -> JSONObject().put("on", on).put("writing", writing).put("agents", JSONArray().put(JSONObject().put("agent", "a").put("name", "Anna").put("ready", true)))
                "workspace/answer" -> JSONObject().put("asked", "Hello").put("state", if (writing) "writing" else "done").put("answers", JSONArray().put(JSONObject().put("agent", "a").put("text", "Yes").put("state", "done")))
                else -> JSONObject()
            }.toString())
        }
        override fun face(to: AiWay.Found, address: String): Bitmap? = null
        override fun watch(to: AiWay.Found, told: (String) -> Unit) { this.told = told }
    }

    private val main = Main()
    private val way = Way()
    private var changes = 0
    private val ai = AiClient(way, main).apply { listen { changes++ } }
    private fun next(what: () -> Unit) { val n = changes; what(); main.until { changes > n } }
    private fun code(n: Int) = JSONObject().put("code", n).toString()

    @Test fun whatIsThere() {
        next { ai.menu(true) }
        assertEquals("Anna", ai.state!!.agents.single().name); assertEquals("Yes", ai.answer!!.said.single().text); assertFalse(ai.off)
    }

    @Test fun nothingIsAskedBeforeTheMenuIsOpen() { ai.refresh(); assertTrue(way.calls.isEmpty()) }

    @Test fun offIsNotAskedAgainUntilItSaysSo() {
        way.on = false
        next { ai.menu(true) }
        assertNull(ai.state); assertTrue(ai.off)
        repeat(3) { ai.menu(false); next { ai.menu(true) } }
        assertEquals(1, way.count("workspace/state"))
        way.on = true
        next { way.told!!("state") }
        assertNotNull(ai.state); assertFalse(ai.off)
    }

    @Test fun olderOrRefusingIsAskedOnce() {
        for (e in listOf<() -> Unit>({ way.error = code(-32601) }, { way.error = null; way.thrown = SecurityException() })) {
            e(); ai.installed(); way.calls.clear()
            next { ai.menu(true) }; ai.menu(false); next { ai.menu(true) }; ai.menu(false)
            assertNull(ai.state); assertEquals(1, way.count("workspace/state"))
        }
    }

    @Test fun anUpdateIsAskedAnew() {
        way.error = code(-32601); next { ai.menu(true) }
        way.error = null; way.there = AiWay.Found("m", "m.workspace", "2")
        next { ai.refresh() }
        assertNotNull(ai.state)
    }

    @Test fun removedWhileOpen() {
        next { ai.menu(true) }
        way.there = null
        next { ai.installed() }
        assertNull(ai.state); assertFalse(ai.off)
    }

    @Test fun endedInTheMiddleIsAskedOnceMore() {
        way.dead = 1
        next { ai.menu(true) }
        assertNotNull(ai.state); assertEquals(2, way.count("workspace/state"))
    }

    @Test fun oneThatHangsIsSilentAndTheRestGoesOn() {
        next { ai.menu(true) }
        val hang = CountDownLatch(1); way.hang = hang
        val n = way.calls.size
        ai.refresh(); main.until { way.calls.size > n }
        next { main.pass(AiClient.READ_MS) }
        assertTrue(ai.silent); assertNotNull(ai.state)
        way.hang = null
        // it looks again by itself
        next { main.pass(5_000) }
        assertFalse(ai.silent)
        hang.countDown()
    }

    @Test fun whatIsSaidIsNeverSaidTwice() {
        next { ai.menu(true) }
        way.dead = 1
        var r: Result<Unit>? = null
        ai.ask("Hello") { r = it }
        main.until { r != null }
        assertTrue(r!!.isFailure); assertEquals(1, way.count("workspace/ask"))
    }

    @Test fun anAnswerThatIsBeingWrittenIsLookedAtAgain() {
        way.writing = true
        next { ai.menu(true) }
        // ended in the middle, and nobody says so
        way.writing = false
        next { main.pass(AiClient.STILL_MS) }
        assertEquals("done", ai.answer!!.state)
        val n = way.calls.size
        main.pass(60_000); assertEquals(n, way.calls.size)
    }

    @Test fun showingIsSaidAndTakenBack() {
        next { ai.menu(true) }
        next { ai.show(true) }
        assertEquals(1000L, way.calls.last { it.first == "workspace/answer" }.second)
        ai.menu(false)
        main.until { way.count("workspace/hide") == 1 }
    }
}
