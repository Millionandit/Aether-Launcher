package com.aether.virtualcore;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Aether virtual-core runtime facade.
 *
 * Provides:
 * - isolated split-APK install (base + ABI/density splits) into per-app virtual dir
 * - virtual PM/AM proxy routing via declared stub components
 * - virtual signature spoof metadata registration for GMS/microG compatibility
 * - SmartServiceManager on-demand microG lifecycle integration
 *
 * The full BlackBox/VirtualApp hook engine can be bundled as a drop-in payload; this
 * implementation is a real executable runtime/integration layer (no persistent idle services).
 */
public final class VirtualCore {
    private static final String TAG = "AetherVirtualCore";
    private static final String PREFS = "aether_virtual_core";
    private static final String KEY_APPS = "virtual_apps";
    public static final String ACTION_LAUNCH_VIRTUAL = "com.aether.virtualcore.action.LAUNCH";
    public static final String EXTRA_PACKAGE = "virtual_package";
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static volatile String lastError = "";
    private static volatile boolean sBlackBoxInitialized = false;
    private static volatile ImportProgressListener sImportProgressListener = null;

    /** Structured progress for APK / XAPK / APKS / APKM import. percent < 0 means indeterminate. */
    public static final class ImportProgress {
        public final String stage;
        public final int percent;

        public ImportProgress(String stage, int percent) {
            this.stage = stage == null ? "" : stage;
            this.percent = percent;
        }
    }

    public interface ImportProgressListener {
        void onProgress(ImportProgress progress);
    }

    public static void setImportProgressListener(ImportProgressListener listener) {
        sImportProgressListener = listener;
    }

    public static void clearImportProgressListener(ImportProgressListener listener) {
        if (sImportProgressListener == listener) sImportProgressListener = null;
    }

    private static void reportImport(String stage, int percent) {
        ImportProgressListener listener = sImportProgressListener;
        if (listener != null) {
            try { listener.onProgress(new ImportProgress(stage, percent)); } catch (Throwable ignored) {}
        }
    }

    private static final class UnsupportedBundleException extends Exception {
        UnsupportedBundleException(String message) { super(message); }
    }

    private VirtualCore() {}

    public static String getLastError() { return lastError == null ? "" : lastError; }
    public static void clearLastError() { lastError = ""; }
    static void setLastError(String msg) { lastError = msg == null ? "" : msg; }

    public static String friendlyError(Throwable t, String fallback) {
        if (t == null) return fallback;
        String m = t.getMessage();
        if (m == null) m = "";
        String low = m.toLowerCase();
        if (low.contains("no space") || low.contains("enospc")) return "Not enough storage space to complete this action. Free up space and try again.";
        if (low.contains("permission") || low.contains("denied") || low.contains("security")) return "Android blocked this action due to a permission restriction. Check app permissions and try again.";
        if (low.contains("abi") || low.contains("unsupported")) return "This app may not support your device's CPU/Android version (ABI mismatch). Try a compatible APK build.";
        if (low.contains("split") || low.contains("base.apk") || low.contains("archive")) return "The APK package is incomplete or corrupted. Re-download the full APK/APKS/XAPK file and try again.";
        if (t instanceof java.io.IOException) return "Could not read the selected file. Make sure the download is complete and try again.";
        return fallback;
    }

    /** One-time lazy BlackBox initialization; repeated calls used to redo provider/daemon wiring. */
    public static synchronized void init(Context context) {
        if (sBlackBoxInitialized) return;
        Context app = context != null ? context.getApplicationContext() : null;
        if (app == null) return;
        try {
            if (top.niunaijun.blackbox.BlackBoxCore.getContext() == null) {
                BlackBoxCore.get().doAttachBaseContext(app);
            }
            BlackBoxCore.get().doCreate(app);
            sBlackBoxInitialized = true;
        } catch (Throwable ignored) {
        }
    }

    public static List<VirtualAppRecord> getVirtualApps(Context context) {
        Context app = context.getApplicationContext();
        ArrayList<VirtualAppRecord> out = new ArrayList<>();
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        // Source of truth: real BlackBox virtual user packages.
        try {
            java.util.List<android.content.pm.PackageInfo> pkgs = top.niunaijun.blackbox.BlackBoxCore.get().getInstalledPackages(0, BlackBoxCore.USER_ID);
            android.content.pm.PackageManager pm = app.getPackageManager();
            for (android.content.pm.PackageInfo p : pkgs) {
                if (p == null || p.packageName == null) continue;
                String pkg = p.packageName;
                if (seen.contains(pkg)) continue;
                seen.add(pkg);
                String label = pkg;
                try {
                    if (p.applicationInfo != null) {
                        CharSequence l = p.applicationInfo.loadLabel(pm);
                        if (l != null && l.length() > 0) label = l.toString();
                    }
                } catch (Throwable ignored) {}
                String source = isMicroGSystemPackage(pkg) ? "microg-bundled" : "blackbox";
                out.add(new VirtualAppRecord(pkg, label, "", source, preferredAbi(), guessUsesMicroGFromInstalled(pkg)));
            }
        } catch (Throwable t) {
            Log.w(TAG, "BlackBox package list unavailable: " + t.getMessage());
        }
        // Merge any local records (fallback/import metadata) not present in BlackBox list.
        String raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_APPS, "[]");
        if (raw == null) raw = "[]";
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                try {
                    VirtualAppRecord r = VirtualAppRecord.fromJson(arr.getJSONObject(i));
                    if (r.packageName != null && !r.packageName.isEmpty() && !seen.contains(r.packageName)) out.add(r);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static boolean guessUsesMicroGFromInstalled(String pkg) {
        if (pkg == null) return false;
        if (isMicroGSystemPackage(pkg)) return true;
        String p = pkg.toLowerCase();
        return p.contains("google") || p.contains("gms") || p.contains("vending");
    }

    public static void addListener(Runnable listener) { if (listener != null) listeners.add(listener); }
    public static void removeListener(Runnable listener) { if (listener != null) listeners.remove(listener); }
    private static void notifyChanged() { for (Runnable r : listeners) { try { r.run(); } catch (Throwable ignored) {} } }

    private static void save(Context context, List<VirtualAppRecord> apps) {
        Context app = context.getApplicationContext();
        JSONArray arr = new JSONArray();
        for (VirtualAppRecord r : apps) {
            try { arr.put(r.toJson()); } catch (Throwable ignored) {}
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_APPS, arr.toString()).apply();
        notifyChanged();
    }

    public static synchronized void addOrUpdate(Context context, VirtualAppRecord record) {
        if (record == null || record.packageName == null) return;
        ArrayList<VirtualAppRecord> apps = new ArrayList<>(getVirtualApps(context));
        int idx = -1;
        for (int i = 0; i < apps.size(); i++) {
            if (record.packageName.equals(apps.get(i).packageName)) { idx = i; break; }
        }
        if (idx >= 0) apps.set(idx, record); else apps.add(record);
        save(context, apps);
    }

    public static synchronized void remove(Context context, String packageName) {
        ArrayList<VirtualAppRecord> apps = new ArrayList<>();
        for (VirtualAppRecord r : getVirtualApps(context)) {
            if (packageName == null || !packageName.equals(r.packageName)) apps.add(r);
        }
        save(context, apps);
        try { deleteRecursive(VirtualRuntime.appDir(context, packageName)); } catch (Throwable ignored) {}
        SmartServiceManager.onVirtualAppClosed(context, packageName);
    }

    public static VirtualAppRecord getRecord(Context context, String packageName) {
        for (VirtualAppRecord r : getVirtualApps(context)) {
            if (packageName != null && packageName.equals(r.packageName)) return r;
        }
        return null;
    }

    public static boolean isVirtualPackage(Context context, String packageName) {
        return getRecord(context, packageName) != null;
    }

    public static boolean isMicroGSystemPackage(String packageName) {
        if (packageName == null) return false;
        return "com.google.android.gms".equals(packageName)
                || "com.google.android.gsf".equals(packageName)
                || "com.android.vending".equals(packageName)
                || "org.microg.gms.droidguard".equals(packageName)
                || "com.google.android.gsf.login".equals(packageName);
    }

    /** User-facing sandbox apps (hides bundled microG system packages). */
    public static List<VirtualAppRecord> getUserVirtualApps(Context context) {
        List<VirtualAppRecord> all = getVirtualApps(context);
        ArrayList<VirtualAppRecord> out = new ArrayList<>();
        for (VirtualAppRecord r : all) {
            if (r == null) continue;
            if (isMicroGSystemPackage(r.packageName)) continue;
            if ("microg-bundled".equals(r.source)) continue;
            out.add(r);
        }
        return out;
    }

    public static Intent getLaunchIntent(Context context, String packageName) {
        init(context);
        VirtualAppRecord record = getRecord(context, packageName);
        if (record == null) return null;
        return VirtualAmProxy.buildLaunchIntent(context, record);
    }

    private static void showToastSafe(Context context, String msg) {
        if (context == null || msg == null) return;
        final Context appCtx = context.getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {}
        });
    }

    public static boolean launch(Context context, String packageName) {
        try {
            clearLastError();
            init(context);
            VirtualAppRecord record = getRecord(context, packageName);
            if (record == null) {
                setLastError("This sandbox app is not installed in Aether Sandbox. Import it again, then try launching.");
                showToastSafe(context, getLastError());
                return false;
            }
            // Ensure virtual microG is provisioned/started only on-demand for sandbox launches.
            try { SmartServiceManager.onVirtualAppLaunched(context.getApplicationContext(), record); } catch (Throwable ignored) {}
            boolean ok = BlackBoxCore.get().launchApk(packageName);
            if (!ok && "com.google.android.gms".equals(packageName)) {
                String[] activities = new String[] {
                    "org.microg.gms.auth.login.LoginActivity",
                    "org.microg.gms.ui.SettingsActivity"
                };
                for (String cls : activities) {
                    try {
                        Intent explicit = new Intent();
                        explicit.setClassName("com.google.android.gms", cls);
                        explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        top.niunaijun.blackbox.BlackBoxCore.get().startActivity(explicit, BlackBoxCore.USER_ID);
                        ok = true;
                        break;
                    } catch (Throwable ignored) {}
                }
            }
            if (!ok) {
                String msg = getLastError().isEmpty()
                        ? ("Couldn't launch " + record.label + ". Try re-importing the app. If it needs Google sign-in, enable microG in Sandbox Manager.")
                        : getLastError();
                setLastError(msg);
                showToastSafe(context, msg);
            }
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "Launch failed: " + t.getMessage(), t);
            String msg = friendlyError(t, "Couldn't launch this sandbox app. Try re-importing the APK/APKS/XAPK file.");
            setLastError(msg);
            showToastSafe(context, msg);
            return false;
        }
    }

    /** Open the full microG Settings activity inside the virtual environment. */
    public static boolean launchMicroGSettings(Context context) {
        try {
            clearLastError();
            init(context);
            VirtualAppRecord record = getRecord(context, "com.google.android.gms");
            if (record == null) {
                setLastError("Bundled microG is not provisioned in Aether Sandbox yet.");
                showToastSafe(context, getLastError());
                return false;
            }
            try { SmartServiceManager.onVirtualAppLaunched(context.getApplicationContext(), record); } catch (Throwable ignored) {}
            Intent settings = new Intent();
            settings.setClassName("com.google.android.gms", "org.microg.gms.ui.SettingsActivity");
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            top.niunaijun.blackbox.BlackBoxCore.get().startActivity(settings, BlackBoxCore.USER_ID);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "microG settings launch failed: " + t.getMessage(), t);
            String msg = "Couldn't open microG Settings. Make sure microG is enabled and provisioned, then try again.";
            setLastError(msg);
            showToastSafe(context, msg);
            return false;
        }
    }

    /**
     * Explicitly open the sandboxed microG Google sign-in flow inside the virtual environment.
     * Never routes through the host AccountManager or the host's com.google.android.gms.
     */
    public static boolean launchGoogleSignIn(Context context) {
        try {
            clearLastError();
            init(context);
            VirtualAppRecord record = getRecord(context, "com.google.android.gms");
            if (record == null) {
                setLastError("Bundled microG is not provisioned in Aether Sandbox yet.");
                showToastSafe(context, getLastError());
                return false;
            }
            // Ensure virtual microG is provisioned/started only on-demand.
            try { SmartServiceManager.onVirtualAppLaunched(context.getApplicationContext(), record); } catch (Throwable ignored) {}

            Intent login = new Intent();
            login.setClassName("com.google.android.gms", "org.microg.gms.auth.login.LoginActivity");
            login.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                top.niunaijun.blackbox.BlackBoxCore.get().startActivity(login, BlackBoxCore.USER_ID);
                return true;
            } catch (Throwable primaryError) {
                Log.w(TAG, "microG LoginActivity unavailable: " + primaryError.getMessage());
            }

            Intent minuteMaid = new Intent();
            minuteMaid.setClassName("com.google.android.gms", "org.microg.gms.auth.uiflows.minutemaid.MinuteMaidActivity");
            minuteMaid.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                top.niunaijun.blackbox.BlackBoxCore.get().startActivity(minuteMaid, BlackBoxCore.USER_ID);
                return true;
            } catch (Throwable ignored) {}

            boolean ok = BlackBoxCore.get().launchApk("com.google.android.gms");
            if (!ok) {
                String msg = "Couldn't open Google sign-in inside the sandbox. Make sure microG is ON and provisioned, then try again.";
                setLastError(msg);
                showToastSafe(context, msg);
            }
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "microG sign-in launch failed: " + t.getMessage(), t);
            String msg = "Couldn't open Google sign-in inside the sandbox. Make sure microG is ON and provisioned, then try again.";
            setLastError(msg);
            showToastSafe(context, msg);
            return false;
        }
    }

    public static Drawable loadIcon(Context context, String packageName) {
        try {
            File base = VirtualRuntime.getInstalledBaseApk(context, packageName);
            if (base != null && base.exists()) {
                PackageManager pm = context.getPackageManager();
                PackageInfo info = pm.getPackageArchiveInfo(base.getAbsolutePath(), 0);
                if (info != null && info.applicationInfo != null) {
                    ApplicationInfo ai = info.applicationInfo;
                    ai.sourceDir = base.getAbsolutePath();
                    ai.publicSourceDir = base.getAbsolutePath();
                    return ai.loadIcon(pm);
                }
            }
        } catch (Throwable ignored) {}
        try {
            return context.getPackageManager().getApplicationIcon(packageName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static VirtualAppRecord importApkUri(Context context, Uri uri) {
        try {
            clearLastError();
            init(context);
            VirtualAppRecord rec = importApkUriInternal(context, uri);
            if (rec == null && getLastError().isEmpty()) {
                setLastError("Import failed. Make sure you selected a valid .apk, .apks, .xapk, or .apkm file.");
            }
            return rec;
        } catch (Throwable t) {
            Log.w(TAG, "Import failed: " + t.getMessage(), t);
            setLastError(friendlyError(t, "Import failed. The file may be corrupted or unsupported."));
            return null;
        }
    }

    static VirtualAppRecord importApkUriInternal(Context context, Uri uri) {
        Context app = context.getApplicationContext();
        File dir = new File(app.getCacheDir(), "virtual-imports");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String name = queryDisplayName(app, uri);
        if (name == null || name.isEmpty()) name = "import_" + System.currentTimeMillis() + ".apk";
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot >= 0) ext = name.substring(dot + 1).toLowerCase();
        File out = new File(dir, name.replaceAll("[^A-Za-z0-9._-]", "_"));
        long expectedSize = queryDisplaySize(app, uri);
        reportImport("Copying package…", 0);
        long copied = 0L;
        int lastReported = -1;
        try (InputStream in = app.getContentResolver().openInputStream(uri); FileOutputStream os = new FileOutputStream(out)) {
            if (in == null) {
                setLastError("Could not open the selected file. Please choose the downloaded APK/APKS/XAPK/APKM again.");
                reportImport("Import failed", -1);
                return null;
            }
            byte[] buf = new byte[16384]; int r;
            while ((r = in.read(buf)) != -1) {
                os.write(buf, 0, r);
                copied += r;
                if (expectedSize > 0) {
                    int pct = (int) Math.min(30L, copied * 30L / expectedSize);
                    if (pct >= lastReported + 2 || pct == 30) {
                        reportImport("Copying package… " + pct + "%", pct);
                        lastReported = pct;
                    }
                }
            }
            os.flush();
        } catch (Throwable t) {
            Log.w(TAG, "Import failed: " + t.getMessage(), t);
            setLastError(friendlyError(t, "Could not read the selected file. The download may be incomplete or corrupted."));
            reportImport("Import failed", -1);
            return null;
        }
        if (out.length() <= 0L) {
            setLastError("The selected file is empty. Download the package again and try importing it.");
            reportImport("Import failed", -1);
            return null;
        }

        boolean isArchive = "xapk".equals(ext) || "apks".equals(ext) || "apkm".equals(ext) || "zip".equals(ext);
        // Some content providers return a generic name for shared bundles; sniff the ZIP magic.
        if (!isArchive && hasZipHeader(out) && guessPackageFromApk(app, out) == null) isArchive = true;

        if (isArchive) {
            List<File> extracted;
            try {
                extracted = extractApksFromArchive(out, new File(dir, stripExt(out.getName())));
            } catch (UnsupportedBundleException e) {
                Log.w(TAG, "Unsupported bundle: " + e.getMessage());
                setLastError(e.getMessage());
                reportImport("Unsupported bundle", -1);
                return null;
            }
            if (extracted.isEmpty()) {
                setLastError("This package archive does not contain any APK files. Download the full .xapk/.apks/.apkm file and try again.");
                reportImport("Import failed", -1);
                return null;
            }
            File base = pickBaseApk(extracted);
            if (base == null) {
                setLastError("Could not find the base APK inside this package. The file may be corrupted; try downloading it again.");
                reportImport("Import failed", -1);
                return null;
            }
            reportImport("Installing into Aether Sandbox…", -1);
            VirtualAppRecord rec = installSplitPackage(app, base, extracted, "imported");
            if (rec == null && getLastError().isEmpty()) {
                setLastError("The selected package could not be imported into the sandbox. It may be corrupted or incompatible with this device.");
            }
            reportImport(rec != null ? "Complete" : "Import failed", rec != null ? 100 : -1);
            return rec;
        }
        reportImport("Installing into Aether Sandbox…", -1);
        VirtualAppRecord rec = installSplitPackage(app, out, java.util.Collections.singletonList(out), "imported");
        if (rec == null && getLastError().isEmpty()) {
            setLastError("The selected APK could not be imported. It may be corrupted or incompatible with this device.");
        }
        reportImport(rec != null ? "Complete" : "Import failed", rec != null ? 100 : -1);
        return rec;
    }

    /** Import a downloaded base APK (and optional splits already downloaded alongside it). */
    public static VirtualAppRecord importDownloadedApks(Context context, String packageNameHint, String baseApkPath, List<String> allPaths) {
        init(context);
        Context app = context.getApplicationContext();
        File base = baseApkPath != null ? new File(baseApkPath) : null;
        List<File> all = new ArrayList<>();
        if (allPaths != null) {
            for (String pth : allPaths) {
                if (pth == null) continue;
                File f = new File(pth);
                if (f.exists()) all.add(f);
            }
        }
        if (base == null || !base.exists()) base = pickBaseApk(all);
        if (base == null || !base.exists()) return null;
        if (all.isEmpty()) all.add(base);
        VirtualAppRecord rec = installSplitPackage(app, base, all, "store");
        if (rec == null && packageNameHint != null && !packageNameHint.isEmpty()) {
            rec = new VirtualAppRecord(packageNameHint, packageNameHint, base.getAbsolutePath(), "store", preferredAbi(), true);
            addOrUpdate(app, rec);
        }
        return rec;
    }

    private static VirtualAppRecord installSplitPackage(Context context, File baseApk, List<File> allApks, String source) {
        try {
            if (baseApk == null || !baseApk.exists()) {
                setLastError("The selected package file is missing or could not be read.");
                return null;
            }
            if (baseApk.length() <= 0L) {
                setLastError("The base APK inside this package is empty. Download the full package and try again.");
                return null;
            }
            // Install the full split-APK set (base + splits + native libs) into BlackBox virtual space.
            // Split APKs are never installed as standalone packages: they have no manifest of their own.
            List<File> splitSet = allApks == null
                    ? Collections.singletonList(baseApk)
                    : new ArrayList<>(allApks);
            for (File sp : splitSet) {
                if (sp == null || !sp.exists() || sp.length() <= 0L) {
                    setLastError("One of the APK entries in this bundle is empty or missing. Download the full package and try again.");
                    return null;
                }
            }
            top.niunaijun.blackbox.entity.pm.InstallResult result =
                    BlackBoxCore.get().installSplitPackageAsUser(baseApk, splitSet, BlackBoxCore.USER_ID);
            if (result == null || !result.success) {
                String msg = (result != null && result.msg != null && !result.msg.isEmpty())
                        ? result.msg
                        : "BlackBox could not install this package. It may be corrupted or incompatible with this device.";
                setLastError("Install failed: " + sanitizeEngineMessage(msg));
                return null;
            }
            String pkg = result.packageName != null ? result.packageName : guessPackageFromApk(context, baseApk);
            if (pkg == null || pkg.isEmpty()) {
                setLastError("The package was installed but its package name could not be determined.");
                return null;
            }
            String label = guessLabelFromApk(context, baseApk, pkg);
            boolean usesMicroG = guessUsesMicroGFromPath(context.getPackageManager(), baseApk.getAbsolutePath()) || isMicroGSystemPackage(pkg);
            VirtualAppRecord rec = new VirtualAppRecord(pkg, label, baseApk.getAbsolutePath(), source, preferredAbi(), usesMicroG);
            addOrUpdate(context, rec);
            return rec;
        } catch (Throwable t) {
            Log.w(TAG, "installSplitPackage failed: " + t.getMessage(), t);
            setLastError(friendlyError(t, "Couldn't install this package into the sandbox."));
            return null;
        }
    }

    private static String sanitizeEngineMessage(String msg) {
        if (msg == null) return "Unknown install error.";
        String low = msg.toLowerCase();
        if (low.contains("split") || low.contains("abi") || low.contains("config")) {
            return "This package needs split APKs that are not fully supported by the current installer. Try a full universal APK, or import the full APKS/XAPK package.";
        }
        if (low.contains("sign")) return "The package signature is invalid or incompatible.";
        if (low.contains("parse")) return "The APK file is corrupted or incomplete.";
        return msg.length() > 160 ? "The package could not be installed. It may be corrupted or incompatible with this device." : msg;
    }

    private static String guessPackageFromApk(Context context, File apk) {
        try {
            PackageInfo info = context.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            return info != null ? info.packageName : null;
        } catch (Throwable ignored) { return null; }
    }

    private static String guessLabelFromApk(Context context, File apk, String fallback) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info != null && info.applicationInfo != null) {
                ApplicationInfo ai = info.applicationInfo;
                ai.sourceDir = apk.getAbsolutePath();
                ai.publicSourceDir = apk.getAbsolutePath();
                CharSequence l = pm.getApplicationLabel(ai);
                if (l != null) return l.toString();
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    public static VirtualAppRecord cloneInstalledApp(Context context, String packageName) {
        init(context);
        PackageManager pm = context.getApplicationContext().getPackageManager();
        try {
            ApplicationInfo ai = pm.getApplicationInfo(packageName, 0);
            String label = packageName;
            try { label = pm.getApplicationLabel(ai).toString(); } catch (Throwable ignored) {}
            File base = new File(ai.sourceDir);
            List<File> all = new ArrayList<>();
            all.add(base);
            if (ai.splitSourceDirs != null) {
                for (String s : ai.splitSourceDirs) { if (s != null) all.add(new File(s)); }
            }
            VirtualAppRecord record = VirtualRuntime.install(context, packageName, base, all, "cloned");
            if (record == null) {
                record = new VirtualAppRecord(packageName, label + " (Sandbox)", ai.sourceDir, "cloned", preferredAbi(), guessUsesMicroGFromPath(pm, ai.sourceDir));
                addOrUpdate(context, record);
            } else {
                // keep a friendly cloned label
                record = new VirtualAppRecord(record.packageName, label + " (Sandbox)", record.apkPath, "cloned", record.abi, record.usesMicroG);
                addOrUpdate(context, record);
            }
            SignatureSpoofManager.register(context, packageName, base);
            return record;
        } catch (Throwable t) {
            Log.w(TAG, "Clone failed: " + t.getMessage());
            return null;
        }
    }

    public static String preferredAbi() {
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)) return abi;
        }
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
    }

    private static boolean guessUsesMicroGFromPath(PackageManager pm, String apkPath) {
        try {
            PackageInfo info = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_PERMISSIONS);
            if (info == null || info.requestedPermissions == null) return false;
            for (String p : info.requestedPermissions) {
                if (p == null) continue;
                if (p.startsWith("com.google.android") || p.contains("gms") || "com.android.vending.BILLING".equals(p)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean hasZipHeader(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] magic = new byte[4];
            return fis.read(magic) == 4 && magic[0] == 'P' && magic[1] == 'K'
                    && (magic[2] == 3 || magic[2] == 5 || magic[2] == 7) && (magic[3] == 4 || magic[3] == 6 || magic[3] == 8);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static long queryDisplaySize(Context context, Uri uri) {
        Cursor c = null;
        try {
            c = context.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0) return c.getLong(idx);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return -1L;
    }

    private static boolean isSupportedZipMethod(int method) {
        return method == ZipEntry.STORED || method == ZipEntry.DEFLATED;
    }

    /**
     * Extract every .apk entry from a .xapk/.apks/.apkm/.zip bundle into virtual-imports.
     * Reports byte/entry extraction progress, validates non-zero sizes, and surfaces a clear
     * error for unsupported compression (e.g. Brotli-compressed .apkm entries).
     */
    private static List<File> extractApksFromArchive(File archive, File dir) throws UnsupportedBundleException {
        ArrayList<File> out = new ArrayList<>();
        if (dir.exists()) deleteRecursive(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();

        if (!hasZipHeader(archive)) {
            throw new UnsupportedBundleException(
                    "This .apkm/.xapk bundle is not a standard ZIP archive and cannot be unpacked by Aether. "
                            + "Download a universal .apk or a standard .apks/.xapk package and try again.");
        }

        try (ZipFile zf = new ZipFile(archive)) {
            ArrayList<ZipEntry> apkEntries = new ArrayList<>();
            long totalApkBytes = 0L;
            java.util.Enumeration<? extends ZipEntry> enumeration = zf.entries();
            while (enumeration.hasMoreElements()) {
                ZipEntry entry = enumeration.nextElement();
                if (entry.isDirectory() || entry.getName() == null) continue;
                if (!entry.getName().toLowerCase().endsWith(".apk")) continue;
                if (!isSupportedZipMethod(entry.getMethod())) {
                    throw new UnsupportedBundleException(
                            "This bundle uses an unsupported compression format ("
                                    + compressionName(entry.getMethod())
                                    + ", e.g. Brotli-compressed .apkm entries). "
                                    + "Please download a standard .apk, .apks, or .xapk package and try again.");
                }
                apkEntries.add(entry);
                if (entry.getSize() > 0) totalApkBytes += entry.getSize();
            }
            if (apkEntries.isEmpty()) return out;

            long extractedBytes = 0L;
            int lastReported = 29;
            for (int i = 0; i < apkEntries.size(); i++) {
                ZipEntry entry = apkEntries.get(i);
                String n = entry.getName();
                String simple = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
                File f = new File(dir, simple);
                try (InputStream is = zf.getInputStream(entry); FileOutputStream os = new FileOutputStream(f)) {
                    if (is == null) {
                        throw new UnsupportedBundleException("Could not read APK entry " + simple + " from this bundle.");
                    }
                    byte[] buf = new byte[16384]; int r;
                    while ((r = is.read(buf)) != -1) {
                        os.write(buf, 0, r);
                        extractedBytes += r;
                    }
                    os.flush();
                }
                if (f.length() <= 0L || (entry.getSize() > 0 && f.length() != entry.getSize())) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    throw new UnsupportedBundleException(
                            "APK entry " + simple + " was incomplete or empty. Download the full package again and try importing it.");
                }
                out.add(f);
                int pct;
                if (totalApkBytes > 0) {
                    pct = 30 + (int) Math.min(45L, extractedBytes * 45L / totalApkBytes);
                } else {
                    pct = 30 + (i + 1) * 45 / apkEntries.size();
                }
                if (pct >= lastReported + 2 || pct == 75) {
                    reportImport("Extracting bundle… " + pct + "%", pct);
                    lastReported = pct;
                }
            }
            reportImport("Extracting bundle… 75%", 75);
        } catch (UnsupportedBundleException e) {
            throw e;
        } catch (ZipException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            if (msg.contains("compression") || msg.contains("method") || msg.contains("cen header")) {
                throw new UnsupportedBundleException(
                        "This .apkm/.xapk bundle uses an unsupported compression format (such as Brotli). "
                                + "Please download a standard .apk, .apks, or .xapk package and try again.");
            }
            Log.w(TAG, "Archive extract failed: " + e.getMessage(), e);
            throw new UnsupportedBundleException(
                    "Could not open this package archive. The file may be corrupted or use an unsupported format; re-download it and try again.");
        } catch (Throwable t) {
            Log.w(TAG, "Archive extract failed: " + t.getMessage(), t);
            throw new UnsupportedBundleException(
                    "Could not extract this package archive. The file may be corrupted; re-download it and try again.");
        }
        return out;
    }

    private static String compressionName(int method) {
        switch (method) {
            case ZipEntry.STORED: return "STORED";
            case ZipEntry.DEFLATED: return "DEFLATED";
            case 12: return "BZIP2";
            case 14: return "LZMA";
            case 93: return "Brotli";
            case 98: return "Zstandard";
            default: return "method " + method;
        }
    }

    private static File pickBaseApk(List<File> apks) {
        if (apks == null || apks.isEmpty()) return null;
        for (File f : apks) {
            String n = f.getName().toLowerCase();
            if (n.equals("base.apk") || n.startsWith("base") || n.contains("base-master")) return f;
        }
        for (File f : apks) {
            String n = f.getName().toLowerCase();
            if (n.endsWith(".apk") && !n.contains("config") && !n.contains("split")) return f;
        }
        for (File f : apks) if (f.getName().toLowerCase().endsWith(".apk")) return f;
        return apks.get(0);
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.'); return dot >= 0 ? name.substring(0, dot) : name;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String queryDisplayName(Context context, Uri uri) {
        Cursor c = null;
        try {
            c = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }
}
