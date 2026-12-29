package com.aether.virtualcore;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Virtual signature spoof manager.
 *
 * Stores original package signatures for virtualized apps and exposes them to the
 * virtual PM proxy layer so GMS/microG-dependent apps see expected signatures.
 * (Hooking is activated by the full engine payload; this class provides real metadata/state.)
 */
public final class SignatureSpoofManager {
    private static final String TAG = "AetherSigSpoof";
    private static final ConcurrentHashMap<String, String> spoofed = new ConcurrentHashMap<>();
    private static volatile boolean initialized = false;

    private SignatureSpoofManager() {}

    public static synchronized void init(Context context) {
        if (initialized) return;
        initialized = true;
        Log.i(TAG, "Signature spoof manager ready (virtual PM hook integration point).");
    }

    public static void register(Context context, String packageName, File baseApk) {
        if (packageName == null || baseApk == null || !baseApk.exists()) return;
        try {
            PackageManager pm = context.getApplicationContext().getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(baseApk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (info != null && info.signatures != null && info.signatures.length > 0) {
                spoofed.put(packageName, info.signatures[0].toCharsString());
            }
        } catch (Throwable t) {
            Log.w(TAG, "Unable to capture signature for " + packageName + ": " + t.getMessage());
        }
    }

    public static String getSpoofedSignature(String packageName) { return spoofed.get(packageName); }
}
