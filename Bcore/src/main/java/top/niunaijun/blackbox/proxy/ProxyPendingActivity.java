package top.niunaijun.blackbox.proxy;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import java.util.ArrayList;

import androidx.annotation.Nullable;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.proxy.record.PendingIntentResultBridge;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Created by Milk on 3/28/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ProxyPendingActivity extends Activity {
    public static final String TAG = "ProxyPendingActivity";
    private static final int REQ_FORWARD = 0x4242;
    private boolean mWaitingForResult;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            ProxyPendingRecord pendingActivityRecord = ProxyPendingRecord.create(getIntent());
            Slog.d(TAG, "ProxyPendingActivity: " + pendingActivityRecord);
            if (pendingActivityRecord == null || pendingActivityRecord.mTarget == null) {
                return;
            }
            Intent target = pendingActivityRecord.mTarget;
            if (BActivityThread.getApplication() != null) {
                target.setExtrasClassLoader(BActivityThread.getApplication().getClassLoader());
            }
            // Carry the original virtual caller across this host-side trampoline so the
            // launched activity still reports the virtual app (not the launcher) as its caller.
            pendingActivityRecord.applyCaller(target);

            long bridgeToken = getIntent().getLongExtra(PendingIntentResultBridge.EXTRA_TOKEN, -1L);
            PendingIntentResultBridge.ResultTarget resultTarget = bridgeToken > 0
                    ? PendingIntentResultBridge.takeResult(bridgeToken) : null;
            if (resultTarget == null) {
                // Cross-process IIntentSender identity can fail to match; use the fresh
                // result target recorded for this user by the sender process.
                resultTarget = PendingIntentResultBridge.takeLatestPendingResult(
                        pendingActivityRecord.mUserId);
            }
            if (resultTarget == null) {
                resultTarget = PendingIntentResultBridge.consumeLaunch();
            }
            // PendingIntent fillInIntent extras must reach the real target (microG
            // AssistedSignInActivity / Credential Manager), not just this trampoline.
            mergeFillInExtras(target, getIntent(),
                    resultTarget != null ? resultTarget.fillInExtras : null);

            if (resultTarget != null && resultTarget.resultTo != null) {
                // Deliver the sign-in result directly to the virtual activity that sent the
                // PendingIntent (androidx.credentials HiddenActivity), bypassing this trampoline.
                PendingIntentResultBridge.queueLaunch(resultTarget);
                Intent direct = new Intent(target);
                direct.setFlags(direct.getFlags()
                        & ~Intent.FLAG_ACTIVITY_NEW_TASK
                        & ~Intent.FLAG_ACTIVITY_FORWARD_RESULT);
                try {
                    startActivity(direct);
                    return;
                } catch (Throwable directErr) {
                    Slog.w(TAG, "Direct result-target start failed, trying FORWARD_RESULT: "
                            + directErr.getMessage());
                    PendingIntentResultBridge.queueLaunch(null);
                }
            }

            try {
                // Complete this translucent trampoline immediately and forward the result
                // directly to the original caller, avoiding a stuck "Aether launcher overlay".
                Intent forward = new Intent(target);
                forward.setFlags(forward.getFlags() & ~Intent.FLAG_ACTIVITY_NEW_TASK);
                forward.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
                startActivity(forward);
            } catch (Throwable forwardErr) {
                Slog.w(TAG, "FORWARD_RESULT failed, trying startActivityForResult relay: "
                        + forwardErr.getMessage());
                try {
                    Intent relay = new Intent(target);
                    relay.setFlags(relay.getFlags() & ~Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivityForResult(relay, REQ_FORWARD);
                    mWaitingForResult = true;
                } catch (Throwable relayErr) {
                    Slog.w(TAG, "startActivityForResult failed, retrying plain start: "
                            + relayErr.getMessage());
                    target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(target);
                }
            }
        } catch (Throwable t) {
            Slog.e(TAG, "ProxyPendingActivity failed", t);
        } finally {
            if (!mWaitingForResult) {
                finish();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FORWARD) {
            setResult(resultCode, data);
            finish();
        }
    }

    private static void mergeFillInExtras(Intent target, Intent incoming, Bundle recorded) {
        if (incoming != null) {
            copyNonInternalExtras(target, incoming.getExtras());
        }
        if (recorded != null) {
            copyNonInternalExtras(target, recorded);
        }
    }

    private static void copyNonInternalExtras(Intent target, Bundle extras) {
        if (extras == null || extras.isEmpty()) return;
        try {
            if (BActivityThread.getApplication() != null) {
                extras.setClassLoader(BActivityThread.getApplication().getClassLoader());
            }
            Bundle copy = new Bundle(extras);
            for (String key : new ArrayList<>(copy.keySet())) {
                // Never let fill-in data overwrite Bcore's internal routing/caller extras.
                if (key != null && key.startsWith("_B_|_")) {
                    copy.remove(key);
                }
            }
            target.putExtras(copy);
        } catch (Throwable t) {
            Slog.w(TAG, "Failed to copy PendingIntent fill-in extras: " + t.getMessage());
        }
    }

    public static class P0 extends ProxyPendingActivity {

    }

    public static class P1 extends ProxyPendingActivity {

    }

    public static class P2 extends ProxyPendingActivity {

    }

    public static class P3 extends ProxyPendingActivity {

    }

    public static class P4 extends ProxyPendingActivity {

    }

    public static class P5 extends ProxyPendingActivity {

    }

    public static class P6 extends ProxyPendingActivity {

    }

    public static class P7 extends ProxyPendingActivity {

    }

    public static class P8 extends ProxyPendingActivity {

    }

    public static class P9 extends ProxyPendingActivity {

    }

    public static class P10 extends ProxyPendingActivity {

    }

    public static class P11 extends ProxyPendingActivity {

    }

    public static class P12 extends ProxyPendingActivity {

    }

    public static class P13 extends ProxyPendingActivity {

    }

    public static class P14 extends ProxyPendingActivity {

    }

    public static class P15 extends ProxyPendingActivity {

    }

    public static class P16 extends ProxyPendingActivity {

    }

    public static class P17 extends ProxyPendingActivity {

    }

    public static class P18 extends ProxyPendingActivity {

    }

    public static class P19 extends ProxyPendingActivity {

    }

    public static class P20 extends ProxyPendingActivity {

    }

    public static class P21 extends ProxyPendingActivity {

    }

    public static class P22 extends ProxyPendingActivity {

    }

    public static class P23 extends ProxyPendingActivity {

    }

    public static class P24 extends ProxyPendingActivity {

    }

    public static class P25 extends ProxyPendingActivity {

    }

    public static class P26 extends ProxyPendingActivity {

    }

    public static class P27 extends ProxyPendingActivity {

    }

    public static class P28 extends ProxyPendingActivity {

    }

    public static class P29 extends ProxyPendingActivity {

    }

    public static class P30 extends ProxyPendingActivity {

    }

    public static class P31 extends ProxyPendingActivity {

    }

    public static class P32 extends ProxyPendingActivity {

    }

    public static class P33 extends ProxyPendingActivity {

    }

    public static class P34 extends ProxyPendingActivity {

    }

    public static class P35 extends ProxyPendingActivity {

    }

    public static class P36 extends ProxyPendingActivity {

    }

    public static class P37 extends ProxyPendingActivity {

    }

    public static class P38 extends ProxyPendingActivity {

    }

    public static class P39 extends ProxyPendingActivity {

    }

    public static class P40 extends ProxyPendingActivity {

    }

    public static class P41 extends ProxyPendingActivity {

    }

    public static class P42 extends ProxyPendingActivity {

    }

    public static class P43 extends ProxyPendingActivity {

    }

    public static class P44 extends ProxyPendingActivity {

    }

    public static class P45 extends ProxyPendingActivity {

    }

    public static class P46 extends ProxyPendingActivity {

    }

    public static class P47 extends ProxyPendingActivity {

    }

    public static class P48 extends ProxyPendingActivity {

    }

    public static class P49 extends ProxyPendingActivity {

    }
}
