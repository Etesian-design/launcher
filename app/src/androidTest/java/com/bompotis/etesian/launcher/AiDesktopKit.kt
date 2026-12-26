package com.bompotis.etesian.launcher

import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject

/** Messaging as the desktop knows it, without Messaging: what is in the workspace is kept here, and every call is written down. */
class FakeMessaging : AiWay {
    @Volatile var there = true
    @Volatile var on = true
    /** Nothing is answered while this is set. */
    @Volatile var hangs = false
    @Volatile var stamp = 1
    /** By method: what it gives instead. */
    val errors = HashMap<String, Int>()
    val calls = CopyOnWriteArrayList<Pair<String, String?>>()
    val shown = CopyOnWriteArrayList<Long>()
    var all = listOf("a" to "Anna", "b" to "Ben")
    @Volatile var agents = listOf<String>()
    @Volatile var apps = listOf<String>()
    val items = CopyOnWriteArrayList<JSONObject>()
    @Volatile var writing = false
    @Volatile var asks = false
    @Volatile var answer = JSONObject()
    private var told: ((String) -> Unit)? = null

    fun of(method: String) = calls.filter { it.first == "workspace/$method" }.map { JSONObject(it.second ?: "{}") }
    /** Tells the desktop that something changed, on the main thread. */
    fun tell(what: String = "state") { told?.invoke(what) }

    private fun agent(id: String) = JSONObject().put("agent", id).put("name", all.first { it.first == id }.second).put("face", "content://x/face/$id").put("in", id in agents).put("ready", true)
        .put("place", if (id == "a") "phone" else "service").put("host", if (id == "a") "" else "api.example.com")
    private fun app(pkg: String) = JSONObject().put("package", pkg).put("title", "Fake calendar").put("reads", "Your events").put("prepares", "New events").put("there", true)
    fun answered(asked: String, vararg said: Triple<String, String, String>, state: String = "done", button: Boolean = false) {
        answer = JSONObject().put("asked", asked).put("state", state).put("answers", JSONArray(said.map { (id, text, s) ->
            JSONObject().put("agent", id).put("name", all.first { it.first == id }.second).put("text", text).put("state", s)
                .put("buttons", JSONArray(if (button) listOf(JSONObject().put("button", "1.0").put("label", "New event: Lunch").put("app", "Fake calendar").put("package", "x")) else emptyList<JSONObject>()))
        }))
    }

    override fun find() = if (there) AiWay.Found("com.bompotis.etesian.launcher.test", "x", "$stamp") else null
    override fun watch(to: AiWay.Found, told: (String) -> Unit) { this.told = told }
    override fun face(to: AiWay.Found, address: String): Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(if (address.endsWith("a")) 0xFFE0218A.toInt() else 0xFFE07A10.toInt()) }

    override fun call(to: AiWay.Found, method: String, arg: String?, showing: Long): AiWay.Reply {
        calls += method to arg
        if (method == "workspace/answer") shown += showing
        while (hangs) SystemClock.sleep(50)
        errors[method]?.let { return AiWay.Reply(null, JSONObject().put("code", it).toString()) }
        if (!on && method != "workspace/state") return AiWay.Reply(null, """{"code":-32002}""")
        val o = JSONObject(arg ?: "{}")
        fun list(l: List<JSONObject>) = JSONArray(l)
        return AiWay.Reply(when (method) {
            "workspace/state" -> if (!on) JSONObject().put("on", false) else JSONObject().put("on", true).put("agents", list(agents.map(::agent))).put("apps", list(apps.map(::app))).put("items", list(items.toList())).put("writing", writing).put("asks", asks)
            "workspace/answer" -> answer
            "workspace/agents" -> JSONObject().put("agents", list(all.map { agent(it.first) }))
            "workspace/apps" -> JSONObject().put("apps", list(listOf(app(CALENDAR))))
            "workspace/add" -> JSONObject().also {
                o.optJSONArray("agents")?.let { a -> agents = (agents + (0 until a.length()).map(a::getString)).distinct() }
                if (o.has("app")) apps = apps + o.getString("app")
                if (o.has("text")) items += JSONObject().put("item", "i${items.size}").put("name", o.optString("title")).put("kind", "text").put("from", o.optString("from")).put("note", o.optString("note"))
            }
            "workspace/remove" -> JSONObject().also {
                if (o.has("agent")) agents = agents - o.getString("agent"); if (o.has("app")) apps = apps - o.getString("app"); items.removeAll { it.getString("item") == o.optString("item") }
            }
            "workspace/ask" -> JSONObject().also { answered(o.getString("text"), state = "writing"); writing = true }
            "workspace/stop" -> JSONObject().also { writing = false; answer.put("state", "stopped"); answer.optJSONArray("answers")?.let { a -> (0 until a.length()).map(a::getJSONObject).filter { it.getString("state") == "writing" }.forEach { it.put("state", "stopped") } } }
            else -> JSONObject()
        }.toString())
    }

    companion object { const val CALENDAR = "com.google.android.calendar" }
}

/** The system's workspaces, without a system that has them. */
class FakeDesks : Platform.Workspaces {
    val desks = LinkedHashMap<Int, MutableList<Int>>().apply { put(1, mutableListOf(101, 102, 103)); put(2, mutableListOf()) }
    var current = 1
    var next = 3
    var full = false
    val opened = mutableListOf<Int>()
    override var onChanged: (() -> Unit)? = null
    private fun desk(id: Int) = Platform.Desk(id, desks[id]!!.mapIndexed { i, _ -> RectF(0.05f + 0.25f * i, 0.1f, 0.5f + 0.2f * i, 0.75f) }, tasks = desks[id]!!.toList())
    override fun desks(displayId: Int) = desks.keys.map(::desk) to current
    override fun all() = desks.keys.map(::desk)
    override fun activate(deskId: Int) { current = deskId; onChanged?.invoke() }
    override fun create(displayId: Int, made: ((Int?) -> Unit)?) { if (full) { made?.invoke(null); return }; val id = next++; desks[id] = mutableListOf(); onChanged?.invoke(); made?.invoke(id) }
    override fun remove(deskId: Int) { desks -= deskId; onChanged?.invoke() }
    override fun moveTask(taskId: Int, deskId: Int) { desks.values.forEach { it -= taskId }; desks[deskId]!! += taskId; onChanged?.invoke() }
    override fun inside(deskId: Int, then: () -> Unit) { opened += deskId; then() }
}

/** The desktop on a display of its own beside the phone's, with a mouse. */
open class AiDesktopKit : DeviceKit() {
    protected val messaging = FakeMessaging()
    protected val desks = FakeDesks()
    protected var display = 0
    private var before: String? = null

    protected fun desktop(size: String = "1920x1080/160") {
        val dm = ctx.getSystemService(DisplayManager::class.java)
        before = shell("settings get global overlay_display_devices").trim()
        shell("settings put global overlay_display_devices null"); until("no other display") { dm.displays.size == 1 }
        shell("settings put global overlay_display_devices $size"); until("a second display") { dm.displays.size == 2 }
        display = dm.displays.first { it.displayId != Display.DEFAULT_DISPLAY }.displayId
        shell("settings put secure show_ime_with_hard_keyboard 0")
        ctx.getSharedPreferences("ai_workspace", 0).edit().clear().commit()
        SystemClock.sleep(1500)
        home = inst.startActivitySync(Intent(ctx, DesktopHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()) as HomeActivity
        until("home is there") { home!!.hasWindowFocus() }
    }

    protected fun fakes(windows: Boolean = true) = main {
        AiClient.use(AiClient(messaging, PhoneMain()))
        if (windows) Platform.workspaces = desks
        RunningApps.ensureLoaded(ctx); RunningApps.entries.clear()
        listOf("com.google.android.contacts" to "Contacts", "com.android.chrome" to "Chrome", "com.google.android.deskclock" to "Clock").forEachIndexed { i, (pkg, name) ->
            RunningApps.entries += RunningApps.Entry(pkg, name, Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF30353C.toInt() + 0x181008 * i) }, 101 + i)
        }
    }

    protected fun leave() {
        main { home?.finish(); AiClient.use(null); Platform.workspaces = null; RunningApps.entries.clear() }
        shell("settings put global overlay_display_devices ${before ?: "null"}")
    }

    protected fun menu(on: Boolean = true) { main { home!!.field<DesktopHome>("desktop").show(on) }; settle() }
    protected val root: View get() = home!!.window.decorView
    protected fun view(words: String): View? = main { views(root).firstOrNull { it.isShown && ((it as? TextView)?.text?.toString() == words || it.contentDescription?.toString() == words) } }
    protected fun has(words: String) = view(words) != null
    protected fun see(words: String): View { var v: View? = null; until("\"$words\" is there") { v = view(words); v != null }; return v!! }
    protected val card: View get() = main { views(root).first { it is AiCard } }
    protected val panel: AiPanel get() = main { views(root).first { it is AiPanel } as AiPanel }

    /** Real drags of the mouse: through the system, as a drag of the pointer's is. */
    protected fun drag(from: View, to: View, x: Float = 0f, y: Float = 0f) {
        val (x0, y0) = middle(from); val (x1, y1) = middle(to).let { it.first + x to it.second + y }
        val n = 6
        val steps = (1..n).joinToString("; ") { i -> "input mouse -d $display motionevent MOVE ${(x0 + (x1 - x0) * i / n).toInt()} ${(y0 + (y1 - y0) * i / n).toInt()}" }
        val f = java.io.File(ctx.getExternalFilesDir(null), "drag.sh").apply { writeText("input mouse -d $display motionevent DOWN ${x0.toInt()} ${y0.toInt()}; $steps; input mouse -d $display motionevent UP ${x1.toInt()} ${y1.toInt()}") }
        shell("sh ${f.path}")
        settle()
    }

    /** Ctrl + click. The window gets it as from the system, which has no command for it. */
    protected fun pick(v: View) = main {
        val (x, y) = middle(v); val t = SystemClock.uptimeMillis()
        for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val p = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }; val c = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, 1, arrayOf(p), arrayOf(c), KeyEvent.META_CTRL_ON, if (a == MotionEvent.ACTION_DOWN) MotionEvent.BUTTON_PRIMARY else 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            home!!.dispatchTouchEvent(e); e.recycle()
        }
    }
    protected fun click(v: View) { main { v.performClick() }; settle() }
    protected fun key(code: Int) { shell("input -d $display keyevent $code"); settle() }
    protected fun type(s: String) { shell("input -d $display text ${s.replace(" ", "%s")}"); settle() }
}
