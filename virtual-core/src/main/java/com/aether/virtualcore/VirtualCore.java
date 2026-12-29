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
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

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
                setLastError("Import failed. Make sure you selected a valid .apk, .apks, or .xapk file.");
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
        try (InputStream in = app.getContentResolver().openInputStream(uri); FileOutputStream os = new FileOutputStream(out)) {
            if (in == null) {
                setLastError("Could not open the selected file. Please choose the downloaded APK/APKS/XAPK again.");
                return null;
            }
            byte[] buf = new byte[8192]; int r;
            while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
        } catch (Throwable t) {
            Log.w(TAG, "Import failed: " + t.getMessage(), t);
            setLastError(friendlyError(t, "Could not read the selected file. The download may be incomplete or corrupted."));
            return null;
        }

        if ("xapk".equals(ext) || "apks".equals(ext) || "zip".equals(ext)) {
            List<File> extracted = extractApksFromArchive(out, new File(dir, stripExt(out.getName())));
            if (extracted.isEmpty()) {
                setLastError("This package archive does not contain any APK files. Download the full .xapk/.apks file and try again.");
                return null;
            }
            File base = pickBaseApk(extracted);
            if (base == null) {
                setLastError("Could not find the base APK inside this package. The file may be corrupted; try downloading it again.");
                return null;
            }
            // Install the base APK into BlackBox and stage its split APKs/native libs alongside it.
            // Never install split APKs as standalone packages: they have no manifest of their own and
            // overwrite/conflict with the base package (a common cause of Play Games import failures).
            VirtualAppRecord rec = installSplitPackage(app, base, extracted, "imported");
            if (rec == null && getLastError().isEmpty()) {
                setLastError("The selected package could not be imported into the sandbox. It may be corrupted or incompatible with this device.");
            }
            return rec;
        }
        VirtualAppRecord rec = installSplitPackage(app, out, java.util.Collections.singletonList(out), "imported");
        if (rec == null && getLastError().isEmpty()) {
            setLastError("The selected APK could not be imported. It may be corrupted or incompatible with this device.");
        }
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
            // Install into real BlackBox virtual space.
            top.niunaijun.blackbox.entity.pm.InstallResult result = BlackBoxCore.get().installPackageAsUser(baseApk, BlackBoxCore.USER_ID);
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
            if (allApks != null && allApks.size() > 1) {
                try {
                    java.io.File appDir = top.niunaijun.blackbox.core.env.BEnvironment.getAppDir(pkg);
                    java.io.File libDir = top.niunaijun.blackbox.core.env.BEnvironment.getAppLibDir(pkg);
                    if (appDir != null) appDir.mkdirs();
                    if (libDir != null) libDir.mkdirs();
                    for (java.io.File sp : allApks) {
                        if (sp == null || !sp.exists() || sp.equals(baseApk)) continue;
                        if (appDir != null) {
                            java.io.File destApk = new java.io.File(appDir, sp.getName());
                            java.nio.file.Files.copy(sp.toPath(), destApk.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        }
                        // Extract native .so libraries for ABIs supported by this device.
                        if (libDir != null) {
                            java.util.List<String> abis = java.util.Arrays.asList(Build.SUPPORTED_ABIS);
                            try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.FileInputStream(sp))) {
                                java.util.zip.ZipEntry ze;
                                while ((ze = zis.getNextEntry()) != null) {
                                    String name = ze.getName();
                                    if (!ze.isDirectory() && name.startsWith("lib/") && name.endsWith(".so")) {
                                        String abi = name.substring(4, name.lastIndexOf('/'));
                                        if (abis.contains(abi)) {
                                            java.io.File soFile = new java.io.File(libDir, new java.io.File(name).getName());
                                            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(soFile)) {
                                                byte[] buf = new byte[8192];
                                                int len;
                                                while ((len = zis.read(buf)) > 0) fos.write(buf, 0, len);
                                            }
                                        }
                                    }
                                    zis.closeEntry();
                                }
                            } catch (Throwable ignored) {}
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Split APK copy warning: " + t.getMessage());
                }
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

    private static List<File> extractApksFromArchive(File archive, File dir) {
        ArrayList<File> out = new ArrayList<>();
        // Clear stale splits from previous imports of the same archive name.
        if (dir.exists()) deleteRecursive(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (ZipInputStream zis = new ZipInputStream(new java.io.FileInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String n = entry.getName();
                if (n == null) continue;
                String lower = n.toLowerCase();
                if (!lower.endsWith(".apk")) continue;
                String simple = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
                File f = new File(dir, simple);
                try (FileOutputStream os = new FileOutputStream(f)) {
                    byte[] buf = new byte[8192]; int r;
                    while ((r = zis.read(buf)) != -1) os.write(buf, 0, r);
                }
                out.add(f);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Archive extract failed: " + t.getMessage());
        }
        return out;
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
