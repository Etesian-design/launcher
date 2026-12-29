package com.bompotis.etesian.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle

/**
 * Real task access, available when Etesian ships in the ROM signed with the platform key.
 * Platform-signed apps may call the hidden task APIs Launcher3 uses, so these go through
 * reflection to keep the app buildable against the public SDK.
 */
object SystemTasks {
    class Task(val id: Int, val pkg: String, val component: android.content.ComponentName? = null,
               /** The activity it was started with (an alias keeps its own name here), and whose it is. */
               val started: android.content.ComponentName? = null, val user: Int = 0)

    fun available(ctx: Context) =
        ctx.checkSelfPermission("android.permission.MANAGE_ACTIVITY_TASKS") == PackageManager.PERMISSION_GRANTED

    /** Tasks of running apps, most recent first, without home screens. */
    fun recent(ctx: Context, max: Int): List<Task> {
        val am = ctx.getSystemService(ActivityManager::class.java)
        // Android keeps tasks of killed apps as history; like MeeGo, only list apps with a live process.
        val alive = am.runningAppProcesses.orEmpty().flatMap { it.pkgList.orEmpty().toList() }.toSet()
        fun isHome(intent: Intent, pkg: String, base: android.content.ComponentName?) =
            intent.hasCategory(Intent.CATEGORY_HOME) || intent.hasCategory(Intent.CATEGORY_SECONDARY_HOME) ||
                (pkg == ctx.packageName && base?.className in HOMES) ||
                // Android's own backdrop behind a monitor's windows, not a window of its own.
                base?.className?.endsWith(".DesktopWallpaperActivity") == true
        @Suppress("DEPRECATION")
        val recents = am.getRecentTasks(max * 2, ActivityManager.RECENT_IGNORE_UNAVAILABLE)
            .mapNotNull { t ->
                val pkg = t.baseActivity?.packageName ?: t.baseIntent.component?.packageName ?: return@mapNotNull null
                val base = t.baseActivity ?: t.baseIntent.component
                // Home itself, not the launcher's own applications (Etesian settings has a task of its own).
                // Like the N9, only applications that are still open; emptied tasks linger in recents.
                if (isHome(t.baseIntent, pkg, base) || !t.isRunning || pkg !in alive) null else Task(t.taskId, pkg, base, t.baseIntent.component, userOf(t))
            }
        // Android's recents leave out other displays (a monitor's windows), so those come from the running tasks,
        // which hold every display's, newest first; the order is theirs.
        @Suppress("DEPRECATION")
        val running = runCatching { am.getRunningTasks(max * 2) }.getOrNull().orEmpty()
        val byId = recents.associateBy { it.id }
        val elsewhere = running.mapNotNull { t ->
            if (t.taskId in byId || displayOf(t) == android.view.Display.DEFAULT_DISPLAY) return@mapNotNull null
            val base = t.baseActivity ?: t.baseIntent.component ?: return@mapNotNull null
            if (isHome(t.baseIntent, base.packageName, base)) null else Task(t.taskId, base.packageName, base)
        }
        if (elsewhere.isEmpty()) return recents.take(max)
        val extra = elsewhere.associateBy { it.id }
        val ordered = running.mapNotNull { byId[it.taskId] ?: extra[it.taskId] }
        return (ordered + recents.filter { r -> ordered.none { it.id == r.id } }).take(max)
    }

    // The launcher's own screens that are never windows to switch to: the homes and the phone's touchpad.
    private val HOMES = setOf(HomeActivity::class.java.name, DesktopHomeActivity::class.java.name,
        "com.bompotis.etesian.launcher.platform.PhoneTouchpad")

    /** The display a task is on (TaskInfo.displayId, hidden from the SDK). */
    private fun displayOf(t: ActivityManager.RunningTaskInfo): Int =
        runCatching { android.app.TaskInfo::class.java.getField("displayId").getInt(t) }.getOrDefault(android.view.Display.DEFAULT_DISPLAY)

    /** Whose task it is (TaskInfo.userId, hidden from the SDK): the private space's applications are another user's. */
    private fun userOf(t: ActivityManager.RecentTaskInfo): Int =
        runCatching { android.app.TaskInfo::class.java.getField("userId").getInt(t) }.getOrDefault(0)

    /** Has the system take the task's snapshot now, while it is in front; [snapshot] then gives that one. */
    fun takeSnapshot(taskId: Int) {
        runCatching {
            val cls = Class.forName("android.window.TaskSnapshotManager")
            cls.getMethod("takeTaskSnapshot", Int::class.java, Boolean::class.java)
                .invoke(cls.getMethod("getInstance").invoke(null), taskId, true)
        }.onFailure { android.util.Log.w("Etesian", "take snapshot $taskId", it) }
    }

    /**
     * The system's own snapshot of the task, scaled to [width] pixels wide. [displayRotation] null: as it was taken,
     * upright, whichever way the phone is held now.
     */
    fun snapshot(taskId: Int, width: Int, displayRotation: Int? = 0): Bitmap? = runCatching {
        val cls = Class.forName("android.window.TaskSnapshotManager")
        val mgr = cls.getMethod("getInstance").invoke(null)
        // TaskSnapshotManager.RESOLUTION_HIGH, else ANY: ANY hands back the half-size copy when there is one, and its
        // text breaks up once the card scales it.
        val get = cls.getMethod("getTaskSnapshot", Int::class.java, Int::class.java)
        val snap = (runCatching { get.invoke(mgr, taskId, 1) }.getOrNull() ?: get.invoke(mgr, taskId, 3))
            ?: return null.also { android.util.Log.w("Etesian", "no snapshot for $taskId") }
        // Android 17 no longer hands out the buffer itself; wrapToBitmap() replaces it.
        val hw = snap.javaClass.getMethod("wrapToBitmap").invoke(snap) as? Bitmap ?: return null
        val copy = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        // An app the phone was turned for (landscape, or the keyboard slid out) is snapshotted at that rotation. The
        // launcher may be at another one (it turns too, since 2026-11-22), so turn the picture by the difference, as
        // Launcher3 does: it fills the card and stands upright the way the phone is held.
        val rotation = if (displayRotation == null) 0 else (runCatching { snap.javaClass.getMethod("getRotation").invoke(snap) as Int }.getOrDefault(0) -
            displayRotation + 4) % 4
        val soft = if (rotation == 0) copy
            else Bitmap.createBitmap(copy, 0, 0, copy.width, copy.height, android.graphics.Matrix().apply { setRotate(90f * rotation) }, true)
                .also { copy.recycle() }
        runCatching { snap.javaClass.getMethod("closeBuffer").invoke(snap) }
        android.util.Log.d("Etesian", "snapshot $taskId ${soft.width}x${soft.height} rotation $rotation")  // the device tests read this
        if (soft.width <= width) soft
        else Bitmap.createScaledBitmap(soft, width, soft.height * width / soft.width, true).also { soft.recycle() }
    }.onFailure { android.util.Log.w("Etesian", "snapshot $taskId", it) }.getOrNull()

    /** Brings an existing task back, the way the system Recents does. */
    fun start(taskId: Int, options: Bundle?): Boolean = runCatching {
        val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        service.javaClass.getMethod("startActivityFromRecents", Int::class.java, Bundle::class.java)
            .invoke(service, taskId, options)
        true
    }.getOrDefault(false)

    /** Android extras → App pinning (mock 10): pins the task (screen pinning; Back long-press unpins). */
    fun pin(taskId: Int): Boolean = runCatching {
        val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        service.javaClass.getMethod("startSystemLockTaskMode", Int::class.java).invoke(service, taskId)
        true
    }.onFailure { android.util.Log.w("Etesian", "pin $taskId", it) }.getOrDefault(false)

    /** Closes a task for real: removes it and stops the app's activities. */
    fun remove(taskId: Int): Boolean = runCatching {
        val cls = Class.forName("android.app.ActivityTaskManager")
        val atm = cls.getMethod("getInstance").invoke(null)
        cls.getMethod("removeTask", Int::class.java).invoke(atm, taskId) as Boolean
    }.getOrDefault(false)
}
