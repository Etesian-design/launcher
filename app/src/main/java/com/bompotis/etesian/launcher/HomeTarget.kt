package com.bompotis.etesian.launcher

/**
 * What a gesture on the home screen does ([HomeGestures]: double tap, pinch; [HomeSwipes]: two and three finger
 * swipes): one of the gesture deck's actions and shortcuts, or a place to open.
 *
 * Stored as one word ([id]): an action's own id ("torch", as the swipes always stored it), "view:events" or
 * "view:widgets#1" (a deck card), "search", "settings", "app:package/class".
 */
sealed class HomeTarget {
    abstract val id: String

    /** One of the deck's actions or shortcuts ([HomeSwipes.CHOICES]). */
    data class Act(val action: GestureDeck.Action) : HomeTarget() { override val id get() = action.id }
    /** A home view, by its card: shown only while the card is on the deck or on an edge swipe. */
    data class View(val card: GestureDeck.Card) : HomeTarget() { override val id get() = "$VIEW$card" }
    /** The Applications view with its search open. */
    object Search : HomeTarget() { override val id get() = "search" }
    /** Etesian settings. */
    object Settings : HomeTarget() { override val id get() = "settings" }
    /** An application, by its launcher activity ("package/class"). */
    data class App(val component: String) : HomeTarget() { override val id get() = "$APP$component" }

    companion object {
        private const val VIEW = "view:"
        private const val APP = "app:"
        /** A component as the lists store it: no separator of theirs (`,` `=` `;`) and no space. */
        private val COMPONENT = Regex("[A-Za-z0-9._$]+/[A-Za-z0-9._$]+")

        /** Null for anything unreadable, and for the actions a home gesture never runs (Close app, Back). */
        fun of(id: String?): HomeTarget? = when {
            id.isNullOrEmpty() -> null
            id == Search.id -> Search
            id == Settings.id -> Settings
            id.startsWith(VIEW) -> card(id.removePrefix(VIEW))?.let(::View)
            id.startsWith(APP) -> id.removePrefix(APP).takeIf { COMPONENT.matches(it) }?.let(::App)
            else -> GestureDeck.Action.of(id)?.takeIf { it in HomeSwipes.CHOICES }?.let(::Act)
        }

        private fun card(s: String): GestureDeck.Card? {
            val parts = s.split('#', limit = 2)
            val type = GestureDeck.Type.of(parts[0]) ?: return null
            if (!type.multi) return if (parts.size == 1) GestureDeck.Card(type) else null
            return GestureDeck.Card(type, parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null)
        }

        /** `key=id` entries, comma separated: how [HomeSwipes] and [HomeGestures] keep their choices. */
        fun parseMap(s: String?): Map<String, HomeTarget> = s.orEmpty().split(',').mapNotNull { e ->
            val (k, v) = e.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            k to (of(v) ?: return@mapNotNull null)
        }.toMap()

        fun serialiseMap(m: Map<String, HomeTarget>) = m.entries.joinToString(",") { "${it.key}=${it.value.id}" }
    }
}
