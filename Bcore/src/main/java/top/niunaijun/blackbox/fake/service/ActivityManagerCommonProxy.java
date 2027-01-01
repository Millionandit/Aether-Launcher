package top.niunaijun.blackbox.fake.service;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import java.io.File;
import java.lang.reflect.Method;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.provider.FileProviderHandler;
import top.niunaijun.blackbox.proxy.record.PendingIntentResultBridge;
import top.niunaijun.blackbox.utils.ComponentUtils;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.StartActivityCompat;

import static android.content.pm.PackageManager.GET_META_DATA;

/**
 * Created by Milk on 4/21/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ActivityManagerCommonProxy {
    public static final String TAG = "CommonStub";

    @ProxyMethod("startActivity")
    public static class StartActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            PendingIntentResultBridge.ResultTarget pendingResult = PendingIntentResultBridge.consumeLaunch();
            try {
                return hookStartActivity(who, method, args, pendingResult);
            } finally {
                PendingIntentResultBridge.queueLaunch(null);
            }
        }

        private Object hookStartActivity(Object who, Method method, Object[] args,
                                         PendingIntentResultBridge.ResultTarget pendingResult) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            Intent intent = getIntent(args);
            Slog.d(TAG, "Hook in : " + intent);
            assert intent != null;
            if (intent.getParcelableExtra("_B_|_target_") != null) {
                return method.invoke(who, args);
            }

            if (pendingResult != null) {
                // Tell ActivityStack in :black to keep this bridged resultTo and prefer the
                // caller's task for the launched activity.
                intent.putExtra(PendingIntentResultBridge.EXTRA_BRIDGED_RESULT, true);
            }
            int launchUserId = pendingResult != null ? pendingResult.userId : BActivityThread.getUserId();
            IBinder resultTo = pendingResult != null ? pendingResult.resultTo : StartActivityCompat.getResultTo(args);
            String resultWho = pendingResult != null ? pendingResult.resultWho : StartActivityCompat.getResultWho(args);
            int requestCode = pendingResult != null ? pendingResult.requestCode : StartActivityCompat.getRequestCode(args);

            // Never let the host OS account picker handle this intent. Resolve the
            // framework chooser class under a virtual package (microG) so account
            // queries and the caller identity stay inside the sandbox.
            if (top.niunaijun.blackbox.utils.compat.AccountChooserCompat.isChooserIntent(intent)) {
                int userId = launchUserId;
                Intent selector = intent.getSelector() != null ? intent.getSelector() : intent;
                String className = top.niunaijun.blackbox.utils.compat.AccountChooserCompat.chooserClassName(selector);
                String targetPkg = top.niunaijun.blackbox.utils.compat.AccountChooserCompat.resolveTargetPackage(
                        BActivityThread.getAppPackageName(), userId);
                intent.setComponent(new ComponentName(targetPkg, className));
                intent.setPackage(null);
                intent.setSelector(null);
                intent.setExtrasClassLoader(top.niunaijun.blackbox.app.BActivityThread.getApplication() != null ? top.niunaijun.blackbox.app.BActivityThread.getApplication().getClassLoader() : who.getClass().getClassLoader());
                stampVirtualCaller(intent);
                ResolveInfo chooserResolve = BlackBoxCore.getBPackageManager().resolveActivity(
                        intent, GET_META_DATA, StartActivityCompat.getResolvedType(args), userId);
                if (chooserResolve != null && chooserResolve.activityInfo != null) {
                    intent.setComponent(new ComponentName(
                            chooserResolve.activityInfo.packageName, chooserResolve.activityInfo.name));
                    BlackBoxCore.getBActivityManager().startActivityAms(userId,
                            intent,
                            StartActivityCompat.getResolvedType(args),
                            resultTo,
                            resultWho,
                            requestCode,
                            StartActivityCompat.getFlags(args),
                            StartActivityCompat.getOptions(args));
                    return 0;
                }
                Slog.w(TAG, "Blocked host account chooser; virtual chooser unavailable for user " + userId);
                return 0;
            }
            if (ComponentUtils.isRequestInstall(intent)) {
                File file = FileProviderHandler.convertFile(BActivityThread.getApplication(), intent.getData());
                if (BlackBoxCore.get().requestInstallPackage(file, BActivityThread.getUserId())) {
                    return 0;
                }
                intent.setData(FileProviderHandler.convertFileUri(BActivityThread.getApplication(), intent.getData()));
                return method.invoke(who, args);
            }
            String dataString = intent.getDataString();
            if (dataString != null && dataString.equals("package:" + BActivityThread.getAppPackageName())) {
                intent.setData(Uri.parse("package:" + BlackBoxCore.getHostPkg()));
            }

            stampVirtualCaller(intent);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveActivity(
                    intent,
                    GET_META_DATA,
                    StartActivityCompat.getResolvedType(args),
                    launchUserId);
            if (resolveInfo == null) {
                String origPackage = intent.getPackage();
                if (intent.getPackage() == null && intent.getComponent() == null) {
                    intent.setPackage(BActivityThread.getAppPackageName());
                } else {
                    origPackage = intent.getPackage();
                }
                resolveInfo = BlackBoxCore.getBPackageManager().resolveActivity(
                        intent,
                        GET_META_DATA,
                        StartActivityCompat.getResolvedType(args),
                        launchUserId);
                if (resolveInfo == null) {
                    intent.setPackage(origPackage);
                    return method.invoke(who, args);
                }
            }


            intent.setExtrasClassLoader(top.niunaijun.blackbox.app.BActivityThread.getApplication() != null ? top.niunaijun.blackbox.app.BActivityThread.getApplication().getClassLoader() : who.getClass().getClassLoader());
            intent.setComponent(new ComponentName(resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.name));
            BlackBoxCore.getBActivityManager().startActivityAms(launchUserId,
                    StartActivityCompat.getIntent(args),
                    StartActivityCompat.getResolvedType(args),
                    resultTo,
                    resultWho,
                    requestCode,
                    StartActivityCompat.getFlags(args),
                    StartActivityCompat.getOptions(args));
            return 0;
        }

        private Intent getIntent(Object[] args) {
            int index;
            if (BuildCompat.isR()) {
                index = 3;
            } else {
                index = 2;
            }
            if (args[index] instanceof Intent) {
                return (Intent) args[index];
            }
            for (Object arg : args) {
                if (arg instanceof Intent) {
                    return (Intent) arg;
                }
            }
            return null;
        }
    }

    @ProxyMethod("startActivities")
    public static class StartActivities extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int index = getIntents();
            Intent[] intents = (Intent[]) args[index++];
            String[] resolvedTypes = (String[]) args[index++];
            IBinder resultTo = (IBinder) args[index++];
            Bundle options = (Bundle) args[index];
            // todo ??
            if (!ComponentUtils.isSelf(intents)) {
                return method.invoke(who, args);
            }

            for (Intent intent : intents) {
                intent.setExtrasClassLoader(top.niunaijun.blackbox.app.BActivityThread.getApplication() != null ? top.niunaijun.blackbox.app.BActivityThread.getApplication().getClassLoader() : who.getClass().getClassLoader());
            }
            return BlackBoxCore.getBActivityManager().startActivities(BActivityThread.getUserId(),
                    intents, resolvedTypes, resultTo, options);
        }

        public int getIntents() {
            if (BuildCompat.isR()) {
                return 3;
            }
            return 2;
        }
    }

    @ProxyMethod("startIntentSenderForResult")
    public static class StartIntentSenderForResult extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // Preserve the caller's resultTo/requestCode so ProxyPendingActivity can hand
            // it to the real sandbox activity and Credential Manager receives the result.
            PendingIntentResultBridge.onStartIntentSenderForResult(args, BActivityThread.getUserId());
            // Avoid host UID vs virtual package mismatches and keep caller identity stable.
            MethodParameterUtils.replaceAllVirtualAppPkgs(args);
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityResumed")
    public static class ActivityResumed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onActivityResumed((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityDestroyed")
    public static class ActivityDestroyed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onActivityDestroyed((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishActivity")
    public static class FinishActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BlackBoxCore.getBActivityManager().onFinishActivity((IBinder) args[0]);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAppTasks")
    public static class GetAppTasks extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getCallingPackage")
    public static class getCallingPackage extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String pkg = BlackBoxCore.getBActivityManager().getCallingPackage((IBinder) args[0], BActivityThread.getUserId());
            if (pkg != null && !pkg.isEmpty() && !pkg.equals(BlackBoxCore.getHostPkg())) {
                return pkg;
            }
            String appPkg = BActivityThread.getAppPackageName();
            if (appPkg != null && !appPkg.isEmpty()) {
                return appPkg;
            }
            return pkg != null ? pkg : BlackBoxCore.getHostPkg();
        }
    }

    @ProxyMethod("getCallingActivity")
    public static class getCallingActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName cn = BlackBoxCore.getBActivityManager().getCallingActivity((IBinder) args[0], BActivityThread.getUserId());
            if (cn != null && !BlackBoxCore.getHostPkg().equals(cn.getPackageName())) {
                return cn;
            }
            String appPkg = BActivityThread.getAppPackageName();
            if (appPkg != null && !appPkg.isEmpty()) {
                return new ComponentName(appPkg, "VirtualActivity");
            }
            return cn;
        }
    }

    /**
     * Activity.getLaunchedFromPackage() (API 28+) is served by IActivityTaskManager on
     * Android 10+ and by IActivityManager on older releases. Both proxies scan this class,
     * so returning the virtual caller here fixes sandboxed Credential Manager / microG
     * sign-in flows which validate the caller against this value.
     */
    @ProxyMethod("getLaunchedFromPackage")
    public static class GetLaunchedFromPackage extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null || args.length < 1 || !(args[0] instanceof IBinder)) {
                return BlackBoxCore.getHostPkg();
            }
            String pkg = BlackBoxCore.getBActivityManager()
                    .getLaunchedFromPackage((IBinder) args[0], BActivityThread.getUserId());
            return pkg != null ? pkg : BlackBoxCore.getHostPkg();
        }
    }

    @ProxyMethod("getLaunchedFromUid")
    public static class GetLaunchedFromUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null || args.length < 1 || !(args[0] instanceof IBinder)) {
                return top.niunaijun.blackbox.core.system.user.BUserHandle.getUid(BActivityThread.getUserId(), 10000);
            }
            int uid = BlackBoxCore.getBActivityManager()
                    .getLaunchedFromUid((IBinder) args[0], BActivityThread.getUserId());
            if (uid > 0 && uid != BlackBoxCore.getHostUid()) {
                return uid;
            }
            return top.niunaijun.blackbox.core.system.user.BUserHandle.getUid(BActivityThread.getUserId(), 10000);
        }
    }

    /**
     * Record the real virtual caller on the intent so caller validation in the chooser
     * (getLaunchedFromPackage / getLaunchedFromUid) sees the launching virtual app even
     * after host-side proxy hops.
     */
    private static void stampVirtualCaller(Intent intent) {
        if (intent == null) return;
        String pkg = BActivityThread.getAppPackageName();
        String host = BlackBoxCore.getHostPkg();
        if (pkg == null || pkg.equals(host)) return;
        if (intent.hasExtra(top.niunaijun.blackbox.core.system.am.ActivityRecord.EXTRA_CALLING_PACKAGE)) {
            return;
        }
        intent.putExtra(top.niunaijun.blackbox.core.system.am.ActivityRecord.EXTRA_CALLING_PACKAGE, pkg);
        intent.putExtra(top.niunaijun.blackbox.core.system.am.ActivityRecord.EXTRA_CALLING_COMPONENT,
                new ComponentName(pkg, "VirtualActivity"));
        intent.putExtra(top.niunaijun.blackbox.core.system.am.ActivityRecord.EXTRA_CALLING_UID,
                BActivityThread.getCallingBUid());
    }
}
