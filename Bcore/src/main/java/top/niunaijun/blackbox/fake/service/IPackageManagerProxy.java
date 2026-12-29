package top.niunaijun.blackbox.fake.service;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.system.pm.PairipSignatureOverride;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.hook.ProxyMethods;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;

/**
 * Created by Milk on 3/30/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class IPackageManagerProxy extends BinderInvocationStub {
    public static final String TAG = "PackageManagerStub";

    public IPackageManagerProxy() {
        super(BRActivityThread.get().sPackageManager().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRActivityThread.get().sPackageManager();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRActivityThread.get()._set_sPackageManager(proxyInvocation);
        replaceSystemService("package");
        Object systemContext = BRActivityThread.get(BlackBoxCore.mainThread()).getSystemContext();
        PackageManager packageManager = BRContextImpl.get(systemContext).mPackageManager();
        if (packageManager != null) {
            try {
                Reflector.on("android.app.ApplicationPackageManager")
                        .field("mPM")
                        .set(packageManager, proxyInvocation);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new PkgMethodProxy("shouldShowRequestPermissionRationale"));
        addMethodHook(new GetPackageArchiveInfo());
        addMethodHook(new CheckPermission());
    }

    @ProxyMethod("checkPermission")
    public static class CheckPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permName = null;
            String pkgName = null;
            for (Object arg : args) {
                if (arg instanceof String) {
                    if (permName == null) permName = (String) arg;
                    else if (pkgName == null) pkgName = (String) arg;
                }
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(permName)) {
                // microG self-check requires this to be granted for signature spoofing.
                return PackageManager.PERMISSION_GRANTED;
            }

            // For virtual Google packages, also grant common self-check permissions locally.
            if (pkgName != null && isGooglePkg(pkgName)) {
                // Let virtual PM / host decide first when possible; but don't deny due to host identity confusion.
                try {
                    int userId = BActivityThread.getUserId();
                    if (BlackBoxCore.getBPackageManager().isInstalled(pkgName, userId)) {
                        // Fall through to host with original args; host may still know perm state.
                        Object res = method.invoke(who, args);
                        if (res instanceof Integer) return res;
                        return res;
                    }
                } catch (Throwable ignored) {
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("resolveIntent")
    public static class ResolveIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = (int) args[2];
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveIntent(intent, resolvedType, flags, BActivityThread.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("resolveService")
    public static class ResolveService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = (int) args[2];
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, flags, resolvedType, BActivityThread.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setComponentEnabledSetting")
    public static class SetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    private static boolean isGoogleSignedPackage(String packageName) {
        return "com.google.android.gms".equals(packageName)
                || "com.google.android.gsf".equals(packageName)
                || "com.android.vending".equals(packageName);
    }

    private static final String GOOGLE_SIGNATURE_SHA1 = "38918a453d07199354f8b19af05ec6562ced5788";
    // Real Google platform X.509 certificate (DER). SHA-1 must match GOOGLE_SIGNATURE_SHA1.
    private static final String GOOGLE_PLATFORM_CERT_HEX =
            "308204433082032ba003020102020900c2e08746644a308d300d06092a864886f70d01010405003074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964301e170d3038303832313233313333345a170d3336303130373233313333345a3074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f696430820120300d06092a864886f70d01010105000382010d00308201080282010100ab562e00d83ba208ae0a966f124e29da11f2ab56d08f58e2cca91303e9b754d372f640a71b1dcb130967624e4656a7776a92193db2e5bfb724a91e77188b0e6a47a43b33d9609b77183145ccdf7b2e586674c9e1565b1f4c6a5955bff251a63dabf9c55c27222252e875e4f8154a645f897168c0b1bfc612eabf785769bb34aa7984dc7e2ea2764cae8307d8c17154d7ee5f64a51a44a602c249054157dc02cd5f5c0e55fbef8519fbe327f0b1511692c5a06f19d18385f5c4dbc2d6b93f68cc2979c70e18ab93866b3bd5db8999552a0e3b4c99df58fb918bedc182ba35e003c1b4b10dd244a8ee24fffd333872ab5221985edab0fc0d0b145b6aa192858e79020103a381d93081d6301d0603551d0e04160414c77d8cc2211756259a7fd382df6be398e4d786a53081a60603551d2304819e30819b8014c77d8cc2211756259a7fd382df6be398e4d786a5a178a4763074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964820900c2e08746644a308d300c0603551d13040530030101ff300d06092a864886f70d010104050003820101006dd252ceef85302c360aaace939bcff2cca904bb5d7a1661f8ae46b2994204d0ff4a68c7ed1a531ec4595a623ce60763b167297a7ae35712c407f208f0cb109429124d7b106219c084ca3eb3f9ad5fb871ef92269a8be28bf16d44c8d9a08e6cb2f005bb3fe2cb96447e868e731076ad45b33f6009ea19c161e62641aa99271dfd5228c5c587875ddb7f452758d661f6cc0cccb7352e424cc4365c523532f7325137593c4ae341f4db41edda0d0b1071a7c440f0fe9ea01cb627ca674369d084bd2fd911ff06cdbf2cfa10dc0f893ae35762919048c7efc64c7144178342f70581c9de573af55b390dd7fdb9418631895d5f759f30112687ff621410c069308a";
    private static volatile android.content.pm.Signature sGoogleSignature;

    private static android.content.pm.Signature getGoogleSignature() {
        if (sGoogleSignature != null) return sGoogleSignature;
        synchronized (IPackageManagerProxy.class) {
            if (sGoogleSignature != null) return sGoogleSignature;
            try {
                String hex = GOOGLE_PLATFORM_CERT_HEX;
                int len = hex.length();
                byte[] out = new byte[len / 2];
                for (int i = 0; i < len; i += 2) {
                    int hi = Character.digit(hex.charAt(i), 16);
                    int lo = Character.digit(hex.charAt(i + 1), 16);
                    out[i / 2] = (byte) ((hi << 4) + lo);
                }
                android.content.pm.Signature sig = new android.content.pm.Signature(out);
                // Sanity check: ensure the cert matches the expected Google SHA-1.
                try {
                    java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA1");
                    byte[] digest = md.digest(sig.toByteArray());
                    StringBuilder sb = new StringBuilder();
                    for (byte b : digest) sb.append(String.format("%02x", b));
                    if (!GOOGLE_SIGNATURE_SHA1.equalsIgnoreCase(sb.toString())) {
                        android.util.Log.w(TAG, "Google spoof cert SHA1 mismatch: " + sb);
                    }
                } catch (Throwable ignored) {
                }
                sGoogleSignature = sig;
            } catch (Throwable ignored) {
            }
            return sGoogleSignature;
        }
    }

    private static void applyPairipSignatureOverride(PackageInfo pi, String packageName, int flags) {
        android.content.pm.Signature[] override = PairipSignatureOverride.getArray(packageName);
        if (pi == null || override == null) return;
        if ((flags & PackageManager.GET_SIGNATURES) != 0) {
            pi.signatures = override;
        }
        if (BuildCompat.isPie() && (flags & PackageManager.GET_SIGNING_CERTIFICATES) != 0) {
            try {
                android.content.pm.PackageParser.SigningDetails signingDetails =
                        android.content.pm.PackageParser.SigningDetails.UNKNOWN;
                black.android.content.pm.BRPackageParserSigningDetails.get(signingDetails)
                        ._set_signatures(override);
                pi.signingInfo = black.android.content.pm.BRSigningInfo.get()._new(signingDetails);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void applyGoogleSignatureSpoof(PackageInfo pi, String packageName, int flags) {
        if (pi == null || !isGoogleSignedPackage(packageName)) return;
        android.content.pm.Signature sig = getGoogleSignature();
        if (sig == null) return;
        if ((flags & PackageManager.GET_SIGNATURES) != 0) {
            pi.signatures = new android.content.pm.Signature[]{sig};
        }
        if (BuildCompat.isPie() && (flags & PackageManager.GET_SIGNING_CERTIFICATES) != 0) {
            try {
                android.content.pm.PackageParser.SigningDetails signingDetails = android.content.pm.PackageParser.SigningDetails.UNKNOWN;
                black.android.content.pm.BRPackageParserSigningDetails.get(signingDetails)._set_signatures(new android.content.pm.Signature[]{sig});
                pi.signingInfo = black.android.content.pm.BRSigningInfo.get()._new(signingDetails);
            } catch (Throwable ignored) {
            }
        }
    }

    @ProxyMethod("getPackageInfo")
    public static class GetPackageInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flag = (int) args[1];
//            if (ClientSystemEnv.isFakePackage(packageName)) {
//                packageName = BlackBoxCore.getHostPkg();
//            }
            PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, flag, BActivityThread.getUserId());
            if (packageInfo != null) {
                applyPairipSignatureOverride(packageInfo, packageName, flag);
                applyGoogleSignatureSpoof(packageInfo, packageName, flag);
                applyHostUidForGooglePackage(packageInfo, packageName);
                return packageInfo;
            }
            Object result = null;
            if (AppSystemEnv.isOpenPackage(packageName)) {
                result = method.invoke(who, args);
            }
            if (result instanceof PackageInfo) {
                applyGoogleSignatureSpoof((PackageInfo) result, packageName, flag);
                applyHostUidForGooglePackage((PackageInfo) result, packageName);
            }
            return result;
        }
    }

    @ProxyMethod("getPackageArchiveInfo")
    public static class GetPackageArchiveInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object result = method.invoke(who, args);
            if (!(result instanceof PackageInfo)) {
                return result;
            }
            PackageInfo pi = (PackageInfo) result;
            String pkgName = pi.packageName;
            if (pkgName == null && pi.applicationInfo != null) {
                pkgName = pi.applicationInfo.packageName;
            }
            int flags = 0;
            for (Object arg : args) {
                if (arg instanceof Integer) {
                    flags = (Integer) arg;
                    break;
                }
            }
            applyGoogleSignatureSpoof(pi, pkgName, flags);
            return pi;
        }
    }

    private static String[] filterHostPackage(String[] packages) {
        if (packages == null || packages.length == 0) return packages;
        String host = BlackBoxCore.getHostPkg();
        boolean hasHost = false;
        for (String p : packages) {
            if (host != null && host.equals(p)) {
                hasHost = true;
                break;
            }
        }
        if (!hasHost) return packages;
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (String p : packages) {
            if (p != null && !p.equals(host)) {
                out.add(p);
            }
        }
        return out.toArray(new String[0]);
    }

    private static boolean isVirtualProcess() {
        String pkg = BActivityThread.getAppPackageName();
        if (pkg != null && !pkg.equals(BlackBoxCore.getHostPkg())) return true;
        // Fallback: process name may reveal virtual Google process even when pkg name is unavailable.
        String proc = BActivityThread.getAppProcessName();
        if (proc != null) {
            if (proc.startsWith("com.google.android.gms") || proc.startsWith("com.google.android.gsf") || proc.startsWith("com.android.vending")) {
                return true;
            }
            String host = BlackBoxCore.getHostPkg();
            if (host != null && proc.startsWith(host + ":p")) {
                // Sandbox process naming heuristic; still a virtualized process.
                return true;
            }
        }
        try {
            // If app config exists, we're in a virtual app process.
            return top.niunaijun.blackbox.app.BActivityThread.currentActivityThread().getAppConfig() != null;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isGooglePkg(String pkg) {
        return GmsCore.GMS_PKG.equals(pkg)
                || GmsCore.GSF_PKG.equals(pkg)
                || GmsCore.VENDING_PKG.equals(pkg);
    }

    /**
     * Package name of the virtual Google app owning the current process, if any.
     * Process names may be "com.google.android.gms:ui", so equality alone is not enough.
     */
    private static String getCurrentGooglePackage() {
        String pkg = BActivityThread.getAppPackageName();
        if (isGooglePkg(pkg)) return pkg;
        String proc = BActivityThread.getAppProcessName();
        if (proc != null) {
            if (proc.startsWith(GmsCore.GMS_PKG)) return GmsCore.GMS_PKG;
            if (proc.startsWith(GmsCore.GSF_PKG)) return GmsCore.GSF_PKG;
            if (proc.startsWith(GmsCore.VENDING_PKG)) return GmsCore.VENDING_PKG;
        }
        return null;
    }

    /**
     * Resolves a UID to a virtual Google package. UID 10001 (and appId 10001) is the
     * shared sandbox/host UID used by IGmsServiceBroker and MUST map to GMS, never to
     * the host package.
     */
    private static String getGooglePackageForUid(int uid, int userId) {
        if (uid == 10001 || BUserHandle.getAppId(uid) == 10001) {
            return GmsCore.GMS_PKG;
        }
        // IGmsServiceBroker calls getPackagesForUid(Binder.getCallingUid()). All
        // sandboxed GMS processes share the real host Linux UID, so map it back to
        // the virtual Google package currently running. Outside a Google process,
        // do not hijack the shared host UID.
        if (uid == BlackBoxCore.getHostUid()) {
            return getCurrentGooglePackage();
        }
        try {
            String[] googlePkgs = new String[]{GmsCore.GMS_PKG, GmsCore.GSF_PKG, GmsCore.VENDING_PKG};
            for (String pkg : googlePkgs) {
                if (!BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) continue;
                ApplicationInfo ai = BlackBoxCore.getBPackageManager().getApplicationInfo(pkg, 0, userId);
                if (ai == null) continue;
                int appId = BUserHandle.getAppId(ai.uid);
                if (uid == ai.uid
                        || uid == appId
                        || uid == BUserHandle.getUid(userId, appId)
                        || BUserHandle.getAppId(uid) == appId) {
                    return pkg;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * microG compares pm.getPackageUid("com.google.android.gms") against
     * Binder.getCallingUid(). Both GMS processes run under the real host Linux UID,
     * so virtual Google packages must expose that uid instead of the virtual appId.
     */
    private static void applyHostUidForGooglePackage(ApplicationInfo ai, String packageName) {
        if (ai == null || packageName == null) return;
        if (isGooglePkg(packageName) && isVirtualProcess()) {
            ai.uid = BlackBoxCore.getHostUid();
        }
    }

    private static void applyHostUidForGooglePackage(PackageInfo pi, String packageName) {
        if (pi == null || pi.applicationInfo == null) return;
        applyHostUidForGooglePackage(pi.applicationInfo,
                packageName != null ? packageName : pi.packageName);
    }

    private static String getSafeCurrentVirtualPackage() {
        String pkg = BActivityThread.getAppPackageName();
        String host = BlackBoxCore.getHostPkg();
        if (pkg != null && !pkg.equals(host)) return pkg;
        String proc = BActivityThread.getAppProcessName();
        if (proc != null) {
            if (proc.startsWith("com.google.android.gms")) return "com.google.android.gms";
            if (proc.startsWith("com.google.android.gsf")) return "com.google.android.gsf";
            if (proc.startsWith("com.android.vending")) return "com.android.vending";
        }
        // As a last resort, if we're virtualized but only know host pkg name, do NOT return host.
        return null;
    }

    private static String resolveGooglePackageForVirtualUid(int uid) {
        try {
            if (uid == BlackBoxCore.getHostUid()) {
                return getCurrentGooglePackage();
            }
            int userId = BActivityThread.getUserId();
            String[] googlePkgs = new String[]{"com.google.android.gms", "com.google.android.gsf", "com.android.vending"};
            for (String pkg : googlePkgs) {
                if (!BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) continue;
                ApplicationInfo ai = BlackBoxCore.getBPackageManager().getApplicationInfo(pkg, 0, userId);
                if (ai == null) continue;
                if (uid == ai.uid) return pkg;
                // Bcore may store appId separately; compare against mapped packages too.
                try {
                    String[] pkgs = BlackBoxCore.getBPackageManager().getPackagesForUid(uid);
                    if (pkgs != null) {
                        for (String p : pkgs) {
                            if (pkg.equals(p)) return pkg;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String resolveVirtualPackageForUid(int uid) {
        try {
            int userId = BActivityThread.getUserId();
            String[] pkgs = BlackBoxCore.getBPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                pkgs = filterHostPackage(pkgs);
                if (pkgs != null && pkgs.length > 0) {
                    for (String p : pkgs) {
                        if (isGooglePkg(p)) return p;
                    }
                    return pkgs[0];
                }
            }
        } catch (Throwable ignored) {
        }
        String g = resolveGooglePackageForVirtualUid(uid);
        if (g != null) return g;
        return null;
    }

    @ProxyMethod("getPackageUid")
    public static class GetPackageUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = MethodParameterUtils.getFirstParam(args, String.class);
            int userId = BActivityThread.getUserId();
            String currentPkg = BActivityThread.getAppPackageName();

            // microG: IGmsServiceBroker does
            //   uid = pm.getPackageUid("com.google.android.gms", 0)
            // and compares it with Binder.getCallingUid() (the real host Linux UID).
            // Returning the virtual appId (10001) here breaks that check.
            if (packageName != null && isGooglePkg(packageName) && isVirtualProcess()) {
                return BlackBoxCore.getHostUid();
            }

            if (packageName != null && BlackBoxCore.get().isInstalled(packageName, userId)) {
                // Current virtual process asking about itself: return its own process UID.
                if (packageName.equals(currentPkg)) {
                    int buid = BActivityThread.getBUid();
                    return buid > 0 ? buid : android.os.Process.myUid();
                }
                // Other virtual packages: return their virtual appId/uid from BPackageManager.
                ApplicationInfo ai = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, 0, userId);
                if (ai != null && ai.uid > 0) {
                    return ai.uid;
                }
                int buid = BActivityThread.getBUid();
                return buid > 0 ? buid : android.os.Process.myUid();
            }

            // Virtualized Google package may be queried before install state is visible in this path.
            if (packageName != null && isGooglePkg(packageName) && isVirtualProcess()) {
                if (packageName.equals(currentPkg)) {
                    int buid = BActivityThread.getBUid();
                    return buid > 0 ? buid : android.os.Process.myUid();
                }
                // Prefer the current process virtual UID over host UID leakage.
                int buid = BActivityThread.getBUid();
                if (buid > 0) return buid;
                return android.os.Process.myUid();
            }

            MethodParameterUtils.replaceFirstAppPkg(args);
            Object result = method.invoke(who, args);

            // Never leak host UID mapping to virtual processes.
            if (result instanceof Integer && isVirtualProcess()) {
                int r = (Integer) result;
                if (r == BlackBoxCore.getHostUid() || r == android.os.Process.myUid()) {
                    int buid = BActivityThread.getBUid();
                    if (buid > 0) return buid;
                    // For virtual GMS, keep UID stable as process UID.
                    if (isGooglePkg(currentPkg)) return android.os.Process.myUid();
                }
            }
            return result;
        }
    }

    @ProxyMethod("getProviderInfo")
    public static class GetProviderInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = (int) args[1];
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().getProviderInfo(componentName, flags, BActivityThread.getUserId());
            if (providerInfo != null)
                return providerInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getReceiverInfo")
    public static class GetReceiverInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = (int) args[1];
            ActivityInfo receiverInfo = BlackBoxCore.getBPackageManager().getReceiverInfo(componentName, flags, BActivityThread.getUserId());
            if (receiverInfo != null)
                return receiverInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    /**
     * Account chooser resolution must stay inside the virtual package manager. Without these
     * hooks, framework code (ChooseTypeAndAccountActivity / microG) calling resolveActivity or
     * queryIntentActivities falls through to the host PM and launches the host OS account picker.
     */
    @ProxyMethods({"resolveActivity", "resolveIntent"})
    public static class ResolveActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = null;
            String resolvedType = null;
            int flags = 0;
            for (Object arg : args) {
                if (arg instanceof Intent) intent = (Intent) arg;
                else if (arg instanceof String && resolvedType == null) resolvedType = (String) arg;
                else if (arg instanceof Integer) {
                    int v = (Integer) arg;
                    if (v >= 0 && v <= 0x7fffffff) flags = v;
                }
            }
            if (intent == null) return method.invoke(who, args);
            boolean chooser = top.niunaijun.blackbox.utils.compat.AccountChooserCompat.isChooserIntent(intent);
            ResolveInfo ri = BlackBoxCore.getBPackageManager().resolveActivity(
                    intent, flags, resolvedType, BActivityThread.getUserId());
            if (ri != null && ri.activityInfo != null) {
                applyHostUidForGooglePackage(ri.activityInfo.applicationInfo, ri.activityInfo.packageName);
                return ri;
            }
            if (chooser) return null;
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("queryIntentActivities")
    public static class QueryIntentActivities extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = null;
            String resolvedType = null;
            int flags = 0;
            for (Object arg : args) {
                if (arg instanceof Intent) intent = (Intent) arg;
                else if (arg instanceof String && resolvedType == null) resolvedType = (String) arg;
                else if (arg instanceof Integer) {
                    int v = (Integer) arg;
                    if (v >= 0 && v <= 0x7fffffff) flags = v;
                }
            }
            if (intent == null) return method.invoke(who, args);
            boolean chooser = top.niunaijun.blackbox.utils.compat.AccountChooserCompat.isChooserIntent(intent);
            List<ResolveInfo> list = BlackBoxCore.getBPackageManager().queryIntentActivities(
                    intent, flags, resolvedType, BActivityThread.getUserId());
            if (list != null) {
                for (ResolveInfo ri : list) {
                    if (ri != null && ri.activityInfo != null) {
                        applyHostUidForGooglePackage(ri.activityInfo.applicationInfo, ri.activityInfo.packageName);
                    }
                }
            }
            if (list != null && !list.isEmpty()) {
                return ParceledListSliceCompat.create(list);
            }
            if (chooser) {
                return ParceledListSliceCompat.create(java.util.Collections.<ResolveInfo>emptyList());
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getActivityInfo")
    public static class GetActivityInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = (int) args[1];
            ActivityInfo activityInfo = BlackBoxCore.getBPackageManager().getActivityInfo(componentName, flags, BActivityThread.getUserId());
            if (activityInfo != null)
                return activityInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getServiceInfo")
    public static class GetServiceInfo extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = (int) args[1];
            ServiceInfo serviceInfo = BlackBoxCore.getBPackageManager().getServiceInfo(componentName, flags, BActivityThread.getUserId());
            if (serviceInfo != null)
                return serviceInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getInstalledApplications")
    public static class GetInstalledApplications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = (int) args[0];
            List<ApplicationInfo> installedApplications = BlackBoxCore.getBPackageManager().getInstalledApplications(flags, BActivityThread.getUserId());
            return ParceledListSliceCompat.create(installedApplications);
        }
    }

    @ProxyMethod("getInstalledPackages")
    public static class GetInstalledPackages extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = (int) args[0];
            List<PackageInfo> installedPackages = BlackBoxCore.getBPackageManager().getInstalledPackages(flags, BActivityThread.getUserId());
            return ParceledListSliceCompat.create(installedPackages);
        }
    }

    @ProxyMethod("getApplicationInfo")
    public static class GetApplicationInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = (int) args[1];
//            if (ClientSystemEnv.isFakePackage(packageName)) {
//                packageName = BlackBoxCore.getHostPkg();
//            }
            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, flags, BActivityThread.getUserId());
            if (applicationInfo != null) {
                applyHostUidForGooglePackage(applicationInfo, packageName);
                return applicationInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                Object result = method.invoke(who, args);
                if (result instanceof ApplicationInfo) {
                    applyHostUidForGooglePackage((ApplicationInfo) result, packageName);
                }
                return result;
            }
            return null;
        }
    }

    @ProxyMethod("queryContentProviders")
    public static class QueryContentProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = (int) args[2];
            List<ProviderInfo> providers = BlackBoxCore.getBPackageManager().
                    queryContentProviders(BActivityThread.getAppProcessName(), BActivityThread.getBUid(), flags, BActivityThread.getUserId());
            return ParceledListSliceCompat.create(providers);
        }
    }

    @ProxyMethod("queryIntentReceivers")
    public static class QueryBroadcastReceivers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            Integer flags = MethodParameterUtils.getFirstParam(args, Integer.class);
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager().queryBroadcastReceivers(intent, flags, type, BActivityThread.getUserId());
            Slog.d(TAG, "queryIntentReceivers: " + resolves);

            // http://androidxref.com/7.0.0_r1/xref/frameworks/base/core/java/android/app/ApplicationPackageManager.java#872
            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(resolves);
            }

            // http://androidxref.com/6.0.1_r10/xref/frameworks/base/core/java/android/app/ApplicationPackageManager.java#699
            return resolves;
        }
    }

    @ProxyMethod("resolveContentProvider")
    public static class ResolveContentProvider extends MethodHook {

        private boolean isAuthorityOwnedByAnyVirtualPackage(String authority, int userId) {
            try {
                if (authority == null) return false;
                // Fast path for virtualized Google packages.
                String[] pkgs = new String[]{"com.google.android.gms", "com.google.android.gsf", "com.android.vending"};
                for (String pkg : pkgs) {
                    if (BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) {
                        if (authority.equals(pkg) || authority.startsWith(pkg + ".")) return true;
                        android.content.pm.PackageInfo pi = BlackBoxCore.getBPackageManager().getPackageInfo(pkg,
                                android.content.pm.PackageManager.GET_PROVIDERS | android.content.pm.PackageManager.GET_META_DATA, userId);
                        if (pi != null && pi.providers != null) {
                            for (ProviderInfo p : pi.providers) {
                                if (p == null || p.authority == null) continue;
                                for (String part : p.authority.split(";")) {
                                    if (authority.equals(part)) return true;
                                }
                            }
                        }
                        if ("com.google.android.gms".equals(pkg) && authority.startsWith("com.google.android.gms")) return true;
                        if ("com.google.android.gsf".equals(pkg) && authority.startsWith("com.google.android.gsf")) return true;
                        if ("com.android.vending".equals(pkg) && authority.startsWith("com.android.vending")) return true;
                    }
                }
                // Generic: any virtual installed package declaring this authority.
                java.util.List<android.content.pm.PackageInfo> installed =
                        BlackBoxCore.getBPackageManager().getInstalledPackages(
                                android.content.pm.PackageManager.GET_PROVIDERS | android.content.pm.PackageManager.GET_META_DATA, userId);
                if (installed != null) {
                    for (android.content.pm.PackageInfo pi : installed) {
                        if (pi == null || pi.providers == null) continue;
                        for (ProviderInfo p : pi.providers) {
                            if (p == null || p.authority == null) continue;
                            for (String part : p.authority.split(";")) {
                                if (authority.equals(part)) return true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return false;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String authority = (String) args[0];
            int flags = (int) args[1];
            int userId = BActivityThread.getUserId();
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().resolveContentProvider(authority, flags, userId);
            if (providerInfo == null) {
                // Never leak virtual-package authorities to host PM resolution.
                if (isAuthorityOwnedByAnyVirtualPackage(authority, userId)) {
                    return null;
                }
                return method.invoke(who, args);
            }
            return providerInfo;
        }
    }

    @ProxyMethod("canRequestPackageInstalls")
    public static class CanRequestPackageInstalls extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    private static String[] ensureContainsPackage(String[] packages, String pkg) {
        if (pkg == null) return packages;
        if (packages == null || packages.length == 0) return new String[]{pkg};
        for (String p : packages) {
            if (pkg.equals(p)) return packages;
        }
        String[] out = new String[packages.length + 1];
        out[0] = pkg;
        System.arraycopy(packages, 0, out, 1, packages.length);
        return out;
    }

    private static boolean isSharedVirtualUid(int uid) {
        if (uid == 10001 || BUserHandle.getAppId(uid) == 10001) return true;
        int hostUid = BlackBoxCore.getHostUid();
        if (hostUid > 0 && uid == hostUid) return true;
        int myUid = android.os.Process.myUid();
        if (myUid > 0 && uid == myUid) return true;
        int bUid = BActivityThread.getBUid();
        if (bUid > 0 && uid == bUid) return true;
        int bAppId = BActivityThread.getBAppId();
        return bAppId > 0 && (uid == bAppId || BUserHandle.getAppId(uid) == bAppId);
    }

    /**
     * All virtual packages installed for the current user, with {@code preferred} first.
     * Every sandboxed process runs under the same real host Linux UID (and Google apps
     * share the virtual appId 10001), so a single-package answer makes Android's UID/
     * package consistency checks fail, e.g.:
     * "UID [10001] is not related to packageName [com.google.android.play.games]".
     * Expose the whole virtual set instead, which always contains GMS and Play Games.
     */
    private static String[] getAllVirtualPackagesForUser(String preferred) {
        int userId = BActivityThread.getUserId();
        String hostPkg = BlackBoxCore.getHostPkg();
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
        if (preferred != null && !preferred.equals(hostPkg)) {
            merged.add(preferred);
        }
        // Keep the virtual Google stack present even if the package list is filtered.
        for (String pkg : new String[]{GmsCore.GMS_PKG, GmsCore.GSF_PKG, GmsCore.VENDING_PKG}) {
            try {
                if (BlackBoxCore.get().isInstalled(pkg, userId)) {
                    merged.add(pkg);
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            java.util.List<PackageInfo> all =
                    BlackBoxCore.getBPackageManager().getInstalledPackages(0, userId);
            if (all != null) {
                for (PackageInfo pi : all) {
                    if (pi == null || pi.packageName == null) continue;
                    if (pi.packageName.equals(hostPkg)) continue;
                    merged.add(pi.packageName);
                }
            }
        } catch (Throwable ignored) {
        }
        return merged.toArray(new String[0]);
    }

    /**
     * Resolve the virtual package owning the current Binder call. Outside a Binder
     * transaction {@link android.os.Binder#getCallingPid()} returns this process' pid,
     * which maps to the current virtual package (sub-processes such as ":ui" keep the
     * same package name).
     */
    private static String resolvePackageByCallingPid() {
        try {
            int callingPid = android.os.Binder.getCallingPid();
            if (callingPid == android.os.Process.myPid()) {
                return getSafeCurrentVirtualPackage();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String[] getVirtualPackagesForUidInternal(int uid) {
        int userId = BActivityThread.getUserId();
        String currentPkg = BActivityThread.getAppPackageName();
        String hostPkg = BlackBoxCore.getHostPkg();
        boolean virtualProcess = isVirtualProcess();
        boolean isCurrentProcessUid = uid == BlackBoxCore.getHostUid()
                || uid == android.os.Process.myUid()
                || (BActivityThread.getBUid() > 0 && uid == BActivityThread.getBUid())
                || (BActivityThread.getBAppId() > 0 && uid == BActivityThread.getBAppId());

        // 0) Shared sandbox UID (real host Linux UID / virtual appId such as 10001).
        // All virtual processes run under it, so return ALL installed virtual packages
        // (current package first) instead of collapsing to GMS. This keeps both
        // com.google.android.gms and com.google.android.play.games visible to the
        // UID/package consistency checks.
        if (virtualProcess && isSharedVirtualUid(uid)) {
            String preferred = getSafeCurrentVirtualPackage();
            if (preferred == null && currentPkg != null && !currentPkg.equals(hostPkg)) {
                preferred = currentPkg;
            }
            String[] all = getAllVirtualPackagesForUser(preferred);
            if (all.length > 0) {
                return all;
            }
        }

        // 1) Direct virtual UID mapping.
        String[] mapped = null;
        try {
            mapped = BlackBoxCore.getBPackageManager().getPackagesForUid(uid);
        } catch (Throwable ignored) {
        }
        mapped = filterHostPackage(mapped);
        if (mapped != null && mapped.length > 0) {
            if (isCurrentProcessUid && currentPkg != null && !currentPkg.equals(hostPkg)) {
                mapped = ensureContainsPackage(mapped, currentPkg);
            }
            return mapped;
        }

        // 2) Resolve by known virtual package UIDs (fixes GMS broker check: UID -> com.google.android.gms).
        String byVirtualUid = resolveVirtualPackageForUid(uid);
        if (byVirtualUid != null) {
            return new String[]{byVirtualUid};
        }

        // 3) Scan virtual packages for an exact appId/uid match (covers virtual UID like 10001).
        try {
            java.util.List<PackageInfo> allPkgs =
                    BlackBoxCore.getBPackageManager().getInstalledPackages(0, userId);
            if (allPkgs != null) {
                for (PackageInfo pi : allPkgs) {
                    if (pi == null || pi.applicationInfo == null || pi.packageName == null) continue;
                    if (pi.packageName.equals(hostPkg)) continue;
                    int pkgUid = pi.applicationInfo.uid;
                    if (pkgUid == uid) {
                        return new String[]{pi.packageName};
                    }
                }
                // Also try matching against appId-style uid values.
                for (PackageInfo pi : allPkgs) {
                    if (pi == null || pi.applicationInfo == null || pi.packageName == null) continue;
                    if (pi.packageName.equals(hostPkg)) continue;
                    int pkgUid = pi.applicationInfo.uid;
                    if (BUserHandle.getAppId(pkgUid) == uid
                            || BUserHandle.getAppId(pkgUid) == BUserHandle.getAppId(uid)) {
                        return new String[]{pi.packageName};
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 4) Inside a virtual process, never return the host package for unknown UIDs.
        // This is critical for microG GmsClient/IGmsServiceBroker UID validation.
        if (virtualProcess) {
            String current = getSafeCurrentVirtualPackage();
            if (current != null) return new String[]{current};
            if (currentPkg != null && !currentPkg.equals(hostPkg)) return new String[]{currentPkg};
            return new String[0];
        }

        return null;
    }

    @ProxyMethod("getPackagesForUid")
    public static class GetPackagesForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int uid = (Integer) args[0];
            boolean virtualProcess = isVirtualProcess();
            String currentPkg = getSafeCurrentVirtualPackage();
            String currentGooglePkg = getCurrentGooglePackage();

            // Do NOT collapse the shared sandbox UID (real host Linux UID / virtual
            // appId 10001) to a single Google package. That made Android report
            // "UID [10001] is not related to packageName [com.google.android.play.games]".
            // Return every installed virtual package for shared UIDs instead, so the
            // array contains both GMS and Google Play Games.
            if (virtualProcess && isSharedVirtualUid(uid)) {
                String[] all = getAllVirtualPackagesForUser(
                        currentPkg != null ? currentPkg : currentGooglePkg);
                if (all.length > 0) {
                    Slog.d(TAG, args[0] + " , " + BActivityThread.getAppProcessName()
                            + " GetPackagesForUid(shared): " + Arrays.toString(all));
                    return all;
                }
            }

            String[] packagesForUid = getVirtualPackagesForUidInternal(uid);
            if (packagesForUid != null && packagesForUid.length > 0) {
                // Absolute safety: never expose host package to a virtual process.
                if (virtualProcess) {
                    packagesForUid = filterHostPackage(packagesForUid);
                    if (packagesForUid == null || packagesForUid.length == 0) {
                        if (currentGooglePkg != null) {
                            packagesForUid = new String[]{currentGooglePkg};
                        } else {
                            packagesForUid = currentPkg != null ? new String[]{currentPkg} : new String[0];
                        }
                    }
                }
                Slog.d(TAG, args[0] + " , " + BActivityThread.getAppProcessName() + " GetPackagesForUid: " + Arrays.toString(packagesForUid));
                return packagesForUid;
            }

            // Inside virtual process, never ask host if unresolved (host leaks launcher package).
            if (virtualProcess) {
                if (currentGooglePkg != null) {
                    return new String[]{currentGooglePkg};
                }
                if (currentPkg != null) {
                    return new String[]{currentPkg};
                }
                return new String[0];
            }

            Object result = method.invoke(who, args);
            if (result instanceof String[]) {
                String[] filtered = filterHostPackage((String[]) result);
                if (filtered != null) return filtered;
                return new String[0];
            }
            return result;
        }
    }

    @ProxyMethod("getNameForUid")
    public static class GetNameForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int uid = (Integer) args[0];
            boolean virtualProcess = isVirtualProcess();
            String currentPkg = getSafeCurrentVirtualPackage();
            String currentGooglePkg = getCurrentGooglePackage();

            // Prefer the package owning the calling pid. Several virtual apps share the
            // same sandbox UID, so returning the caller's own package is what keeps
            // getNameForUid() consistent with getPackagesForUid().
            if (virtualProcess) {
                if (isSharedVirtualUid(uid)) {
                    String byPid = resolvePackageByCallingPid();
                    if (byPid != null) {
                        return byPid;
                    }
                    String[] all = getAllVirtualPackagesForUser(
                            currentPkg != null ? currentPkg : currentGooglePkg);
                    if (all.length > 0) {
                        return all[0];
                    }
                }
                String googlePkg = getGooglePackageForUid(uid, BActivityThread.getUserId());
                if (googlePkg != null) {
                    return googlePkg;
                }
            }

            String[] pkgs = getVirtualPackagesForUidInternal(uid);
            if (pkgs != null && pkgs.length > 0) {
                String realCurrent = BActivityThread.getAppPackageName();
                if (realCurrent != null) {
                    for (String p : pkgs) {
                        if (realCurrent.equals(p)) return p;
                    }
                }
                if (currentPkg != null) {
                    for (String p : pkgs) {
                        if (currentPkg.equals(p)) return p;
                    }
                }
                for (String p : pkgs) {
                    if (isGooglePkg(p)) return p;
                }
                // Never return host package name to virtual process.
                for (String p : pkgs) {
                    if (p != null && !p.equals(BlackBoxCore.getHostPkg())) return p;
                }
                return currentGooglePkg != null ? currentGooglePkg : currentPkg;
            }

            // Inside virtual process, never leak host name.
            if (virtualProcess) {
                if (currentGooglePkg != null) return currentGooglePkg;
                return currentPkg;
            }

            Object result = method.invoke(who, args);
            if (result instanceof String) {
                String name = (String) result;
                if (name != null && name.equals(BlackBoxCore.getHostPkg())) {
                    return null;
                }
                return name;
            }
            return result;
        }
    }

    @ProxyMethod("getInstallerPackageName")
    public static class GetInstallerPackageName extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // fake google play
            return "com.android.vending";
        }
    }

    @ProxyMethod("getSharedLibraries")
    public static class GetSharedLibraries extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // todo
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getComponentEnabledSetting")
    public static class getComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
    }
}
