package top.niunaijun.blackbox.core.system.pm;

import android.content.pm.Signature;
import android.util.Log;

import java.util.concurrent.ConcurrentHashMap;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Per-package signature override for Pairip-protected apps imported into the sandbox.
 *
 * Pairip's native core compares the certificate reported by the virtual PackageManager
 * against the one baked into the protected app. A re-signed or sandbox-reported
 * certificate makes the core enter its self-destruct path (SIGSEGV). The importer
 * captures the original certificate before patching and registers it here; the
 * virtual PM then reports those bytes to the sandboxed app.
 */
public final class PairipSignatureOverride {
    private static final String TAG = "AetherPairipSig";
    private static final String PREFS = "aether_pairip_signatures";

    private static final ConcurrentHashMap<String, Signature> cache = new ConcurrentHashMap<>();

    private PairipSignatureOverride() {}

    /** Register the original certificate for a virtual package. */
    public static void register(String packageName, byte[] certDer) {
        if (packageName == null || packageName.isEmpty() || certDer == null || certDer.length == 0) return;
        try {
            Signature signature = new Signature(certDer);
            cache.put(packageName, signature);
            try {
                BlackBoxCore.getContext().getSharedPreferences(PREFS, 0)
                        .edit()
                        .putString(packageName, toHex(certDer))
                        .apply();
            } catch (Throwable ignored) {
                // Cache still works for the lifetime of the host process.
            }
        } catch (Throwable t) {
            Log.w(TAG, "Unable to register signature for " + packageName + ": " + t.getMessage());
        }
    }

    /** Return the original certificate, loading it from disk on first use in a forked process. */
    public static Signature get(String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        Signature cached = cache.get(packageName);
        if (cached != null) return cached;
        try {
            String hex = BlackBoxCore.getContext().getSharedPreferences(PREFS, 0)
                    .getString(packageName, null);
            if (hex == null || hex.isEmpty()) return null;
            Signature signature = new Signature(fromHex(hex));
            cache.put(packageName, signature);
            return signature;
        } catch (Throwable t) {
            Log.w(TAG, "Unable to load signature for " + packageName + ": " + t.getMessage());
            return null;
        }
    }

    public static Signature[] getArray(String packageName) {
        Signature signature = get(packageName);
        return signature == null ? null : new Signature[]{signature};
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xff;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0f];
        }
        return new String(out);
    }

    private static byte[] fromHex(String hex) {
        if ((hex.length() & 1) != 0) throw new IllegalArgumentException("Odd hex length");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) ((Character.digit(hex.charAt(i * 2), 16) << 4)
                    | Character.digit(hex.charAt(i * 2 + 1), 16));
        }
        return out;
    }
}
