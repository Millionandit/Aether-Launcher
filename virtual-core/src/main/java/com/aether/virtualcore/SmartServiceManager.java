package com.aether.virtualcore;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.IBinder;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * On-demand lifecycle manager for virtualized microG/services.
 * - Starts only when a virtualized app is launched.
 * - Shares a single virtual service instance across active sandboxed apps.
 * - Stops when the last virtualized app exits.
 * No persistent background work when idle.
 */
public final class SmartServiceManager {
    private static final String TAG = "AetherSmartService";
    private static final String PREFS = "aether_virtual_core";
    private static final String KEY_MICROG_ENABLED = "microg_enabled";
    private static final Set<String> activePackages = ConcurrentHashMap.newKeySet();
    private static volatile boolean microGRunning = false;
    private static volatile boolean microGProvisioned = false;

    private SmartServiceManager() {}

    public static boolean isMicroGEnabled(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_MICROG_ENABLED, true);
    }

    public static void setMicroGEnabled(Context context, boolean enabled) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_MICROG_ENABLED, enabled).apply();
        if (!enabled) {
            stopMicroG();
            try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), MicroGProxyService.class)); } catch (Throwable ignored) {}
            try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), SmartServiceManagerService.class)); } catch (Throwable ignored) {}
        }
    }

    public static String getStatusText(Context context) {
        if (!isMicroGEnabled(context)) return "Stopped (Disabled)";
        return microGRunning ? "Running (Active)" : "Stopped (Idle)";
    }

    public static synchronized void onVirtualAppLaunched(Context context, VirtualAppRecord record) {
        if (record != null) activePackages.add(record.packageName);
        if (!isMicroGEnabled(context)) {
            Log.i(TAG, "microG disabled by user; skipping virtual GMS startup.");
            return;
        }
        ensureMicroGProvisioned(context);
        if (!microGRunning) startMicroG(context);
        try {
            context.getApplicationContext().startService(new Intent(context.getApplicationContext(), SmartServiceManagerService.class));
            context.getApplicationContext().startService(new Intent(context.getApplicationContext(), MicroGProxyService.class));
        } catch (Throwable t) {
            Log.w(TAG, "Unable to start service: " + t.getMessage());
        }
    }

    public static synchronized void onVirtualAppClosed(Context context, String packageName) {
        if (packageName != null) activePackages.remove(packageName);
        if (activePackages.isEmpty()) {
            stopMicroG();
            try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), MicroGProxyService.class)); } catch (Throwable ignored) {}
            try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), SmartServiceManagerService.class)); } catch (Throwable ignored) {}
        }
    }

    public static synchronized void stopAll(Context context) {
        activePackages.clear();
        stopMicroG();
        try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), MicroGProxyService.class)); } catch (Throwable ignored) {}
        try { context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), SmartServiceManagerService.class)); } catch (Throwable ignored) {}
    }

    public static boolean isMicroGRunning() { return microGRunning; }
    public static int activeCount() { return activePackages.size(); }

    /**
     * Whether this host device already ships native Google Play Services.
     * When true, Aether's built-in microG is disabled to avoid conflicting GMS stacks.
     */
    public static boolean hasNativeGoogleServices(Context context) {
        try {
            Context app = context != null ? context.getApplicationContext() : null;
            if (app == null) return false;
            PackageInfo info = app.getPackageManager().getPackageInfo("com.google.android.gms", 0);
            if (info == null || info.applicationInfo == null) return false;
            boolean isSystemApp = (info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    || (info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            return isSystemApp && info.applicationInfo.enabled;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Signed-in Google accounts stored in the sandbox's virtual AccountManager store (never host).
     */
    public static java.util.List<String> getVirtualGoogleAccounts() {
        java.util.List<String> emails = new java.util.ArrayList<>();
        try {
            top.niunaijun.blackbox.fake.frameworks.BAccountManager am =
                    top.niunaijun.blackbox.fake.frameworks.BAccountManager.get();
            android.accounts.Account[] accounts = am.getAccountsAsUser("com.google");
            if (accounts == null || accounts.length == 0) {
                accounts = am.getAccountsAsUser(null);
            }
            if (accounts != null) {
                for (android.accounts.Account account : accounts) {
                    if (account == null || account.name == null || account.name.isEmpty()) continue;
                    if (account.type != null
                            && !account.type.toLowerCase(java.util.Locale.ROOT).contains("google")) continue;
                    if (!emails.contains(account.name)) emails.add(account.name);
                }
            }
        } catch (Throwable ignored) {
        }
        return emails;
    }

    /** Remove a signed-in Google account from the sandbox's virtual AccountManager store. */
    public static boolean removeVirtualGoogleAccount(String email) {
        try {
            top.niunaijun.blackbox.fake.frameworks.BAccountManager am =
                    top.niunaijun.blackbox.fake.frameworks.BAccountManager.get();
            android.accounts.Account[] accounts = am.getAccountsAsUser(null);
            if (accounts == null) return false;
            boolean removed = false;
            for (android.accounts.Account account : accounts) {
                if (account == null || account.name == null) continue;
                boolean match = email != null
                        ? email.equals(account.name)
                        : (account.type != null
                            && account.type.toLowerCase(java.util.Locale.ROOT).contains("google"));
                if (match) {
                    removed |= am.removeAccountExplicitly(account);
                }
            }
            return removed;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Provision microG/GMS into the BlackBox virtual user.
     * Prefers host-installed GMS/microG packages (matches device signature/ABI),
     * falls back to bundled assets in virtual-core/src/main/assets/microg/.
     */
    public static synchronized void ensureMicroGProvisioned(Context context) {
        if (microGProvisioned) return;
        Context app = context.getApplicationContext();
        boolean any = false;

        // Prefer real host-installed packages (microG or GMS) for compatibility.
        try {
            any |= installHostPackageIntoVirtual(app, "com.google.android.gms");
            any |= installHostPackageIntoVirtual(app, "com.google.android.gsf");
            any |= installHostPackageIntoVirtual(app, "com.android.vending");
            // Also try common microG/service companions if present on host.
            any |= installHostPackageIntoVirtual(app, "com.google.android.gsf.login");
            any |= installHostPackageIntoVirtual(app, "org.microg.gms.droidguard");
        } catch (Throwable t) {
            Log.w(TAG, "Host GMS provisioning failed: " + t.getMessage());
        }

        // Fallback to bundled assets when host packages are unavailable.
        File dir = VirtualRuntime.microGDir(app);
        boolean foundAsset = false;
        foundAsset |= copyAssetIfExists(app, "microg/com.google.android.gms.apk", new File(dir, "com.google.android.gms.apk"));
        foundAsset |= copyAssetIfExists(app, "microg/com.google.android.gsf.apk", new File(dir, "com.google.android.gsf.apk"));
        foundAsset |= copyAssetIfExists(app, "microg/microg-services.apk", new File(dir, "microg-services.apk"));
        foundAsset |= copyAssetIfExists(app, "microg/gmscore.apk", new File(dir, "com.google.android.gms.apk"));
        foundAsset |= copyAssetIfExists(app, "microg/gsf.apk", new File(dir, "com.google.android.gsf.apk"));
        foundAsset |= copyAssetIfExists(app, "microg/fakestore.apk", new File(dir, "com.android.vending.apk"));

        if (!any) {
            for (File f : new File[]{new File(dir, "com.google.android.gms.apk"), new File(dir, "com.google.android.gsf.apk"), new File(dir, "com.android.vending.apk"), new File(dir, "microg-services.apk")}) {
                if (!f.exists()) continue;
                try {
                    PackageInfo info = app.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
                    String pkg = info != null ? info.packageName : null;
                    if (pkg == null) continue;
                    if (BlackBoxCore.get().isInstalled(pkg, BlackBoxCore.USER_ID)) { any = true; continue; }
                    top.niunaijun.blackbox.entity.pm.InstallResult r = BlackBoxCore.get().installPackageAsUser(f, BlackBoxCore.USER_ID);
                    if (r == null || !r.success) {
                        Log.w(TAG, "BlackBox bundled microG install failed for " + pkg + (r != null && r.msg != null ? (": " + r.msg) : ""));
                    } else {
                        Log.i(TAG, "Provisioned bundled microG component in BlackBox: " + pkg);
                        any = true;
                    }
                    try { VirtualRuntime.install(app, pkg, f, java.util.Collections.singletonList(f), "microg-bundled"); } catch (Throwable ignored) {}
                } catch (Throwable t) {
                    Log.w(TAG, "microG provision failed for " + f.getName() + ": " + t.getMessage());
                }
            }
        } else {
            Log.i(TAG, "Using host-installed GMS/microG packages for virtual environment.");
        }

        if (!any && !foundAsset) {
            Log.w(TAG, "No microG/GMS available (host or bundled). Google sign-in may fail.");
        }
        microGProvisioned = true;
        Log.i(TAG, "microG provisioning complete. available=" + any + " bundledAssets=" + foundAsset + " dir=" + dir.getAbsolutePath());
    }

    private static boolean installHostPackageIntoVirtual(Context context, String packageName) {
        try {
            if (packageName == null) return false;
            if (BlackBoxCore.get().isInstalled(packageName, BlackBoxCore.USER_ID)) return true;
            PackageManager pm = context.getPackageManager();
            PackageInfo info;
            try {
                info = pm.getPackageInfo(packageName, 0);
            } catch (Throwable e) {
                return false;
            }
            if (info == null || info.applicationInfo == null || info.applicationInfo.sourceDir == null) return false;
            File base = new File(info.applicationInfo.sourceDir);
            if (!base.exists()) return false;
            top.niunaijun.blackbox.entity.pm.InstallResult r = top.niunaijun.blackbox.BlackBoxCore.get().installPackageAsUser(packageName, BlackBoxCore.USER_ID);
            if (r == null || !r.success) {
                // Fallback to file install path.
                r = BlackBoxCore.get().installPackageAsUser(base, BlackBoxCore.USER_ID);
            }
            if (r != null && r.success) {
                Log.i(TAG, "Provisioned host package into BlackBox: " + packageName);
                return true;
            }
            Log.w(TAG, "Failed to provision host package " + packageName + (r != null && r.msg != null ? (": " + r.msg) : ""));
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "installHostPackageIntoVirtual failed for " + packageName + ": " + t.getMessage());
            return false;
        }
    }

    private static boolean copyAssetIfExists(Context context, String asset, File out) {
        try (InputStream in = context.getAssets().open(asset); FileOutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[8192]; int r;
            while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static synchronized void startMicroG(Context context) {
        ensureMicroGProvisioned(context);
        microGRunning = true;
        Log.i(TAG, "microG virtual services marked active (on-demand). active=" + activePackages.size());
    }

    private static synchronized void stopMicroG() {
        if (!microGRunning) return;
        microGRunning = false;
        Log.i(TAG, "microG virtual services stopped (no active sandboxed apps).");
    }

    /** Minimal stoppable service anchor; does no work when idle. */
    public static class SmartServiceManagerService extends Service {
        @Override public IBinder onBind(Intent intent) { return null; }
        @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }
    }
}
