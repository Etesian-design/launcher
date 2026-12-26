package com.bompotis.etesian.launcher

import android.app.assist.AssistStructure
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Process
import android.text.InputType
import android.view.View
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The windows of the AI workspace, for the agents in it (Messaging's docs/smart-features.md): which there are, and the text of one. Only reading, no
 * pictures of the screen, and only windows that are in the workspace at that moment. The system part is app/src/platform's WindowsFeature.
 */
class WindowsTools(private val there: There) {
    /** A window in the AI workspace now; [open]: false for one of another user of the device, a work profile or the private space. */
    class Window(val task: Int, val app: String, val title: String, val open: Boolean)
    interface There {
        fun windows(): List<Window>
        /** What stands in the window [task], from the top; null when it does not let itself be read. */
        fun text(task: Int): String?
        /** For the user as well as the agent. */
        val unreadable: String
        val gone: String
    }

    fun list() = JSONObject().put("tools", JSONArray()
        .put(tool("list_windows", "Lists the windows the user put into this workspace: an id for each, the app and the title.", JSONObject()))
        .put(tool("read_window", "Reads the text that is in one of these windows now, from the top. Long ones come in parts.", JSONObject()
            .put("id", JSONObject().put("type", "string").put("description", "The id from list_windows"))
            .put("part", JSONObject().put("type", "integer").put("minimum", 1).put("description", "Which part, from 1. The first when left out")), "id")))

    private fun tool(name: String, about: String, fields: JSONObject, vararg must: String) = JSONObject().put("name", name).put("description", about)
        .put("inputSchema", JSONObject().put("type", "object").put("properties", fields).put("required", JSONArray(must.toList())))
        .put("annotations", JSONObject().put("readOnlyHint", true))

    fun call(name: String, arg: JSONObject): JSONObject = when (name) {
        "list_windows" -> said(JSONObject().put("windows", JSONArray(there.windows().map { w ->
            // one that can't be read is not named either
            if (w.open) JSONObject().put("id", "${w.task}").put("app", w.app).put("title", w.title) else JSONObject().put("id", "${w.task}").put("note", there.unreadable)
        })))
        "read_window" -> read(arg.optString("id"), arg.optInt("part", 1))
        else -> no("There is no tool $name")
    }

    private fun read(id: String, part: Int): JSONObject {
        fun now() = there.windows().firstOrNull { "${it.task}" == id }
        val w = now() ?: return no(there.gone)
        val text = (if (w.open) there.text(w.task) else null) ?: return no(there.unreadable)
        // it takes a moment: the user may have taken it out meanwhile
        if (now()?.open != true) return no(there.gone)
        val parts = parts(text)
        val p = parts.getOrNull(part - 1) ?: return no("There is no part $part, only 1 to ${parts.size}")
        return said(JSONObject().put("app", w.app).put("title", w.title).put("part", part).put("parts", parts.size).put("text", p))
    }

    private fun said(o: JSONObject) = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", o.toString())))
    private fun no(why: String) = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", why))).put("isError", true)

    companion object {
        const val PART = 25_000

        /** [text] in pieces of at most [PART], cut between lines where there are any. */
        fun parts(text: String): List<String> {
            val out = mutableListOf<String>(); var at = 0
            while (text.length - at > PART) {
                var to = text.lastIndexOf('\n', at + PART - 1).takeIf { it > at + PART / 2 }?.plus(1) ?: (at + PART)
                if (text[to - 1].isHighSurrogate()) to--
                out += text.substring(at, to); at = to
            }
            return out + text.substring(at)
        }

        /** The answer to a call of Messaging's as text: the result, or what is wrong with it and its code. */
        fun answer(tools: WindowsTools, method: String, arg: String?, title: String, reads: String): Pair<JSONObject?, JSONObject?> = try {
            when (method) {
                "feature/describe" -> if (tools.there.windows().isEmpty()) null to error(-32603, "No window is there")
                    else JSONObject().put("version", 1).put("title", title).put("reads", reads).put("prepares", "") to null
                "tools/list" -> tools.list() to null
                "tools/call" -> JSONObject(arg.orEmpty()).let { tools.call(it.optString("name"), it.optJSONObject("arguments") ?: JSONObject()) } to null
                else -> null to error(-32601, "No such method")
            }
        } catch (e: JSONException) { null to error(-32700, "Not understood") }

        fun error(code: Int, message: String): JSONObject = JSONObject().put("code", code).put("message", message)
    }
}

/** Who may ask: an app signed with the same key as home, or Etesian Messaging where both came with the system. Looked at at each call, against the caller Android names. */
object AiCallers {
    fun may(sameKey: Boolean, bothOfTheSystem: Boolean, name: String) = sameKey || bothOfTheSystem && name == "com.android.messaging"

    fun may(ctx: Context, name: String?): Boolean {
        val pm = ctx.packageManager; val uid = Binder.getCallingUid()
        if (name == null || uid == Process.myUid() || pm.getPackagesForUid(uid)?.contains(name) != true) return false
        fun system(p: String) = runCatching { pm.getApplicationInfo(p, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
        return may(pm.checkSignatures(ctx.packageName, name) == PackageManager.SIGNATURE_MATCH, system(ctx.packageName) && system(name), name)
    }
}

/** The words in what an application tells an assistant of its window. */
object WindowText {
    /** What is looked at of a view. */
    interface Node {
        val seen: Boolean
        val blocked: Boolean
        val secret: Boolean
        val text: String
        val about: String
        val children: Int
        fun child(i: Int): Node?
    }
    private const val MOST = 1_000_000
    private const val MOST_NODES = 200_000

    /** The text under [roots], a line for each view, from the top; null when one of them (a window) does not let itself be read, or there is none. */
    fun of(roots: List<Node>): String? {
        if (roots.isEmpty() || roots.any { it.blocked }) return null
        val out = StringBuilder(); var last = ""; var looked = 0
        // not by calls into each other: how deep it goes is the other application's to say
        val left = ArrayDeque(roots)
        while (left.isNotEmpty() && out.length < MOST && looked++ < MOST_NODES) {
            val n = left.removeFirst()
            if (!n.seen || n.blocked) continue
            // a password, and all that is drawn for it
            if (n.secret) continue
            val line = n.text.ifBlank { n.about }.trim()
            if (line.isNotEmpty() && line != last) { out.append(line).append('\n'); last = line }
            for (i in minOf(n.children, MOST_NODES) - 1 downTo 0) n.child(i)?.let(left::addFirst)
        }
        return out.toString().take(MOST).trimEnd()
    }

    fun of(s: AssistStructure): String? = of((0 until s.windowNodeCount).mapNotNull { s.getWindowNodeAt(it).rootViewNode?.let(::Seen) })

    /** Whether a field is for a password, also one that shows it; [names]: what its application calls it, where it does not say so itself. */
    fun secret(inputType: Int, names: List<String?>, html: String?): Boolean {
        val kind = inputType and InputType.TYPE_MASK_CLASS; val which = inputType and InputType.TYPE_MASK_VARIATION
        return kind == InputType.TYPE_CLASS_TEXT && (which == InputType.TYPE_TEXT_VARIATION_PASSWORD || which == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || which == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
            kind == InputType.TYPE_CLASS_NUMBER && which == InputType.TYPE_NUMBER_VARIATION_PASSWORD ||
            inputType != 0 && names.any { it != null && (it.contains("password", true) || it.contains("passwd", true)) } || html.equals("password", true)
    }

    private class Seen(private val n: AssistStructure.ViewNode) : Node {
        override val seen get() = n.visibility == View.VISIBLE
        override val blocked get() = n.isAssistBlocked
        override val secret get() = secret(n.inputType, n.autofillHints.orEmpty().toList() + n.idEntry + n.hint, n.htmlInfo?.attributes?.firstOrNull { it.first.equals("type", true) }?.second)
        override val text get() = n.text?.toString().orEmpty()
        override val about get() = n.contentDescription?.toString().orEmpty()
        override val children get() = n.childCount
        override fun child(i: Int): Node? = n.getChildAt(i)?.let(::Seen)
    }
}
