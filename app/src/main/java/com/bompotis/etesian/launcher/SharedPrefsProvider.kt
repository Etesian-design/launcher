package com.bompotis.etesian.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle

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
        val prefs = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        return when (method) {
            METHOD_ALL -> Bundle().apply { prefs.all.forEach { (k, v) -> putValue(this, k, v) } }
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

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val LAUNCHER = "com.bompotis.etesian.launcher"
        const val AUTHORITY = "$LAUNCHER.prefs"
        const val METHOD_ALL = "all"
        const val METHOD_EDIT = "edit"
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
