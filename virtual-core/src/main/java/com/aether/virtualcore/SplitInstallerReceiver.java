package com.aether.virtualcore;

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
            Toast.makeText(context, "Sandbox package installed. Launching...", Toast.LENGTH_SHORT).show();
            if (pkg != null) {
                try {
                    Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(launch);
                    }
                } catch (Throwable t) {
                    Log.w("AetherInstaller", "Post-install launch failed: " + t.getMessage());
                    Toast.makeText(context, "App was installed, but it couldn't be launched automatically. Open it from the App Drawer.", Toast.LENGTH_LONG).show();
                }
            }
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(confirm); }
                catch (Throwable t) { Toast.makeText(context, "Android needs confirmation to install this app, but the confirmation screen could not be opened.", Toast.LENGTH_LONG).show(); }
            }
        } else {
            Log.w("AetherInstaller", "Install failed: " + status + " " + msg);
            String friendly;
            if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                friendly = "Installation was cancelled.";
            } else if (status == PackageInstaller.STATUS_FAILURE_BLOCKED || status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
                friendly = "Android blocked this installation. Another version may conflict, or the package is not allowed on this device.";
            } else if (status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE || status == PackageInstaller.STATUS_FAILURE_INVALID) {
                friendly = "This app package is not compatible with this device or is corrupted. Try downloading a compatible APK/APKS/XAPK build.";
            } else if (status == PackageInstaller.STATUS_FAILURE_STORAGE) {
                friendly = "Not enough storage space to install this app. Free up space and try again.";
            } else {
                friendly = "Couldn't install this sandbox app. The file may be corrupted, incomplete, or unsupported on this device.";
            }
            Toast.makeText(context, friendly, Toast.LENGTH_LONG).show();
        }
    }
}
