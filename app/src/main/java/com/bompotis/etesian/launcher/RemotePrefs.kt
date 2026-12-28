package com.bompotis.etesian.launcher

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * The launcher's preferences, read and written from Etesian settings (a separate app) through [SharedPrefsProvider].
 * Changes show at once here; changes made elsewhere arrive through the provider's notifications.
 */
class RemotePrefs private constructor(private val ctx: Context, private val name: String) : SharedPreferences {
    private val cache = HashMap<String, Any?>()
    private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val main = Handler(Looper.getMainLooper())

    init {
        load()
        ctx.contentResolver.registerContentObserver(SharedPrefsProvider.uri(name), false, object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                val before = HashMap(cache)
                load()
                (before.keys + cache.keys).filter { before[it] != cache[it] }.forEach(::dispatch)
            }
        })
    }

    private fun load() {
        val b = runCatching { ctx.contentResolver.call(SharedPrefsProvider.AUTHORITY, SharedPrefsProvider.METHOD_ALL, name, null) }
            .getOrNull() ?: return
        synchronized(cache) {
            cache.clear()
            @Suppress("DEPRECATION")
            b.keySet().forEach { k ->
                cache[k] = b.get(k).let { if (it is ArrayList<*>) it.map { s -> s.toString() }.toSet() else it }
            }
        }
    }

    private fun dispatch(key: String) = listeners.toList().forEach { it.onSharedPreferenceChanged(this, key) }

    override fun getAll(): Map<String, *> = synchronized(cache) { HashMap(cache) }
    override fun getString(key: String, def: String?) = cache[key] as? String ?: def
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, def: Set<String>?) = cache[key] as? Set<String> ?: def
    override fun getInt(key: String, def: Int) = cache[key] as? Int ?: def
    override fun getLong(key: String, def: Long) = cache[key] as? Long ?: def
    override fun getFloat(key: String, def: Float) = cache[key] as? Float ?: def
    override fun getBoolean(key: String, def: Boolean) = cache[key] as? Boolean ?: def
    override fun contains(key: String) = cache.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners += l }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners -= l }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val put = Bundle()
        private val values = HashMap<String, Any?>()
        private val remove = ArrayList<String>()
        private var clear = false
        private fun set(k: String, v: Any?) = apply { values[k] = v; remove -= k; SharedPrefsProvider.putValue(put, k, v) }
        override fun putString(k: String, v: String?) = if (v == null) remove(k) else set(k, v)
        override fun putStringSet(k: String, v: Set<String>?) = if (v == null) remove(k) else set(k, v)
        override fun putInt(k: String, v: Int) = set(k, v)
        override fun putLong(k: String, v: Long) = set(k, v)
        override fun putFloat(k: String, v: Float) = set(k, v)
        override fun putBoolean(k: String, v: Boolean) = set(k, v)
        override fun remove(k: String) = apply { remove += k; values -= k; put.remove(k) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            val changed = ArrayList<String>()
            synchronized(cache) {
                if (clear) { changed += cache.keys; cache.clear() }
                remove.forEach { if (cache.remove(it) != null || cache.containsKey(it)) changed += it }
                values.forEach { (k, v) -> if (cache[k] != v) changed += k; cache[k] = v }
            }
            val ok = runCatching {
                ctx.contentResolver.call(SharedPrefsProvider.AUTHORITY, SharedPrefsProvider.METHOD_EDIT, name, Bundle().apply {
                    putBoolean(SharedPrefsProvider.KEY_CLEAR, clear)
                    putStringArrayList(SharedPrefsProvider.KEY_REMOVE, remove)
                    putBundle(SharedPrefsProvider.KEY_PUT, put)
                })
            }.isSuccess
            val run = { changed.distinct().forEach(::dispatch) }
            if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
            return ok
        }
        override fun apply() { commit() }
    }

    companion object {
        /** True in Etesian settings, the separate app. */
        fun isSettingsApp(ctx: Context) = ctx.packageName != SharedPrefsProvider.LAUNCHER

        private val all = HashMap<String, RemotePrefs>()

        /**
         * [base] with the launcher's preferences: in Etesian settings every getSharedPreferences (the default
         * preferences included, which carry the package's name) reaches the launcher's own; in the launcher, [base].
         */
        fun wrap(base: Context): Context = if (!isSettingsApp(base)) base else object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val real = if (name == "${base.packageName}_preferences") "${SharedPrefsProvider.LAUNCHER}_preferences" else name
                return synchronized(all) { all.getOrPut(real) { RemotePrefs(base.applicationContext, real) } }
            }
        }

        /** An activity that stays in the launcher (app widgets, its own data), from either app. */
        fun launcherIntent(ctx: Context, cls: Class<*>): Intent = Intent().setClassName(SharedPrefsProvider.LAUNCHER, cls.name)

        /** What Breeze's widget [id] is, asked of the launcher; null when it is gone. */
        fun breezeWidget(ctx: Context, id: Int): Bundle? =
            runCatching { ctx.contentResolver.call(SharedPrefsProvider.AUTHORITY, SharedPrefsProvider.METHOD_WIDGET, id.toString(), null) }.getOrNull()

        fun deleteBreezeWidget(ctx: Context, id: Int) {
            runCatching { ctx.contentResolver.call(SharedPrefsProvider.AUTHORITY, SharedPrefsProvider.METHOD_WIDGET_DELETE, id.toString(), null) }
        }

        /** Etesian settings, in its own app when installed (the ROM), else the launcher's (Gradle builds). */
        fun settingsIntent(ctx: Context): Intent {
            val own = Intent().setClassName(SETTINGS, SettingsActivity::class.java.name)
            return if (ctx.packageManager.resolveActivity(own, 0) != null) own else Intent(ctx, SettingsActivity::class.java)
        }

        const val SETTINGS = "com.bompotis.etesian.settings"
    }
}
