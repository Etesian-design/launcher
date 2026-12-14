package com.bompotis.etesian.launcher.platform;

import com.android.systemui.shared.recents.ILauncherProxy;

/**
 * The launcher proxy's base, for calls only some SystemUIs make. Java, because it lets a method implement an
 * interface method without saying so: these compile whether or not this platform's ILauncherProxy has them.
 */
abstract class LauncherProxyBase extends ILauncherProxy.Stub {
    /** A tap on an empty part of a desktop status bar (PC builds). Etesian's home has no floating views to close. */
    public void closeFloatingViews(int displayId) {
    }
}
