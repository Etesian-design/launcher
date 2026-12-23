package com.bompotis.etesian.launcher

import android.content.Context

/**
 * One and two finger gestures on the home screen (Etesian settings → Home screen and gestures): a double tap on empty
 * space, a pinch in and a pinch out, each doing one [HomeTarget] or nothing (the default: the home screen is then
 * exactly as without them).
 *
 * Where: the double tap wherever a view has empty space (Applications, the Widgets views, the task list); the pinches
 * in the Applications and Widgets views, which have no pinch of their own (the task list's pinch changes its layout).
 * Never while a view is being edited or searched.
 * Stored as one string: `gesture=target` entries, comma separated.
 */
object HomeGestures {
    const val KEY = "home_gestures"

    enum class Gesture(val id: String, val title: String) {
        DOUBLE_TAP("doubletap", "Double tap on empty space"), PINCH_IN("pinchin", "Pinch in"), PINCH_OUT("pinchout", "Pinch out")
    }

    fun parse(s: String?): Map<Gesture, HomeTarget> = HomeTarget.parseMap(s).mapNotNull { (k, v) ->
        (Gesture.entries.firstOrNull { it.id == k } ?: return@mapNotNull null) to v
    }.toMap()

    fun serialise(m: Map<Gesture, HomeTarget>) = HomeTarget.serialiseMap(m.mapKeys { it.key.id })

    /** What [g] does: nothing too for an action this install cannot do ([Offered.target]). */
    fun get(ctx: Context, g: Gesture): HomeTarget? = Offered.target(Capabilities.of(ctx), parse(Prefs.of(ctx).getString(KEY, null))[g])

    fun set(ctx: Context, g: Gesture, t: HomeTarget?) {
        val m = parse(Prefs.of(ctx).getString(KEY, null)).toMutableMap()
        if (t == null) m.remove(g) else m[g] = t
        Prefs.of(ctx).edit().putString(KEY, serialise(m)).apply()
    }
}
