package com.aether.virtualcore;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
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
    private static final String KEY_BUNDLED_MICROG_SIGNATURE = "bundled_microg_signature";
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
     * Whether this host device already ships native Google Play Services as a pre-installed
     * system app. Regular user-installed microG/GMS packages (FLAG_SYSTEM == 0, common on
     * Huawei EMUI/HarmonyOS) must return false so Aether's bundled full microG stays active.
     */
    public static boolean hasNativeGoogleServices(Context context) {
        try {
            Context app = context != null ? context.getApplicationContext() : null;
            if (app == null) return false;
            PackageInfo info = app.getPackageManager().getPackageInfo("com.google.android.gms", 0);
            if (info == null || info.applicationInfo == null) return false;
            boolean isSystemApp = (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (info.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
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
     * Provision the bundled full microG GmsCore/FakeStore/GSF APKs into BlackBox FIRST.
     *
     * Note on bundled file names: fakestore.apk is the full 95 MB GmsCore
     * (com.google.android.gms, with auth-api / Continue with Google), gmscore.apk is
     * the 4 MB FakeStore (com.android.vending), and gsf.apk is com.google.android.gsf.
     * These are always installed from bundled assets, never replaced by a stripped
     * host-installed com.google.android.gms.
     */
    public static synchronized void ensureMicroGProvisioned(Context context) {
        if (microGProvisioned) return;
        Context app = context.getApplicationContext();
        File dir = VirtualRuntime.microGDir(app);
        boolean any = false;
        boolean foundAsset = false;

        // Always extract and install the bundled assets/microg/ APKs first.
        File bundledGmsCore = new File(dir, "com.google.android.gms.apk");
        File bundledFakeStore = new File(dir, "com.android.vending.apk");
        File bundledGsf = new File(dir, "com.google.android.gsf.apk");
        File legacyMicroGServices = new File(dir, "microg-services.apk");

        // preferredAsset -> destination; legacy names kept for older builds.
        String[][] bundledAssets = new String[][] {
                { "microg/fakestore.apk", "com.google.android.gms.apk" },
                { "microg/gmscore.apk", "com.android.vending.apk" },
                { "microg/gsf.apk", "com.google.android.gsf.apk" },
                { "microg/com.google.android.gms.apk", "com.google.android.gms.apk" },
                { "microg/com.android.vending.apk", "com.android.vending.apk" },
                { "microg/com.google.android.gsf.apk", "com.google.android.gsf.apk" },
                { "microg/microg-services.apk", "microg-services.apk" },
        };
        StringBuilder signature = new StringBuilder();
        for (String[] pair : bundledAssets) {
            File out = new File(dir, pair[1]);
            if (copyAssetIfExists(app, pair[0], out)) {
                foundAsset = true;
                if (out.length() > 0) signature.append(pair[1]).append('=').append(out.length()).append(';');
            }
        }

        String signatureKey = signature.toString();
        String installedSignature = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BUNDLED_MICROG_SIGNATURE, "");
        boolean bundledUpToDate = !signatureKey.isEmpty() && signatureKey.equals(installedSignature);

        File[] bundledApks = new File[] {
                bundledGmsCore, bundledFakeStore, bundledGsf, legacyMicroGServices
        };
        for (File f : bundledApks) {
            if (f == null || !f.exists() || f.length() <= 0L) continue;
            foundAsset = true;
            try {
                PackageInfo info = app.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
                String pkg = info != null ? info.packageName : null;
                if (pkg == null) continue;
                boolean installed = BlackBoxCore.get().isInstalled(pkg, BlackBoxCore.USER_ID);
                if (installed && bundledUpToDate) {
                    any = true;
                    continue;
                }
                top.niunaijun.blackbox.entity.pm.InstallResult r =
                        BlackBoxCore.get().installPackageAsUser(f, BlackBoxCore.USER_ID);
                if (r == null || !r.success) {
                    Log.w(TAG, "BlackBox bundled microG install failed for " + pkg
                            + (r != null && r.msg != null ? (": " + r.msg) : ""));
                    if (installed) any = true;
                } else {
                    Log.i(TAG, "Provisioned bundled microG component in BlackBox: " + pkg);
                    any = true;
                }
                try { VirtualRuntime.install(app, pkg, f, java.util.Collections.singletonList(f), "microg-bundled"); } catch (Throwable ignored) {}
            } catch (Throwable t) {
                Log.w(TAG, "microG provision failed for " + f.getName() + ": " + t.getMessage());
            }
        }
        if (any && !signatureKey.isEmpty() && !bundledUpToDate) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_BUNDLED_MICROG_SIGNATURE, signatureKey).apply();
        }

        // Only optional companion packages may be pulled from the host; core GMS/GSF/Vending
        // always come from the bundled full microG assets above.
        try {
            installHostPackageIntoVirtual(app, "org.microg.gms.droidguard");
            installHostPackageIntoVirtual(app, "com.google.android.gsf.login");
        } catch (Throwable t) {
            Log.w(TAG, "Optional host companion provisioning failed: " + t.getMessage());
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
        try {
            long assetSize = -1L;
            try (android.content.res.AssetFileDescriptor afd = context.getAssets().openFd(asset)) {
                assetSize = afd.getLength();
            } catch (Throwable ignored) {
            }
            if (out.exists() && out.length() > 0L && (assetSize <= 0L || out.length() == assetSize)) {
                return true;
            }
            if (out.exists()) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
            }
            try (InputStream in = context.getAssets().open(asset); FileOutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[16384]; int r;
                while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
                os.flush();
            }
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
