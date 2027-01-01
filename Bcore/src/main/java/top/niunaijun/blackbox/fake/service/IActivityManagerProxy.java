package top.niunaijun.blackbox.fake.service;

import android.Manifest;
import android.app.ActivityManager;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.IInterface;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityManagerOreo;
import black.android.app.BRLoadedApkReceiverDispatcher;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import black.android.app.BRLoadedApkServiceDispatcher;
import black.android.app.BRLoadedApkServiceDispatcherInnerConnection;
import black.android.content.BRContentProviderNative;
import black.android.content.pm.BRUserInfo;
import black.android.util.BRSingleton;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.am.RunningAppProcessInfo;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.fake.delegate.ContentProviderDelegate;
import top.niunaijun.blackbox.fake.delegate.InnerReceiverDelegate;
import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;
import top.niunaijun.blackbox.fake.frameworks.BActivityManager;
import top.niunaijun.blackbox.fake.frameworks.BPackageManager;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.hook.ScanClass;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.PendingIntentResultBridge;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;
import top.niunaijun.blackbox.utils.compat.TaskDescriptionCompat;

import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;

/**
 * Created by Milk on 3/30/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends ClassInvocationStub {
    public static final String TAG = "ActivityManagerStub";

    @Override
    protected Object getWho() {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        return BRSingleton.get(iActivityManager).get();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
    }

    @Override
    public boolean isBadEnv() {
        return getProxyInvocation() != getWho();
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getAppStartMode"));
        addMethodHook(new PkgMethodProxy("setAppLockedVerifying"));
        addMethodHook(new PkgMethodProxy("reportJunkFromApp"));
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {

        private ProviderInfo findVirtualProviderByAuthority(String authority) {
            try {
                if (authority == null) return null;
                int userId = BActivityThread.getUserId();
                ProviderInfo resolved = BlackBoxCore.getBPackageManager().resolveContentProvider(authority, GET_META_DATA, userId);
                if (resolved != null) {
                    return resolved;
                }
                // Fallback scan: resolveContentProvider can miss in edge states; never leak to host.
                java.util.List<android.content.pm.PackageInfo> pkgs =
                        BlackBoxCore.getBPackageManager().getInstalledPackages(GET_META_DATA | android.content.pm.PackageManager.GET_PROVIDERS, userId);
                if (pkgs == null) return null;
                for (android.content.pm.PackageInfo pi : pkgs) {
                    if (pi == null || pi.providers == null) continue;
                    for (ProviderInfo p : pi.providers) {
                        if (p == null || p.authority == null) continue;
                        String[] parts = p.authority.split(";");
                        for (String part : parts) {
                            if (authority.equals(part)) {
                                return p;
                            }
                        }
                    }
                }
                // Also check explicitly virtualized Google packages even if not listed as installed in this user view.
                String[] googlePkgs = new String[]{"com.google.android.gms", "com.google.android.gsf", "com.android.vending"};
                for (String pkg : googlePkgs) {
                    if (!BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) continue;
                    android.content.pm.PackageInfo pi = BlackBoxCore.getBPackageManager().getPackageInfo(pkg,
                            GET_META_DATA | android.content.pm.PackageManager.GET_PROVIDERS, userId);
                    if (pi == null || pi.providers == null) continue;
                    for (ProviderInfo p : pi.providers) {
                        if (p == null || p.authority == null) continue;
                        for (String part : p.authority.split(";")) {
                            if (authority.equals(part)) {
                                return p;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        private boolean isAuthorityOwnedByAnyVirtualPackage(String authority) {
            return findVirtualProviderByAuthority(authority) != null
                    || isVirtualGoogleAuthorityOwner(authority, "com.google.android.gms")
                    || isVirtualGoogleAuthorityOwner(authority, "com.google.android.gsf")
                    || isVirtualGoogleAuthorityOwner(authority, "com.android.vending");
        }

        private boolean isVirtualGoogleAuthorityOwner(String authority, String pkg) {
            try {
                if (authority == null || pkg == null) return false;
                int userId = BActivityThread.getUserId();
                if (!BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) {
                    return false;
                }
                // Fast path for common authority == packageName / authority starts with packageName.
                if (authority.equals(pkg) || authority.startsWith(pkg + ".")) {
                    return true;
                }
                // Exact provider-authority match for virtual package.
                android.content.pm.PackageInfo pi = BlackBoxCore.getBPackageManager().getPackageInfo(pkg, GET_META_DATA | android.content.pm.PackageManager.GET_PROVIDERS, userId);
                if (pi != null && pi.providers != null) {
                    for (ProviderInfo p : pi.providers) {
                        if (p != null && p.authority != null) {
                            String[] parts = p.authority.split(";");
                            for (String part : parts) {
                                if (authority.equals(part)) {
                                    return true;
                                }
                            }
                        }
                    }
                }
                // microG settings authority is package-scoped in some builds; treat known GMS/microG settings as virtual-owned
                // when the GMS package itself is virtualized.
                if ("com.google.android.gms".equals(pkg) && authority.startsWith("com.google.android.gms")) {
                    return true;
                }
                if ("com.google.android.gsf".equals(pkg) && authority.startsWith("com.google.android.gsf")) {
                    return true;
                }
                if ("com.android.vending".equals(pkg) && authority.startsWith("com.android.vending")) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return false;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Exception {
            int authIndex = getAuthIndex();
            Object auth = args[authIndex];
            Object content = null;

            if (auth instanceof String) {
                if (ProxyManifest.isProxy((String) auth)) {
                    return method.invoke(who, args);
                }

                if (BuildCompat.isQ() && args != null && args.length > 1) {
                    // Must present host package to real OS AMS (real caller UID is host UID).
                    // Virtual caller package here causes:
                    // SecurityException: Given calling package <virtual> does not match caller's uid <host>.
                    args[1] = BlackBoxCore.getHostPkg();
                }

                if (auth.equals("settings") || auth.equals("media") || auth.equals("telephony")) {
                    content = method.invoke(who, args);
                    ContentProviderDelegate.update(content, (String) auth);
                    return content;
                } else {
                    Log.d(TAG, "hook getContentProvider: " + auth);

                    ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().resolveContentProvider((String) auth, GET_META_DATA, BActivityThread.getUserId());
                    if (providerInfo == null) {
                        // Never fall through to host for authorities that belong to any
                        // virtual package. On devices with native microG/GMS installed,
                        // the host resolver can return that provider and trigger a
                        // SecurityException across sandbox boundaries.
                        String authStr = (String) auth;
                        if (isAuthorityOwnedByAnyVirtualPackage(authStr)) {
                            Log.w(TAG, "Blocked host fallback for virtual authority: " + authStr);
                            return null;
                        }
                        // Not a virtual provider: fall back to system provider.
                        // Blocking here breaks apps that rely on system providers.
                        return method.invoke(who, args);
                    }

                    Log.d(TAG, "hook app: " + auth);
                    IBinder providerBinder = null;
                    if (BActivityThread.getAppPid() != -1) {
                        AppConfig appConfig = BlackBoxCore.getBActivityManager().initProcess(providerInfo.packageName, providerInfo.processName, BActivityThread.getUserId());
                        if (appConfig == null) {
                            return null;
                        }
                        if (appConfig.bpid != BActivityThread.getAppPid()) {
                            providerBinder = BlackBoxCore.getBActivityManager().acquireContentProviderClient(providerInfo);
                            if (providerBinder == null) {
                                return null;
                            }
                        } else {
                            // Same-process provider: do not fall through to host AMS.
                            // Original path also could not wrap a local binder here.
                            return null;
                        }
                        args[authIndex] = ProxyManifest.getProxyAuthorities(appConfig.bpid);
                        args[getUserIndex()] = BlackBoxCore.getHostUserId();
                    } else {
                        return null;
                    }

                    content = method.invoke(who, args);
                    if (content == null) {
                        return null;
                    }
                    Reflector.with(content)
                            .field("info")
                            .set(providerInfo);
                    Reflector.with(content)
                            .field("provider")
                            .set(new ContentProviderStub().wrapper(BRContentProviderNative.get().asInterface(providerBinder), providerInfo.packageName));
                }

                return content;
            }
            return method.invoke(who, args);
        }

        private int getAuthIndex() {
            // 10.0
            if (BuildCompat.isQ()) {
                return 2;
            } else {
                return 1;
            }
        }

        private int getUserIndex() {
            return getAuthIndex() + 1;
        }
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            int userId = BActivityThread.getUserId();
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, userId);
            String pkg = intent.getPackage();
            if (pkg == null && intent.getComponent() != null) pkg = intent.getComponent().getPackageName();
            boolean isGooglePkg = "com.google.android.gms".equals(pkg) || "com.google.android.gsf".equals(pkg) || "com.android.vending".equals(pkg);
            boolean virtualInstalled = pkg != null && BlackBoxCore.getBPackageManager().isInstalled(pkg, userId);

            if (resolveInfo == null) {
                // Never leak virtual-google service starts to host system.
                if (isGooglePkg || virtualInstalled) {
                    return null;
                }
                return method.invoke(who, args);
            }

            int requireForegroundIndex = getRequireForeground();
            boolean requireForeground = false;
            if (requireForegroundIndex != -1) {
                requireForeground = (boolean) args[requireForegroundIndex];
            }
            return BlackBoxCore.getBActivityManager().startService(intent, resolvedType, requireForeground, userId);
        }

        public int getRequireForeground() {
            if (BuildCompat.isOreo()) {
                return 3;
            }
            return -1;
        }
    }

    @ProxyMethod("stopService")
    public static class StopService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            return BlackBoxCore.getBActivityManager().stopService(intent, resolvedType, BActivityThread.getUserId());
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            IBinder token = (IBinder) args[1];
            BlackBoxCore.getBActivityManager().stopServiceToken(componentName, token, BActivityThread.getUserId());
            return true;
        }
    }

    @ProxyMethod("bindService")
    public static class BindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[2];
            String resolvedType = (String) args[3];
            IServiceConnection connection = (IServiceConnection) args[4];

            int userId = intent.getIntExtra("_B_|_UserId", -1);
            userId = userId == -1 ? BActivityThread.getUserId() : userId;
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, userId);
            String pkg = intent.getPackage();
            if (pkg == null && intent.getComponent() != null) pkg = intent.getComponent().getPackageName();
            boolean isGooglePkg = "com.google.android.gms".equals(pkg) || "com.google.android.gsf".equals(pkg) || "com.android.vending".equals(pkg);
            boolean virtualInstalled = pkg != null && BlackBoxCore.getBPackageManager().isInstalled(pkg, userId);
            if (resolveInfo != null || virtualInstalled || (AppSystemEnv.isOpenPackage(intent.getComponent()) && !isGooglePkg)) {
                Intent proxyIntent = BlackBoxCore.getBActivityManager().bindService(intent,
                        connection == null ? null : connection.asBinder(),
                        resolvedType,
                        userId);
                if (connection != null) {
                    if (intent.getComponent() == null && resolveInfo != null) {
                        intent.setComponent(new ComponentName(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name));
                    }
                    IServiceConnection proxy = ServiceConnectionDelegate.createProxy(connection, intent);
                    args[4] = proxy;

                    WeakReference<?> weakReference = BRLoadedApkServiceDispatcherInnerConnection.get(connection).mDispatcher();
                    if (weakReference != null) {
                        BRLoadedApkServiceDispatcher.get(weakReference.get())._set_mConnection(proxy);
                    }
                }
                if (proxyIntent != null) {
                    args[2] = proxyIntent;
                    return method.invoke(who, args);
                }
                // If we resolved a virtual service but couldn't build proxy intent, fail safely
                // instead of leaking to the real system service (causes UID/package SecurityException).
                if (resolveInfo != null || virtualInstalled) {
                    return false;
                }
            }
            // Never leak Google service binds to the real system from inside sandbox.
            if (isGooglePkg) {
                return false;
            }
            return false;
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    // 10.0
    @ProxyMethod("bindIsolatedService")
    public static class BindIsolatedService extends BindService {
        @Override
        protected Object beforeHook(Object who, Method method, Object[] args) throws Throwable {
            // instanceName
            if (args != null) {
                if (args.length > 6) {
                    args[6] = null;
                }
                // Rewrite callingPackage (args[7] on Android 10+) to host package so
                // ActivityManagerService.bindIsolatedService accepts WebView child processes.
                final String hostPkg = BlackBoxCore.getHostPkg();
                for (int i = 6; i < args.length; i++) {
                    if (args[i] instanceof String && hostPkg != null) {
                        args[i] = hostPkg;
                    }
                }

            }
            return super.beforeHook(who, method, args);
        }
    }

    @ProxyMethod("unbindService")
    public static class UnbindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IServiceConnection iServiceConnection = (IServiceConnection) args[0];
            if (iServiceConnection == null) {
                return method.invoke(who, args);
            }
            BlackBoxCore.getBActivityManager().unbindService(iServiceConnection.asBinder(), BActivityThread.getUserId());
            ServiceConnectionDelegate delegate = ServiceConnectionDelegate.getDelegate(iServiceConnection.asBinder());
            if (delegate != null) {
                args[0] = delegate;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getRunningAppProcesses")
    public static class GetRunningAppProcesses extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningAppProcesses == null) {
                return new ArrayList<>();
            }
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningServices == null) {
                return new ArrayList<>();
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int type = (int) args[0];
            Intent[] intents = (Intent[]) args[getIntentsIndex(args)];
            int callingUid = BActivityThread.getCallingBUid();
            String[] packagesForUid = BPackageManager.get().getPackagesForUid(callingUid);
            String callingPackage = (packagesForUid != null && packagesForUid.length > 0)
                    ? packagesForUid[0] : BActivityThread.getAppPackageName();
            if (callingPackage == null || callingPackage.isEmpty()
                    || callingPackage.equals(BlackBoxCore.getHostPkg())) {
                // Host is not a valid virtual caller; leave it unset so the target can
                // derive the real caller from its own virtual process instead.
                callingPackage = null;
            }
            ComponentName callingComponent = callingPackage != null
                    ? new ComponentName(callingPackage, "VirtualActivity") : null;
            MethodParameterUtils.replaceFirstAppPkg(args);

            for (int i = 0; i < intents.length; i++) {
                Intent intent = intents[i];
                switch (type) {
                    case ActivityManagerCompat.INTENT_SENDER_ACTIVITY:
                        Intent shadow = new Intent();
                        shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyPendingActivity(BActivityThread.getAppPid())));
                        // Remember the virtual creator; ProxyPendingActivity re-attaches it
                        // to the target so microG sees the real caller after the trampoline.
                        long bridgeToken = PendingIntentResultBridge.newToken();
                        shadow.putExtra(PendingIntentResultBridge.EXTRA_TOKEN, bridgeToken);
                        ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId(),
                                callingPackage, callingComponent, callingUid);
                        intents[i] = shadow;
                        break;
                }
            }
            IInterface invoke = (IInterface) method.invoke(who, args);
            if (invoke != null) {
                BlackBoxCore.getBActivityManager().getIntentSender(invoke.asBinder(),
                        callingPackage != null ? callingPackage : BlackBoxCore.getHostPkg(), callingUid);
                long bridgeToken = intents.length > 0 && intents[0] != null
                        ? intents[0].getLongExtra(PendingIntentResultBridge.EXTRA_TOKEN, -1L) : -1L;
                if (bridgeToken > 0) {
                    PendingIntentResultBridge.registerSender(invoke.asBinder(), bridgeToken, BActivityThread.getUserId());
                }
            }
            return invoke;
        }

        private int getIntentsIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent[]) {
                    return i;
                }
            }
            if (BuildCompat.isR()) {
                return 6;
            } else {
                return 5;
            }
        }
    }

    @ProxyMethod("getPackageForIntentSender")
    public static class getPackageForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getPackageForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getUidForIntentSender")
    public static class getUidForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getUidForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getIntentSenderWithSourceToken")
    public static class GetIntentSenderWithSourceToken extends GetIntentSender {
    }

    @ProxyMethod("getIntentSenderWithFeature")
    public static class GetIntentSenderWithFeature extends GetIntentSender {
    }

    @ProxyMethod("broadcastIntentWithFeature")
    public static class BroadcastIntentWithFeature extends BroadcastIntent {
    }

    @ProxyMethod("broadcastIntent")
    public static class BroadcastIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int intentIndex = getIntentIndex(args);
            Intent intent = (Intent) args[intentIndex];
            String resolvedType = (String) args[intentIndex + 1];
            Intent proxyIntent = BlackBoxCore.getBActivityManager().sendBroadcast(intent, resolvedType, BActivityThread.getUserId());
            if (proxyIntent != null) {
                proxyIntent.setExtrasClassLoader(BActivityThread.getApplication().getClassLoader());
                ProxyBroadcastRecord.saveStub(proxyIntent, intent, BActivityThread.getUserId());
                args[intentIndex] = proxyIntent;
            }
            // ignore permission
            for (int i = 0; i < args.length; i++) {
                Object o = args[i];
                if (o instanceof String[]) {
                    args[i] = null;
                }
            }
            return method.invoke(who, args);
        }

        int getIntentIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Intent) {
                    return i;
                }
            }
            return 1;
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastAppPkg(args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBinder peek = BlackBoxCore.getBActivityManager().peekService(intent, resolvedType, BActivityThread.getUserId());
            return peek;
        }
    }

    // todo
    @ProxyMethod("sendIntentSender")
    public static class SendIntentSender extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    // android 10
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends RegisterReceiver {
    }

    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = getReceiverIndex();
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            // ignore permission
            if (args[getPermissionIndex()] != null) {
                args[getPermissionIndex()] = null;
            }
            return method.invoke(who, args);
        }

        public int getReceiverIndex() {
            if (BuildCompat.isS()) {
                return 4;
            } else if (BuildCompat.isR()) {
                return 3;
            }
            return 2;
        }

        public int getPermissionIndex() {
            if (BuildCompat.isS()) {
                return 6;
            } else if (BuildCompat.isR()) {
                return 5;
            }
            return 4;
        }
    }

    @ProxyMethod("grantUriPermission")
    public static class GrantUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
//            if (args[0] instanceof ComponentName) {
//                args[0] = new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyService(BActivityThread.getAppPid()));
//            }
//            return method.invoke(who, args);
            return 0;
        }
    }

    @ProxyMethod("getHistoricalProcessExitReasons")
    public static class getHistoricalProcessExitReasons extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                // Keep this query non-fatal for virtualized apps.
            }
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("isBackgroundRestricted")
    public static class isBackgroundRestricted extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException | IllegalArgumentException e) {
                return false;
            }
        }
    }

    @ProxyMethod("setProcessImportant")
    public static class setProcessImportant extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException | IllegalArgumentException e) {
                return 0;
            }
        }
    }

    @ProxyMethod("getCurrentUser")
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object blackBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "BlackBox", BRUserInfo.get().FLAG_PRIMARY());
            return blackBox;
        }
    }

    @ProxyMethod("checkPermission")
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            String permission = (String) args[0];
            if (permission.equals(Manifest.permission.ACCOUNT_MANAGER)
                    || permission.equals(Manifest.permission.SEND_SMS)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkUriPermission")
    public static class checkUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PERMISSION_GRANTED;
        }
    }

    // for < Android 10
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setRequestedOrientation")
    public static class setRequestedOrientation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                e.printStackTrace();
            }
            return 0;
        }
    }

    @ProxyMethod("registerUidObserver")
    public static class registerUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
