package top.niunaijun.blackbox.proxy.record;

import android.os.IBinder;
import android.os.IInterface;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Carries the original startActivityForResult target (resultTo / resultWho / requestCode)
 * from the PendingIntent sender through the host-side ProxyPendingActivity trampoline.
 *
 * <p>Android's PendingIntent send path starts ProxyPendingActivity with resultTo pointing at
 * the virtual caller (e.g. androidx.credentials.playservices.HiddenActivity). When that
 * trampoline re-launches the real target inside the sandbox, its own token is not a virtual
 * ActivityRecord token, so ActivityStack used to drop resultTo and deliver the result with
 * requestCode -1 to the wrong activity. Recording the sender's result target here lets the
 * virtual launch deliver onActivityResult directly to the original caller.
 */
public final class PendingIntentResultBridge {
    public static final String EXTRA_TOKEN = "_B_|_P_token_";

    private static final AtomicLong NEXT_TOKEN = new AtomicLong(1L);
    private static final Map<IBinder, Long> SENDER_TOKENS = Collections.synchronizedMap(new WeakHashMap<IBinder, Long>());
    private static final Map<IBinder, Integer> SENDER_USERS = Collections.synchronizedMap(new WeakHashMap<IBinder, Integer>());
    private static final Map<Long, ResultTarget> RESULT_TARGETS = Collections.synchronizedMap(new HashMap<Long, ResultTarget>());
    private static final ThreadLocal<Long> LAST_TOKEN = new ThreadLocal<>();
    private static final ThreadLocal<ResultTarget> NEXT_LAUNCH = new ThreadLocal<>();

    private PendingIntentResultBridge() {
    }

    public static final class ResultTarget {
        public final long token;
        public final IBinder resultTo;
        public final String resultWho;
        public final int requestCode;
        public final int userId;

        ResultTarget(long token, IBinder resultTo, String resultWho, int requestCode, int userId) {
            this.token = token;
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
        SENDER_USERS.put(sender, userId);
    }

    /**
     * Called from the startIntentSenderForResult binder hook before the PendingIntent is sent.
     * IIntentSender is args[0]; on Android 11+ (IActivityTaskManager / IActivityManager) the
     * resultTo / resultWho / requestCode triple sits at args[7..9].
     */
    public static void onStartIntentSenderForResult(Object[] args) {
        if (args == null || args.length < 10) return;
        IBinder sender = binderOf(args[0]);
        Long token = sender != null ? SENDER_TOKENS.get(sender) : null;
        if (token == null) {
            token = LAST_TOKEN.get();
        }
        if (token == null) return;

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

        int userId = sender != null && SENDER_USERS.containsKey(sender)
                ? SENDER_USERS.get(sender) : 0;
        RESULT_TARGETS.put(token, new ResultTarget(token, resultTo, resultWho, requestCode, userId));
    }

    public static ResultTarget consume(long token) {
        LastTokenIfMatch(token);
        return RESULT_TARGETS.remove(token);
    }

    private static void LastTokenIfMatch(long token) {
        Long last = LAST_TOKEN.get();
        if (last != null && last == token) {
            LAST_TOKEN.remove();
        }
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
