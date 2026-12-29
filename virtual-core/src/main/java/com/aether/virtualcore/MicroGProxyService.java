package com.aether.virtualcore;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/**
 * On-demand microG proxy service anchor.
 * Hosts the virtualized GMS/Services Framework proxy lifecycle when bundled engine is present.
 * No persistent work when idle.
 */
public class MicroGProxyService extends Service {
    private static final String TAG = "AetherMicroGProxy";
    @Override public void onCreate() { super.onCreate(); Log.i(TAG, "microG proxy service created"); }
    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }
    @Override public void onDestroy() { Log.i(TAG, "microG proxy service destroyed"); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
