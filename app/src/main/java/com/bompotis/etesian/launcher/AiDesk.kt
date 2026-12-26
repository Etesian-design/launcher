package com.bompotis.etesian.launcher

import android.content.Context
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which of the system's workspaces (Android's desks) holds the windows of the AI workspace. The system gives a workspace a number and nothing else, and
 * another number when its own interface starts anew. So the windows that were in it are kept with the number: a workspace that holds some of them,
 * and no other window, is the same one. One with a window that was never in it is not taken for it, as agents could then read what the user did not
 * put there. For the same reason nothing is known again after a restart of the device: the numbers of windows are given out anew then, and
 * another window may have one of these. When there is none, the AI workspace has no windows, and gets a workspace when the first comes.
 */
class AiDesk(private val keep: Keep, private val boot: () -> Int) {
    interface Keep { var text: String }

    /** [id]: the workspace's number, at start [boot] of the device; [tasks]: its windows when they were last looked at. */
    private data class Tie(val id: Int, val boot: Int, val tasks: Set<Int>)

    private var tie: Tie?
        get() = runCatching { JSONObject(keep.text).let { o -> o.getJSONArray("tasks").let { a -> Tie(o.getInt("desk"), o.getInt("boot"), (0 until a.length()).map(a::getInt).toSet()) } } }.getOrNull()
        set(v) { keep.text = v?.let { JSONObject().put("desk", it.id).put("boot", it.boot).put("tasks", JSONArray(it.tasks.sorted())).toString() }.orEmpty() }

    /** The AI workspace among [desks], all there are now; null when it has none. */
    @Synchronized fun of(desks: List<Platform.Desk>): Platform.Desk? {
        val t = tie ?: return null
        val now = boot(); val real = desks.filter { it.full == null }
        if (t.boot != now) return null
        val d = real.firstOrNull { it.id == t.id }
            ?: real.filter { it.tasks.isNotEmpty() && t.tasks.containsAll(it.tasks) }.maxByOrNull { it.tasks.size } ?: return null
        val new = Tie(d.id, now, d.tasks.toSet())
        if (new != t) tie = new
        return d
    }

    /** [id] was made for it. */
    @Synchronized fun take(id: Int) { tie = Tie(id, boot(), emptySet()) }

    /** The AI workspace was turned off: its windows stay where they are, in a workspace like any other, and are not the agents' when it is turned on again. */
    @Synchronized fun forget() { if (keep.text.isNotEmpty()) keep.text = "" }

    companion object {
        @Volatile private var made: AiDesk? = null
        fun get(ctx: Context): AiDesk = made ?: synchronized(this) {
            val app = ctx.applicationContext
            made ?: AiDesk(object : Keep {
                private val p = app.getSharedPreferences("ai_workspace", Context.MODE_PRIVATE)
                override var text: String
                    get() = p.getString("desk", "").orEmpty()
                    set(v) { p.edit().putString("desk", v).apply() }
            }) { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0) }.also { made = it }
        }
    }
}
