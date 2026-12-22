package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bompotis.etesian.launcher.platform.Hidden

/**
 * For the on-device tests only (not exported; `am broadcast -n` from a root shell): posts silent
 * sample notifications — kind "message" (heads-up, Reply + Mark as read), "progress" (an ongoing
 * live update), "mails" (count=N email notifications), "cancel" removes them; "widget" places a launcher widget; "standby" logs every standby item's value and line. The channel has no sound or vibration.
 */
class TestNotifyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Etesian tests", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        val open = PendingIntent.getActivity(ctx, 0, RemotePrefs.settingsIntent(ctx)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        when (intent.getStringExtra("kind") ?: "message") {
            // Every standby item's value now, and each configured line as the standby screen would show it
            // ("EtesianStandbyTest" in the log).
            // A swipe with [fingers] fingers side by side, from (x, y) by (dx, dy), all as fractions of the screen; "spread"
            // moves them apart instead (a pinch). `input` has one pointer only, so the tests' multi-finger swipes come here.
            "swipe" -> { swipe(ctx, intent); return }
            // Tests: the ringer as apps set it (AudioManager.setRingerMode, the "external" mode Silent toggles); the
            // shell's cmd audio set-ringer-mode only sets the internal one, so the two could disagree.
            "ringer" -> {
                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                am.ringerMode = when (intent.getStringExtra("mode")) {
                    "SILENT" -> android.media.AudioManager.RINGER_MODE_SILENT
                    "VIBRATE" -> android.media.AudioManager.RINGER_MODE_VIBRATE
                    else -> android.media.AudioManager.RINGER_MODE_NORMAL
                }
                return
            }
            "standby" -> {
                val v = com.bompotis.etesian.launcher.standby.StandbyItems.values(ctx)
                com.bompotis.etesian.launcher.standby.StandbyItems.ALL.forEach {
                    android.util.Log.i("EtesianStandbyTest", "item ${it.id}=${v[it.id].orEmpty()}")
                }
                com.bompotis.etesian.launcher.standby.StandbyConfig.load(ctx).lines.forEachIndexed { i, l ->
                    android.util.Log.i("EtesianStandbyTest",
                        "line $i=${com.bompotis.etesian.launcher.standby.StandbyItems.text(l, v) ?: l.empty}")
                }
                android.util.Log.i("EtesianStandbyTest", "mark=${v[com.bompotis.etesian.launcher.standby.StandbyItems.MARK].orEmpty()}")
                android.util.Log.i("EtesianStandbyTest", "done")
            }
            "message" -> {
                val reply = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, TestNotifyReceiver::class.java)
                    .putExtra("kind", "replied"), PendingIntent.FLAG_MUTABLE)
                val read = PendingIntent.getBroadcast(ctx, 2, Intent(ctx, TestNotifyReceiver::class.java)
                    .putExtra("kind", "read"), PendingIntent.FLAG_IMMUTABLE)
                nm.notify(ID_MESSAGE, Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_set_events)
                    .setContentTitle(intent.getStringExtra("title") ?: "Anna Virtanen")
                    .setContentText(intent.getStringExtra("text") ?: "Are we still on for lunch?")
                    .setContentIntent(open).setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .addAction(Notification.Action.Builder(null, "Reply", reply)
                        .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build()).build())
                    .addAction(Notification.Action.Builder(null, "Mark as read", read).build())
                    .build())
            }
            // A notification about a person (Person uri, e.g. tel:+30…), posted with its own id.
            "person" -> nm.notify(ID_PERSON + intent.getIntExtra("id", 0), Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_set_events)
                .setContentTitle(intent.getStringExtra("title") ?: "Message")
                .setContentText(intent.getStringExtra("text") ?: "")
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .apply { intent.getStringExtra("uri")?.let { addPerson(android.app.Person.Builder().setUri(it).setName(intent.getStringExtra("title")).build()) } }
                .build())
            // Tests: a real screen capture by this app (no consent dialog: MANAGE_MEDIA_PROJECTION).
            "project" -> runCatching {
                val sm = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "media_projection")
                val svc = Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
                    .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, sm)!!
                val impl = svc.javaClass.getMethod("createProjection", Int::class.javaPrimitiveType, String::class.java,
                    Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                    .invoke(svc, android.os.Process.myUid(), ctx.packageName, 0, false, 0)!!
                val binder = impl.javaClass.getMethod("asBinder").invoke(impl) as android.os.IBinder
                val data = Hidden.putBinder(Intent(), "android.media.projection.extra.EXTRA_MEDIA_PROJECTION", binder)
                projection = ctx.getSystemService(android.media.projection.MediaProjectionManager::class.java)
                    .getMediaProjection(android.app.Activity.RESULT_OK, data)
            }.onFailure { android.util.Log.w("EtesianTest", "project", it) }
            // Tests: lock the private space (quiet mode on), as closing its folder does.
            "lock_private" -> PrivateSpace.profile(ctx)?.let { PrivateSpace.lock(ctx, it) }
            // Tests: a real two-finger gesture through the input pipeline (INJECT_EVENTS).
            // "path" = frames "ax,ay,bx,by;…" (bx<0: one finger), interpolated "steps" times each, "ms" per step.
            "gesture" -> {
                val pending = goAsync()
                val frames = intent.getStringExtra("path").orEmpty().split(';').filter { it.isNotBlank() }
                    .mapNotNull { f -> f.split(',').map { it.trim().toFloatOrNull() ?: return@mapNotNull null } }
                val steps = intent.getIntExtra("steps", 12); val ms = intent.getIntExtra("ms", 16).toLong()
                val hold = intent.getIntExtra("hold", 0).toLong()
                Thread { runCatching { Gesture.play(frames, steps, ms, hold) }.onFailure { android.util.Log.w("EtesianTest", "gesture", it) }; pending.finish() }.start()
            }
            "unproject" -> { runCatching { projection?.stop() }; projection = null }
            // A finished download as Android's download manager posts it: default importance, no category, not
            // ongoing, auto-cancel (Events used to file these under the Feed, below every RSS post).
            "done" -> {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_DEFAULT, "Etesian tests (default)", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null); enableVibration(false)
                })
                nm.notify(ID_DONE, Notification.Builder(ctx, CHANNEL_DEFAULT)
                    .setSmallIcon(R.drawable.ic_set_events)
                    .setContentTitle(intent.getStringExtra("title") ?: "report.pdf").setContentText("Download complete.")
                    .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(open).build())
            }
            "progress" -> nm.notify(ID_PROGRESS, Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_set_events)
                .setContentTitle("Downloading map")
                .setContentText("Lapland · 42%")
                .setProgress(100, 42, false).setOngoing(true).setOnlyAlertOnce(true)
                // A real live update (Android 16 promoted ongoing): the status bar chip must not appear.
                .addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                .setContentIntent(open).build())
            "replied" -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)
                android.provider.Settings.Global.putString(ctx.contentResolver, "etesian_test_reply", text?.toString())
                nm.cancel(ID_MESSAGE)
            }
            "read" -> {
                android.provider.Settings.Global.putString(ctx.contentResolver, "etesian_test_reply", "read")
                nm.cancel(ID_MESSAGE)
            }
            // Lock-screen stack tests: N separate silent messages ("Stack 1" newest last).
            "stack" -> for (i in 1..intent.getIntExtra("count", 6).coerceIn(1, 20)) {
                nm.notify(ID_STACK + i, Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_set_events)
                    .setContentTitle("Stack $i").setContentText("Test card $i of the lock-screen stack")
                    .setGroup("stack$i").setOnlyAlertOnce(true)
                    .setWhen(System.currentTimeMillis() + i * 1000L).setContentIntent(open).build())
            }
            // Clipboard tests: copy a line of text.
            "copy" -> ctx.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("test", intent.getStringExtra("text") ?: "Etesian clipboard test"))
            // Places the launcher widget [cls] (e.g. BelleGearClock) on the Widgets view, no picker.
            "widget" -> intent.getStringExtra("cls")?.let { WidgetsPage.current?.addForTest(it) }
            // "count" sample mails (CATEGORY_EMAIL, as the mail app posts them): more than the Belle Mail widget shows at once
            "mails" -> for (i in 1..intent.getIntExtra("count", 12)) nm.notify(ID_MAIL + i, Hidden.setSilent(Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_set_events)
                .setContentTitle("Sender $i").setContentText("Test mail number $i").setSubText("test@example.org")
                .setWhen(System.currentTimeMillis() - i * 60_000L).setShowWhen(true)
                .setContentIntent(open).setCategory(Notification.CATEGORY_EMAIL)).build())
            "cancel" -> { for (i in 1..30) nm.cancel(ID_MAIL + i); nm.cancel(ID_MESSAGE); nm.cancel(ID_PROGRESS); nm.cancel(ID_DONE); for (i in 1..20) nm.cancel(ID_STACK + i); for (i in 0..9) nm.cancel(ID_PERSON + i) }
        }
    }

    companion object {
        const val CHANNEL = "etesian_tests"
        const val KEY_REPLY = "reply"
        const val ID_MESSAGE = 7101
        const val ID_PROGRESS = 7102
        const val ID_DONE = 7103
        const val CHANNEL_DEFAULT = "etesian_tests_default"
        const val ID_STACK = 7200
        const val ID_PERSON = 7300
        const val ID_MAIL = 7400
        private var projection: android.media.projection.MediaProjection? = null
    }

    private fun swipe(ctx: Context, intent: Intent) {
        val n = intent.getIntExtra("fingers", 2).coerceIn(1, 5)
        val m = ctx.resources.displayMetrics
        val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        fun f(k: String, d: Float) = intent.getStringExtra(k)?.toFloatOrNull() ?: d
        val x0 = f("x", 0.5f) * w; val y0 = f("y", 0.5f) * h
        val dx = f("dx", 0f) * w; val dy = f("dy", 0f) * h
        val spread = intent.getBooleanExtra("spread", false)
        // A pinch starts wide: ScaleGestureDetector only begins past its minimum span (~170dp, 600 px here); from 0.45 of the
        // width to twice that it scales by 2, past the task list's zoom stop.
        val gap = (if (spread) 0.45f else 0.12f) * w
        val im = ctx.getSystemService(android.hardware.input.InputManager::class.java)
        val inject = im.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
        Thread {
            val down = android.os.SystemClock.uptimeMillis()
            val props = Array(n) { i -> android.view.MotionEvent.PointerProperties().apply { id = i; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
            fun at(p: Float) = Array(n) { i ->
                val off = (i - (n - 1) / 2f) * gap * (if (spread) 1 + p else 1f)
                android.view.MotionEvent.PointerCoords().apply {
                    x = x0 + off + (if (spread) 0f else dx * p); y = y0 + (if (spread) 0f else dy * p); pressure = 1f; size = 1f
                }
            }
            fun send(action: Int, k: Int, p: Float) {
                val e = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, k, props.copyOf(k).requireNoNulls(),
                    at(p).copyOf(k).requireNoNulls(), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                inject.invoke(im, e, 0)   // 0: async, never waits for the window
                e.recycle()
            }
            val ptr = android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
            send(android.view.MotionEvent.ACTION_DOWN, 1, 0f)
            for (k in 2..n) { Thread.sleep(10); send(android.view.MotionEvent.ACTION_POINTER_DOWN or ((k - 1) shl ptr), k, 0f) }
            val steps = 20
            for (s in 1..steps) { Thread.sleep(16); send(android.view.MotionEvent.ACTION_MOVE, n, s / steps.toFloat()) }
            for (k in n downTo 2) { Thread.sleep(10); send(android.view.MotionEvent.ACTION_POINTER_UP or ((k - 1) shl ptr), k, 1f) }
            send(android.view.MotionEvent.ACTION_UP, 1, 1f)
        }.start()
    }
}
