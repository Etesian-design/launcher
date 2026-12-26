package com.bompotis.etesian.launcher.platform

import android.app.ActivityManager
import android.app.ActivityTaskManager
import android.app.IAssistDataReceiver
import android.app.assist.AssistStructure
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.UserHandle
import android.util.Log
import com.bompotis.etesian.launcher.AiCallers
import com.bompotis.etesian.launcher.AiDesk
import com.bompotis.etesian.launcher.Platform
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.WindowText
import com.bompotis.etesian.launcher.WindowsTools
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Etesian Messaging asks here for the windows in the AI workspace ([WindowsTools]). There by itself while one is in it. */
class WindowsFeature : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context!!
        if (!AiCallers.may(ctx, callingPackage)) throw SecurityException("Not allowed")
        val (result, error) = try {
            WindowsTools.answer(WindowsTools(OpenWindows(ctx)), method, arg, ctx.getString(R.string.ai_windows), ctx.getString(R.string.ai_windows_reads))
        } catch (e: RuntimeException) {
            Log.w(TAG, "$method failed: ${e.javaClass.simpleName}")
            null to WindowsTools.error(-32603, "The desktop could not do it")
        }
        return Bundle().apply { if (result != null) putString("result", result.toString()) else putString("error", error.toString()) }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object { const val TAG = "EtesianWindows" }
}

/** The windows the system has in the AI workspace now, read as an assistant would: what an application or the owner of the device keeps from one stays unread. */
private class OpenWindows(private val ctx: Context) : WindowsTools.There {
    override val unreadable: String get() = ctx.getString(R.string.ai_window_unreadable)
    override val gone: String get() = ctx.getString(R.string.ai_window_gone)

    private fun tasks(): List<ActivityManager.RunningTaskInfo> {
        val here = Platform.workspaces?.let { AiDesk.get(ctx).of(it.all()) }?.tasks.orEmpty()
        return if (here.isEmpty()) emptyList() else ActivityTaskManager.getInstance().getTasks(100).filter { it.taskId in here }
    }

    override fun windows() = tasks().map { t ->
        val pm = ctx.packageManager; val top = t.topActivity
        val app = top?.packageName?.let { p -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrNull() }.orEmpty()
        val title = t.taskDescription?.label?.ifBlank { null } ?: top?.let { runCatching { pm.getActivityInfo(it, 0).loadLabel(pm).toString() }.getOrNull() } ?: app
        // another user's, also that of a work profile or the private space
        WindowsTools.Window(t.taskId, app, title, t.userId == UserHandle.myUserId() && top != null)
    }

    override fun text(task: Int): String? {
        val got = CompletableFuture<Bundle?>()
        val receiver = object : IAssistDataReceiver.Stub() {
            override fun onHandleAssistData(data: Bundle?) { got.complete(data) }
            override fun onHandleAssistScreenshot(screenshot: Bitmap?) {}
        }
        if (!ActivityTaskManager.getService().requestAssistDataForTask(receiver, task, ctx.packageName, ctx.attributionTag, true)) return null
        val data = runCatching { got.get(WAIT_MS, TimeUnit.MILLISECONDS) }.getOrNull() ?: return null
        // the window in front may be of another user than the rest of its task
        val uid = data.getBundle("data")?.getInt(android.content.Intent.EXTRA_ASSIST_UID, -1) ?: -1
        if (uid < 0 || UserHandle.getUserId(uid) != UserHandle.myUserId()) return null
        val structure = data.getParcelable("structure", AssistStructure::class.java) ?: return null
        // the rest of it comes from the application itself, which may take for ever
        val read = CompletableFuture<String?>()
        Thread({ read.complete(runCatching { structure.ensureData(); WindowText.of(structure) }.getOrNull()) }, "ai-window").apply { isDaemon = true }.start()
        return runCatching { read.get(WAIT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private companion object { const val WAIT_MS = 6_000L }
}
