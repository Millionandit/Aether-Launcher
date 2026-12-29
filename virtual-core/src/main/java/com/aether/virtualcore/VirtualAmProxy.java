package com.aether.virtualcore;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Virtual ActivityManager proxy facade.
 * Routes app launches to a declared proxy stub activity while retaining target metadata.
 */
public final class VirtualAmProxy {
    private static final String TAG = "AetherVam";
    private VirtualAmProxy() {}

    public static void init(Context context) { Log.i(TAG, "Virtual AM proxy initialized (stub routing active)."); }

    public static Intent buildLaunchIntent(Context context, VirtualAppRecord record) {
        return VirtualPmProxy.resolveLaunchIntent(context, record);
    }
}
