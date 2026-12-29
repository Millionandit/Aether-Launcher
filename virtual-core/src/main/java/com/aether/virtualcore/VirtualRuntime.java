package com.aether.virtualcore;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Handles isolated virtual app installation (base + split APKs), ABI/density split selection,
 * and virtual signature spoof metadata.
 */
public final class VirtualRuntime {
    private static final String TAG = "AetherVirtualRuntime";

    private VirtualRuntime() {}

    public static File appDir(Context context, String pkg) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "virtual-apps/" + sanitize(pkg));
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    public static File microGDir(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "virtual-microg");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    public static synchronized VirtualAppRecord install(Context context, String packageNameHint, File baseApk, List<File> allApks, String source) {
        Context app = context.getApplicationContext();
        if (baseApk == null || !baseApk.exists()) return null;
        PackageManager pm = app.getPackageManager();
        PackageInfo info = pm.getPackageArchiveInfo(baseApk.getAbsolutePath(), PackageManager.GET_PERMISSIONS | PackageManager.GET_META_DATA);
        String pkg = (info != null && info.packageName != null) ? info.packageName : packageNameHint;
        if (pkg == null || pkg.isEmpty()) return null;

        File dir = appDir(app, pkg);
        cleanDirFiles(dir);

        List<File> selected = selectSplits(pkg, baseApk, allApks);
        List<String> installedPaths = new ArrayList<>();
        for (File src : selected) {
            File dst = new File(dir, src.getName());
            copyFile(src, dst);
            installedPaths.add(dst.getAbsolutePath());
        }

        // Persist install metadata (used by hook/proxy layer and signature spoofing).
        try {
            JSONObject meta = new JSONObject();
            meta.put("packageName", pkg);
            meta.put("source", source);
            meta.put("baseApk", new File(dir, baseApk.getName()).getAbsolutePath());
            JSONArray arr = new JSONArray();
            for (String p : installedPaths) arr.put(p);
            meta.put("apks", arr);
            meta.put("primaryAbi", choosePrimaryAbi(info));
            meta.put("signatureSha256", signatureDigestSha256(info));
            meta.put("signatureSpoofEnabled", true);
            writeText(new File(dir, "install.json"), meta.toString());
        } catch (Throwable t) {
            Log.w(TAG, "Failed to write install metadata: " + t.getMessage());
        }

        // Extract native libs for target ABI (arm64-v8a / armeabi-v7a) into isolated dir.
        extractNativeLibs(dir, selected, choosePrimaryAbi(info));

        String label = pkg;
        try {
            ApplicationInfo ai = info != null ? info.applicationInfo : null;
            if (ai != null) {
                ai.sourceDir = baseApk.getAbsolutePath();
                ai.publicSourceDir = baseApk.getAbsolutePath();
                label = pm.getApplicationLabel(ai).toString();
            }
        } catch (Throwable ignored) {}

        boolean usesMicroG = guessUsesMicroG(info);
        VirtualAppRecord record = new VirtualAppRecord(pkg, label, new File(dir, baseApk.getName()).getAbsolutePath(), source, choosePrimaryAbi(info), usesMicroG);
        VirtualCore.addOrUpdate(app, record);
        return record;
    }

    public static File getInstalledBaseApk(Context context, String pkg) {
        File dir = appDir(context, pkg);
        File meta = new File(dir, "install.json");
        if (meta.exists()) {
            try {
                JSONObject o = new JSONObject(readText(meta));
                String base = o.optString("baseApk", null);
                if (base != null) {
                    File f = new File(base);
                    if (f.exists()) return f;
                }
            } catch (Throwable ignored) {}
        }
        File[] files = dir.listFiles((d, n) -> n.endsWith(".apk"));
        if (files == null) return null;
        for (File f : files) { if (f.getName().toLowerCase().contains("base")) return f; }
        return files.length > 0 ? files[0] : null;
    }

    public static List<String> getInstalledSplitPaths(Context context, String pkg) {
        ArrayList<String> out = new ArrayList<>();
        File meta = new File(appDir(context, pkg), "install.json");
        if (!meta.exists()) return out;
        try {
            JSONObject o = new JSONObject(readText(meta));
            JSONArray arr = o.optJSONArray("apks");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String p = arr.optString(i, null);
                    if (p != null && new File(p).exists()) out.add(p);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static String getVirtualSignature(Context context, String pkg) {
        try {
            JSONObject o = new JSONObject(readText(new File(appDir(context, pkg), "install.json")));
            return o.optString("signatureSha256", "");
        } catch (Throwable ignored) { return ""; }
    }

    public static boolean isSignatureSpoofEnabled(Context context, String pkg) {
        try {
            JSONObject o = new JSONObject(readText(new File(appDir(context, pkg), "install.json")));
            return o.optBoolean("signatureSpoofEnabled", true);
        } catch (Throwable ignored) { return true; }
    }

    private static List<File> selectSplits(String pkg, File baseApk, List<File> allApks) {
        ArrayList<File> out = new ArrayList<>();
        out.add(baseApk);
        if (allApks == null) return out;
        String abi = preferredAbi();
        String density = "xxhdpi"; // safe default; real engine can read device density
        for (File f : allApks) {
            if (f == null || !f.exists()) continue;
            String n = f.getName().toLowerCase();
            if (f.getAbsolutePath().equals(baseApk.getAbsolutePath())) continue;
            if (!n.endsWith(".apk")) continue;
            boolean isConfig = n.contains("config") || n.contains("split");
            boolean abiMatch = n.contains("arm64") || n.contains("v8a") ? "arm64-v8a".equals(abi) : (n.contains("armeabi") || n.contains("v7a")) && "armeabi-v7a".equals(abi);
            boolean densityMatch = n.contains(density) || n.contains("dpi");
            boolean generic = n.contains("base") || (!isConfig);
            if (generic || abiMatch || densityMatch) {
                // include matching config splits; skip obviously foreign ABI splits
                boolean foreignAbi = (n.contains("x86") || n.contains("mips")) && !abiMatch;
                if (!foreignAbi) out.add(f);
            }
        }
        return out;
    }

    private static void extractNativeLibs(File dir, List<File> apks, String abi) {
        File libDir = new File(dir, "lib/" + abi);
        //noinspection ResultOfMethodCallIgnored
        libDir.mkdirs();
        for (File apk : apks) {
            try (ZipFile zf = new ZipFile(apk)) {
                java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String name = e.getName();
                    if (name == null || !name.startsWith("lib/" + abi + "/") || e.isDirectory()) continue;
                    String fileName = name.substring(name.lastIndexOf('/') + 1);
                    File out = new File(libDir, fileName);
                    try (InputStream in = zf.getInputStream(e); FileOutputStream os = new FileOutputStream(out)) {
                        copyStream(in, os);
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String choosePrimaryAbi(PackageInfo info) {
        // Prefer device-supported ABI. (Real engine should inspect APK lib folders.)
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)) return abi;
        }
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
    }

    public static String preferredAbi() { return choosePrimaryAbi(null); }

    private static boolean guessUsesMicroG(PackageInfo info) {
        try {
            if (info == null || info.requestedPermissions == null) return false;
            for (String p : info.requestedPermissions) {
                if (p == null) continue;
                if (p.startsWith("com.google.android") || p.contains("gms") || "com.android.vending.BILLING".equals(p)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static String signatureDigestSha256(PackageInfo info) {
        try {
            if (info == null || info.signatures == null || info.signatures.length == 0) return "";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(info.signatures[0].toByteArray());
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable ignored) { return ""; }
    }

    private static void cleanDirFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) { if (f.isFile()) //noinspection ResultOfMethodCallIgnored
            f.delete(); }
    }

    private static void copyFile(File src, File dst) {
        try (FileInputStream in = new FileInputStream(src); FileOutputStream os = new FileOutputStream(dst)) {
            copyStream(in, os);
        } catch (Throwable t) {
            Log.w(TAG, "copy failed: " + src + " -> " + dst + " : " + t.getMessage());
        }
    }

    private static void copyStream(InputStream in, FileOutputStream os) throws Exception {
        byte[] buf = new byte[8192]; int r;
        while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
    }

    private static String readText(File f) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192]; int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
        }
        return bos.toString("UTF-8");
    }

    private static void writeText(File f, String text) {
        try (FileOutputStream os = new FileOutputStream(f)) { os.write(text.getBytes("UTF-8")); } catch (Throwable ignored) {}
    }

    private static String sanitize(String s) { return s == null ? "app" : s.replaceAll("[^A-Za-z0-9._-]", "_"); }
}
