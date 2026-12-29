package top.niunaijun.blackbox.utils.compat;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.GmsCore;

/**
 * Resolves framework account-chooser activities inside the virtual environment.
 *
 * <p>Android's {@code android.accounts.ChooseTypeAndAccountActivity} lives in the {@code android}
 * package, which is not installed as a virtual APK. Running that class under a virtual package's
 * {@link android.content.pm.ApplicationInfo} (normally virtual microG) keeps its binder identity,
 * resources and caller validation inside the sandbox instead of leaking into the host OS account
 * picker.
 */
public final class AccountChooserCompat {
    private static final String CHOOSE_TYPE_AND_ACCOUNT = "android.accounts.ChooseTypeAndAccountActivity";
    private static final String CHOOSE_ACCOUNT_TYPE = "android.accounts.ChooseAccountTypeActivity";
    private static final String CHOOSE_ACCOUNT = "android.accounts.ChooseAccountActivity";

    /** Framework theme used by the account picker (Theme.Material.Light.NoActionBar style). */
    private static final int CHOOSER_THEME = 0x0103000b;

    private AccountChooserCompat() {
    }

    public static boolean isChooserIntent(Intent intent) {
        if (intent == null) return false;
        if (intent.getSelector() != null && isChooserIntent(intent.getSelector())) return true;
        ComponentName comp = intent.getComponent();
        if (comp != null) {
            String cls = comp.getClassName();
            String pkg = comp.getPackageName();
            if (isChooserClassName(cls)) return true;
            if ("android".equals(pkg) && cls != null
                    && (cls.contains("ChooseTypeAndAccount") || cls.contains("ChooseAccountType")
                    || cls.contains("ChooseAccount"))) {
                return true;
            }
            if (GmsCore.GMS_PKG.equals(pkg) && cls != null
                    && (cls.contains("AccountPickerActivity") || cls.contains("ChooseAccount"))) {
                return true;
            }
        }
        String action = intent.getAction();
        return "android.accounts.CHOOSE_ACCOUNT".equals(action)
                || "com.google.android.gms.common.account.CHOOSE_ACCOUNT".equals(action)
                || "com.google.android.gms.common.account.CHOOSE_ACCOUNT_USERTILE".equals(action);
    }

    /**
     * Choose the framework account-picker class matching the requested intent.
     * microG's AccountPickerActivity simply forwards to ChooseTypeAndAccountActivity; by
     * resolving directly to the latter we keep startActivityForResult's resultTo/requestCode
     * chain intact.
     */
    public static String chooserClassName(Intent intent) {
        return chooserClassName(intent != null ? intent.getComponent() : null);
    }

    public static String chooserClassName(ComponentName comp) {
        String cls = comp != null ? comp.getClassName() : null;
        if (cls != null && cls.endsWith("ChooseAccountTypeActivity")) {
            return CHOOSE_ACCOUNT_TYPE;
        }
        if (cls != null && cls.endsWith("ChooseAccountActivity")
                && !cls.endsWith("ChooseTypeAndAccountActivity")) {
            return CHOOSE_ACCOUNT;
        }
        return CHOOSE_TYPE_AND_ACCOUNT;
    }

    /** Recognize framework chooser components, optionally including microG's picker alias. */
    public static boolean isChooserClassName(String cls, boolean includeMicrogPicker) {
        if (cls == null) return false;
        return cls.endsWith(CHOOSE_TYPE_AND_ACCOUNT)
                || cls.endsWith(CHOOSE_ACCOUNT_TYPE)
                || cls.endsWith(CHOOSE_ACCOUNT)
                || (includeMicrogPicker && cls.endsWith("AccountPickerActivity"));
    }

    public static boolean isChooserClassName(String cls) {
        return isChooserClassName(cls, true);
    }

    /** Installed virtual Google package to host the chooser, or the caller's virtual package. */
    public static String resolveTargetPackage(String fallbackPackage, int userId) {
        try {
            if (BlackBoxCore.getBPackageManager().isInstalled(GmsCore.GMS_PKG, userId)) {
                return GmsCore.GMS_PKG;
            }
            if (BlackBoxCore.getBPackageManager().isInstalled(GmsCore.GSF_PKG, userId)) {
                return GmsCore.GSF_PKG;
            }
        } catch (Throwable ignored) {
        }
        String host = BlackBoxCore.getHostPkg();
        if (fallbackPackage != null && !fallbackPackage.equals(host)) {
            return fallbackPackage;
        }
        return GmsCore.GMS_PKG;
    }

    /**
     * Build a synthetic {@link ActivityInfo} for a framework chooser class that is executed
     * inside a real virtual application's process/context. Never uses packageName "android"
     * or the host package.
     */
    public static ActivityInfo createSyntheticChooserInfo(ApplicationInfo app, String className, int userId) {
        ActivityInfo ai = new ActivityInfo();
        ai.packageName = app != null ? app.packageName : GmsCore.GMS_PKG;
        ai.name = className != null ? className : CHOOSE_TYPE_AND_ACCOUNT;
        ai.applicationInfo = app;
        ai.processName = app != null ? app.processName : ai.packageName;
        ai.theme = CHOOSER_THEME;
        ai.exported = true;
        ai.enabled = true;
        ai.launchMode = ActivityInfo.LAUNCH_MULTIPLE;
        // Unique affinity prevents an old chooser instance from swallowing a new one,
        // while still letting ActivityStack place the chooser in the caller's task so
        // resultTo/requestCode stay valid.
        ai.taskAffinity = "_B_account_chooser_" + ai.name + "_" + ai.packageName + "_" + userId;
        return ai;
    }

    public static ResolveInfo createSyntheticResolveInfo(ActivityInfo activityInfo) {
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = activityInfo;
        ri.priority = 0;
        ri.preferredOrder = 0;
        ri.isDefault = true;
        ri.match = 0;
        return ri;
    }
}
