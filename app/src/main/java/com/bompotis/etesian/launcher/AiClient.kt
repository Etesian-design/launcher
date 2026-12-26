package com.bompotis.etesian.launcher

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/** An agent of the user's: where it runs is its [place] ("phone", "own", "service") and [host]; [face]: the address of its picture. */
data class AiAgent(val id: String, val name: String, val face: String, val here: Boolean, val ready: Boolean, val place: String, val host: String)
/** An application whose smart feature is there: what it [reads] and [prepares], in its own words. */
data class AiApp(val pkg: String, val title: String, val reads: String, val prepares: String, val there: Boolean) {
    /** For one line: the first sentence on what it reads. */
    val line get() = reads.ifEmpty { prepares }.substringBefore(". ").removeSuffix(".")
}
/** A text, file or picture in it; [from]: the package it is of. */
data class AiItem(val id: String, val name: String, val kind: String, val from: String, val app: String, val note: String, val copying: Boolean, val problem: String)

/** What is in the AI workspace now, or that it is off. */
data class AiState(val on: Boolean, val agents: List<AiAgent> = emptyList(), val apps: List<AiApp> = emptyList(), val items: List<AiItem> = emptyList(),
    val writing: Boolean = false, val asks: Boolean = false) {
    val empty get() = agents.isEmpty() && apps.isEmpty() && items.isEmpty()

    companion object {
        private fun <T> list(a: JSONArray?, f: (JSONObject) -> T): List<T> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map(f)
        internal fun agents(o: JSONObject) = list(o.optJSONArray("agents")) {
            AiAgent(it.optString("agent"), it.optString("name"), it.optString("face"), it.optBoolean("in"), it.optBoolean("ready"), it.optString("place"), it.optString("host"))
        }
        internal fun apps(o: JSONObject) = list(o.optJSONArray("apps")) {
            AiApp(it.optString("package"), it.optString("title"), it.optString("reads"), it.optString("prepares"), it.optBoolean("there", true))
        }
        fun of(o: JSONObject) = AiState(o.optBoolean("on"), agents(o), apps(o), list(o.optJSONArray("items")) {
            AiItem(it.optString("item"), it.optString("name"), it.optString("kind"), it.optString("from"), it.optString("app"), it.optString("note"), it.optBoolean("copying"), it.optString("problem"))
        }, o.optBoolean("writing"), o.optBoolean("asks"))
    }
}

/** What an agent prepared in the application [pkg]; the user opens it. */
data class AiButton(val id: String, val label: String, val app: String, val pkg: String)
data class AiSaid(val agent: String, val name: String, val text: String, val more: Boolean, val state: String, val problem: String, val buttons: List<AiButton>)

/** The newest exchange: what the user [asked] and what each agent said to it. [state]: "writing", "asks", "stopped" or "done". */
data class AiAnswer(val asked: String, val askedMore: Boolean, val given: List<String>, val state: String, val said: List<AiSaid>, val waiting: List<String>, val more: Boolean) {
    companion object {
        /** Null before anything was asked. */
        fun of(o: JSONObject): AiAnswer? {
            if (!o.has("asked")) return null
            fun strings(k: String) = o.optJSONArray(k).let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) } }
            val l = o.optJSONArray("answers") ?: JSONArray()
            return AiAnswer(o.optString("asked"), o.optBoolean("asked_more"), strings("given"), o.optString("state"),
                (0 until l.length()).mapNotNull { l.optJSONObject(it) }.map { a ->
                    val b = a.optJSONArray("buttons") ?: JSONArray()
                    AiSaid(a.optString("agent"), a.optString("name"), a.optString("text"), a.optBoolean("more"), a.optString("state"), a.optString("problem"),
                        (0 until b.length()).mapNotNull { b.optJSONObject(it) }.map { AiButton(it.optString("button"), it.optString("label"), it.optString("app"), it.optString("package")) })
                }, strings("waiting"), o.optBoolean("more"))
        }
    }
}

/** Why something did not work: Messaging said no ([code]), or did not answer. */
class AiNo(val why: Why, val code: Int = 0) : Exception("$why $code") {
    enum class Why { GONE, REFUSED, OLD, NOT_ALLOWED, OFF, FAILED, SILENT }
    companion object {
        fun of(error: String): AiNo = when (val c = runCatching { JSONObject(error).optInt("code") }.getOrDefault(0)) {
            -32601 -> AiNo(Why.OLD, c); -32001 -> AiNo(Why.NOT_ALLOWED, c); -32002 -> AiNo(Why.OFF, c); else -> AiNo(Why.FAILED, c)
        }
    }
}

/** The way to Messaging; tests have one of their own. Never on the main thread. */
interface AiWay {
    /** Messaging as it is installed now: its package, and [stamp], which changes when it is updated. */
    data class Found(val pkg: String, val authority: String, val stamp: String)
    class Reply(val result: String?, val error: String? = null, val intent: PendingIntent? = null)

    fun find(): Found?
    /** [showing]: the desktop shows the answer it is given, until it says otherwise or this dies; when that was said, or 0. */
    fun call(to: Found, method: String, arg: String?, showing: Long = 0): Reply
    fun face(to: Found, address: String): Bitmap?
    /** [told] is called, on the main thread, when Messaging says that "state" or "answer" changed. */
    fun watch(to: Found, told: (String) -> Unit)
}

/** What runs later on the main thread; tests have one of their own. */
interface AiMain {
    fun post(f: () -> Unit)
    fun later(ms: Long, f: () -> Unit)
    fun now(): Long
}

/**
 * Work off the main thread, one after the other, each with a time limit: a call into another application can't be taken back, so one that hangs keeps
 * its thread and the rest goes on in a new one.
 */
internal class AiLane(private val name: String, private val main: AiMain) {
    private var pool = pool()
    private fun pool(): ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, name).apply { isDaemon = true } }

    fun <T> run(limitMs: Long, work: () -> T, done: (Result<T>) -> Unit) = synchronized(this) { pool.execute(task(limitMs, work, done)) }

    private fun <T> task(limitMs: Long, work: () -> T, done: (Result<T>) -> Unit) = Runnable {
        val mine = synchronized(this) { pool }
        val over = AtomicBoolean()
        main.later(limitMs) {
            if (over.compareAndSet(false, true)) {
                synchronized(this) { if (pool === mine) { pool = pool(); mine.shutdownNow().forEach { pool.execute(it) } } }
                done(Result.failure(AiNo(AiNo.Why.SILENT)))
            }
        }
        val r = runCatching(work)
        main.post { if (over.compareAndSet(false, true)) done(r) }
    }
}

/**
 * The AI workspace of Etesian Messaging, as the desktop menu shows and fills it (Messaging's docs/workspace-api.md). Everything here is for the main
 * thread and comes back to it; the calls themselves are made elsewhere, with a time limit. Without Messaging, with one that has no such thing or does
 * not let this application in, or while the workspace is off, [state] is null and the menu shows nothing of it.
 */
class AiClient(private val way: AiWay, private val main: AiMain) {
    companion object {
        const val READ_MS = 6_000L
        const val DO_MS = 15_000L
        /** A file is copied while it is waited for. */
        const val FILE_MS = 185_000L
        private const val AGAIN_MS = 5_000L
        /** How long nothing may be heard of an answer that is being written before it is looked at again. */
        const val STILL_MS = 4_000L
        const val ACTION_OPEN = "com.bompotis.etesian.messaging.AI_WORKSPACE"

        @Volatile private var made: AiClient? = null
        fun get(ctx: Context): AiClient = made ?: synchronized(this) { made ?: AiClient(PhoneWay(ctx.applicationContext), PhoneMain()).also { made = it } }
        /** For tests on a device. */
        internal fun use(c: AiClient?) { made = c }
    }

    private val reads = AiLane("ai-reads", main)
    private val acts = AiLane("ai-acts", main)
    private val looks = AiLane("ai-faces", main)
    private val listeners = LinkedHashSet<() -> Unit>()

    /** What is in it, while it is on. */
    var state: AiState? = null; private set
    var answer: AiAnswer? = null; private set
    /** Messaging did not answer when it was last asked: what is shown may be old. */
    var silent = false; private set
    var found: AiWay.Found? = null; private set
    /** Messaging said that the workspace is off, which is more than that it can't be asked now. */
    var off = false; private set

    /** While Messaging was as this says, it had nothing for this application or was off; it is asked again when it says so or is another one. */
    private var nothing: AiWay.Found? = null
    private var watched: AiWay.Found? = null
    private var open = false
    /** Since when the answer is on the screen; 0: it is not. */
    private var showing = 0L
    private var asking = false
    private var again = false

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it() }

    /** The desktop menu is there, or gone. */
    fun menu(shown: Boolean) {
        open = shown
        // what failed before may be tried again
        if (shown) { loading.clear(); refresh() } else show(false)
    }

    /** The answer is on the screen, or not any more. Messaging then leaves out its notification. */
    fun show(yes: Boolean) {
        if (yes == showing > 0) return
        val now = main.now()
        showing = if (yes) now else 0
        if (yes) { if (state != null) refresh(); return }
        val to = found ?: return
        // with the time: a call from before that is still on its way does not turn it on again
        reads.run(READ_MS, { way.call(to, "workspace/hide", JSONObject().put("at", now).toString()) }) {}
    }

    private class Read(val found: AiWay.Found?, val state: AiState?, val answer: AiAnswer?, val no: AiNo? = null)

    /** Asks what is there now. */
    fun refresh() {
        if (!open) return
        if (asking) { again = true; return }
        asking = true; again = false
        val skip = nothing; val shows = showing
        reads.run(READ_MS, {
            val to = way.find()
            if (to == null) Read(null, null, null)
            else if (to == skip) Read(to, null, null)
            else {
                main.post { watch(to) }
                try {
                    val s = AiState.of(JSONObject(ask(to, "workspace/state")))
                    Read(to, s, if (s.on) AiAnswer.of(JSONObject(ask(to, "workspace/answer", null, shows))) else null)
                } catch (e: AiNo) { Read(to, null, null, e) }
            }
        }) { r ->
            asking = false
            val got = r.getOrNull() ?: Read(found, null, null, r.exceptionOrNull() as? AiNo ?: AiNo(AiNo.Why.FAILED))
            take(got)
            if (again) refresh()
        }
    }

    private fun take(r: Read) {
        found = r.found
        off = r.state?.on == false || r.no?.why == AiNo.Why.OFF
        when {
            r.state?.on == true -> { state = r.state; answer = r.answer; silent = false; nothing = null }
            // it is there and did not answer: what was seen last stays, with a word on it
            r.no != null && r.no.why in setOf(AiNo.Why.SILENT, AiNo.Why.FAILED) && state != null -> {
                if (!silent) main.later(AGAIN_MS) { if (silent) { silent = false; refresh() } }
                silent = true
            }
            else -> {
                state = null; answer = null; silent = false
                // off, refused or too old: it would say the same again. One the user does not let in, or that hung, may be asked when the menu is opened next
                if (r.found != null && (r.no == null || r.no.why in setOf(AiNo.Why.REFUSED, AiNo.Why.OLD, AiNo.Why.OFF))) nothing = r.found
            }
        }
        changed()
        still()
    }

    /** Messaging says when an answer goes on, but not when it was ended in the middle of one: "Writing" would stay for ever. */
    private var beat = 0
    private fun still() {
        val mine = ++beat
        if (open && !silent && (state?.writing == true || answer?.state == "writing")) main.later(STILL_MS) { if (beat == mine) refresh() }
    }

    private fun watch(to: AiWay.Found) {
        if (watched?.authority == to.authority) return
        watched = to
        way.watch(to) { what -> if (what == "state") nothing = null; refresh() }
    }

    /** Messaging was installed, updated or removed. */
    fun installed() { nothing = null; refresh() }

    /** Another process may have been ended for no reason of its own: it is asked once more. */
    private fun ask(to: AiWay.Found, method: String, arg: String? = null, shows: Long = 0): String {
        val r = call(to, method, arg, shows)
        return r.result ?: throw AiNo(AiNo.Why.FAILED)
    }
    private fun call(to: AiWay.Found, method: String, arg: String?, shows: Long = 0, twice: Boolean = true): AiWay.Reply {
        val r = try { way.call(to, method, arg, shows) }
            catch (e: SecurityException) { throw AiNo(AiNo.Why.REFUSED) }
            catch (e: DeadObjectException) { if (twice) return call(to, method, arg, shows, false) else throw AiNo(AiNo.Why.SILENT) }
        r.error?.let { throw AiNo.of(it) }
        return r
    }

    /** Does [method]; [done] is told what came of it. What reads or adds may be asked twice, but nothing that is said or opened. */
    private fun act(method: String, arg: JSONObject?, limitMs: Long = DO_MS, twice: Boolean = true, done: (Result<AiWay.Reply>) -> Unit) {
        val to = found ?: return done(Result.failure(AiNo(AiNo.Why.GONE)))
        acts.run(limitMs, { call(to, method, arg?.toString(), twice = twice) }) { r ->
            if ((r.exceptionOrNull() as? AiNo)?.why.let { it == AiNo.Why.OFF || it == AiNo.Why.REFUSED || it == AiNo.Why.NOT_ALLOWED }) nothing = null
            refresh(); done(r)
        }
    }

    // ---- what the user does ----

    fun ask(text: String, done: (Result<Unit>) -> Unit) = act("workspace/ask", JSONObject().put("text", text), twice = false) { r -> done(r.map { }) }
    fun stop(done: (Result<Unit>) -> Unit = {}) = act("workspace/stop", null) { r -> done(r.map { }) }
    /** What [button] opens, for the tap that asked for it. */
    fun open(button: String, done: (Result<PendingIntent>) -> Unit) = act("workspace/open", JSONObject().put("button", button), twice = false) { r ->
        done(r.mapCatching { it.intent ?: throw AiNo(AiNo.Why.FAILED) })
    }

    fun addAgents(ids: List<String>, done: (Result<Unit>) -> Unit) = act("workspace/add", JSONObject().put("agents", JSONArray(ids))) { r -> done(r.map { }) }
    fun addApp(pkg: String, done: (Result<Unit>) -> Unit) = act("workspace/add", JSONObject().put("app", pkg)) { r -> done(r.map { }) }
    fun addText(text: String, title: String, from: String, note: String, done: (Result<Unit>) -> Unit) =
        act("workspace/add", JSONObject().put("text", text).put("title", title).put("from", from).put("note", note)) { r -> done(r.map { }) }
    /** Messaging may read the file for as long as the call takes. */
    fun addFile(uri: String, done: (Result<Unit>) -> Unit) = act("workspace/add", JSONObject().put("uri", uri), FILE_MS) { r -> done(r.map { }) }

    fun removeAgent(id: String, done: (Result<Unit>) -> Unit) = act("workspace/remove", JSONObject().put("agent", id)) { r -> done(r.map { }) }
    fun removeApp(pkg: String, done: (Result<Unit>) -> Unit) = act("workspace/remove", JSONObject().put("app", pkg)) { r -> done(r.map { }) }
    fun removeItem(id: String, done: (Result<Unit>) -> Unit) = act("workspace/remove", JSONObject().put("item", id)) { r -> done(r.map { }) }

    /** Every agent of the user, for the question when Messaging is dropped. */
    fun agents(done: (Result<List<AiAgent>>) -> Unit) = act("workspace/agents", null, READ_MS) { r -> done(r.mapCatching { AiState.agents(JSONObject(it.result.orEmpty())) }) }

    /** The applications with a smart feature. Each of them is asked what it offers, so this may take longer than the rest. */
    fun offering(done: (Result<List<AiApp>>) -> Unit) = act("workspace/apps", null) { r -> done(r.mapCatching { AiState.apps(JSONObject(it.result.orEmpty())) }) }

    private val faces = LinkedHashMap<String, Bitmap>()
    private val loading = HashSet<String>()
    /** The picture at [address], once it is there; it is asked for otherwise, and [listen]ers are told. */
    fun face(address: String): Bitmap? {
        faces[address]?.let { return it }
        val to = found ?: return null
        if (address.isEmpty() || !loading.add(address)) return null
        looks.run(READ_MS, { way.face(to, address) }) { r ->
            val b = r.getOrNull()
            // one that could not be read is asked for again when the menu is opened next
            if (b != null) { faces[address] = b; loading -= address; while (faces.size > 40) faces.remove(faces.keys.first()); changed() }
        }
        return null
    }
}

internal class PhoneMain : AiMain {
    private val h = Handler(Looper.getMainLooper())
    override fun post(f: () -> Unit) { h.post(f) }
    override fun later(ms: Long, f: () -> Unit) { h.postDelayed(f, ms) }
    override fun now() = android.os.SystemClock.elapsedRealtime()
}

/** Messaging on this phone, in the ROM or on its own. An unstable client each time: when Messaging is ended in the middle, home is not. */
internal class PhoneWay(private val ctx: Context) : AiWay {
    companion object {
        /** Messaging's application ids, the ROM's first. */
        val MESSAGING = listOf("com.android.messaging", "com.bompotis.etesian.messaging")
        private const val SUFFIX = ".workspace"
    }

    /** Says that this process is there: when it ends, so does the showing. */
    private val token: IBinder = Binder()

    override fun find(): AiWay.Found? {
        val pm = ctx.packageManager
        return MESSAGING.firstNotNullOfOrNull { pkg ->
            val p = pm.resolveContentProvider(pkg + SUFFIX, 0)?.takeIf { it.packageName == pkg } ?: return@firstNotNullOfOrNull null
            if (!ours(pkg)) return@firstNotNullOfOrNull null
            val i = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() ?: return@firstNotNullOfOrNull null
            AiWay.Found(pkg, p.authority.substringBefore(';'), "${i.firstInstallTime}/${i.lastUpdateTime}")
        }
    }

    /** Only Etesian's own is given anything: signed with the same key as this, or both part of the system image. Another could have taken the name first. */
    private fun ours(pkg: String): Boolean = runCatching {
        val pm = ctx.packageManager
        fun system(p: String) = pm.getApplicationInfo(p, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        pm.checkSignatures(ctx.packageName, pkg) == android.content.pm.PackageManager.SIGNATURE_MATCH || system(pkg) && system(ctx.packageName)
    }.getOrDefault(false)

    private fun uri(to: AiWay.Found, path: String = ""): Uri = Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(to.authority).path(path).build()

    override fun call(to: AiWay.Found, method: String, arg: String?, showing: Long): AiWay.Reply {
        val c = ctx.contentResolver.acquireUnstableContentProviderClient(uri(to)) ?: throw AiNo(AiNo.Why.GONE)
        val file = arg?.let { runCatching { JSONObject(it).optString("uri") }.getOrNull() }?.ifEmpty { null }?.let(Uri::parse)
        try {
            if (file != null) ctx.grantUriPermission(to.pkg, file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val b = c.call(method, arg, if (showing > 0) Bundle().apply { putBinder("showing", token); putLong("since", showing) } else null) ?: throw AiNo(AiNo.Why.OLD)
            return AiWay.Reply(b.getString("result"), b.getString("error"), if (method == "workspace/open") intent(b) else null)
        } finally {
            if (file != null) runCatching { ctx.revokeUriPermission(to.pkg, file, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            c.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun intent(b: Bundle): PendingIntent? =
        if (android.os.Build.VERSION.SDK_INT >= 33) b.getParcelable("intent", PendingIntent::class.java) else b.getParcelable("intent")

    override fun face(to: AiWay.Found, address: String): Bitmap? {
        val u = Uri.parse(address).takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority == to.authority } ?: return null
        val c = ctx.contentResolver.acquireUnstableContentProviderClient(u) ?: return null
        return try { c.openFile(u, "r")?.let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use(BitmapFactory::decodeStream) } } finally { c.close() }
    }

    private var observer: ContentObserver? = null
    override fun watch(to: AiWay.Found, told: (String) -> Unit) {
        val cr = ctx.contentResolver
        observer?.let { cr.unregisterContentObserver(it) }
        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean, uri: Uri?) { told(uri?.lastPathSegment.orEmpty()) }
        }.also { o -> listOf("state", "answer").forEach { p -> runCatching { cr.registerContentObserver(uri(to, p), false, o) } } }
    }
}
