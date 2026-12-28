package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.Settings
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * The launcher's pictures (wallpapers, the standby screen's) for Etesian settings, a separate app: they are chosen
 * there and shown here, so both must use the launcher's own files. In the launcher these are plain files; in Etesian
 * settings they go through [SharedPrefsProvider], as the preferences do.
 */
object SharedFiles {
    const val BACKGROUNDS = "backgrounds"
    const val STANDBY = "standby"
    private val DIRS = listOf(BACKGROUNDS, STANDBY)
    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

    /** Only a plain name in one of the shared folders: nothing else of the launcher's can be reached. */
    fun allowed(dir: String, name: String) = dir in DIRS && NAME.matches(name)

    fun local(ctx: Context, dir: String, name: String) = File(File(ctx.filesDir, dir).apply { mkdirs() }, name)
    fun uri(dir: String, name: String): Uri = Uri.parse("content://${SharedPrefsProvider.AUTHORITY}/$dir/$name")
    private fun remote(ctx: Context) = RemotePrefs.isSettingsApp(ctx)

    fun input(ctx: Context, dir: String, name: String): InputStream? = runCatching {
        if (remote(ctx)) ctx.contentResolver.openInputStream(uri(dir, name)) else local(ctx, dir, name).inputStream()
    }.getOrNull()

    fun output(ctx: Context, dir: String, name: String): OutputStream =
        if (remote(ctx)) ctx.contentResolver.openOutputStream(uri(dir, name), "wt")!! else local(ctx, dir, name).outputStream()

    fun exists(ctx: Context, dir: String, name: String): Boolean =
        if (remote(ctx)) input(ctx, dir, name)?.use { true } ?: false else local(ctx, dir, name).exists()

    fun delete(ctx: Context, dir: String, name: String) {
        if (remote(ctx)) runCatching { ctx.contentResolver.delete(uri(dir, name), null, null) } else local(ctx, dir, name).delete()
    }

    fun bitmap(ctx: Context, dir: String, name: String): Bitmap? =
        runCatching { input(ctx, dir, name)?.use { BitmapFactory.decodeStream(it) } }.getOrNull()

    /** The provider's side of [uri]; null when it is not a shared file. */
    fun of(ctx: Context, uri: Uri): File? = uri.pathSegments.takeIf { it.size == 2 && allowed(it[0], it[1]) }?.let { local(ctx, it[0], it[1]) }

    fun open(file: File, mode: String): ParcelFileDescriptor? =
        if (mode == "r" && !file.exists()) null else ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

    /** Pictures chosen in Etesian settings of v0.13.0 stayed in its own files, where the launcher never saw them: moved over. */
    fun moveToLauncher(ctx: Context) {
        if (!remote(ctx)) return
        var moved = false
        DIRS.forEach { dir ->
            File(ctx.filesDir, dir).listFiles().orEmpty().filter { it.isFile && allowed(dir, it.name) }.forEach { f ->
                val ok = runCatching { output(ctx, dir, f.name).use { out -> f.inputStream().use { it.copyTo(out) } } }.isSuccess
                if (ok) { f.delete(); moved = true }
            }
        }
        if (moved) runCatching { Settings.Secure.putLong(ctx.contentResolver, Backgrounds.SETTING_VERSION, System.currentTimeMillis()) }
    }
}
