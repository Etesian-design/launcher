package com.bompotis.etesian.launcher

/**
 * The user's choices about single applications in the grid, as plain values (no Android): the launcher reads them in
 * [AppRepository] and [AppsPage], the unit tests with fakes. Applications are named by their flattened component.
 */
object AppTweaks {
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
}
