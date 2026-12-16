package com.bompotis.etesian.launcher.platform;

import com.android.wm.shell.desktopmode.IDesktopTaskListener;

/**
 * The shell's desk listener with Etesian's header-drag callback. In Java so the launcher also builds against a shell
 * without it (no override needed there); with the Etesian frameworks patch the shell calls onTaskDrag.
 */
public abstract class DeskListenerBase extends IDesktopTaskListener.Stub {
    /**
     * onTaskDrag's transaction: the 12th method of IDesktopTaskListener.aidl. Read here by hand because the launcher
     * may be compiled against a shell interface without it, whose stub would drop the call.
     */
    private static final int TRANSACTION_ON_TASK_DRAG = android.os.IBinder.FIRST_CALL_TRANSACTION + 11;

    @Override
    public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
            throws android.os.RemoteException {
        if (code == TRANSACTION_ON_TASK_DRAG) {
            data.enforceInterface(DESCRIPTOR);
            final int displayId = data.readInt(), taskId = data.readInt();
            final float x = data.readFloat(), y = data.readFloat();
            final int metaState = data.readInt(), phase = data.readInt();
            onWindowDrag(displayId, taskId, x, y, metaState, phase);
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }

    /** phase 0 = move, 1 = let go, 2 = cancelled; raw display coordinates. */
    public void onTaskDrag(int displayId, int taskId, float x, float y, int metaState, int phase) {
        onWindowDrag(displayId, taskId, x, y, metaState, phase);
    }

    protected abstract void onWindowDrag(int displayId, int taskId, float x, float y, int metaState, int phase);
}
