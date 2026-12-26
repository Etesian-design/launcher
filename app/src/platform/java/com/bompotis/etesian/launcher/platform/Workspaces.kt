package com.bompotis.etesian.launcher.platform

import android.app.ActivityTaskManager
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.android.wm.shell.desktopmode.DisplayDeskState
import com.android.wm.shell.desktopmode.IDesktopTaskListener
import com.android.wm.shell.desktopmode.api.IDesktopMode
import com.android.wm.shell.shared.desktopmode.DesktopModeTransitionSource
import com.bompotis.etesian.launcher.Platform

/**
 * The desktop's workspaces are Android's desks: the shell tells home which desks each display has and which is
 * active (IDesktopTaskListener); home creates, activates and removes them (IDesktopMode). The windows a card shows are
 * the desk's tasks (children of the desk's root task, whose id is the desk's).
 */
class Workspaces(private val ctx: android.content.Context) : Platform.Workspaces {
    private val main = Handler(Looper.getMainLooper())
    private val desks = HashMap<Int, MutableList<Int>>()     // display → desks in order
    private val active = HashMap<Int, Int>()                  // display → active desk
    override var onChanged: (() -> Unit)? = null
    /** A window dragged by its header: display, task, x, y, meta state, phase (0 move, 1 up, 2 cancel). */
    var onDrag: ((Int, Int, Float, Float, Int, Int) -> Unit)? = null

    private fun changed() = main.post { onChanged?.invoke() }

    val listener = object : DeskListenerBase() {
        override fun onWindowDrag(displayId: Int, taskId: Int, x: Float, y: Float, metaState: Int, phase: Int) {
            main.post { onDrag?.invoke(displayId, taskId, x, y, metaState, phase) }
        }
        override fun onListenerConnected(states: Array<out DisplayDeskState>, canCreateDesks: Boolean) {
            synchronized(desks) {
                desks.clear(); active.clear()
                states.forEach { s ->
                    desks[s.displayId] = s.deskIds.toMutableList()
                    if (s.activeDeskId >= 0) active[s.displayId] = s.activeDeskId else s.deskIds.firstOrNull()?.let { active[s.displayId] = it }
                }
            }
            changed()
        }
        override fun onDeskAdded(displayId: Int, deskId: Int) {
            synchronized(desks) {
                desks.getOrPut(displayId) { mutableListOf() }.let { if (deskId !in it) it += deskId }
                active.putIfAbsent(displayId, deskId)
            }
            main.post { waiting.firstOrNull { it.first == displayId }?.let { waiting -= it; it.second?.invoke(deskId) } }
            changed()
        }
        override fun onDeskRemoved(displayId: Int, deskId: Int) {
            synchronized(desks) {
                desks[displayId]?.remove(deskId)
                if (active[displayId] == deskId) desks[displayId]?.firstOrNull()?.let { active[displayId] = it } ?: active.remove(displayId)
            }
            changed()
        }
        override fun onActiveDeskChanged(displayId: Int, newActiveDesk: Int, oldActiveDesk: Int) {
            // -1 while home is in front: the Overview still shows the one the windows went back into.
            synchronized(desks) { if (newActiveDesk >= 0) active[displayId] = newActiveDesk }
            main.post { inside?.takeIf { it.first == newActiveDesk }?.let { inside = null; it.second() } }
            changed()
        }
        override fun onTasksVisibilityChanged(displayId: Int, visibleTasksCount: Int) { changed() }
        override fun onStashedChanged(displayId: Int, stashed: Boolean) {}
        override fun onTaskbarCornerRoundingUpdate(rounding: Boolean, displayId: Int) {}
        override fun onEnterDesktopModeTransitionStarted(transitionDuration: Int) {}
        override fun onExitDesktopModeTransitionStarted(transitionDuration: Int, shouldEndUpAtHome: Boolean) {}
        override fun onCanCreateDesksChanged(canCreateDesks: Boolean) {}
        override fun onTaskAppearingInDeskWithOverviewShowing(taskId: Int, displayId: Int, deskId: Int) { changed() }
    }

    private val shell: IDesktopMode? get() = ProxyService.desktopMode

    override fun desks(displayId: Int): Pair<List<Platform.Desk>, Int>? {
        val (ids, current) = synchronized(desks) { (desks[displayId]?.toList() ?: return null) to (active[displayId] ?: -1) }
        if (ids.isEmpty()) return null
        val size = ctx.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.let {
            android.graphics.Point().also { p -> @Suppress("DEPRECATION") it.getRealSize(p) }
        } ?: return null
        val tasks = runCatching { ActivityTaskManager.getInstance().getTasks(100) }.getOrDefault(emptyList())
        val cards = ids.map { id ->
            val here = tasks.filter { it.parentTaskId == id }.reversed()
            Platform.Desk(id, here.map { t ->
                val b = t.configuration.windowConfiguration.bounds
                RectF(b.left / size.x.toFloat(), b.top / size.y.toFloat(), b.right / size.x.toFloat(), b.bottom / size.y.toFloat())
            }, tasks = here.map { it.taskId })
        }
        // A window in true full screen (Super+F) leaves its desk: it is a workspace of its own (21-desktop.md), its
        // card the app's icon and name. Its id is the task's, negated, so activate() can tell it from a desk.
        val full = tasks.filter { t ->
            t.displayId == displayId && t.parentTaskId !in ids &&
                t.configuration.windowConfiguration.windowingMode == android.app.WindowConfiguration.WINDOWING_MODE_FULLSCREEN &&
                t.configuration.windowConfiguration.activityType == android.app.WindowConfiguration.ACTIVITY_TYPE_STANDARD &&
                t.topActivity?.packageName.let { it != null && it != ctx.packageName && it != "com.android.systemui" }
        }.reversed().map { t -> Platform.Desk(-t.taskId, emptyList(), t.topActivity!!.packageName) }
        val front = tasks.firstOrNull { it.displayId == displayId && it.isVisible }
        val cur = if (front != null && full.any { it.id == -front.taskId }) -front.taskId else current
        return cards + full to cur
    }

    override fun all(): List<Platform.Desk> = synchronized(desks) { desks.keys.toList() }.flatMap { desks(it)?.first.orEmpty() }

    /** The workspace after (or before) the current one on the display, if there is one. */
    fun step(displayId: Int, next: Boolean) {
        val (ids, cur) = synchronized(desks) { (desks[displayId]?.toList() ?: return) to active[displayId] }
        val i = ids.indexOf(cur)
        ids.getOrNull(if (next) i + 1 else i - 1)?.let { activate(it) }
    }

    override fun activate(deskId: Int) {
        if (deskId < 0) {   // a full-screen app's own workspace: bring the app to the front
            runCatching { ActivityTaskManager.getService().startActivityFromRecents(-deskId, null) }.onFailure { Log.w(TAG, "full", it) }
            return
        }
        runCatching { shell!!.activateDesk(deskId, null, -1, DesktopModeTransitionSource.UNKNOWN) }.onFailure { Log.w(TAG, "activate", it) }
    }

    /** Who waits for a new workspace, by display, in the order they asked: the shell says no more than that there is one. */
    private val waiting = mutableListOf<Pair<Int, ((Int?) -> Unit)?>>()

    override fun create(displayId: Int, made: ((Int?) -> Unit)?) {
        val w = displayId to made
        waiting += w
        // Android allows only so many: then none comes.
        main.postDelayed({ if (waiting.removeAll { it === w }) made?.invoke(null) }, 3000)
        runCatching { shell!!.createDesk(displayId) }.onFailure { Log.w(TAG, "create", it) }
    }

    private var inside: Pair<Int, () -> Unit>? = null

    override fun inside(deskId: Int, then: () -> Unit) {
        val w = deskId to then
        inside = w
        activate(deskId)
        // It was the current one already, and nothing changes.
        main.postDelayed({ if (inside === w) { inside = null; then() } }, 700)
    }

    override fun remove(deskId: Int) {
        if (deskId < 0) return
        runCatching { shell!!.removeDesk(deskId, DesktopModeTransitionSource.UNKNOWN) }.onFailure { Log.w(TAG, "remove", it) }
    }

    /** Etesian's own shell call (frameworks patch); by name, so home still builds against a stock shell. */
    override fun moveTask(taskId: Int, deskId: Int) {
        if (deskId < 0) return
        runCatching {
            val s = shell!!
            s.javaClass.getMethod("moveTaskToDesk", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(s, taskId, deskId)
        }.onFailure { Log.w(TAG, "moveTask", it) }
    }

    companion object { private const val TAG = "EtesianWorkspaces" }
}
