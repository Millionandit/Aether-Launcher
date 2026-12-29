package com.aether.virtualcore;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

final class AetherPackageImporter {
    private AetherPackageImporter() {}

    static File materializeToCache(Context context, Uri uri) {
        if (context == null || uri == null) return null;
        try {
            Context app = context.getApplicationContext();
            File dir = new File(app.getCacheDir(), "aether-imports");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            String name = queryDisplayName(app, uri);
            if (name == null || name.isEmpty()) name = "import_" + System.currentTimeMillis() + ".pkg";
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            // BlackBox single-file installer supports apk; for xapk/apks we pre-extract base+splits below in VirtualCore.
            File out = new File(dir, safe);
            try (InputStream in = app.getContentResolver().openInputStream(uri); FileOutputStream os = new FileOutputStream(out)) {
                if (in == null) return null;
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) os.write(buf, 0, r);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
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
