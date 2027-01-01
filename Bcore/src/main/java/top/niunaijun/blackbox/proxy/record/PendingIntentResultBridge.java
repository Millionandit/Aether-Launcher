package top.niunaijun.blackbox.proxy.record;

import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Carries the original startActivityForResult target (resultTo / resultWho / requestCode)
 * from the PendingIntent sender through the host-side ProxyPendingActivity trampoline.
 *
 * <p>The sender (e.g. androidx.credentials.playservices.HiddenActivity in :p1) and the
 * trampoline (ProxyPendingActivity$P2 in :p2) live in different sandbox processes, so the
 * bridgeToken -> ResultTarget registry itself lives in the central :black
 * BActivityManagerService. This class only keeps the process-local IIntentSender -> token
 * mapping needed by the startIntentSenderForResult hook in the sender's process, plus a
 * thread-local hand-off to StartActivity in the trampoline's process.
 */
public final class PendingIntentResultBridge {
    public static final String EXTRA_TOKEN = "_B_|_P_token_";
    public static final String EXTRA_RESULT_TO = "_B_|_resultTo_";
    public static final String EXTRA_RESULT_WHO = "_B_|_resultWho_";
    public static final String EXTRA_REQUEST_CODE = "_B_|_requestCode_";
    public static final String EXTRA_USER_ID = "_B_|_user_id_";

    private static final AtomicLong NEXT_TOKEN = new AtomicLong(1L);
    private static final Map<IBinder, Long> SENDER_TOKENS = Collections.synchronizedMap(new WeakHashMap<IBinder, Long>());
    private static final ThreadLocal<Long> LAST_TOKEN = new ThreadLocal<>();
    private static final ThreadLocal<ResultTarget> NEXT_LAUNCH = new ThreadLocal<>();

    private PendingIntentResultBridge() {
    }

    public static final class ResultTarget {
        public final IBinder resultTo;
        public final String resultWho;
        public final int requestCode;
        public final int userId;

        ResultTarget(IBinder resultTo, String resultWho, int requestCode, int userId) {
            this.resultTo = resultTo;
            this.resultWho = resultWho;
            this.requestCode = requestCode;
            this.userId = userId;
        }
    }

    public static long newToken() {
        long token = NEXT_TOKEN.getAndIncrement();
        LAST_TOKEN.set(token);
        return token;
    }

    public static void registerSender(IBinder sender, long token, int userId) {
        if (sender == null) return;
        SENDER_TOKENS.put(sender, token);
        BlackBoxCore.getBActivityManager().registerPendingIntentSender(sender, token, userId);
    }

    /**
     * Called from the startIntentSenderForResult binder hook in the sender's process.
     * IIntentSender is args[0]; on Android 11+ (IActivityTaskManager / IActivityManager)
     * the resultTo / resultWho / requestCode triple sits at args[7..9].
     */
    public static void onStartIntentSenderForResult(Object[] args, int userId) {
        if (args == null || args.length < 10) return;
        IBinder sender = binderOf(args[0]);
        Long token = sender != null ? SENDER_TOKENS.get(sender) : null;
        if (token == null && sender != null) {
            long centralToken = BlackBoxCore.getBActivityManager().getPendingIntentSenderToken(sender);
            if (centralToken > 0) token = centralToken;
        }
        if (token == null) {
            token = LAST_TOKEN.get();
            LAST_TOKEN.remove();
        }
        if (token == null || token <= 0) return;

        int resultToIndex = 7;
        IBinder resultTo = null;
        if (args[resultToIndex] instanceof IBinder) {
            resultTo = (IBinder) args[resultToIndex];
        } else {
            // Defensive scan for older/variant AIDL signatures: skip args[0] (IIntentSender).
            for (int i = 1; i < args.length; i++) {
                if (args[i] instanceof IBinder) {
                    resultTo = (IBinder) args[i];
                    resultToIndex = i;
                    break;
                }
            }
        }
        String resultWho = resultToIndex + 1 < args.length && args[resultToIndex + 1] instanceof String
                ? (String) args[resultToIndex + 1] : null;
        int requestCode = resultToIndex + 2 < args.length && args[resultToIndex + 2] instanceof Integer
                ? (Integer) args[resultToIndex + 2] : -1;
        if (resultTo == null || requestCode < 0) return;

        Bundle result = new Bundle();
        result.putBinder(EXTRA_RESULT_TO, resultTo);
        result.putString(EXTRA_RESULT_WHO, resultWho);
        result.putInt(EXTRA_REQUEST_CODE, requestCode);
        result.putInt(EXTRA_USER_ID, userId);
        BlackBoxCore.getBActivityManager().putPendingIntentResult(token, result);
    }

    /** Read the result target recorded by the sender process from the central :black service. */
    public static ResultTarget takeResult(long token) {
        if (token <= 0) return null;
        Bundle result = BlackBoxCore.getBActivityManager().takePendingIntentResult(token);
        if (result == null) return null;
        IBinder resultTo = result.getBinder(EXTRA_RESULT_TO);
        if (resultTo == null) return null;
        return new ResultTarget(resultTo,
                result.getString(EXTRA_RESULT_WHO),
                result.getInt(EXTRA_REQUEST_CODE, -1),
                result.getInt(EXTRA_USER_ID, 0));
    }

    /** Hand the captured result target to the next StartActivity hook on this thread. */
    public static void queueLaunch(ResultTarget target) {
        if (target == null) {
            NEXT_LAUNCH.remove();
        } else {
            NEXT_LAUNCH.set(target);
        }
    }

    public static ResultTarget consumeLaunch() {
        ResultTarget target = NEXT_LAUNCH.get();
        NEXT_LAUNCH.remove();
        return target;
    }

    private static IBinder binderOf(Object obj) {
        if (obj instanceof IInterface) {
            return ((IInterface) obj).asBinder();
        }
        if (obj instanceof IBinder) {
            return (IBinder) obj;
        }
        return null;
    }
}
