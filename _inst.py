import os
root=r"C:\ProjectAether"
p=os.path.join(root,'virtual-core','src','main','java','com','aether','virtualcore','SplitInstaller.java')
open(p,'w',encoding='utf-8').write(r'''package com.aether.virtualcore;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

public final class SplitInstaller {
    private static final String TAG = "AetherSplitInstaller";
    private SplitInstaller() {}

    public static boolean install(Context context, String packageName, List<String> apkPaths) {
        if (apkPaths == null || apkPaths.isEmpty()) return false;
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.Session session = null;
        try {
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            if (Build.VERSION.SDK_INT >= 31) {
                try { params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED); } catch (Throwable ignored) {}
            }
            int sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);
            for (String path : apkPaths) {
                File f = new File(path);
                if (!f.exists() || !f.getName().endsWith(".apk")) continue;
                try (InputStream in = new FileInputStream(f); OutputStream out = session.openWrite(f.getName(), 0, f.length())) {
                    byte[] buf = new byte[8192]; int r;
                    while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                    session.fsync(out);
                }
            }
            Intent intent = new Intent(context, SplitInstallerReceiver.class);
            intent.putExtra(VirtualCore.EXTRA_PACKAGE, packageName);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(context, packageName.hashCode(), intent, flags);
            session.commit(pi.getIntentSender());
            session.close();
            session = null;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Split install failed: " + t.getMessage(), t);
            try { if (session != null) session.abandon(); } catch (Throwable ignored) {}
            return false;
        }
    }
}
''')
open(os.path.join(root,'virtual-core','src','main','java','com','aether','virtualcore','SplitInstallerReceiver.java'),'w',encoding='utf-8').write(r'''package com.aether.virtualcore;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;
import android.widget.Toast;

public class SplitInstallerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String pkg = intent.getStringExtra(VirtualCore.EXTRA_PACKAGE);
        if (status == PackageInstaller.STATUS_SUCCESS) {
            Log.i("AetherInstaller", "Installed " + pkg);
            Toast.makeText(context, "Sandbox package installed: " + pkg, Toast.LENGTH_SHORT).show();
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
            }
        } else {
            Log.w("AetherInstaller", "Install failed: " + status + " " + msg);
            Toast.makeText(context, "Install failed: " + msg, Toast.LENGTH_LONG).show();
        }
    }
}
''')
print('ok')
