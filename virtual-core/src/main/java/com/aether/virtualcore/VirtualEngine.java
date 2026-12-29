package com.aether.virtualcore;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.util.List;

/**
 * Legacy compatibility shim. Real execution is handled by BlackBoxCore (Bcore).
 */
public final class VirtualEngine {
    private static final String TAG = "AetherVirtualEngine";

    private VirtualEngine() {}

    public static synchronized void init(Context context) {
        VirtualCore.init(context);
    }

    public static VirtualAppRecord installApk(Context context, File baseApk, List<File> allApks, String source) {
        return VirtualCore.importDownloadedApks(context, null, baseApk != null ? baseApk.getAbsolutePath() : null, null);
    }

    public static boolean launch(Context context, String packageName) {
        try {
            Intent direct = context.getPackageManager().getLaunchIntentForPackage(packageName);
            if (direct != null) {
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(direct);
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "launch fallback failed: " + t.getMessage());
        }
        return false;
    }
}
