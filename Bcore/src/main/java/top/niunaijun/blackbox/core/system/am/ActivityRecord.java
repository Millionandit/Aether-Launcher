package top.niunaijun.blackbox.core.system.am;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Binder;
import android.os.IBinder;

import top.niunaijun.blackbox.core.system.ProcessRecord;


/**
 * Created by Milk on 4/9/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ActivityRecord extends Binder {
    /**
     * Extras written on the launch intent to carry the original virtual caller across
     * host-side trampolines (ProxyPendingActivity / TransparentProxyActivity) where
     * Binder.getCallingPid() is the host and resultTo is either null or a proxy token.
     */
    public static final String EXTRA_CALLING_PACKAGE = "_B_|_launch_calling_package_";
    public static final String EXTRA_CALLING_COMPONENT = "_B_|_launch_calling_component_";
    public static final String EXTRA_CALLING_UID = "_B_|_launch_calling_uid_";

    public TaskRecord task;
    public IBinder token;
    public IBinder resultTo;
    public String resultWho;
    public int requestCode = -1;
    public ActivityInfo info;
    public ComponentName component;
    public Intent intent;
    public int userId;
    public boolean finished;
    public ProcessRecord processRecord;

    /** The virtual package/component/uid that launched this activity. */
    public String callingPackage;
    public ComponentName callingActivity;
    public int callingUid = -1;

    public static ActivityRecord create(Intent intent, ActivityInfo info, IBinder resultTo, int userId) {
        return create(intent, info, resultTo, null, -1, userId);
    }

    public static ActivityRecord create(Intent intent, ActivityInfo info, IBinder resultTo,
                                        String resultWho, int requestCode, int userId) {
        ActivityRecord record = new ActivityRecord();
        record.intent = intent;
        record.info = info;
        record.component = new ComponentName(info.packageName, info.name);
        record.resultTo = resultTo;
        record.resultWho = resultWho;
        record.requestCode = requestCode;
        record.userId = userId;
        return record;
    }


}
