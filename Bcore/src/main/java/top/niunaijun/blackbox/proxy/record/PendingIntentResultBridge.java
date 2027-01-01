package top.niunaijun.blackbox.proxy.record;

import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;

/**
 * Carries the original startActivityForResult target (resultTo / resultWho / requestCode)
 * from the PendingIntent sender through the host-side ProxyPendingActivity trampoline.
 *
 * <p>The sender (e.g. androidx.credentials.playservices.HiddenActivity in :p1), the
 * PendingIntent creator (often microG in :p2), and the ProxyPendingActivity trampoline
 * (:p2/:pN) run in different sandbox processes, so the bridgeToken -> ResultTarget
 * registry itself lives in the central :black BActivityManagerService. This class only
 * keeps the process-local IIntentSender -> token fast path plus a thread-local hand-off
 * to StartActivity in the trampoline's process.
 */
public final class PendingIntentResultBridge {
    public static final String EXTRA_TOKEN = "_B_|_P_token_";
    public static final String EXTRA_RESULT_TO = "_B_|_resultTo_";
    public static final String EXTRA_RESULT_WHO = "_B_|_resultWho_";
    public static final String EXTRA_REQUEST_CODE = "_B_|_requestCode_";
    public static final String EXTRA_USER_ID = "_B_|_user_id_";
    public static final String EXTRA_FILL_IN_EXTRAS = "_B_|_fill_in_extras_";
    public static final String EXTRA_BRIDGED_RESULT = "_B_|_bridged_result_";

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
        public final Bundle fillInExtras;

        ResultTarget(IBinder resultTo, String resultWho, int requestCode, int userId, Bundle fillInExtras) {
            this.resultTo = resultTo;
            this.resultWho = resultWho;
            this.requestCode = requestCode;
            this.userId = userId;
            this.fillInExtras = fillInExtras;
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
     *
     * <p>On Android 12+ IActivityTaskManager.startIntentSenderForResult the caller is
     * args[0] (IApplicationThread) and the IntentSender is args[3], with fillInIntent at
     * args[5], resultTo at args[10], resultWho at args[11] and requestCode at args[4].
     * On older IActivityManager the IIntentSender is args[0], fillInIntent args[2],
     * resultTo/resultWho/requestCode at args[7..9]. Resolve the sender by trying args[3],
     * args[0], then every argument so either AIDL shape (or a future variant) works.
     */
    public static void onStartIntentSenderForResult(Object[] args, int userId) {
        if (args == null || args.length < 8) return;
        Long token = resolveToken(args);

        Intent fillInIntent = null;
        for (Object arg : args) {
            if (arg instanceof Intent) {
                fillInIntent = (Intent) arg;
                break;
            }
        }

        IBinder resultTo = null;
        String resultWho = null;
        int requestCode = -1;
        if (args.length >= 14 && args[10] instanceof IBinder && args[4] instanceof Integer) {
            // Android 12+ IActivityTaskManager signature.
            resultTo = (IBinder) args[10];
            resultWho = args[11] instanceof String ? (String) args[11] : null;
            requestCode = (Integer) args[4];
        } else if (args[7] instanceof IBinder && args[9] instanceof Integer) {
            // Legacy IActivityManager signature.
            resultTo = (IBinder) args[7];
            resultWho = args[8] instanceof String ? (String) args[8] : null;
            requestCode = (Integer) args[9];
        }
        if (resultTo == null || requestCode < 0) {
            // Defensive scan for any other AIDL variant: IBinder resultTo followed by
            // resultWho (String) and requestCode (int).
            for (int i = 1; i + 2 < args.length; i++) {
                if (args[i] instanceof IBinder
                        && args[i + 1] instanceof String
                        && args[i + 2] instanceof Integer) {
                    resultTo = (IBinder) args[i];
                    resultWho = (String) args[i + 1];
                    requestCode = (Integer) args[i + 2];
                    break;
                }
            }
        }
        if (resultTo == null || requestCode < 0) return;

        Bundle result = new Bundle();
        result.putBinder(EXTRA_RESULT_TO, resultTo);
        result.putString(EXTRA_RESULT_WHO, resultWho);
        result.putInt(EXTRA_REQUEST_CODE, requestCode);
        result.putInt(EXTRA_USER_ID, userId);
        if (fillInIntent != null && fillInIntent.getExtras() != null) {
            result.putBundle(EXTRA_FILL_IN_EXTRAS, fillInIntent.getExtras());
        }
        // Even when IIntentSender binder identity cannot be matched across processes,
        // :black keeps this fresh result as the latest pending result for userId so
        // ProxyPendingActivity can still recover it.
        BlackBoxCore.getBActivityManager().putPendingIntentResult(
                token != null ? token : -1L, result);
    }

    private static Long resolveToken(Object[] args) {
        // Android 12+ puts IntentSender at args[3]; legacy IIntentSender is at args[0].
        Long token = lookupToken(args.length > 3 ? args[3] : null);
        if (token == null) token = lookupToken(args.length > 0 ? args[0] : null);
        if (token == null) {
            for (Object arg : args) {
                token = lookupToken(arg);
                if (token != null) break;
            }
        }
        if (token == null) {
            token = LAST_TOKEN.get();
            LAST_TOKEN.remove();
        }
        return token;
    }

    private static Long lookupToken(Object arg) {
        IBinder binder = binderOf(arg);
        if (binder == null) return null;
        Long local = SENDER_TOKENS.get(binder);
        if (local != null && local > 0) return local;
        long central = BlackBoxCore.getBActivityManager().getPendingIntentSenderToken(binder);
        return central > 0 ? central : null;
    }

    /** Read the result target recorded by the sender process from the central :black service. */
    public static ResultTarget takeResult(long token) {
        if (token <= 0) return null;
        return parseResult(BlackBoxCore.getBActivityManager().takePendingIntentResult(token));
    }

    /** Fallback when the IIntentSender binder identity could not be matched across processes. */
    public static ResultTarget takeLatestPendingResult(int userId) {
        return parseResult(BlackBoxCore.getBActivityManager().takeLatestPendingResult(userId));
    }

    private static ResultTarget parseResult(Bundle result) {
        if (result == null) return null;
        ClassLoader cl = BActivityThread.getApplication() != null
                ? BActivityThread.getApplication().getClassLoader()
                : PendingIntentResultBridge.class.getClassLoader();
        result.setClassLoader(cl);
        IBinder resultTo = result.getBinder(EXTRA_RESULT_TO);
        if (resultTo == null) return null;
        Bundle fillInExtras = result.getBundle(EXTRA_FILL_IN_EXTRAS);
        if (fillInExtras != null) fillInExtras.setClassLoader(cl);
        return new ResultTarget(resultTo,
                result.getString(EXTRA_RESULT_WHO),
                result.getInt(EXTRA_REQUEST_CODE, -1),
                result.getInt(EXTRA_USER_ID, 0),
                fillInExtras);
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
        if (obj instanceof IntentSender) {
            try {
                Method getTarget = IntentSender.class.getDeclaredMethod("getTarget");
                getTarget.setAccessible(true);
                Object target = getTarget.invoke(obj);
                if (target instanceof IInterface) {
                    return ((IInterface) target).asBinder();
                }
                if (target instanceof IBinder) {
                    return (IBinder) target;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
