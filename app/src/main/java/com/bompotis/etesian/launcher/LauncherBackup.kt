package com.bompotis.etesian.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup and restore (Etesian settings → Backup and restore): the launcher's setup as one file, a zip.
 *
 *     manifest.json        format version, app version, edition ("rom" or "standalone"), when, what is inside
 *     prefs/<name>.json    one per SharedPreferences file: every key with its type, known to this version or not
 *     secure.json          the Settings.Secure "etesian_*" settings (the ROM keeps many of its choices there)
 *     widgets.json         widget id → its provider and host: ids do not carry to another install, the providers do
 *                          (the Widgets views' and the Home views' widgets are both host "page")
 *     files/<dir>/<name>   the pictures the launcher keeps itself (wallpapers and backgrounds, standby pictures)
 *
 * Plain streams in and out: the launcher's side is [Source] and [Target] ([BackupActivity] on a phone, fakes in the
 * unit tests). Both editions write and read the same file: what one edition does not know it keeps as it is, and
 * the secure settings are written only where the app may ([Target.canWriteSecure]).
 */
object LauncherBackup {
    /** Raised whenever a file of this version could not be read by an older launcher. */
    const val FORMAT = 1
    const val APP = "etesian-launcher"
    const val EXTENSION = "etesianbackup"
    const val EDITION_ROM = "rom"
    const val EDITION_STANDALONE = "standalone"

    const val HOST_PAGE = "page"
    const val HOST_BREEZE = "breeze"
    const val HOST_DESKTOP = "desktop"

    /** The Widgets views' file: "widget_items[_n]" = "id:cols:rows,…"; a widget still to be allowed has its provider here. */
    const val WIDGETS_PREFS = "widgets"
    const val WIDGET_PENDING = "widget_pending_"
    private val PAGE_ITEMS = Regex("widget_items(_\\d+)?")
    private const val DESKTOP_PREFS = "desktop"
    private const val DESKTOP_WIDGETS = "widgets"
    /** The launcher's own widgets keep their setup by widget id: file → its keys, the id in group 2. */
    private val OWN_WIDGET_KEYS = mapOf(
        "belle_shortcuts" to Regex("(w)(\\d+)(_\\d+)"),
        "belle_contacts" to Regex("(c)(\\d+)()"),
        "belle_classic" to Regex("(sw|webt|web|rss)(\\d+)()"),
    )

    /** State of this phone at this moment, not the user's setup: never saved, never restored. */
    private val PREFS_SKIPPED = setOf("running", "ghosts", "n9_defaults", "opens")
    private val SECURE_SKIPPED = setOf(
        "etesian_bg_version", "etesian_events_showing", "etesian_gestures", "etesian_glance_event", "etesian_ime_shown",
        "etesian_screen_record", "etesian_screen_recording", "etesian_single_hand", "etesian_test_reply",
        "etesian_toolbar_mode", "etesian_weather_now",
    )
    /** Personal and not the launcher's setup: the emergency card's medical details stay out of a plain file. */
    private const val SECURE_PRIVATE = "etesian_emergency_"
    const val SECURE_PREFIX = "etesian_"
    private val FILE_DIRS = setOf("backgrounds", "standby")
    private val SAFE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private const val MAX_JSON = 16 * 1024 * 1024

    fun prefsIncluded(name: String) = name !in PREFS_SKIPPED && SAFE_NAME.matches(name) && !name.startsWith("WebView")
    fun secureIncluded(key: String) = key.startsWith(SECURE_PREFIX) && key !in SECURE_SKIPPED && !key.startsWith(SECURE_PRIVATE)
    /** "backgrounds/light.png": one of the launcher's picture folders, a plain file name. */
    fun fileIncluded(path: String) = path.split('/').let { it.size == 2 && it[0] in FILE_DIRS && SAFE_NAME.matches(it[1]) }

    class BackupException(message: String) : Exception(message)

    class Widget(val provider: String, val host: String)

    /** A widget on the phone being restored to: its new id, and whether it is bound and set up (else a placeholder). */
    class Bound(val id: Int, val ready: Boolean)

    /** The launcher being saved. */
    interface Source {
        val appVersion: String
        val edition: String
        fun prefsFiles(): List<String>
        fun prefs(name: String): Map<String, Any?>
        /** Every Settings.Secure setting the app can read (empty where it can read none). */
        fun secure(): Map<String, String>
        /** "package/class" of the widget with this id, null when it is gone. */
        fun widgetProvider(id: Int): String?
        /** The launcher's own pictures, as "dir/name". */
        fun files(): List<String>
        fun open(path: String): InputStream
    }

    /** The launcher being restored to. Nothing is called before the whole file is read and found good. */
    interface Target {
        fun prefsFiles(): List<String>
        /** Replaces the whole file [name] with [values]. */
        fun writePrefs(name: String, values: Map<String, Any>)
        /** WRITE_SECURE_SETTINGS: the ROM edition. */
        val canWriteSecure: Boolean
        fun writeSecure(values: Map<String, String>)
        /** Frees every widget of the current setup. */
        fun clearWidgets()
        /** A new id for [widget], bound where Android allows it without asking; null when it can't have one. */
        fun bindWidget(widget: Widget): Bound?
        /** Somewhere to keep [path] until [commitFiles]; called while the file is still being read. */
        fun stageFile(path: String): OutputStream
        /** The staged pictures replace the launcher's own ([ok] false: the file was bad, drop them). */
        fun commitFiles(ok: Boolean)
    }

    class Summary(
        val format: Int, val appVersion: String, val edition: String, val created: Long,
        val settings: Int, val apps: Int, val folders: Int, val widgets: Int, val pictures: Int, val secure: Int,
    )

    class Result(val summary: Summary, val widgetsReady: Int, val widgetsWaiting: Int, val secureWritten: Boolean)

    // ---------------------------------------------------------------- save

    fun write(source: Source, out: OutputStream, now: Long = System.currentTimeMillis()) {
        val prefs = source.prefsFiles().filter(::prefsIncluded).distinct().sorted().associateWith { n ->
            source.prefs(n).filterValues { it != null }.mapValues { it.value!! }
        }
        val secure = source.secure().filterKeys(::secureIncluded).toSortedMap()
        val widgets = widgetsIn(prefs, source::widgetProvider)
        val files = source.files().filter(::fileIncluded).distinct().sorted()
        val manifest = JSONObject()
            .put("format", FORMAT).put("app", APP).put("appVersion", source.appVersion).put("edition", source.edition)
            .put("created", now)
            .put("contents", JSONObject().put("prefs", JSONArray(prefs.keys)).put("secure", secure.size)
                .put("widgets", widgets.size).put("files", files.size))
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
            entry("manifest.json", manifest.toString(2))
            prefs.forEach { (name, values) -> entry("prefs/$name.json", encodePrefs(values).toString(2)) }
            entry("secure.json", JSONObject().apply { secure.forEach { (k, v) -> put(k, v) } }.toString(2))
            entry("widgets.json", JSONObject().apply {
                widgets.forEach { (id, w) -> put(id.toString(), JSONObject().put("provider", w.provider).put("host", w.host)) }
            }.toString(2))
            files.forEach { path ->
                zip.putNextEntry(ZipEntry("files/$path"))
                source.open(path).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    // ---------------------------------------------------------------- read

    private class Content(
        val manifest: JSONObject, val prefs: Map<String, Map<String, Any>>, val secure: Map<String, String>,
        val widgets: Map<Int, Widget>, val files: Int,
    ) {
        val summary: Summary get() {
            val apps = prefs["apps"].orEmpty()
            return Summary(
                manifest.getInt("format"), manifest.optString("appVersion", "?"), manifest.optString("edition", "?"),
                manifest.optLong("created", 0L),
                settings = prefs.values.sumOf { it.size },
                apps = (apps["order"] as? String).orEmpty().split('\n').count { it.isNotEmpty() && !it.startsWith(GridEntry.KEY_PREFIX) },
                folders = runCatching { JSONObject(apps["folders"] as String).length() }.getOrDefault(0),
                widgets = widgets.size, pictures = files, secure = secure.size,
            )
        }
    }

    /**
     * Reads the whole file; [file] gets each picture as it passes. Throws [BackupException], in words for the user,
     * for anything that is not a backup this version can read: a newer format is refused, never half understood.
     */
    private fun read(input: InputStream, file: ((String) -> OutputStream)?): Content {
        var manifest: JSONObject? = null
        val prefs = sortedMapOf<String, Map<String, Any>>()
        var secure = emptyMap<String, String>()
        var widgets = emptyMap<Int, Widget>()
        var files = 0
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    when {
                        e.isDirectory -> {}
                        name == "manifest.json" -> manifest = JSONObject(text(zip))
                        name == "secure.json" -> secure = JSONObject(text(zip)).let { o ->
                            o.keys().asSequence().filter(::secureIncluded).associateWith { o.get(it).toString() }
                        }
                        name == "widgets.json" -> widgets = JSONObject(text(zip)).let { o ->
                            o.keys().asSequence().mapNotNull { k ->
                                val id = k.toIntOrNull() ?: return@mapNotNull null
                                val w = o.optJSONObject(k) ?: return@mapNotNull null
                                val provider = w.optString("provider").takeIf { '/' in it } ?: return@mapNotNull null
                                id to Widget(provider, w.optString("host", HOST_PAGE))
                            }.toMap()
                        }
                        name.startsWith("prefs/") && name.endsWith(".json") ->
                            name.removePrefix("prefs/").removeSuffix(".json").takeIf(::prefsIncluded)?.let { prefs[it] = decodePrefs(JSONObject(text(zip))) }
                        name.startsWith("files/") -> name.removePrefix("files/").takeIf(::fileIncluded)?.let { path ->
                            files++
                            file?.invoke(path)?.use { zip.copyTo(it) }
                        }
                        // Anything else is from a later version of this format: left alone.
                    }
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("This file can't be read as an Etesian launcher backup")
        }
        val m = manifest ?: throw BackupException("This file is not an Etesian launcher backup")
        if (m.optString("app") != APP) throw BackupException("This file is not an Etesian launcher backup")
        val format = m.optInt("format", 0)
        if (format < 1) throw BackupException("This file is not an Etesian launcher backup")
        if (format > FORMAT) throw BackupException("This backup was made by a newer Etesian launcher (${m.optString("appVersion", "?")}). Update the launcher to restore it")
        return Content(m, prefs, secure, widgets, files)
    }

    private fun text(zip: ZipInputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_JSON) throw BackupException("This file can't be read as an Etesian launcher backup")
        }
        return out.toString("UTF-8")
    }

    /** What a backup holds, to show before restoring; changes nothing. */
    fun inspect(input: InputStream): Summary = read(input, null).summary

    // ---------------------------------------------------------------- restore

    /** Replaces [target]'s setup with the backup in [input]. A file that can't be read throws before anything changes. */
    fun restore(input: InputStream, target: Target): Result {
        val content = try {
            read(input) { target.stageFile(it) }
        } catch (e: BackupException) {
            target.commitFiles(false)
            throw e
        }
        target.clearWidgets()
        val bound = content.widgets.mapNotNull { (old, w) -> target.bindWidget(w)?.let { old to it } }.toMap()
        val prefs = remapWidgets(content.prefs, content.widgets, bound)
        // The whole setup is replaced: a file of this launcher's that the backup does not have is emptied.
        (target.prefsFiles().filter(::prefsIncluded) - prefs.keys).forEach { target.writePrefs(it, emptyMap()) }
        prefs.forEach { (name, values) -> target.writePrefs(name, values) }
        val secure = target.canWriteSecure && content.secure.isNotEmpty()
        if (secure) target.writeSecure(content.secure)
        target.commitFiles(true)
        val onPages = content.widgets.filter { it.value.host == HOST_PAGE }.keys.mapNotNull { bound[it] }
        return Result(content.summary, bound.values.count { it.ready }, onPages.count { !it.ready }, secure)
    }

    // ---------------------------------------------------------------- widgets

    private fun ids(s: Any?, entries: Char) = (s as? String).orEmpty().split(entries).mapNotNull { it.substringBefore(':').toIntOrNull() }

    /** Every widget the saved setup places, with its provider: the part of a widget that another install can use. */
    fun widgetsIn(prefs: Map<String, Map<String, Any>>, provider: (Int) -> String?): Map<Int, Widget> {
        val out = sortedMapOf<Int, Widget>()
        prefs[WIDGETS_PREFS]?.let { p ->
            p.filterKeys { PAGE_ITEMS.matches(it) }.values.flatMap { ids(it, ',') }.forEach { id ->
                (provider(id) ?: p["$WIDGET_PENDING$id"] as? String)?.let { out[id] = Widget(it, HOST_PAGE) }
            }
        }
        // The Home views' widgets ([HomePane]): one that waits for the user has its provider on the item.
        paneWidgets(prefs).forEach { w -> (provider(w.widget) ?: w.pending)?.let { out[w.widget] = Widget(it, HOST_PAGE) } }
        prefs.filterKeys { it.endsWith("_preferences") }.values.flatMap { ids(it[Prefs.BREEZE_WIDGETS], ',') }
            .forEach { id -> provider(id)?.let { out[id] = Widget(it, HOST_BREEZE) } }
        ids(prefs[DESKTOP_PREFS]?.get(DESKTOP_WIDGETS), ';').forEach { id -> provider(id)?.let { out[id] = Widget(it, HOST_DESKTOP) } }
        return out
    }

    private fun paneWidgets(prefs: Map<String, Map<String, Any>>) = prefs[HomePane.PREFS].orEmpty().filterKeys(HomePane::isKey).values
        .flatMap { HomePane.parse(it as? String).items }.filter { it.kind == HomePane.Kind.WIDGET }

    /**
     * The saved preferences with every widget id replaced by its new one ([bound], by old id). On the Widgets views a
     * widget keeps its place and size whatever happened: one that is not [Bound.ready] becomes a placeholder, its
     * provider noted under [WIDGET_PENDING]. The Home views' widgets the same, the provider noted on the item. Elsewhere (Breeze's menu, the desktop) only ready widgets stay. The
     * launcher's own widgets keep their setup under the new id.
     */
    fun remapWidgets(prefs: Map<String, Map<String, Any>>, widgets: Map<Int, Widget>, bound: Map<Int, Bound>): Map<String, Map<String, Any>> {
        fun entries(s: Any?, sep: Char, placeholders: Boolean) = (s as? String).orEmpty().split(sep).mapNotNull { e ->
            val b = bound[e.substringBefore(':').toIntOrNull() ?: return@mapNotNull null] ?: return@mapNotNull null
            if (!b.ready && !placeholders) null else b.id.toString() + e.substring(e.indexOf(':').let { if (it < 0) e.length else it })
        }.joinToString(sep.toString())
        return prefs.mapValues { (name, values) ->
            val out = LinkedHashMap(values)
            if (name == WIDGETS_PREFS) {
                out.keys.removeAll { it.startsWith(WIDGET_PENDING) }
                values.keys.filter { PAGE_ITEMS.matches(it) }.forEach { k ->
                    out[k] = entries(values[k], ',', placeholders = true)
                    ids(values[k], ',').forEach { old ->
                        val b = bound[old] ?: return@forEach
                        if (!b.ready) widgets[old]?.let { out["$WIDGET_PENDING${b.id}"] = it.provider }
                    }
                }
            }
            if (name == HomePane.PREFS) values.filter { HomePane.isKey(it.key) && it.value is String }.forEach { (k, v) ->
                val pane = HomePane.parse(v as String)
                out[k] = pane.copy(items = pane.items.mapNotNull { i ->
                    if (i.kind != HomePane.Kind.WIDGET) return@mapNotNull i
                    val b = bound[i.widget] ?: return@mapNotNull null
                    i.copy(widget = b.id, pending = if (b.ready) null else widgets[i.widget]?.provider)
                }).serialise()
            }
            if (name.endsWith("_preferences") && values[Prefs.BREEZE_WIDGETS] is String)
                out[Prefs.BREEZE_WIDGETS] = entries(values[Prefs.BREEZE_WIDGETS], ',', placeholders = false)
            if (name == DESKTOP_PREFS && values[DESKTOP_WIDGETS] is String)
                out[DESKTOP_WIDGETS] = entries(values[DESKTOP_WIDGETS], ';', placeholders = false)
            OWN_WIDGET_KEYS[name]?.let { pattern ->
                values.forEach { (k, v) ->
                    val m = pattern.matchEntire(k) ?: return@forEach
                    out.remove(k)
                    bound[m.groupValues[2].toIntOrNull()]?.let { out[m.groupValues[1] + it.id + m.groupValues[3]] = v }
                }
            }
            out
        }
    }

    // ---------------------------------------------------------------- preference values

    /** Each value with its type, so an Int comes back an Int: {"key": {"t": "i", "v": 4}}. */
    fun encodePrefs(values: Map<String, Any>): JSONObject = JSONObject().apply {
        values.toSortedMap().forEach { (k, v) ->
            when (v) {
                is String -> put(k, JSONObject().put("t", "s").put("v", v))
                is Boolean -> put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> put(k, JSONObject().put("t", "f").put("v", v.toString()))
                is Set<*> -> put(k, JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }.sorted())))
            }
        }
    }

    /** A value of a type this version does not know is left out; every key it does know the type of is kept. */
    fun decodePrefs(o: JSONObject): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        o.keys().forEach { k ->
            val e = o.optJSONObject(k) ?: return@forEach
            runCatching {
                when (e.optString("t")) {
                    "s" -> e.getString("v")
                    "b" -> e.getBoolean("v")
                    "i" -> e.getInt("v")
                    "l" -> e.getLong("v")
                    "f" -> e.getString("v").toFloat()
                    "ss" -> e.getJSONArray("v").let { a -> List(a.length()) { a.getString(it) }.toSet() }
                    else -> null
                }
            }.getOrNull()?.let { out[k] = it }
        }
        return out
    }
}
