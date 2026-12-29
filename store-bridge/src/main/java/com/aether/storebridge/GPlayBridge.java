package com.aether.storebridge;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import com.aether.virtualcore.VirtualAppRecord;
import com.aether.virtualcore.VirtualCore;
import com.aurora.gplayapi.data.models.App;
import com.aurora.gplayapi.data.models.AuthData;
import com.aurora.gplayapi.data.models.File;
import com.aurora.gplayapi.data.providers.DeviceInfoProvider;
import com.aurora.gplayapi.helpers.AppDetailsHelper;
import com.aurora.gplayapi.helpers.AuthHelper;
import com.aurora.gplayapi.helpers.PurchaseHelper;
import com.aurora.gplayapi.helpers.SearchHelper;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Play Store bridge using Aurora gplayapi.
 * - Anonymous: obtains auth via Aurora dispenser then builds AuthData.
 * - Google: builds AuthData from an AAS token (obtained via embedded WebView OAuth flow).
 * - Search/details: gplayapi helpers.
 * - Download: PurchaseHelper.purchase() returns base+split APK URLs from Google CDN.
 */
public class GPlayBridge {
    private static final String TAG = "AetherStore";
    private static final String PREFS = "aether_store_bridge";
    private static final String KEY_MODE = "mode";
    private static final String KEY_EMAIL = "email";
    private static final String KEY_AAS = "aas";
    private static final String KEY_AUTH = "auth";
    private static final String DEFAULT_DISPENSER = "https://auroraoss.com/api/auth";

    private final Context app;
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true)
            .build();

    private volatile AuthData authData;

    public interface Progress { void onProgress(String msg); }

    public GPlayBridge(Context context) { this.app = context.getApplicationContext(); }

    public StoreModels.StoreAuthState getState() {
        StoreModels.StoreAuthState s = new StoreModels.StoreAuthState();
        s.mode = prefs().getString(KEY_MODE, "none");
        s.email = prefs().getString(KEY_EMAIL, "");
        s.authToken = prefs().getString(KEY_AUTH, "");
        s.aasToken = prefs().getString(KEY_AAS, "");
        return s;
    }

    private android.content.SharedPreferences prefs() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void logout() { authData = null; prefs().edit().clear().apply(); }

    public static final String GOOGLE_EMBEDDED_URL =
            "https://accounts.google.com/EmbeddedSetup/identifier?flowName=EmbeddedSetupAndroid&flowEntry=ServiceLogin";
    public static final String GOOGLE_FALLBACK_URL = "https://accounts.google.com/ServiceLogin?service=googleplay";
    public static final String TOKEN_AUTH_URL = "https://android.clients.google.com/auth";

    public boolean loginWithGoogle(String email, String aasToken) throws Exception {
        if (aasToken == null || aasToken.trim().isEmpty()) return false;
        String em = (email == null || email.trim().isEmpty()) ? "google@local" : email.trim();
        AuthData data = buildAuthData(em, aasToken.trim());
        data.setAnonymous$lib_release(false);
        authData = data;
        prefs().edit().putString(KEY_MODE, "google").putString(KEY_EMAIL, em)
                .putString(KEY_AAS, aasToken.trim()).putString(KEY_AUTH, "").apply();
        return true;
    }

    /**
     * Exchange an oauth_token cookie value (from embedded Google WebView) for an AAS token.
     * This mirrors Aurora/Play auth flow: oauth_token -> AAS via android.clients.google.com/auth.
     */
    public String exchangeOAuthTokenForAas(String oauthToken) throws Exception {
        if (oauthToken == null || oauthToken.trim().isEmpty()) throw new IOException("Missing oauth_token");
        FormBody body = new FormBody.Builder()
                .add("Token", oauthToken.trim())
                .add("service", "ac2dm")
                .add("get_accountid", "1")
                .add("ACCESS_TOKEN", "1")
                .add("add_account", "1")
                .build();
        Request req = new Request.Builder().url(TOKEN_AUTH_URL)
                .post(body)
                .header("User-Agent", "GoogleAuth/1.4")
                .build();
        try (Response resp = http.newCall(req).execute()) {
            String text = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) throw new IOException("Google sign-in could not be completed (server response " + resp.code() + "). Please try again.");
            String aas = parseKv(text, "Token");
            if (aas == null || aas.isEmpty()) aas = parseKv(text, "Auth");
            if (aas == null || aas.isEmpty()) throw new IOException("Google sign-in did not return a valid token. Please try again.");
            return aas;
        }
    }

    public boolean loginWithOAuthToken(String email, String oauthToken) throws Exception {
        String aas = exchangeOAuthTokenForAas(oauthToken);
        return loginWithGoogle(email, aas);
    }

    private static String parseKv(String body, String key) {
        if (body == null) return null;
        for (String line : body.split("\r?\n")) {
            String[] parts = line.split("=", 2);
            if (parts.length == 2 && key.equalsIgnoreCase(parts[0].trim())) return parts[1].trim();
        }
        return null;
    }

    public boolean loginAnonymous() throws Exception {
        // Fetch anonymous auth from Aurora dispenser (returns JSON with email + auth token fields).
        Request req = new Request.Builder().url(DEFAULT_DISPENSER)
                .post(new FormBody.Builder().build())
                .header("User-Agent", "AetherLauncher/1.0")
                .build();
        try (Response resp = http.newCall(req).execute()) {
            String body = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) throw new IOException("Dispenser HTTP " + resp.code() + ": " + body);
            org.json.JSONObject o = new org.json.JSONObject(body);
            String auth = o.optString("authToken", o.optString("auth", ""));
            String email = o.optString("email", "anonymous@aurora.local");
            String aas = o.optString("aasToken", o.optString("aas", ""));
            if (auth.isEmpty()) {
                org.json.JSONObject d = o.optJSONObject("data");
                if (d != null) { auth = d.optString("authToken", d.optString("auth", "")); email = d.optString("email", email); aas = d.optString("aasToken", aas); }
            }
            if (auth.isEmpty() && aas.isEmpty()) throw new IOException("Anonymous token unavailable from dispenser");

            AuthData data;
            if (!aas.isEmpty()) {
                data = buildAuthData(email, aas);
            } else {
                data = new AuthData(email);
                try { data.setAuthToken$lib_release(auth); } catch (Throwable ignored) {}
                try { data.setDeviceInfoProvider$lib_release(new DeviceInfoProvider(deviceProps(), Locale.getDefault().toString())); } catch (Throwable ignored) {}
                try { data.setLocale$lib_release(Locale.getDefault()); } catch (Throwable ignored) {}
            }
            data.setAnonymous$lib_release(true);
            authData = data;
            prefs().edit().putString(KEY_MODE, "anonymous").putString(KEY_EMAIL, email)
                    .putString(KEY_AUTH, auth).putString(KEY_AAS, aas).apply();
            return true;
        }
    }

    private AuthData buildAuthData(String email, String aasToken) throws Exception {
        // Use AuthHelper via reflection-friendly defaults: build(email, aasToken, Token.AAS, true, props, locale)
        try {
            Class<?> tokenCls = Class.forName("com.aurora.gplayapi.helpers.AuthHelper$Token");
            Object aas = Enum.valueOf((Class<Enum>) tokenCls.asSubclass(Enum.class), "AAS");
            java.lang.reflect.Method m = AuthHelper.INSTANCE.getClass().getMethod("build", String.class, String.class, tokenCls, boolean.class, Properties.class, Locale.class);
            Object r = m.invoke(AuthHelper.INSTANCE, email, aasToken, aas, true, deviceProps(), Locale.getDefault());
            return (AuthData) r;
        } catch (Throwable t) {
            // Fallback: minimal auth data
            AuthData data = new AuthData(email);
            try { data.setAasToken$lib_release(aasToken); } catch (Throwable ignored) {}
            try { data.setDeviceInfoProvider$lib_release(new DeviceInfoProvider(deviceProps(), Locale.getDefault().toString())); } catch (Throwable ignored) {}
            try { data.setLocale$lib_release(Locale.getDefault()); } catch (Throwable ignored) {}
            return data;
        }
    }

    private AuthData ensureSession() throws Exception {
        if (authData != null) return authData;
        StoreModels.StoreAuthState s = getState();
        if ("google".equals(s.mode) && s.aasToken != null && !s.aasToken.isEmpty()) {
            loginWithGoogle(s.email, s.aasToken);
            return authData;
        }
        if ("anonymous".equals(s.mode) && s.aasToken != null && !s.aasToken.isEmpty()) {
            AuthData data = buildAuthData(s.email.isEmpty() ? "anonymous@aurora.local" : s.email, s.aasToken);
            data.setAnonymous$lib_release(true);
            authData = data;
            return data;
        }
        loginAnonymous();
        if (authData == null) throw new IOException("No store session");
        return authData;
    }

    public List<StoreModels.StoreApp> search(String query) throws Exception {
        AuthData auth = ensureSession();
        try {
            SearchHelper helper = new SearchHelper(auth);
            com.aurora.gplayapi.data.models.SearchBundle bundle = helper.searchResults(query, null);
            List<StoreModels.StoreApp> out = new ArrayList<>();
            if (bundle != null && bundle.getAppList() != null) {
                for (App a : bundle.getAppList()) out.add(toStoreApp(a));
            }
            if (!out.isEmpty()) return out;
        } catch (Throwable t) {
            Log.w(TAG, "gplayapi search failed, falling back: " + t.getMessage());
        }
        return searchFallback(query);
    }

    public StoreModels.StoreApp details(String packageName) throws Exception {
        AuthData auth = ensureSession();
        try {
            AppDetailsHelper helper = new AppDetailsHelper(auth);
            App a = helper.getAppByPackageName(packageName);
            if (a != null) return toStoreApp(a);
        } catch (Throwable t) {
            Log.w(TAG, "gplayapi details failed, falling back: " + t.getMessage());
        }
        return detailsFallback(packageName);
    }

    /** Download base+split APKs via gplayapi purchase and import to VirtualCore. */
    public VirtualAppRecord downloadAndImport(String packageName, long versionCode, int offerType, Progress progress) throws Exception {
        AuthData auth = ensureSession();
        if (progress != null) progress.onProgress("Requesting download from Play Store...");
        List<File> files;
        try {
            PurchaseHelper ph = new PurchaseHelper(auth);
            // purchase(packageName, versionCode, offerType, certificateHash, token, patchVersion, patchFormat)
            files = (List<File>) PurchaseHelper.class.getMethod("purchase", String.class, int.class, int.class, String.class, String.class, Integer.class, com.aurora.gplayapi.Constants.PatchFormat.class)
                    .invoke(ph, packageName, (int) versionCode, offerType, "", "", null, null);
        } catch (Throwable t) {
            throw new IOException("Purchase/download request failed: " + t.getMessage(), t);
        }
        if (files == null || files.isEmpty()) throw new IOException("No files returned (app may be paid/incompatible or session invalid)");
        java.io.File dir = new java.io.File(app.getFilesDir(), "store-downloads/" + sanitize(packageName));
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        List<java.io.File> downloaded = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            String url = f.getUrl();
            if (url == null || url.trim().isEmpty()) continue;
            String name = f.getName();
            if (name == null || name.trim().isEmpty()) {
                String tname = (f.getType() != null) ? f.getType().name() : "FILE";
                name = "BASE".equals(tname) ? "base.apk" : ("split_" + i + ".apk");
            }
            if (!name.endsWith(".apk") && !name.endsWith(".obb")) name = name + ".apk";
            java.io.File out = new java.io.File(dir, sanitize(name));
            if (progress != null) progress.onProgress("Downloading " + (i + 1) + "/" + files.size() + ": " + name);
            downloadTo(url, out);
            downloaded.add(out);
        }
        if (downloaded.isEmpty()) throw new IOException("No files downloaded");
        java.io.File base = null;
        for (java.io.File f : downloaded) { String n = f.getName().toLowerCase(Locale.US); if (n.contains("base") && n.endsWith(".apk")) { base = f; break; } }
        if (base == null) { for (java.io.File f : downloaded) { if (f.getName().endsWith(".apk")) { base = f; break; } } }
        if (base == null) base = downloaded.get(0);
        if (progress != null) progress.onProgress("Importing to sandbox...");
        List<String> paths = new ArrayList<>();
        for (java.io.File f : downloaded) paths.add(f.getAbsolutePath());
        VirtualAppRecord rec = VirtualCore.importDownloadedApks(app, packageName, base.getAbsolutePath(), paths);
        if (rec == null) throw new IOException("Import failed");
        if (progress != null) progress.onProgress("Done. Added to sandbox.");
        return rec;
    }

    private void downloadTo(String url, java.io.File out) throws Exception {
        Request req = new Request.Builder().url(url).get().header("User-Agent", mobileUa()).build();
        try (Response resp = http.newCall(req).execute()) {
            if (!resp.isSuccessful()) throw new IOException("HTTP " + resp.code());
            if (resp.body() == null) throw new IOException("Empty body");
            try (InputStream in = resp.body().byteStream(); FileOutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[8192]; int r;
                while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
            }
        }
    }

    private StoreModels.StoreApp toStoreApp(App a) {
        StoreModels.StoreApp s = new StoreModels.StoreApp();
        s.packageName = a.getPackageName() != null ? a.getPackageName() : "";
        s.title = a.getDisplayName() != null ? a.getDisplayName() : s.packageName;
        s.developer = a.getDeveloperName() != null ? a.getDeveloperName() : "";
        s.versionName = a.getVersionName() != null ? a.getVersionName() : "";
        try { s.versionCode = a.getVersionCode(); } catch (Throwable ignored) {}
        try { s.sizeBytes = a.getSize(); } catch (Throwable ignored) {}
        try {
            if (a.getIconArtwork() != null) s.iconUrl = a.getIconArtwork().getUrl();
        } catch (Throwable ignored) {}
        try { s.offerType = a.getOfferType(); } catch (Throwable ignored) { s.offerType = 1; }
        return s;
    }

    // --- fallback web parsing (best-effort) ---
    private List<StoreModels.StoreApp> searchFallback(String query) throws Exception {
        String url = "https://play.google.com/store/search?q=" + Uri.encode(query) + "&c=apps&hl=en";
        Request req = new Request.Builder().url(url).header("User-Agent", mobileUa()).build();
        try (Response resp = http.newCall(req).execute()) {
            String html = resp.body() != null ? resp.body().string() : "";
            if (!resp.isSuccessful()) throw new IOException("Search HTTP " + resp.code());
            ArrayList<StoreModels.StoreApp> out = new ArrayList<>();
            java.util.regex.Pattern p = java.util.regex.Pattern.compile("/store/apps/details\\?id=([A-Za-z0-9_\\.]+)");
            java.util.regex.Matcher m = p.matcher(html);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            while (m.find() && seen.size() < 20) seen.add(m.group(1));
            for (String pkg : seen) {
                StoreModels.StoreApp a = new StoreModels.StoreApp();
                a.packageName = pkg; a.title = pkg; a.developer = "Google Play"; a.offerType = 1;
                out.add(a);
            }
            return out;
        }
    }

    private StoreModels.StoreApp detailsFallback(String pkg) throws Exception {
        String url = "https://play.google.com/store/apps/details?id=" + Uri.encode(pkg) + "&hl=en&gl=US";
        Request req = new Request.Builder().url(url).header("User-Agent", mobileUa()).build();
        try (Response resp = http.newCall(req).execute()) {
            String html = resp.body() != null ? resp.body().string() : "";
            StoreModels.StoreApp a = new StoreModels.StoreApp();
            a.packageName = pkg; a.title = extractMeta(html, "og:title", pkg);
            a.iconUrl = extractMeta(html, "og:image", null); a.developer = "Google Play"; a.offerType = 1;
            return a;
        }
    }

    private static String extractMeta(String html, String prop, String fallback) {
        String needle = "property=\"" + prop + "\"";
        int i = html.indexOf(needle);
        if (i < 0) needle = "name=\"" + prop + "\"";
        i = html.indexOf(needle);
        if (i < 0) return fallback;
        int c = html.indexOf("content=\"", i);
        if (c < 0) return fallback;
        int e = html.indexOf("\"", c + 9);
        if (e < 0) return fallback;
        return html.substring(c + 9, e);
    }

    private static Properties deviceProps() {
        Properties props = new Properties();
        props.setProperty("UserReadableName", "aether-pixel7");
        props.setProperty("Build.HARDWARE", "panther");
        props.setProperty("Build.RADIO", "unknown");
        props.setProperty("Build.BOOTLOADER", "unknown");
        props.setProperty("Build.FINGERPRINT", "google/panther/panther:13/TQ3A.230901.001/10750268:user/release-keys");
        props.setProperty("Build.BRAND", "google");
        props.setProperty("Build.DEVICE", "panther");
        props.setProperty("Build.VERSION.SDK_INT", "33");
        props.setProperty("Build.MODEL", "Pixel 7");
        props.setProperty("Build.MANUFACTURER", "Google");
        props.setProperty("Build.PRODUCT", "panther");
        props.setProperty("Build.ID", "TQ3A.230901.001");
        props.setProperty("Build.VERSION.RELEASE", "13");
        props.setProperty("TouchScreen", "3");
        props.setProperty("Keyboard", "1");
        props.setProperty("Navigation", "1");
        props.setProperty("ScreenLayout", "2");
        props.setProperty("HasHardKeyboard", "false");
        props.setProperty("HasFiveWayNavigation", "false");
        props.setProperty("GL.Version", "196610");
        props.setProperty("Screen.Density", "420");
        props.setProperty("Screen.Width", "1080");
        props.setProperty("Screen.Height", "2400");
        props.setProperty("Platforms", "arm64-v8a,armeabi-v7a,armeabi");
        props.setProperty("SharedLibraries", "android.ext.services,android.ext.shared,android.test.runner,com.android.location.provider,com.google.android.gms,com.google.android.maps,javax.obex");
        props.setProperty("Features", "android.hardware.bluetooth,android.hardware.camera,android.hardware.faketouch,android.hardware.location,android.hardware.location.gps,android.hardware.location.network,android.hardware.microphone,android.hardware.screen.landscape,android.hardware.screen.portrait,android.hardware.sensor.accelerometer,android.hardware.touchscreen,android.hardware.touchscreen.multitouch,android.hardware.touchscreen.multitouch.distinct,android.hardware.touchscreen.multitouch.jazzhand,android.hardware.wifi,android.software.live_wallpaper");
        props.setProperty("Locales", "en_US");
        props.setProperty("GSF.version", "203615037");
        props.setProperty("Vending.version", "82201710");
        props.setProperty("Vending.versionString", "22.0.17-21 [0] [PR] 332555730");
        props.setProperty("CellOperator", "310260");
        props.setProperty("SimOperator", "310260");
        props.setProperty("TimeZone", "UTC-10");
        props.setProperty("Client", "android-google");
        return props;
    }

    private static String sanitize(String s) { return s == null ? "app" : s.replaceAll("[^A-Za-z0-9._-]", "_"); }
    private static String mobileUa() { return "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"; }
}
