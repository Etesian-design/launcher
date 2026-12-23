package com.bompotis.etesian.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import java.util.Locale

/**
 * The launcher's end of the "minus one" overlay protocol (the Google feed's, which Smartspacer serves to any launcher
 * from its SmartspacerMinusOneService: no permission, no Shizuku, no enhanced mode). The other app adds a window of
 * its own to this activity and slides a panel in over it; this end tells it how far ([scroll]) and hears how far the
 * panel is when the finger is on the panel itself ([onProgress]).
 *
 * The two binder interfaces (com.google.android.libraries.launcherclient.ILauncherOverlay and its callback) are
 * spoken by hand here, with public API only, so neither build needs AIDL files: the transaction numbers are the
 * methods' places in Smartspacer's own ILauncherOverlay.aidl (launcherclient module, GPL-3.0).
 *
 * The panel comes in from one side only, set when the window is attached: the start side of the configuration
 * handed over. [attach] with fromRight hands a right-to-left one, so it comes in from the right.
 */
class SmartspacerOverlay(private val activity: Activity, private val pkg: String) {
    /** The panel's place, 0 away … 1 covering the screen, as the other app moves it. Main thread. */
    var onProgress: ((Float) -> Unit)? = null
    /** Bound and its window attached (true), or gone (false). Main thread. */
    var onAttached: ((Boolean) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var remote: IBinder? = null
    private var bound = false
    private var state = 0
    /** The side the attached window's panel comes from; null: none attached. */
    var fromRight: Boolean? = null
        private set
    private var wantRight = false
    val attached get() = fromRight != null

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            when (code) {
                CB_SCROLL -> { data.enforceInterface(CALLBACK); val p = data.readFloat(); main.post { if (bound) onProgress?.invoke(p) } }
                CB_STATUS -> { data.enforceInterface(CALLBACK); val s = data.readInt(); main.post { status(s) } }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) { remote = service; attach(wantRight) }
        override fun onServiceDisconnected(name: ComponentName) { remote = null; gone() }
        override fun onBindingDied(name: ComponentName) { remote = null; gone() }
    }

    /** The sides asked for and not answered yet, oldest first: each attached window says so once. */
    private val asked = ArrayDeque<Boolean>()

    private fun status(s: Int) {
        if (!bound) return
        if (s and STATUS_ATTACHED != 0) { fromRight = asked.removeFirstOrNull() ?: wantRight; onAttached?.invoke(true) } else gone()
    }

    private fun gone() { asked.clear(); if (fromRight != null) { fromRight = null; onAttached?.invoke(false) } }

    /** Binds Smartspacer's overlay service; false when it has none (not installed, or disabled). */
    fun bind(): Boolean {
        if (bound) return true
        val intent = Intent(ACTION).setPackage(pkg)
            .setData(Uri.parse("app://${activity.packageName}:${Process.myUid()}").buildUpon()
                .appendQueryParameter("v", "7").appendQueryParameter("cv", "9").build())
        bound = runCatching { activity.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_WAIVE_PRIORITY) }.getOrDefault(false)
        if (!bound) runCatching { activity.unbindService(connection) }
        return bound
    }

    fun unbind() {
        if (!bound) return
        call(DETACHED) { it.writeInt(0) }
        bound = false; remote = null
        runCatching { activity.unbindService(connection) }
        gone()
    }

    /**
     * Hands the other app this activity's window to add its own to, its panel coming in from the right or the left.
     * Again with the other side: the window is made again there (open if it was open).
     */
    fun attach(right: Boolean) {
        wantRight = right
        if (remote == null || activity.window.decorView.windowToken == null) return
        if ((asked.lastOrNull() ?: fromRight) == right) return
        asked.addLast(right)
        val config = Configuration(activity.resources.configuration)
        config.setLayoutDirection(if (right) Locale("ar") else Locale.ROOT)
        val bundle = Bundle().apply {
            putParcelable("layout_params", activity.window.attributes)
            putParcelable("configuration", config)
            putInt("client_options", OPTION_OVERLAY)
        }
        call(ATTACHED) { it.writeInt(1); bundle.writeToParcel(it, 0); it.writeStrongBinder(callback) }
        call(ACTIVITY_STATE) { it.writeInt(state) }
    }

    /** The activity's state: started, resumed. */
    fun state(started: Boolean, resumed: Boolean) {
        val s = (if (started) 1 else 0) or (if (resumed) 2 else 0)
        if (s == state) return
        state = s
        call(ACTIVITY_STATE) { it.writeInt(s) }
    }

    /** This end moves the panel: [startScroll], [scroll] with its place (0…1), [endScroll] when it rests. */
    fun startScroll() = call(START_SCROLL)
    fun scroll(progress: Float) = call(SCROLL) { it.writeFloat(progress) }
    fun endScroll() = call(END_SCROLL)
    /** Open or shut at once. */
    fun open() = call(OPEN) { it.writeInt(0) }
    fun close() = call(CLOSE) { it.writeInt(0) }

    private fun call(code: Int, write: (Parcel) -> Unit = {}) {
        val b = remote ?: return
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(OVERLAY); write(data)
            b.transact(code, data, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) {
            android.util.Log.w("EtesianSmartspacer", "overlay call $code", e)
        } finally { data.recycle() }
    }

    private companion object {
        const val ACTION = "com.android.launcher3.WINDOW_OVERLAY"
        const val OVERLAY = "com.google.android.libraries.launcherclient.ILauncherOverlay"
        const val CALLBACK = "com.google.android.libraries.launcherclient.ILauncherOverlayCallback"
        const val START_SCROLL = 1; const val SCROLL = 2; const val END_SCROLL = 3; const val DETACHED = 5
        const val CLOSE = 6; const val OPEN = 9; const val ATTACHED = 14; const val ACTIVITY_STATE = 16
        const val CB_SCROLL = 1; const val CB_STATUS = 2
        const val OPTION_OVERLAY = 1
        const val STATUS_ATTACHED = 1
    }
}
