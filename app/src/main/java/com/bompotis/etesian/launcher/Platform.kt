package com.bompotis.etesian.launcher

import android.os.Bundle

/**
 * Hooks filled in by the ROM-only code in app/src/platform, so the rest of the launcher
 * can use it without depending on internal APIs. Null in the plain Gradle build.
 */
object Platform {
    /**
     * Launch options for starting an application the N9 way: no splash, and [onReady] is called
     * when the application has drawn and starts sliding in.
     */
    /** Desktop launch options run by the platform: (display or null to keep it, fade a new window in). */
    @Volatile var deskOptions: ((Int?, Boolean) -> Bundle)? = null
    @Volatile var deskFrom: ((Int?, android.graphics.Rect) -> Bundle)? = null

    @Volatile var launchOptions: ((onReady: () -> Unit) -> Bundle)? = null

    /** Launch options that restore a task with the N9 slide-in. */
    @Volatile var restoreOptions: (() -> Bundle)? = null
    /** The carousel's restore: the application's window grows from that rectangle (screen pixels) to full screen. */
    @Volatile var zoomOptions: ((android.graphics.Rect) -> Bundle)? = null

    /** An application starting from its own home view ([AppPanePage]): as [launchOptions], growing from that rectangle. */
    @Volatile var zoomLaunch: ((android.graphics.Rect, onReady: () -> Unit) -> Bundle)? = null

    /**
     * True while an edge swipe is in progress. Android hands the rest of that touch to home
     * once the app starts moving away; home must not treat it as its own swipe.
     */
    @Volatile var edgeGestureActive = false

    /** Home's content view, scaled/dimmed by the N9 unlock animation. Main thread only. */
    var homeContent: android.view.View? = null

    /** Puts two tasks side by side in split screen, the first on the left/top. */
    @Volatile var splitTasks: ((first: Int, second: Int) -> Boolean)? = null

    /** The split-screen pair (top/left task, bottom/right task), if there is one. */
    @Volatile var splitPair: (() -> Pair<Int, Int>?)? = null

    /** Takes a split pair apart; [top] stays in front. */
    @Volatile var unsplit: ((top: Int) -> Boolean)? = null

    /** Brings a task back as a floating window over whatever is showing. */
    @Volatile var popupTask: ((taskId: Int) -> Boolean)? = null
    /** A right-click on the empty desktop: the shell's menu at (x, y) on the activity's display. */
    @Volatile var desktopMenu: ((activity: android.app.Activity, x: Float, y: Float, addWidget: () -> Unit) -> Unit)? = null
    /** The shell's menu with plain rows (label, drawable or 0, destructive, action), at (x, y) on the activity's display. */
    @Volatile var shellMenu: ((activity: android.app.Activity, x: Float, y: Float, rows: List<MenuRow>) -> Unit)? = null
    class MenuRow(val label: String, val icon: Int = 0, val destructive: Boolean = false, val action: () -> Unit)

    /** A workspace (Android's desk) on a display: its id, and its windows as fractions of the display (l, t, r, b). */
    /** A workspace: its windows' shapes and tasks, or `full`, the package of the app that fills it in full screen. */
    class Desk(val id: Int, val windows: List<android.graphics.RectF>, val full: String? = null, val tasks: List<Int> = emptyList())

    /** The desktop's workspaces (21-desktop.md, Workspaces), from the shell. Null in the Gradle build. */
    interface Workspaces {
        /** The display's workspaces in order, and the current one's id; null when it has none. */
        fun desks(displayId: Int): Pair<List<Desk>, Int>?
        fun activate(deskId: Int)
        /** The workspaces of every display. */
        fun all(): List<Desk>
        /** A new, empty workspace; [made] is told its id, or null when there is none after a while. */
        fun create(displayId: Int, made: ((Int?) -> Unit)? = null)
        fun remove(deskId: Int)
        /** Moves a window to a workspace (dropped on its card). */
        fun moveTask(taskId: Int, deskId: Int)
        /** Switches to a workspace and then does [then]: a window opened by it opens there. */
        fun inside(deskId: Int, then: () -> Unit)
        /** Called on the main thread whenever workspaces come, go or change. */
        var onChanged: (() -> Unit)?
    }
    @Volatile var workspaces: Workspaces? = null
}
