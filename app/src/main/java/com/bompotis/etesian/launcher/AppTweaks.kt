package com.bompotis.etesian.launcher

import org.json.JSONObject

/**
 * The user's choices about single applications in the grid, as plain values (no Android): the launcher reads them in
 * [AppRepository] and [AppsPage], the unit tests with fakes. Applications are named by their flattened component.
 */
object AppTweaks {
    /** A name or a search as it is compared: no capitals, no accents. */
    fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(MARKS, "")
    private val MARKS = Regex("\\p{Mn}+")

    // ---- hidden applications ----

    /** A stored set: one entry a line. */
    fun parseSet(stored: String?): Set<String> = stored.orEmpty().split('\n').filter { it.isNotEmpty() }.toSet()
    fun joinSet(set: Set<String>): String = set.sorted().joinToString("\n")

    fun withHidden(hidden: Set<String>, key: String, on: Boolean): Set<String> = if (on) hidden + key else hidden - key

    /** What the grid and its folders show: everything but the hidden. */
    fun <T> shown(items: List<T>, hidden: Set<String>, key: (T) -> String): List<T> = items.filter { key(it) !in hidden }

    /**
     * [saved] (what the grid shows now, in its new order) with the [hidden] entries of [before] back where they were:
     * each after the entry it followed. A hidden application keeps its place for when it is shown again.
     */
    fun keepPlaces(before: List<String>, saved: List<String>, hidden: Set<String>): List<String> {
        val out = saved.toMutableList()
        before.forEachIndexed { i, key ->
            if (key !in hidden || key in out) return@forEachIndexed
            val after = before.subList(0, i).lastOrNull { it in out }
            out.add(if (after == null) 0 else out.indexOf(after) + 1, key)
        }
        return out
    }

    /** What a search looks through: the grid's applications, and the hidden ones only when the user asked for them. */
    fun <T> searched(items: List<T>, hidden: Set<String>, findHidden: Boolean, key: (T) -> String): List<T> =
        if (findHidden) items else shown(items, hidden, key)

    // ---- an application's own name and icon ----

    /**
     * What the user gave one application in the grid's edit mode: a [name], an [icon], or both. The icon is
     * "pack:<package>:<drawable>" (one icon of an installed icon pack) or "image:<the picture, base64>".
     */
    data class Custom(val name: String? = null, val icon: String? = null)

    const val ICON_PACK = "pack:"
    const val ICON_IMAGE = "image:"

    fun packIcon(pack: String, drawable: String) = "$ICON_PACK$pack:$drawable"
    /** (package, drawable) of a pack icon, null for anything else. */
    fun packIconOf(icon: String?): Pair<String, String>? = icon?.takeIf { it.startsWith(ICON_PACK) }?.removePrefix(ICON_PACK)
        ?.let { it.substringBefore(':') to it.substringAfter(':', "") }?.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }
    fun imageIcon(base64: String) = "$ICON_IMAGE$base64"
    fun imageOf(icon: String?): String? = icon?.takeIf { it.startsWith(ICON_IMAGE) }?.removePrefix(ICON_IMAGE)?.takeIf { it.isNotEmpty() }

    /** component → its [Custom]; what can't be read is no choice at all. */
    fun parseCustom(stored: String?): Map<String, Custom> = runCatching {
        val o = JSONObject(stored.orEmpty().ifEmpty { "{}" })
        o.keys().asSequence().mapNotNull { key ->
            val c = o.optJSONObject(key) ?: return@mapNotNull null
            val custom = Custom(c.optString("name").takeIf { it.isNotBlank() }, c.optString("icon").takeIf { it.isNotBlank() })
            if (custom == Custom()) null else key to custom
        }.toMap()
    }.getOrDefault(emptyMap())

    fun storeCustom(custom: Map<String, Custom>): String = JSONObject().apply {
        custom.toSortedMap().forEach { (key, c) ->
            if (c != Custom()) put(key, JSONObject().apply { c.name?.let { put("name", it) }; c.icon?.let { put("icon", it) } })
        }
    }.toString()

    /** [name] for [key]; null, blank or the application's [original] name is "Reset": its own name again. */
    fun withName(custom: Map<String, Custom>, key: String, name: String?, original: String): Map<String, Custom> {
        val n = name?.trim()?.takeIf { it.isNotEmpty() && it != original }
        return with(custom, key, (custom[key] ?: Custom()).copy(name = n))
    }

    /** [icon] for [key]; null is "Reset": its own icon again. */
    fun withIcon(custom: Map<String, Custom>, key: String, icon: String?): Map<String, Custom> =
        with(custom, key, (custom[key] ?: Custom()).copy(icon = icon?.takeIf { it.isNotBlank() }))

    private fun with(custom: Map<String, Custom>, key: String, c: Custom) = if (c == Custom()) custom - key else custom + (key to c)

    /** The name the launcher shows for [key]: the user's, else the application's [original]. */
    fun label(custom: Map<String, Custom>, key: String, original: String): String = custom[key]?.name ?: original
    fun icon(custom: Map<String, Custom>, key: String): String? = custom[key]?.icon

    // ---- the names under the icons ----

    const val NAMES_SMALL = "small"
    const val NAMES_MEDIUM = "medium"
    const val NAMES_LARGE = "large"

    /** The names' size in sp: Medium is the grid's own size for its number of columns; Small and Large step from it. */
    fun nameSizeSp(columns: Int, size: String): Float {
        val medium = when {
            columns >= 6 -> 10.5f
            columns == 5 -> 11.5f
            else -> 12.5f
        }
        return when (size) {
            NAMES_SMALL -> medium - 1.5f
            NAMES_LARGE -> medium + 2f
            else -> medium
        }
    }

    // ---- the grid's order ----

    /** The user's own order, by dragging in edit mode: what the launcher always did. */
    const val ORDER_MINE = "mine"
    const val ORDER_AZ = "az"
    const val ORDER_OPENED = "opened"
    const val ORDER_USED = "used"
    const val ORDER_NEWEST = "newest"

    /**
     * The moves (from, to) that carry the cell at [from] to [to] while the cells that [stays] marks (folders) keep
     * their places: the applications flow around them, so a folder never slips away from the icon coming to it.
     */
    fun carry(from: Int, to: Int, stays: (Int) -> Boolean): List<Pair<Int, Int>> {
        if (from == to) return emptyList()
        // Taking the cell out moved each one passed by a step; the folders among them step back, the nearest to [to] first.
        return listOf(from to to) + if (from < to) (to - 1 downTo from + 1).filter(stays).map { it - 1 to it }
        else (to + 1 until from).filter(stays).map { it + 1 to it }
    }

    /** Whether [order] is the user's own: only then does dragging move things, and only then is the order saved. */
    fun ownOrder(order: String?) = order != ORDER_AZ && order != ORDER_OPENED && order != ORDER_USED && order != ORDER_NEWEST

    /**
     * One cell of the grid for ordering: an application, or a folder, which stands where its most used or newest
     * application would ([used]: how much it is used; [installed]: when it was installed; [opened]: when it was last
     * opened).
     */
    class Ranked<T>(val item: T, val label: String, val used: Long, val installed: Long, val opened: Long = 0L)

    /**
     * [cells], given in the user's own order, in [order]. Cells that are equal (never used, the same name) keep the
     * user's order between them; the user's own order, or one this version does not know, changes nothing.
     */
    fun <T> ordered(cells: List<Ranked<T>>, order: String?): List<T> = when (order) {
        ORDER_AZ -> cells.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        ORDER_OPENED -> cells.sortedByDescending { it.opened }
        ORDER_USED -> cells.sortedByDescending { it.used }
        ORDER_NEWEST -> cells.sortedByDescending { it.installed }
        else -> cells
    }.map { it.item }
}
