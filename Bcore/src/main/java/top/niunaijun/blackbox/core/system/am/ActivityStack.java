package top.niunaijun.blackbox.core.system.am;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Message;
import android.os.RemoteException;
import android.util.Log;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRIActivityManager;
import black.com.android.internal.BRRstyleable;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.PackageManagerCompat;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyActivityRecord;
import top.niunaijun.blackbox.utils.ComponentUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;

import static android.content.pm.PackageManager.GET_ACTIVITIES;

/**
 * Created by Milk on 4/5/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ActivityStack {
    public static final String TAG = "ActivityStack";

    private final ActivityManager mAms;
    private final Map<Integer, TaskRecord> mTasks = new LinkedHashMap<>();
    private final Set<ActivityRecord> mLaunchingActivities = new HashSet<>();
    /** Token lookup that survives synchronizeTasks() pruning (translucent/dialog activities). */
    private final Map<IBinder, ActivityRecord> mTokenRecords = new HashMap<>();

    public static final int LAUNCH_TIME_OUT = 0;
    private final Handler mHandler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            switch (msg.what) {
                case LAUNCH_TIME_OUT:
                    ActivityRecord record = (ActivityRecord) msg.obj;
                    if (record != null) {
                        mLaunchingActivities.remove(record);
                    }
                    break;
                default:
                    break;
            }
        }
    };

    public ActivityStack() {
        mAms = (ActivityManager) BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
    }

    public boolean containsFlag(Intent intent, int flag) {
        return (intent.getFlags() & flag) != 0;
    }

    /**
     * Caller identity captured at launch time. Keeping it on the ActivityRecord (instead of
     * deriving it only from resultTo) lets getCallingActivity/getLaunchedFromPackage work
     * after the launch has hopped through host-side proxy activities and PendingIntents.
     */
    private static final class LaunchCaller {
        String packageName;
        ComponentName component;
        int uid = -1;
        IBinder originToken;
    }

    /**
     * Resolve who actually launched an activity.
     *
     * <p>Order of preference:
     * <ol>
     *   <li>explicit extras written by a virtual caller (survives host trampolines),</li>
     *   <li>the virtual ActivityRecord owning {@code resultTo},</li>
     *   <li>the virtual process that issued the binder call.</li>
     * </ol>
     * FLAG_ACTIVITY_FORWARD_RESULT additionally walks back to the original result target so a
     * chooser/forwarding activity does not become the reported caller.
     */
    private LaunchCaller resolveCaller(int userId, Intent intent, IBinder resultTo, int flags) {
        LaunchCaller caller = new LaunchCaller();

        String extraPackage = intent != null ? intent.getStringExtra(ActivityRecord.EXTRA_CALLING_PACKAGE) : null;
        ComponentName extraComponent = null;
        try {
            extraComponent = intent != null ? intent.getParcelableExtra(ActivityRecord.EXTRA_CALLING_COMPONENT) : null;
        } catch (Throwable ignored) {
        }
        int extraUid = intent != null ? intent.getIntExtra(ActivityRecord.EXTRA_CALLING_UID, -1) : -1;
        if (extraPackage != null && !extraPackage.isEmpty()) {
            caller.packageName = extraPackage;
            caller.component = extraComponent != null ? extraComponent : new ComponentName(extraPackage, "VirtualActivity");
            caller.uid = extraUid;
        }

        ActivityRecord sourceRecord = findActivityRecordByToken(userId, resultTo);
        if (sourceRecord != null) {
            caller.originToken = sourceRecord.token;
            if (caller.packageName == null) {
                caller.packageName = sourceRecord.info != null ? sourceRecord.info.packageName : null;
                caller.component = sourceRecord.component;
                caller.uid = uidOfRecord(userId, sourceRecord);
            }
            // FLAG_ACTIVITY_FORWARD_RESULT and account-chooser/forwarding hops: walk back
            // through resultTo to the virtual activity that originally started the chain,
            // so microG caller validation never sees the intermediate chooser.
            boolean forwardResult = (flags & Intent.FLAG_ACTIVITY_FORWARD_RESULT) != 0
                    || (intent != null && containsFlag(intent, Intent.FLAG_ACTIVITY_FORWARD_RESULT))
                    || isChooserRecord(sourceRecord);
            if (forwardResult) {
                IBinder cursor = sourceRecord.resultTo;
                for (int hop = 0; hop < 8 && cursor != null; hop++) {
                    ActivityRecord origin = findActivityRecordByToken(userId, cursor);
                    if (origin == null) break;
                    caller.packageName = origin.info != null ? origin.info.packageName : caller.packageName;
                    caller.component = origin.component != null ? origin.component : caller.component;
                    caller.uid = uidOfRecord(userId, origin);
                    caller.originToken = origin.token;
                    if (!isChooserRecord(origin)) break;
                    cursor = origin.resultTo;
                }
            }
        }

        ProcessRecord callingProcess = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (caller.packageName == null && callingProcess != null) {
            caller.packageName = callingProcess.getPackageName();
            caller.component = new ComponentName(caller.packageName, "VirtualActivity");
            caller.uid = callingProcess.buid;
        }
        if (caller.packageName == null) {
            String current = BActivityThread.getAppPackageName();
            if (current != null && !current.isEmpty() && !current.equals(BlackBoxCore.getHostPkg())) {
                caller.packageName = current;
                caller.component = new ComponentName(current, "VirtualActivity");
                caller.uid = BActivityThread.getCallingBUid();
            }
        }
        return caller;
    }

    private int uidOfRecord(int userId, ActivityRecord record) {
        if (record.processRecord != null && record.processRecord.buid > 0) {
            return record.processRecord.buid;
        }
        String pkg = record.info != null ? record.info.packageName
                : (record.component != null ? record.component.getPackageName() : null);
        if (pkg == null) return -1;
        try {
            return BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(pkg));
        } catch (Throwable t) {
            return -1;
        }
    }

    private boolean isChooserRecord(ActivityRecord record) {
        if (record == null) return false;
        String name = record.info != null ? record.info.name
                : (record.component != null ? record.component.getClassName() : null);
        return name != null && top.niunaijun.blackbox.utils.compat.AccountChooserCompat.isChooserClassName(name);
    }

    public int startActivitiesLocked(int userId, Intent[] intents, String[] resolvedTypes, IBinder resultTo, Bundle options) {
        if (intents == null) {
            throw new NullPointerException("intents is null");
        }
        if (resolvedTypes == null) {
            throw new NullPointerException("resolvedTypes is null");
        }
        if (intents.length != resolvedTypes.length) {
            throw new IllegalArgumentException("intents are length different than resolvedTypes");
        }
        for (int i = 0; i < intents.length; i++) {
            startActivityLocked(userId, intents[i], resolvedTypes[i], resultTo, null, -1, 0, options);
        }
        return 0;
    }

    public int startActivityLocked(int userId, Intent intent, String resolvedType, IBinder resultTo, String resultWho, int requestCode, int flags, Bundle options) {
        synchronized (mTasks) {
            synchronizeTasks();
        }

        ResolveInfo resolveInfo = BPackageManagerService.get().resolveActivity(intent, GET_ACTIVITIES, resolvedType, userId);
        if (resolveInfo == null || resolveInfo.activityInfo == null) {
            return 0;
        }
        Log.d(TAG, "startActivityLocked : " + resolveInfo.activityInfo);
        ActivityInfo activityInfo = resolveInfo.activityInfo;

        // Capture the virtual caller before resultTo is normalized; proxy hops clear it.
        LaunchCaller caller = resolveCaller(userId, intent, resultTo, flags);

        boolean bridgedResult = intent != null && intent.hasExtra(
                top.niunaijun.blackbox.proxy.record.PendingIntentResultBridge.EXTRA_BRIDGED_RESULT);
        ActivityRecord sourceRecord = findActivityRecordByToken(userId, resultTo);
        if (sourceRecord == null && !bridgedResult) {
            resultTo = null;
        }
        TaskRecord sourceTask = null;
        if (sourceRecord != null) {
            sourceTask = sourceRecord.task;
        }

        String taskAffinity = ComponentUtils.getTaskAffinity(activityInfo);

        int launchModeFlags = 0;
        boolean singleTop = containsFlag(intent, Intent.FLAG_ACTIVITY_SINGLE_TOP) || activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_TOP;
        boolean newTask = containsFlag(intent, Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean clearTop = containsFlag(intent, Intent.FLAG_ACTIVITY_CLEAR_TOP);
        boolean clearTask = containsFlag(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK);

        TaskRecord taskRecord = null;
        if (bridgedResult && sourceTask != null && !newTask) {
            // Keep Credential Manager / ASSISTED_SIGNIN in the caller's (HiddenActivity's)
            // task so the resultTo chain survives without an intermediate trampoline.
            taskRecord = sourceTask;
        } else
        switch (activityInfo.launchMode) {
            case ActivityInfo.LAUNCH_SINGLE_TOP:
            case ActivityInfo.LAUNCH_MULTIPLE:
            case ActivityInfo.LAUNCH_SINGLE_TASK:
                taskRecord = findTaskRecordByTaskAffinityLocked(userId, taskAffinity);
                if (taskRecord == null && !newTask) {
                    taskRecord = sourceTask;
                }
                break;
            case ActivityInfo.LAUNCH_SINGLE_INSTANCE:
                taskRecord = findTaskRecordByTaskAffinityLocked(userId, taskAffinity);
                break;
        }

        //      task      task
        if (taskRecord == null || taskRecord.needNewTask()) {
            return startActivityInNewTaskLocked(userId, intent, resolvedType, activityInfo,
                    resultTo, resultWho, requestCode, flags, options, launchModeFlags, caller);
        }
        //     
        mAms.moveTaskToFront(taskRecord.id, 0);

        boolean notStartToFront = false;
        if (clearTop || singleTop || clearTask) {
            notStartToFront = true;
        }

        boolean startTaskToFront = !notStartToFront
                && ComponentUtils.intentFilterEquals(taskRecord.rootIntent, intent)
                && taskRecord.rootIntent.getFlags() == intent.getFlags();

        if (startTaskToFront)
            return 0;

        ActivityRecord topActivityRecord = taskRecord.getTopActivityRecord();
        ActivityRecord targetActivityRecord = findActivityRecordByComponentName(userId, ComponentUtils.toComponentName(activityInfo));
        ActivityRecord newIntentRecord = null;
        boolean ignore = false;

        if (clearTop) {
            if (targetActivityRecord != null) {
                //        activity  
                synchronized (targetActivityRecord.task.activities) {
                    for (int i = targetActivityRecord.task.activities.size() - 1; i >= 0; i--) {
                        ActivityRecord next = targetActivityRecord.task.activities.get(i);
                        if (next != targetActivityRecord) {
                            next.finished = true;
                            Log.d(TAG, "makerFinish: " + next.component.toString());
                        } else {
                            if (singleTop) {
                                newIntentRecord = targetActivityRecord;
                            } else {
                                // clearTop    singleTop    finish    
                                targetActivityRecord.finished = true;
                            }
                            break;
                        }
                    }
                }
            }
        }

        if (singleTop && !clearTop) {
            if (ComponentUtils.intentFilterEquals(topActivityRecord.intent, intent)) {
                newIntentRecord = topActivityRecord;
            } else {
                synchronized (mLaunchingActivities) {
                    for (ActivityRecord launchingActivity : mLaunchingActivities) {
                        if (!launchingActivity.finished && launchingActivity.component.equals(intent.getComponent())) {
                            // todo update onNewIntent from intent
                            ignore = true;
                        }
                    }
                }
            }
        }

        if (activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK && !clearTop) {
            if (ComponentUtils.intentFilterEquals(topActivityRecord.intent, intent)) {
                newIntentRecord = topActivityRecord;
            } else {
                ActivityRecord record = findActivityRecordByComponentName(userId, ComponentUtils.toComponentName(activityInfo));
                if (record != null) {
                    //       onNewIntent
                    newIntentRecord = record;
                    //        activity  
                    synchronized (taskRecord.activities) {
                        for (int i = taskRecord.activities.size() - 1; i >= 0; i--) {
                            ActivityRecord next = taskRecord.activities.get(i);
                            if (next != record) {
                                next.finished = true;
                            } else {
                                break;
                            }
                        }
                    }
                }
            }
        }

        if (activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE) {
            newIntentRecord = topActivityRecord;
        }

        // clearTask finish All
        if (clearTask && newTask) {
            for (ActivityRecord activity : taskRecord.activities) {
                activity.finished = true;
            }
        }

        finishAllActivity(userId);

        if (newIntentRecord != null) {
            //   onNewIntent
            deliverNewIntentLocked(newIntentRecord, intent);
            return 0;
        } else if (ignore) {
            return 0;
        }

        // Preserve the caller's resultTo token for startActivityForResult; only fall back
        // to the task's top token when no valid virtual result token was supplied.
        if (!bridgedResult && (resultTo == null || findActivityRecordByToken(userId, resultTo) == null)) {
            ActivityRecord top = taskRecord.getTopActivityRecord();
            if (top != null) {
                resultTo = top.token;
            }
        }
        return startActivityInSourceTask(intent,
                resolvedType, resultTo, resultWho, requestCode, flags, options, userId, topActivityRecord, activityInfo, launchModeFlags, caller);
    }

    private void deliverNewIntentLocked(ActivityRecord activityRecord, Intent intent) {
        try {
            activityRecord.processRecord.bActivityThread.handleNewIntent(activityRecord.token, intent);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    private Intent startActivityProcess(int userId, Intent intent, ActivityInfo
            info, ActivityRecord record) {
        ProxyActivityRecord stubRecord = new ProxyActivityRecord(userId, info, intent, record);
        ProcessRecord targetApp = BProcessManagerService.get().startProcessLocked(info.packageName, info.processName, userId, -1, Binder.getCallingPid());
        if (targetApp == null) {
            throw new RuntimeException("Unable to create process, name:" + info.name);
        }
        return getStartStubActivityIntentInner(intent, targetApp.bpid, userId, stubRecord, info);
    }

    private int startActivityInNewTaskLocked(int userId, Intent intent, String resolvedType,
                                             ActivityInfo activityInfo, IBinder resultTo,
                                             String resultWho, int requestCode, int flags, Bundle options,
                                             int launchMode, LaunchCaller caller) {
        ActivityRecord record = newActivityRecord(intent, activityInfo, resultTo, resultWho, requestCode, userId, caller);
        Intent shadow = startActivityProcess(userId, intent, activityInfo, record);

        shadow.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
        shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        shadow.addFlags(launchMode);

        if (resultTo != null) {
            // Keep the result chain alive when the launched activity (e.g. account chooser)
            // starts in a separate task but the caller expects onActivityResult.
            ActivityRecord source = findActivityRecordByToken(userId, resultTo);
            IInterface appThread = source != null && source.processRecord != null
                    ? source.processRecord.appThread : null;
            if (appThread == null) {
                try {
                    appThread = (IInterface) BActivityThread.currentActivityThread().getActivityThread();
                } catch (Throwable ignored) {
                }
            }
            if (appThread != null) {
                return realStartActivityLocked(appThread, shadow, resolvedType,
                        resultTo, resultWho, requestCode, flags, options);
            }
        }
        BlackBoxCore.getContext().startActivity(shadow);
        return 0;
    }

    private int startActivityInSourceTask(Intent intent, String resolvedType,
                                          IBinder resultTo, String resultWho, int requestCode, int flags,
                                          Bundle options,
                                          int userId, ActivityRecord sourceRecord, ActivityInfo activityInfo, int launchMode,
                                           LaunchCaller caller) {
        ActivityRecord selfRecord = newActivityRecord(intent, activityInfo, resultTo, resultWho, requestCode, userId, caller);
        Intent shadow = startActivityProcess(userId, intent, activityInfo, selfRecord);
        shadow.setAction(UUID.randomUUID().toString());
        shadow.addFlags(launchMode);
        if (resultTo == null) {
            shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        IInterface appThread = sourceRecord != null && sourceRecord.processRecord != null
                ? sourceRecord.processRecord.appThread : null;
        if (appThread == null) {
            try {
                appThread = (IInterface) BActivityThread.currentActivityThread().getActivityThread();
            } catch (Throwable ignored) {
            }
        }
        return realStartActivityLocked(appThread, shadow, resolvedType, resultTo, resultWho, requestCode, flags, options);
    }

    private int realStartActivityLocked(IInterface appThread, Intent intent, String resolvedType,
                                        IBinder resultTo, String resultWho, int requestCode, int flags,
                                        Bundle options) {
        try {
            flags &= ~ActivityManagerCompat.START_FLAG_DEBUG;
            flags &= ~ActivityManagerCompat.START_FLAG_NATIVE_DEBUGGING;
            flags &= ~ActivityManagerCompat.START_FLAG_TRACK_ALLOCATION;

            BRIActivityManager.get(BRActivityManagerNative.get().getDefault()).startActivity(appThread, BlackBoxCore.getHostPkg(), intent,
                    resolvedType, resultTo, resultWho, requestCode, flags, null, options);
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return 0;
    }

    private ActivityRecord getTopActivityRecord() {
        synchronized (mTasks) {
            synchronizeTasks();
        }
        List<TaskRecord> tasks = new LinkedList<>(mTasks.values());
        if (tasks.isEmpty())
            return null;
        return tasks.get(tasks.size() - 1).getTopActivityRecord();
    }

    private Intent getStartStubActivityIntentInner(Intent intent, int vpid,
                                                   int userId, ProxyActivityRecord target,
                                                   ActivityInfo activityInfo) {
        Intent shadow = new Intent();
        TypedArray typedArray = null;
        try {
            Resources resources = PackageManagerCompat.getResources(BlackBoxCore.getContext(), activityInfo.applicationInfo);
            int id;
            if (activityInfo.theme != 0) {
                id = activityInfo.theme;
            } else {
                id = activityInfo.applicationInfo.theme;
            }
            assert resources != null;
            typedArray = resources.newTheme().obtainStyledAttributes(id, BRRstyleable.get().Window());
            boolean windowIsTranslucent = typedArray.getBoolean(BRRstyleable.get().Window_windowIsTranslucent(), false);
            if (windowIsTranslucent) {
                shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.TransparentProxyActivity(vpid)));
            } else {
                shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyActivity(vpid)));
            }
            Slog.d(TAG, activityInfo + ", windowIsTranslucent: " + windowIsTranslucent);
        } catch (Throwable e) {
            e.printStackTrace();
            shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyActivity(vpid)));
        } finally {
            if (typedArray != null) {
                typedArray.recycle();
            }
        }
        ProxyActivityRecord.saveStub(shadow, intent, target.mActivityInfo, target.mActivityRecord, target.mUserId);
        return shadow;
    }

    private void finishAllActivity(int userId) {
        for (TaskRecord task : mTasks.values()) {
            for (ActivityRecord activity : task.activities) {
                if (activity.userId == userId) {
                    if (activity.finished) {
                        try {
                            activity.processRecord.bActivityThread.finishActivity(activity.token);
                        } catch (RemoteException ignored) {
                        }
                    }
                }
            }
        }
    }

    ActivityRecord newActivityRecord(Intent intent, ActivityInfo info, IBinder resultTo,
                                     String resultWho, int requestCode,
                                     int userId, LaunchCaller caller) {
        ActivityRecord targetRecord = ActivityRecord.create(intent, info, resultTo, resultWho, requestCode, userId);
        if (caller != null) {
            targetRecord.callingPackage = caller.packageName;
            targetRecord.callingActivity = caller.component;
            targetRecord.callingUid = caller.uid;
        }
        synchronized (mLaunchingActivities) {
            mLaunchingActivities.add(targetRecord);
            Message obtain = Message.obtain(mHandler, LAUNCH_TIME_OUT, targetRecord);
            mHandler.sendMessageDelayed(obtain, 2000);
        }
        return targetRecord;
    }

    private ActivityRecord findActivityRecordByComponentName(int userId, ComponentName
            componentName) {
        ActivityRecord record = null;
        for (TaskRecord next : mTasks.values()) {
            if (userId == next.userId) {
                for (ActivityRecord activity : next.activities) {
                    if (activity.component.equals(componentName)) {
                        record = activity;
                        break;
                    }
                }
            }
        }
        return record;
    }

    private ActivityRecord findActivityRecordByToken(int userId, IBinder token) {
        if (token == null) return null;
        for (TaskRecord next : mTasks.values()) {
            if (userId == next.userId) {
                for (ActivityRecord activity : next.activities) {
                    if (activity.token == token || (activity.token != null && activity.token.equals(token))) {
                        return activity;
                    }
                }
            }
        }
        ActivityRecord cached = mTokenRecords.get(token);
        if (cached == null) {
            for (Map.Entry<IBinder, ActivityRecord> entry : mTokenRecords.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equals(token)) {
                    cached = entry.getValue();
                    break;
                }
            }
        }
        return cached != null && cached.userId == userId ? cached : null;
    }

    private TaskRecord findTaskRecordByTaskAffinityLocked(int userId, String taskAffinity) {
        synchronized (mTasks) {
            for (TaskRecord next : mTasks.values()) {
                if (userId == next.userId && next.taskAffinity.equals(taskAffinity))
                    return next;
            }
            return null;
        }
    }

    private TaskRecord findTaskRecordByTokenLocked(int userId, IBinder token) {
        synchronized (mTasks) {
            for (TaskRecord next : mTasks.values()) {
                if (userId == next.userId) {
                    for (ActivityRecord activity : next.activities) {
                        if (activity.token == token) {
                            return next;
                        }
                    }
                }
            }
            return null;
        }
    }

    public void onActivityCreated(ProcessRecord processRecord, int taskId, IBinder
            token, ActivityRecord record) {
        synchronized (mLaunchingActivities) {
            mLaunchingActivities.remove(record);
            mHandler.removeMessages(LAUNCH_TIME_OUT, record);
        }
        synchronized (mTasks) {
            synchronizeTasks();
            TaskRecord taskRecord = mTasks.get(taskId);
            if (taskRecord == null) {
                taskRecord = new TaskRecord(taskId, record.userId, ComponentUtils.getTaskAffinity(record.info));
                taskRecord.rootIntent = record.intent;
                mTasks.put(taskId, taskRecord);
            }
            record.token = token;
            record.processRecord = processRecord;
            record.task = taskRecord;
            mTokenRecords.put(token, record);
            taskRecord.addTopActivity(record);
            Log.d(TAG, "onActivityCreated : " + record.component.toString());
        }
    }

    public void onActivityResumed(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            Log.d(TAG, "onActivityResumed : " + activityRecord.component.toString());
            activityRecord.task.removeActivity(activityRecord);
            activityRecord.task.addTopActivity(activityRecord);
        }
    }

    public void onActivityDestroyed(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            activityRecord.finished = true;
            Log.d(TAG, "onActivityDestroyed : " + activityRecord.component.toString());
            mTokenRecords.remove(token);
            activityRecord.task.removeActivity(activityRecord);
        }
    }

    public void onFinishActivity(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            activityRecord.finished = true;
            Log.d(TAG, "onFinishActivity : " + activityRecord.component.toString());
        }
    }

    public String getCallingPackage(IBinder token, int userId) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecordByToken = findActivityRecordByToken(userId, token);
            if (activityRecordByToken != null) {
                // Prefer the caller captured at launch time; it survives proxy hops.
                if (activityRecordByToken.callingPackage != null && !activityRecordByToken.callingPackage.isEmpty()) {
                    return activityRecordByToken.callingPackage;
                }
                ActivityRecord resultTo = findActivityRecordByToken(userId, activityRecordByToken.resultTo);
                if (resultTo != null && resultTo.info != null) {
                    return resultTo.info.packageName;
                }
                // Never expose the host launcher as a caller of a virtual activity;
                // sandboxed services validate this against their own/client package.
                if (activityRecordByToken.info != null) {
                    return activityRecordByToken.info.packageName;
                }
            }
            return BlackBoxCore.getHostPkg();
        }
    }

    public ComponentName getCallingActivity(IBinder token, int userId) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecordByToken = findActivityRecordByToken(userId, token);
            if (activityRecordByToken != null) {
                if (activityRecordByToken.callingActivity != null) {
                    return activityRecordByToken.callingActivity;
                }
                if (activityRecordByToken.callingPackage != null && !activityRecordByToken.callingPackage.isEmpty()) {
                    return new ComponentName(activityRecordByToken.callingPackage, "VirtualActivity");
                }
                ActivityRecord resultTo = findActivityRecordByToken(userId, activityRecordByToken.resultTo);
                if (resultTo != null) {
                    return resultTo.component;
                }
                if (activityRecordByToken.component != null) {
                    return activityRecordByToken.component;
                }
            }
            return new ComponentName(BlackBoxCore.getHostPkg(), ProxyActivity.P0.class.getName());
        }
    }

    /**
     * Android 10+ Activity.getLaunchedFromPackage() resolves through IActivityTaskManager.
     * Return the same virtual caller reported by getCallingPackage() so microG's caller
     * validation cannot observe the host launcher package.
     */
    public String getLaunchedFromPackage(IBinder token, int userId) {
        return getCallingPackage(token, userId);
    }

    /**
     * Android 10+ Activity.getLaunchedFromUid(). Return the virtual uid of the caller; fall
     * back to the host uid only when no virtual caller was recorded.
     */
    public int getLaunchedFromUid(IBinder token, int userId) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord record = findActivityRecordByToken(userId, token);
            if (record != null) {
                if (record.callingUid > 0) {
                    return record.callingUid;
                }
                ActivityRecord resultTo = findActivityRecordByToken(userId, record.resultTo);
                if (resultTo != null) {
                    int uid = uidOfRecord(userId, resultTo);
                    if (uid > 0) return uid;
                }
                int selfUid = uidOfRecord(userId, record);
                if (selfUid > 0) return selfUid;
            }
            return BlackBoxCore.getHostUid();
        }
    }

    /**
     * Refresh task state from system recent tasks without pruning live virtual activities.
     * Translucent/dialog activities and chooser hops can be absent from getRecentTasks();
     * deleting them here used to drop resultTo tokens and break onActivityResult delivery.
     */
    private void synchronizeTasks() {
        try {
            List<ActivityManager.RecentTaskInfo> recentTasks = mAms.getRecentTasks(100, 0);
            if (recentTasks == null) return;
            for (int i = recentTasks.size() - 1; i >= 0; i--) {
                ActivityManager.RecentTaskInfo next = recentTasks.get(i);
                if (next == null) continue;
                TaskRecord taskRecord = mTasks.get(next.id);
                if (taskRecord != null) {
                    taskRecord.isRecent = true;
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
