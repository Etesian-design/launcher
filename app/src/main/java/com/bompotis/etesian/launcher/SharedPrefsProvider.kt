package com.bompotis.etesian.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * The launcher's preferences for Etesian settings, a separate app (com.bompotis.etesian.settings): Android opens every
 * activity of the home app full screen on a desktop, so the settings can't be the launcher's own. [RemotePrefs] is
 * the other side. Signature permission: only the ROM's own apps reach it.
 */
class SharedPrefsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val name = arg ?: return null
        // Breeze's widgets are the launcher's: only it is told what they are, and only it can delete them.
        if (method == METHOD_WIDGET || method == METHOD_WIDGET_DELETE) {
            val id = name.toIntOrNull()?.takeIf { it in Prefs.breezeWidgets(ctx) } ?: return null
            if (method == METHOD_WIDGET_DELETE) { BreezeWidgetActivity.host(ctx).deleteAppWidgetId(id); return Bundle() }
            val info = android.appwidget.AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) ?: return null
            val pm = ctx.packageManager
            return Bundle().apply {
                putString(KEY_LABEL, info.loadLabel(pm))
                putString(KEY_APP, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrNull())
            }
        }
        val prefs = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        return when (method) {
            METHOD_ALL -> Bundle().also { watch(name, prefs) }.apply { prefs.all.forEach { (k, v) -> putValue(this, k, v) } }
            METHOD_EDIT -> {
                val e = prefs.edit()
                if (extras?.getBoolean(KEY_CLEAR) == true) e.clear()
                extras?.getStringArrayList(KEY_REMOVE)?.forEach { e.remove(it) }
                extras?.getBundle(KEY_PUT)?.let { put ->
                    put.keySet().forEach { k ->
                        @Suppress("DEPRECATION", "UNCHECKED_CAST")
                        when (val v = put.get(k)) {
                            is String -> e.putString(k, v)
                            is Int -> e.putInt(k, v)
                            is Long -> e.putLong(k, v)
                            is Float -> e.putFloat(k, v)
                            is Boolean -> e.putBoolean(k, v)
                            is ArrayList<*> -> e.putStringSet(k, (v as ArrayList<String>).toSet())
                        }
                    }
                }
                e.commit()
                ctx.contentResolver.notifyChange(uri(name), null)
                Bundle()
            }
            else -> null
        }
    }

    /** Etesian settings has read these: from now on it is told what the launcher itself changes in them too. */
    private fun watch(name: String, prefs: SharedPreferences) = synchronized(watched) {
        if (name in watched) return@synchronized
        val tell = Runnable { context?.contentResolver?.notifyChange(uri(name), null) }
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> main.removeCallbacks(tell); main.post(tell) }
        prefs.registerOnSharedPreferenceChangeListener(l)
        watched[name] = l // preferences hold their listeners weakly
    }
    private val watched = HashMap<String, SharedPreferences.OnSharedPreferenceChangeListener>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) =
        if (SharedFiles.of(context!!, uri)?.delete() == true) 1 else 0
    /** The launcher's pictures ([SharedFiles]); the provider's permission guards reading and writing alike. */
    override fun openFile(uri: Uri, mode: String) = SharedFiles.of(context!!, uri)?.let { SharedFiles.open(it, mode) }
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val LAUNCHER = "com.bompotis.etesian.launcher"
        const val AUTHORITY = "$LAUNCHER.prefs"
        const val METHOD_ALL = "all"
        const val METHOD_EDIT = "edit"
        /** What the widget of the id in Breeze is ([KEY_LABEL], [KEY_APP]); null when it is gone. */
        const val METHOD_WIDGET = "widget"
        const val METHOD_WIDGET_DELETE = "widget_delete"
        const val KEY_LABEL = "label"
        const val KEY_APP = "app"
        const val KEY_CLEAR = "clear"
        const val KEY_REMOVE = "remove"
        const val KEY_PUT = "put"
        fun uri(name: String): Uri = Uri.parse("content://$AUTHORITY/$name")

        fun putValue(b: Bundle, k: String, v: Any?) {
            when (v) {
                is String -> b.putString(k, v)
                is Int -> b.putInt(k, v)
                is Long -> b.putLong(k, v)
                is Float -> b.putFloat(k, v)
                is Boolean -> b.putBoolean(k, v)
                is Set<*> -> b.putStringArrayList(k, ArrayList(v.map { it.toString() }))
            }
        }
    }
}
