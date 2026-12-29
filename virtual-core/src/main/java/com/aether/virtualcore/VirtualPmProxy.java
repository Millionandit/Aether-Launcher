package com.aether.virtualcore;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;

/**
 * Virtual PackageManager proxy facade.
 * Resolves virtual app metadata from isolated install dir and applies signature spoof state.
 */
public final class VirtualPmProxy {
    private static final String TAG = "AetherVpm";

    private VirtualPmProxy() {}

    public static void init(Context context) {
        Log.i(TAG, "Virtual PM proxy initialized (isolated package registry active).");
    }

    public static PackageInfo getPackageInfo(Context context, String packageName, int flags) {
        File base = VirtualRuntime.getInstalledBaseApk(context, packageName);
        if (base == null) return null;
        PackageInfo info = context.getPackageManager().getPackageArchiveInfo(base.getAbsolutePath(), flags);
        // Signature spoof: ensure original signature metadata is retained for virtual runtime.
        if (info != null && VirtualRuntime.isSignatureSpoofEnabled(context, packageName)) {
            SignatureSpoofManager.register(context, packageName, base);
        }
        return info;
    }

    public static Intent resolveLaunchIntent(Context context, VirtualAppRecord record) {
        if (record == null) return null;
        // Prefer real launch activity from virtualized APK manifest when parseable.
        try {
            File base = VirtualRuntime.getInstalledBaseApk(context, record.packageName);
            if (base != null) {
                PackageManager pm = context.getPackageManager();
                PackageInfo info = pm.getPackageArchiveInfo(base.getAbsolutePath(), PackageManager.GET_ACTIVITIES);
                if (info != null && info.activities != null && info.activities.length > 0) {
                    String act = info.activities[0].name;
                    Intent intent = new Intent(VirtualCore.ACTION_LAUNCH_VIRTUAL);
                    intent.setComponent(new ComponentName(context.getPackageName(), StubActivity.class.getName()));
                    intent.putExtra(VirtualCore.EXTRA_PACKAGE, record.packageName);
                    intent.putExtra("aether_virtual", true);
                    intent.putExtra("target_activity", act);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    return intent;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "resolveLaunchIntent fallback: " + t.getMessage());
        }
        Intent intent = new Intent(VirtualCore.ACTION_LAUNCH_VIRTUAL);
        intent.setComponent(new ComponentName(context.getPackageName(), StubActivity.class.getName()));
        intent.putExtra(VirtualCore.EXTRA_PACKAGE, record.packageName);
        intent.putExtra("aether_virtual", true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }
}
