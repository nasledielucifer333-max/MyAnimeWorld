package com.myanimeworld.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Non-exported receiver for PackageInstaller session status of the in-app self-update. */
public final class AppUpdateInstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!AppUpdateManager.ACTION_INSTALL_RESULT.equals(intent.getAction())) return;
        try {
            AppUpdateManager.get(context).handleInstallResult(intent);
        } catch (Throwable ignored) {}
    }
}
