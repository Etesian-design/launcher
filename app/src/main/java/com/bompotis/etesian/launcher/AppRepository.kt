package com.bompotis.etesian.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import java.util.concurrent.Executors

class AppInfo(
    val component: ComponentName,
    val label: String,
    val icon: Bitmap,
    val removable: Boolean,
    val user: UserHandle,
)

object AppRepository {
    private const val PREFS = "apps"
    /** LineageOS for PCs: the Linux-app bridge, whose launcher activities are empty slots. */
    private const val PC_LINUX_APPS = "org.lineageos.pcwayland"
    private const val KEY_ORDER = "order"
    private const val KEY_HIDDEN = "hidden"
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var apps: List<AppInfo> = emptyList()
        private set
    /** Android extras → Private space: its applications while it is open (else empty). */
    @Volatile var privateApps: List<AppInfo> = emptyList()
        private set

    fun loadAsync(ctx: Context, done: (List<AppInfo>) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            val result = load(app)
            main.post { apps = result; done(result) }
        }
    }

    private fun load(ctx: Context): List<AppInfo> {
        IconFactory.style = Prefs.iconShape(ctx)
        IconFactory.lit = Prefs.iconLighting(ctx)
        IconFactory.packName = Prefs.iconPack(ctx)
        IconFactory.pack = IconPacks.load(ctx, IconFactory.packName)
        val la = ctx.getSystemService(LauncherApps::class.java)
        val user = Process.myUserHandle()
        // Rendered at the largest icon size so every size setting stays sharp.
        val size = ctx.dp(Prefs.ICON_SIZE_MAX.toFloat())
        val density = ctx.resources.displayMetrics.densityDpi
        val all = activities(ctx)
            .map {
                AppInfo(
                    it.componentName,
                    it.label.toString(),
                    IconFactory.render(it.getIcon(density), size, it.componentName),
                    (it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0,
                    user,
                )
            }
        privateApps = PrivateSpace.profile(ctx)?.takeIf { PrivateSpace.on(ctx) && !PrivateSpace.locked(ctx, it) }?.let { p ->
            runCatching { la.getActivityList(null, p) }.getOrDefault(emptyList()).map {
                AppInfo(it.componentName, it.label.toString(), IconFactory.render(it.getIcon(density), size, it.componentName), false, p)
            }.sortedBy { it.label.lowercase() }
        }.orEmpty()
        val order = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ORDER, "")!!.split('\n').filter { it.isNotEmpty() }
        val index = order.withIndex().associate { it.value to it.index }
        // Known apps keep their place; new installs are appended at the end, as on the N9.
        val known = all.filter { it.component.flattenToString() in index }
            .sortedBy { index[it.component.flattenToString()] }
        val fresh = all.filter { it.component.flattenToString() !in index }
            .sortedBy { it.label.lowercase() }
        return known + fresh
    }

    /** Every application the grid can show, the hidden ones too. */
    fun activities(ctx: Context): List<android.content.pm.LauncherActivityInfo> =
        ctx.getSystemService(LauncherApps::class.java).getActivityList(null, Process.myUserHandle())
            // Hide the launcher itself, but keep its "Etesian settings" entry.
            .filter { it.componentName.className != HomeActivity::class.java.name }
            // PC builds: PcWayland's launcher activities only hold its Linux apps' shortcuts.
            .filter { it.componentName.packageName != PC_LINUX_APPS }

    /** Applications → Hidden applications: components kept out of the grid and its folders. */
    fun hiddenStored(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HIDDEN, "").orEmpty()
    fun hidden(ctx: Context): Set<String> = AppTweaks.parseSet(hiddenStored(ctx))
    fun setHidden(ctx: Context, component: String, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HIDDEN, AppTweaks.joinSet(AppTweaks.withHidden(hidden(ctx), component, on))).apply()
    }

    /** The grid's stored order: application components and "folder:<id>" entries. */
    fun order(ctx: Context): List<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ORDER, "")!!.split('\n').filter { it.isNotEmpty() }

    fun saveLayout(ctx: Context, keys: List<String>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ORDER, keys.joinToString("\n"))
            .apply()
    }

    /** The icon of [cn] when it has one of its own (Etesian settings, in the launcher's package), else the app's. */
    fun iconFor(ctx: Context, pkg: String, cn: android.content.ComponentName?): Bitmap? =
        cn?.let { c -> apps.firstOrNull { it.component == c }?.icon } ?: iconFor(ctx, pkg)

    fun iconFor(ctx: Context, pkg: String): Bitmap? =
        apps.firstOrNull { it.component.packageName == pkg }?.icon
            ?: runCatching { IconFactory.render(ctx.packageManager.getApplicationIcon(pkg), ctx.dp(58f)) }.getOrNull()
}
