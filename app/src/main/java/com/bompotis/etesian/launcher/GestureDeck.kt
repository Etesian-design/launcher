package com.bompotis.etesian.launcher

/**
 * The gesture deck (Etesian settings → Gestures, 2026-11-25, owner): the home screen's views as an ordered deck of
 * cards, and the four edge swipes as hooks, each with at most one card and any actions. One setting replaces the old
 * view switches, "After swiping an app away", "Only from …", "Back by swiping in" and "Swipe down for the status menu".
 * Storybook: OS/Gesture deck (etesian-design src/shell/parts/gestureDeck.ts holds the same rules).
 *
 * - A fresh phone is the N9: Events, Applications, Task list; Close app on the top swipe; nothing else.
 * - An empty hook does what the N9 does: from an app, every edge lands on the task list (the top also closes it).
 * - A deck card on a hook: from an app the swipe lands there; on the home screen it does nothing.
 * - A card not on the deck, on a hook: a view only that swipe opens, like an app but never in the task list; its own
 *   swipe again goes home.
 * - The same card may sit on several hooks; each Widgets card has its own widgets ([Card.variant]).
 * - Status menu is a view and an action in one, top only; it replaces the status-bar tap.
 * - Back is alone on its hook (no card, no other action), on any edge: the swipe is a back gesture, the app stays
 *   (2026-11-26, owner: the only gesture system is the N9's, so Android's back swipe is this). Dropped on a hook it
 *   clears it; anything dropped on a Back hook replaces it, as for Status menu.
 * - Applications and the task list are always on the deck or a hook.
 * - One card does not loop; two or more do.
 *
 * Stored as one string: `cards;top;left;right;bottom`, cards `type[#variant],…`, a hook `card|action+action`.
 */
data class GestureDeck(val cards: List<Card>, val hooks: Map<Edge, Hook>) {

    enum class Type(val id: String, val title: String) {
        EVENTS("events", "Events"), APPS("apps", "Applications"), TASKS("tasks", "Task list"),
        WIDGETS("widgets", "Widgets"), GLANCE("glance", "Glance news");
        val required get() = this == APPS || this == TASKS
        val multi get() = this == WIDGETS
        companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
    }

    /** Run at the end of the swipe; they never change where it lands. [STATUS] is also a view, top only. */
    enum class Action(val id: String, val title: String) {
        CLOSE("close", "Close app"), STATUS("status", "Status menu"), BACK("back", "Back"),
        PREVIOUS("previous", "Previous app"), LOCK("lock", "Lock screen"), SCREENSHOT("screenshot", "Screenshot"),
        TORCH("torch", "Torch"), SILENT("silent", "Silent"), ONE_HAND("onehand", "Single hand"),
        ROTATION("rotation", "Rotation lock"), MEDIA("media", "Play / pause");
        companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
    }

    enum class Edge(val id: String) { TOP("top"), LEFT("left"), RIGHT("right"), BOTTOM("bottom") }

    data class Card(val type: Type, val variant: Int = 0) {
        override fun toString() = if (type.multi) "${type.id}#$variant" else type.id
    }

    data class Hook(val card: Card? = null, val actions: List<Action> = emptyList()) {
        val empty get() = card == null && actions.isEmpty()
        val status get() = Action.STATUS in actions
        val back get() = Action.BACK in actions
        /** Status menu or Back: an action that is the hook's only content. */
        val alone get() = status || back
    }

    fun hook(e: Edge) = hooks[e] ?: Hook()
    fun onDeck(c: Card) = cards.any { it == c || (it.type == c.type && !c.type.multi) }
    fun placed(t: Type) = cards.any { it.type == t } || hooks.values.any { it.card?.type == t }
    val missing get() = Type.entries.filter { it.required && !placed(it) }
    val valid get() = missing.isEmpty() && cards.isNotEmpty()
    val loops get() = cards.size > 1
    val statusOnTop get() = hook(Edge.TOP).status
    /** Views only a swipe opens, by edge. */
    val swipeOnly get() = hooks.filterValues { it.card != null && !onDeck(it.card) }.mapValues { it.value.card!! }

    /** Where a swipe from [e] goes. [where] is null on a deck view, otherwise "app" or the swipe-only card showing. */
    sealed class Result {
        object Nothing : Result()
        object StatusMenu : Result()
        data class DeckView(val card: Card) : Result()
        data class SwipeView(val card: Card) : Result()
        /** The N9: the task list ([tasks]), or home as from any app (a swipe-only view's own swipe again). */
        data class N9(val tasks: Boolean) : Result()
    }

    fun swipe(e: Edge, onHome: Boolean, showing: Card? = null): Result {
        val h = hook(e)
        if (h.status) return Result.StatusMenu
        val c = h.card
        if (c != null) {
            if (onDeck(c)) return if (onHome) Result.Nothing else Result.DeckView(c)
            if (showing == c) return Result.N9(tasks = false)
            return Result.SwipeView(c)
        }
        if (onHome) return Result.Nothing
        return Result.N9(tasks = true)
    }

    /** The actions a swipe from [e] runs; Close app only when something is open. */
    fun actions(e: Edge, inApp: Boolean) = hook(e).actions.filter { it != Action.STATUS && (it != Action.CLOSE || inApp) }

    fun serialise() = buildString {
        append(cards.joinToString(","))
        for (e in Edge.entries) {
            val h = hook(e)
            append(';').append(h.card?.toString() ?: "").append('|').append(h.actions.joinToString("+") { it.id })
        }
    }

    // Changes, each keeping the rules (a change that would break one returns the deck unchanged).
    fun withCards(list: List<Card>) = copy(cards = list)
    fun withHook(e: Edge, h: Hook) = copy(hooks = if (h.empty) hooks - e else hooks + (e to h))   // empty hooks are never stored
    fun addAction(e: Edge, a: Action): GestureDeck {
        val h = hook(e)
        if (a == Action.STATUS) return if (e == Edge.TOP) withHook(e, Hook(null, listOf(Action.STATUS))) else this
        if (a == Action.BACK) return withHook(e, Hook(null, listOf(Action.BACK)))
        if (a in h.actions) return this
        return withHook(e, if (h.alone) Hook(null, listOf(a)) else h.copy(actions = h.actions + a))
    }
    fun removeAction(e: Edge, a: Action) = withHook(e, hook(e).copy(actions = hook(e).actions - a))
    fun setHookCard(e: Edge, c: Card?) = withHook(e, if (hook(e).alone) Hook(c) else hook(e).copy(card = c))
    fun nextWidgets(): Int {
        val used = (cards + hooks.values.mapNotNull { it.card }).filter { it.type == Type.WIDGETS }.map { it.variant }.toSet()
        return generateSequence(0) { it + 1 }.first { it !in used }
    }

    companion object {
        val N9 = GestureDeck(
            listOf(Card(Type.EVENTS), Card(Type.APPS), Card(Type.TASKS)),
            mapOf(Edge.TOP to Hook(null, listOf(Action.CLOSE))),
        )

        fun parse(s: String?): GestureDeck {
            if (s.isNullOrBlank()) return N9
            val parts = s.split(';')
            val cards = parts[0].split(',').mapNotNull(::card)
            val hooks = Edge.entries.mapIndexedNotNull { i, e ->
                val p = parts.getOrNull(i + 1) ?: return@mapIndexedNotNull null
                val (c, a) = p.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val acts = a.split('+').mapNotNull { Action.of(it) }.filter { it != Action.STATUS || e == Edge.TOP }
                // an alone action from an older deck keeps the hook to itself
                e to acts.firstOrNull { it == Action.STATUS || it == Action.BACK }?.let { Hook(null, listOf(it)) }.let { it ?: Hook(card(c), acts) }
            }.toMap().filterValues { !it.empty }
            val d = GestureDeck(cards.distinctBy { if (it.type.multi) it.toString() else it.type.id }, hooks)
            return if (d.valid) d else N9
        }

        private fun card(s: String): Card? {
            if (s.isBlank()) return null
            val (t, v) = s.split('#', limit = 2).let { it[0] to it.getOrNull(1)?.toIntOrNull() }
            return Type.of(t)?.let { Card(it, if (it.multi) v ?: 0 else 0) }
        }
    }
}
