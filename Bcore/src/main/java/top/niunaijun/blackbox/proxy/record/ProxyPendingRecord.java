package top.niunaijun.blackbox.proxy.record;

import android.content.ComponentName;
import android.content.Intent;

import top.niunaijun.blackbox.core.system.am.ActivityRecord;

/**
 * Created by Milk on 3/31/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ProxyPendingRecord {
    public int mUserId;
    public Intent mTarget;
    /** Virtual app that created the PendingIntent (may differ from the host trampoline). */
    public String mCallingPackage;
    public ComponentName mCallingComponent;
    public int mCallingUid = -1;

    public ProxyPendingRecord(Intent target, int userId) {
        mUserId = userId;
        mTarget = target;
    }

    public static void saveStub(Intent shadow, Intent target, int userId, String callingPackage,
                                ComponentName callingComponent, int callingUid) {
        shadow.putExtra("_B_|_P_user_id_", userId);
        shadow.putExtra("_B_|_P_target_", target);
        shadow.putExtra("_B_|_P_calling_package_", callingPackage);
        shadow.putExtra("_B_|_P_calling_component_", callingComponent);
        shadow.putExtra("_B_|_P_calling_uid_", callingUid);
    }

    public static void saveStub(Intent shadow, Intent target, int userId) {
        saveStub(shadow, target, userId, null, null, -1);
    }

    /** Copy the virtual caller onto the real target intent before it is launched. */
    public void applyCaller(Intent target) {
        if (target == null) return;
        if (mCallingPackage != null && !mCallingPackage.isEmpty()) {
            target.putExtra(ActivityRecord.EXTRA_CALLING_PACKAGE, mCallingPackage);
            target.putExtra(ActivityRecord.EXTRA_CALLING_COMPONENT,
                    mCallingComponent != null ? mCallingComponent
                            : new ComponentName(mCallingPackage, "VirtualActivity"));
            target.putExtra(ActivityRecord.EXTRA_CALLING_UID, mCallingUid);
        }
    }

    public static ProxyPendingRecord create(Intent intent) {
        int userId = intent.getIntExtra("_B_|_P_user_id_", 0);
        Intent target = intent.getParcelableExtra("_B_|_P_target_");
        ProxyPendingRecord record = new ProxyPendingRecord(target, userId);
        record.mCallingPackage = intent.getStringExtra("_B_|_P_calling_package_");
        record.mCallingUid = intent.getIntExtra("_B_|_P_calling_uid_", -1);
        try {
            record.mCallingComponent = intent.getParcelableExtra("_B_|_P_calling_component_");
        } catch (Throwable ignored) {
        }
        return record;
    }

    @Override
    public String toString() {
        return "ProxyPendingActivityRecord{" +
                "mUserId=" + mUserId +
                ", mCallingPackage='" + mCallingPackage + '\'' +
                ", mCallingUid=" + mCallingUid +
                ", mTarget=" + mTarget +
                '}';
    }
}
