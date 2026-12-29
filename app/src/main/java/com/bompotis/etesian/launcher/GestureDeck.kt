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
 * - Glance news and Smartspacer are other applications' views: each is there only while its application is installed
 *   (its card stays stored), at most once, and both may be on the deck together.
 * - Home (2026-12-22, owner): a free view of applications, folders and widgets ([HomePane]); like Widgets it can be
 *   added several times, each with its own contents. Not there until added.
 * - Application (2026-12-29, owner): one application with a view of its own ([AppPanes]), ROM only. Several times, each
 *   another application; on the deck only, never on a hook.
 * - Status menu is a view and an action in one, top only; it replaces the status-bar tap.
 * - Actions and shortcuts (2026-11-27, owner). An action runs at the end of the swipe and changes nothing else: it
 *   goes with a card and other actions (Close app). A shortcut replaces the swipe: it answers the finger at once (the
 *   status menu follows it; the others show their icon), letting go back where it began cancels it, and it is alone
 *   on its hook (no card, nothing else). Dropped on a hook a shortcut clears it; anything dropped on a shortcut's hook
 *   replaces it. Back is a shortcut on any edge: Android's back swipe (2026-11-26, the only gestures are the N9's).
 * - Two and three fingers (2026-11-27): each has its own hooks, the same as one finger's until changed; the deck's
 *   cards are one finger's.
 * - Applications are always on the deck or a hook. So is the task list where the system's own is Etesian's (the ROM);
 *   on another phone it may be left out: Android's own navigation is still there (2026-12-28, owner).
 * - One card does not loop; two or more do, but not while Smartspacer is among them (2026-12-23, owner): its page
 *   is left one way only, so the row stops at both ends, Smartspacer at the start and the last view at the end.
 * - Smartspacer on the deck is always the first view (2026-12-23, owner): its page belongs to Smartspacer's own window
 *   and can only be left by swiping one way. A stored deck with it elsewhere is read with it first ([smartspacerFirst]).
 *
 * Stored as one string: `cards;top;left;right;bottom`, cards `type[#variant],…`, a hook `card|action+action`.
 */
data class GestureDeck(val cards: List<Card>, val hooks: Map<Edge, Hook>, val needTasks: Boolean = true) {

    enum class Type(val id: String, val title: String) {
        EVENTS("events", "Events"), APPS("apps", "Applications"), TASKS("tasks", "Task list"),
        WIDGETS("widgets", "Widgets"), GLANCE("glance", "Glance news"), HOME("home", "Home"),
        SMARTSPACER("smartspacer", "Smartspacer"), APP("app", "Application");
        /** May be on the deck several times, each card with its own contents ([Card.variant]). */
        val multi get() = this == WIDGETS || this == HOME || this == APP
        /** Only ever on the deck, not on a hook. */
        val deckOnly get() = this == APP
        companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
    }

    /**
     * [shortcut] false: an action, run at the end of the swipe, never changing where it lands. True: a shortcut, the
     * swipe itself, alone on its hook. [STATUS] is top only.
     */
    enum class Action(val id: String, val title: String, val shortcut: Boolean) {
        CLOSE("close", "Close app", false), STATUS("status", "Status menu", true), BACK("back", "Back", true),
        PREVIOUS("previous", "Previous app", true), LOCK("lock", "Lock screen", true),
        SCREENSHOT("screenshot", "Screenshot", true), TORCH("torch", "Torch", true), SILENT("silent", "Silent", true),
        ONE_HAND("onehand", "Single hand", false), ROTATION("rotation", "Rotation lock", false),
        MEDIA("media", "Play / pause", false);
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
        /** The hook's shortcut, if it has one (then it is its only content). */
        val shortcut get() = actions.firstOrNull { it.shortcut }
        val alone get() = shortcut != null
    }

    fun hook(e: Edge) = hooks[e] ?: Hook()
    fun onDeck(c: Card) = cards.any { it == c || (it.type == c.type && !c.type.multi) }
    fun placed(t: Type) = cards.any { it.type == t } || hooks.values.any { it.card?.type == t }
    /** Whether [t] has to be somewhere: the task list only where [needTasks]. */
    fun required(t: Type) = t == Type.APPS || (t == Type.TASKS && needTasks)
    val missing get() = Type.entries.filter { required(it) && !placed(it) }
    val valid get() = missing.isEmpty() && cards.isNotEmpty()
    val loops get() = cards.size > 1 && cards.none { it.type == Type.SMARTSPACER }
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

    fun serialise() = cards.joinToString(",") + ";" + serialiseHooks()
    /** The hooks alone, `top;left;right;bottom`: two and three fingers' ([withHooks]). */
    fun serialiseHooks() = buildString {
        for (e in Edge.entries) {
            if (e != Edge.TOP) append(';')
            val h = hook(e)
            append(h.card?.toString() ?: "").append('|').append(h.actions.joinToString("+") { it.id })
        }
    }

    // Changes, each keeping the rules (a change that would break one returns the deck unchanged).
    fun withCards(list: List<Card>) = copy(cards = list)
    fun withHook(e: Edge, h: Hook) = copy(hooks = if (h.empty) hooks - e else hooks + (e to h))   // empty hooks are never stored
    fun addAction(e: Edge, a: Action): GestureDeck {
        val h = hook(e)
        if (a == Action.STATUS) return if (e == Edge.TOP) withHook(e, Hook(null, listOf(Action.STATUS))) else this
        if (a.shortcut) return withHook(e, Hook(null, listOf(a)))
        if (a in h.actions) return this
        return withHook(e, if (h.alone) Hook(null, listOf(a)) else h.copy(actions = h.actions + a))
    }
    fun removeAction(e: Edge, a: Action) = withHook(e, hook(e).copy(actions = hook(e).actions - a))
    fun setHookCard(e: Edge, c: Card?) = withHook(e, if (hook(e).alone) Hook(c) else hook(e).copy(card = c))
    /** The variant a new card of [t] gets (a type that can be added several times): the first not in use. */
    fun next(t: Type): Int {
        val used = (cards + hooks.values.mapNotNull { it.card }).filter { it.type == t }.map { it.variant }.toSet()
        return generateSequence(0) { it + 1 }.first { it !in used }
    }

    companion object {
        val N9 = GestureDeck(
            listOf(Card(Type.EVENTS), Card(Type.APPS), Card(Type.TASKS)),
            mapOf(Edge.TOP to Hook(null, listOf(Action.CLOSE))),
        )

        /** [d] with no card of [t], on the deck or on a hook: a view whose application is not installed. */
        fun without(d: GestureDeck, t: Type): GestureDeck =
            Edge.entries.fold(d.withCards(d.cards.filter { it.type != t })) { acc, e ->
                if (acc.hook(e).card?.type == t) acc.setHookCard(e, null) else acc
            }

        /** [cards] with Smartspacer's, if there is one, first; the others keep their order. */
        fun smartspacerFirst(cards: List<Card>): List<Card> =
            if (cards.firstOrNull()?.type == Type.SMARTSPACER) cards else cards.sortedBy { it.type != Type.SMARTSPACER }

        /** [needTasks]: false where the task list may be left out ([Offered.tasksRequired]). */
        fun parse(s: String?, needTasks: Boolean = true): GestureDeck {
            val fresh = N9.copy(needTasks = needTasks)
            if (s.isNullOrBlank()) return fresh
            val parts = s.split(';')
            val cards = parts[0].split(',').mapNotNull(::card)
            val d = GestureDeck(smartspacerFirst(cards.distinctBy { if (it.type.multi) it.toString() else it.type.id }), hooks(parts.drop(1)), needTasks)
            if (d.valid) return d
            // A setup from a phone that may do without the task list, on one that may not: the rest of it is kept.
            return if (d.cards.isNotEmpty() && d.missing == listOf(Type.TASKS)) d.withCards(d.cards + Card(Type.TASKS)) else fresh
        }

        /** [base]'s cards with the hooks [s] (`top;left;right;bottom`); [base] itself if they break a rule. */
        fun withHooks(base: GestureDeck, s: String?): GestureDeck {
            if (s == null) return base
            val d = base.copy(hooks = hooks(s.split(';')))
            return if (d.valid) d else base
        }

        private fun hooks(parts: List<String>): Map<Edge, Hook> =
            Edge.entries.mapIndexedNotNull { i, e ->
                val p = parts.getOrNull(i) ?: return@mapIndexedNotNull null
                val (c, a) = p.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val acts = a.split('+').mapNotNull { Action.of(it) }.filter { it != Action.STATUS || e == Edge.TOP }
                // a shortcut from an older deck (stored with a card or actions) keeps the hook to itself
                e to (acts.firstOrNull { it.shortcut }?.let { Hook(null, listOf(it)) } ?: Hook(card(c)?.takeUnless { it.type.deckOnly }, acts))
            }.toMap().filterValues { !it.empty }

        private fun card(s: String): Card? {
            if (s.isBlank()) return null
            val (t, v) = s.split('#', limit = 2).let { it[0] to it.getOrNull(1)?.toIntOrNull() }
            return Type.of(t)?.let { Card(it, if (it.multi) v ?: 0 else 0) }
        }
    }
}
