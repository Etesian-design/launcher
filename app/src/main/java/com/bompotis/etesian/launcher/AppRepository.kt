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
    /** When it was first installed (Applications → Order → Newest first). */
    val installed: Long = 0L,
)

object AppRepository {
    private const val PREFS = "apps"
    /** LineageOS for PCs: the Linux-app bridge, whose launcher activities are empty slots. */
    private const val PC_LINUX_APPS = "org.lineageos.pcwayland"
    private const val KEY_ORDER = "order"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_CUSTOM = "custom"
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
            main.post { apps = result; done(result); watchers.toList().forEach { it() } }
        }
    }

    /** Told, on the main thread, each time [apps] has been read again: the Home views show them too ([HomePanePage]). */
    private val watchers = LinkedHashSet<() -> Unit>()
    fun watch(w: () -> Unit) { watchers += w }
    fun unwatch(w: () -> Unit) { watchers -= w }

    private fun load(ctx: Context): List<AppInfo> {
        IconFactory.style = Prefs.iconShape(ctx)
        IconFactory.lit = Prefs.iconLighting(ctx)
        // Themed icons: Android's own pair for a dark home screen (Material You: a deep tile, a light glyph).
        IconFactory.themed = if (Prefs.themedIcons(ctx)) IconFactory.Themed(
            ctx.getColor(android.R.color.system_accent2_800), ctx.getColor(android.R.color.system_accent1_100)) else null
        IconFactory.packName = Prefs.iconPack(ctx)
        IconFactory.pack = IconPacks.load(ctx, IconFactory.packName)
        val la = ctx.getSystemService(LauncherApps::class.java)
        val user = Process.myUserHandle()
        // Rendered at the largest icon size so every size setting stays sharp.
        val size = ctx.dp(Prefs.ICON_SIZE_MAX.toFloat())
        val density = ctx.resources.displayMetrics.densityDpi
        usage = if (Prefs.appOrder(ctx) == AppTweaks.ORDER_USED) usageTimes(ctx) else emptyMap()
        val custom = custom(ctx)
        val ownLabel = HashMap<String, String>()
        val all = activities(ctx)
            .map {
                val key = it.componentName.flattenToString()
                ownLabel[key] = it.label.toString()
                AppInfo(
                    it.componentName,
                    // The user's own name and icon for it (edit mode → tap the application), else the application's.
                    AppTweaks.label(custom, key, it.label.toString()),
                    IconFactory.custom(ctx, AppTweaks.icon(custom, key), size) ?: IconFactory.render(it.getIcon(density), size, it.componentName),
                    (it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0,
                    user,
                    it.firstInstallTime,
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
        // By the application's own name: giving one another name does not move it.
        val fresh = all.filter { it.component.flattenToString() !in index }
            .sortedBy { ownLabel[it.component.flattenToString()].orEmpty().lowercase() }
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

    /** Applications → Order → Most used: package → its time in use, read while that order is chosen (else empty). */
    @Volatile var usage: Map<String, Long> = emptyMap()
        private set
    private const val USAGE_DAYS = 30L

    private fun usageTimes(ctx: Context): Map<String, Long> = runCatching {
        val now = System.currentTimeMillis()
        ctx.getSystemService(android.app.usage.UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(now - USAGE_DAYS * 24 * 60 * 60 * 1000, now)
            .mapValues { it.value.totalTimeInForeground }.filterValues { it > 0 }
            // The home screen's own time is not use of Etesian settings (the launcher's package, as a plain app).
            .minus(ctx.packageName)
    }.getOrDefault(emptyMap())

    /** Reads the time in use again, off the main thread; [done] hears whether it changed. */
    fun refreshUsage(ctx: Context, done: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            val now = usageTimes(app)
            main.post { val changed = now != usage; usage = now; done(changed) }
        }
    }

    /**
     * Whether the launcher may read which applications are used (Android's "Usage access"): asked about the launcher
     * also from Etesian settings, a separate app in the ROM. Built into the ROM it holds the permission itself.
     */
    fun usageAccess(ctx: Context): Boolean = runCatching {
        val pkg = SharedPrefsProvider.LAUNCHER
        val pm = ctx.packageManager
        val mode = ctx.getSystemService(android.app.AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, pm.getPackageUid(pkg, 0), pkg)
        mode == android.app.AppOpsManager.MODE_ALLOWED || (mode == android.app.AppOpsManager.MODE_DEFAULT &&
            pm.checkPermission(android.Manifest.permission.PACKAGE_USAGE_STATS, pkg) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }.getOrDefault(false)

    /** Edit mode → tap an application: the names and icons the user gave single applications ([AppTweaks.Custom]). */
    fun customStored(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM, "").orEmpty()
    fun custom(ctx: Context): Map<String, AppTweaks.Custom> = AppTweaks.parseCustom(customStored(ctx))
    fun setCustom(ctx: Context, custom: Map<String, AppTweaks.Custom>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CUSTOM, AppTweaks.storeCustom(custom)).apply()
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
