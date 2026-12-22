package com.bompotis.etesian.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Etesian settings → Backup and restore: saves the launcher's setup to a file the user places with Android's file
 * picker, or brings one back ([LauncherBackup] is the file; this is the launcher's side of it). Always the launcher's
 * own activity, also when Etesian settings is its own app (the ROM): the preferences files, the pictures and the
 * widget hosts are the launcher's.
 */
class BackupActivity : Activity() {
    companion object {
        const val EXTRA_RESTORE = "restore"
        private const val REQ_SAVE = 1
        private const val REQ_OPEN = 2

        fun defaultName(now: Date = Date()) =
            "etesian-launcher-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)}.${LauncherBackup.EXTENSION}"
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val restoring get() = intent.getBooleanExtra(EXTRA_RESTORE, false)
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(12f), dp(16f), dp(16f)) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.pageTitle(this@BackupActivity, if (restoring) "Restore a backup" else "Save a backup"))
            addView(ScrollView(this@BackupActivity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        setContentView(root)
        if (savedInstanceState != null) { finish(); return }
        @Suppress("DEPRECATION")
        if (restoring) {
            show("Choose the backup file.")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_OPEN)
        } else {
            show("Choose where to keep the backup.")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, defaultName()), REQ_SAVE)
        }
    }

    override fun onResume() {
        super.onResume()
        if (SystemToolbar.available(this)) SystemToolbar(this).set(back = true, items = emptyList(), style = "dark") { id -> if (id == "back") finish() }
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }

    /** The page: lines of text, then buttons side by side. */
    private fun show(vararg lines: String, buttons: List<Pair<String, () -> Unit>> = emptyList()) {
        body.removeAllViews()
        lines.forEach { body.addView(N9.note(this, it)) }
        if (buttons.isEmpty()) return
        body.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16f), 0, 0)
            buttons.forEachIndexed { i, (label, tap) ->
                addView(N9.editButton(context, label, tap).apply { contentDescription = label },
                    LinearLayout.LayoutParams(dp(N9.EDIT_BUTTON_W), dp(N9.EDIT_BUTTON_H)).apply { if (i > 0) marginStart = dp(8f) })
            }
        })
    }

    private fun work(job: () -> Unit) = io.execute(job)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) { finish(); return }
        if (requestCode == REQ_SAVE) save(uri) else inspect(uri)
    }

    private fun save(uri: Uri) {
        show("Saving…")
        work {
            val error = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { LauncherBackup.write(Side(this), it) }
            }.exceptionOrNull()
            // A file that could not be written whole is not left behind as if it were a backup.
            if (error != null) runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
            main.post {
                if (isDestroyed) return@post
                if (error == null) show("The backup is saved.", "Keep the file somewhere other than this phone to bring the setup back after a reset or on another phone.",
                    buttons = listOf("Done" to { finish() }))
                else show("The backup could not be saved.", buttons = listOf("Close" to { finish() }))
            }
        }
    }

    private fun inspect(uri: Uri) {
        show("Reading the backup…")
        work {
            val read = runCatching { contentResolver.openInputStream(uri)!!.use { LauncherBackup.inspect(it) } }
            main.post {
                if (isDestroyed) return@post
                val s = read.getOrElse { e ->
                    show((e as? LauncherBackup.BackupException)?.message ?: "This file can't be opened", buttons = listOf("Close" to { finish() }))
                    return@post
                }
                show(*describe(s).toTypedArray(),
                    "Restoring replaces this launcher's current setup with the backup's. A widget that Android does not let the launcher add back on its own keeps its place as a card to tap.",
                    buttons = listOf("Cancel" to { finish() }, "Restore" to { restore(uri) }))
            }
        }
    }

    /** What the backup holds, in the page's words. */
    private fun describe(s: LauncherBackup.Summary): List<String> {
        fun n(count: Int, one: String, many: String) = if (count == 1) "1 $one" else "$count $many"
        val made = listOfNotNull(
            s.created.takeIf { it > 0 }?.let { "on " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.LONG, java.text.DateFormat.SHORT).format(Date(it)) },
            "by Etesian launcher ${s.appVersion}" + when (s.edition) {
                LauncherBackup.EDITION_ROM -> " (built into Etesian)"
                LauncherBackup.EDITION_STANDALONE -> " (installed as an app)"
                else -> ""
            }).joinToString(" ")
        return listOfNotNull(
            "Made $made.",
            "It holds: " + listOf(n(s.settings, "setting", "settings"), "the order of ${n(s.apps, "application", "applications")}",
                n(s.folders, "folder", "folders"), n(s.widgets, "widget", "widgets"), n(s.pictures, "picture", "pictures")).joinToString(", ") + ".",
            if (s.secure == 0) null
            else if (Side(this).canWriteSecure) "Also ${n(s.secure, "setting", "settings")} that Etesian keeps in the system."
            else "${n(s.secure, "setting", "settings")} that Etesian keeps in the system ${if (s.secure == 1) "is" else "are"} left out here: this launcher is not built into the system.",
        )
    }

    private fun restore(uri: Uri) {
        show("Restoring…")
        work {
            val done = runCatching { contentResolver.openInputStream(uri)!!.use { LauncherBackup.restore(it, Side(this)) } }
            main.post {
                if (done.isFailure) {
                    if (!isDestroyed) show((done.exceptionOrNull() as? LauncherBackup.BackupException)?.message ?: "The backup could not be restored.",
                        buttons = listOf("Close" to { finish() }))
                    return@post
                }
                android.widget.Toast.makeText(applicationContext, "Setup restored", android.widget.Toast.LENGTH_SHORT).show()
                reload()
            }
        }
    }

    /**
     * The launcher starts again on home, so every view, service and cache reads the restored setup: nothing of the
     * old one is left in memory. The preferences are on disk by now (committed, not applied).
     */
    private fun reload() {
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finishAffinity()
        main.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
    }

    /** The launcher as [LauncherBackup] sees it: its preferences files, pictures, widget hosts and secure settings. */
    private class Side(ctx: Context) : LauncherBackup.Source, LauncherBackup.Target {
        private val ctx = ctx.applicationContext
        private val awm = AppWidgetManager.getInstance(this.ctx)
        private val staging = File(this.ctx.cacheDir, "restore")

        private val info = this.ctx.packageManager.getPackageInfo(this.ctx.packageName, 0)
        override val appVersion: String = info.versionName ?: "?"
        // The copy built into the ROM is always version "rom" (Android.bp).
        override val edition = if (appVersion == "rom") LauncherBackup.EDITION_ROM else LauncherBackup.EDITION_STANDALONE

        override fun prefsFiles(): List<String> =
            File(ctx.dataDir, "shared_prefs").list().orEmpty().filter { it.endsWith(".xml") }.map { it.removeSuffix(".xml") }

        override fun prefs(name: String): Map<String, Any?> = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all

        override fun secure(): Map<String, String> = runCatching {
            val out = HashMap<String, String>()
            ctx.contentResolver.query(Settings.Secure.CONTENT_URI, arrayOf("name", "value"), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val k = c.getString(0) ?: continue
                    if (k.startsWith(LauncherBackup.SECURE_PREFIX)) c.getString(1)?.let { out[k] = it }
                }
            }
            out
        }.getOrDefault(emptyMap())

        override fun widgetProvider(id: Int): String? = awm.getAppWidgetInfo(id)?.provider?.flattenToString()

        override fun files(): List<String> = listOf("backgrounds", "standby").flatMap { dir ->
            File(ctx.filesDir, dir).listFiles().orEmpty().filter { it.isFile }.map { "$dir/${it.name}" }
        }

        override fun open(path: String): InputStream = File(ctx.filesDir, path).inputStream()

        override fun writePrefs(name: String, values: Map<String, Any>) {
            val e = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            values.forEach { (k, v) ->
                @Suppress("UNCHECKED_CAST")
                when (v) {
                    is String -> e.putString(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v)
                    is Set<*> -> e.putStringSet(k, v as Set<String>)
                }
            }
            e.commit()
            // Etesian settings, when it is its own app, reads these through the provider (RemotePrefs).
            runCatching { ctx.contentResolver.notifyChange(SharedPrefsProvider.uri(name), null) }
        }

        override val canWriteSecure get() =
            ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        override fun writeSecure(values: Map<String, String>) {
            val cr = ctx.contentResolver
            // A setting the backup does not have was never changed there: back to its default here too.
            (secure().keys.filter(LauncherBackup::secureIncluded) - values.keys).forEach { runCatching { Settings.Secure.putString(cr, it, null) } }
            values.forEach { (k, v) -> runCatching { Settings.Secure.putString(cr, k, v) } }
        }

        private fun host(kind: String) = when (kind) {
            LauncherBackup.HOST_BREEZE -> BreezeWidgetActivity.host(ctx)
            LauncherBackup.HOST_DESKTOP -> AppWidgetHost(ctx, DesktopWidgets.HOST_ID)
            else -> AppWidgetHost(ctx, WidgetsPage.HOST_ID)
        }

        override fun clearWidgets() = listOf(LauncherBackup.HOST_PAGE, LauncherBackup.HOST_BREEZE, LauncherBackup.HOST_DESKTOP)
            .forEach { runCatching { host(it).deleteHost() } }

        override fun bindWidget(widget: LauncherBackup.Widget): LauncherBackup.Bound? {
            val provider = ComponentName.unflattenFromString(widget.provider) ?: return null
            val host = host(widget.host)
            val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return null
            val installed = awm.installedProviders.any { it.provider == provider }
            val bound = installed && runCatching { awm.bindAppWidgetIdIfAllowed(id, provider) }.getOrDefault(false)
            // Another app's widget with a setup page of its own lost that setup with its old id: the user opens it again.
            val ready = bound && awm.getAppWidgetInfo(id)?.let { i ->
                i.configure == null || provider.packageName == ctx.packageName ||
                    i.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
            } == true
            // Only the Widgets views show a card for a widget that waits (WidgetsPage).
            if (!ready && widget.host != LauncherBackup.HOST_PAGE) { host.deleteAppWidgetId(id); return null }
            return LauncherBackup.Bound(id, ready)
        }

        private var staged = false
        override fun stageFile(path: String): OutputStream {
            // Nothing of an earlier restore that was cut short.
            if (!staged) { staged = true; staging.listFiles()?.forEach { dir -> dir.listFiles()?.forEach { it.delete() } } }
            return File(staging, path).apply { parentFile?.mkdirs() }.outputStream()
        }

        override fun commitFiles(ok: Boolean) {
            val staged = staging.listFiles().orEmpty().filter { it.isDirectory }
            if (ok) {
                listOf("backgrounds", "standby").forEach { dir -> File(ctx.filesDir, dir).listFiles()?.forEach { it.delete() } }
                staged.forEach { dir ->
                    val to = File(ctx.filesDir, dir.name).apply { mkdirs() }
                    // Copied, not moved: a file moved out of the cache folder would still count as cache.
                    dir.listFiles()?.forEach { f -> f.copyTo(File(to, f.name), overwrite = true) }
                }
                // The other apps load the backgrounds again.
                if (canWriteSecure) runCatching { Settings.Secure.putLong(ctx.contentResolver, Backgrounds.SETTING_VERSION, System.currentTimeMillis()) }
            }
            staged.forEach { dir -> dir.listFiles()?.forEach { it.delete() }; dir.delete() }
        }
    }
}
