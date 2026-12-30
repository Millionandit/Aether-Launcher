package top.niunaijun.blackbox.fake.service.context.providers;

import android.content.AttributionSource;
import android.os.Binder;
import android.os.Build;
import android.os.IInterface;
import java.lang.reflect.Method;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

public class ContentProviderStub extends ClassInvocationStub implements BContentProvider {
    public static final String TAG = "ContentProviderStub";
    private IInterface mBase;
    private String mAppPkg;

    public IInterface wrapper(final IInterface contentProviderProxy, final String appPkg) {
        mBase = contentProviderProxy;
        mAppPkg = appPkg;
        injectHook();
        return (IInterface) getProxyInvocation();
    }

    @Override
    protected Object getWho() {
        return mBase;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
    }

    @Override
    protected void onBindMethod() {
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) {
            return method.invoke(mBase, args);
        }
        final String hostPkg = BlackBoxCore.getHostPkg();
        // mAppPkg is the provider's owner package: host/system providers are wrapped with
        // BlackBoxCore.getHostPkg(), virtual providers with the virtual app package name.
        final boolean hostProvider = mAppPkg == null || hostPkg.equals(mAppPkg) || "android".equals(mAppPkg);
        final String vPkg = hostProvider ? null : top.niunaijun.blackbox.app.BActivityThread.getAppPackageName();
        // Only spoof virtual identity when talking to a virtual provider. Host/system providers
        // enforce AttributionSource.uid == Binder.getCallingUid() (real host UID) in their own
        // process, where Bcore's native UID hook is absent; using a virtual UID there causes
        // "Calling uid: <host> doesn't match source uid: <virtual>" and breaks VM binder lookup.
        final boolean virtualProcess = !hostProvider && vPkg != null;
        // Process.myUid() (cached in BlackBoxCore) is the real Linux UID even inside guest
        // processes, where Binder.getCallingUid() is natively hooked to the virtual UID.
        final int realHostUid = BlackBoxCore.getHostUid();
        int buid = top.niunaijun.blackbox.app.BActivityThread.getBUid();
        final int virtualUid = buid > 0 ? buid : realHostUid;
        final int targetUid = virtualProcess ? virtualUid : realHostUid;
        final String callerPkg = virtualProcess ? vPkg : hostPkg;
        if (args != null && args.length > 0) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg == null) continue;
                if (Build.VERSION.SDK_INT >= 31 && arg instanceof AttributionSource) {
                    // Android 12+ enforces AttributionSource.uid == Binder.getCallingUid() when
                    // unparceling in the provider process. Virtual providers see the virtual UID
                    // (mirrored by NativeCore via work source); host/system providers must see the
                    // real host UID, never the virtual appId.
                    Object rewritten = arg;
                    try {
                        Object builder = arg.getClass().getMethod("asBuilder").invoke(arg);
                        Class<?> bCls = builder.getClass();
                        try { bCls.getMethod("setPackageName", String.class).invoke(builder, callerPkg); } catch (Throwable ignored) {}
                        try { bCls.getMethod("setUid", int.class).invoke(builder, targetUid); } catch (Throwable ignored) {}
                        rewritten = bCls.getMethod("build").invoke(builder);
                    } catch (Throwable ignored) {
                    }
                    try {
                        // Also normalize the whole attribution chain (next links).
                        ContextCompat.fixAttributionSourceState(rewritten, callerPkg, targetUid);
                    } catch (Throwable ignored) {
                    }
                    args[i] = rewritten;
                }
            }
            // IContentProvider.call carries the calling package separately from AttributionSource.
            if ("call".equals(method.getName()) && callerPkg != null) {
                if (args[0] instanceof String) {
                    args[0] = callerPkg;

                }
            }
        }
        // Propagate the virtual caller UID to virtual provider processes. Binder.getCallingUid()
        // otherwise only sees the shared host Linux UID and falls back to a stale
        // per-process callingBUid, which breaks provider identity checks.
        boolean workSourceChanged = false;
        long workSourceToken = 0;
        if (virtualProcess && Build.VERSION.SDK_INT >= 29) {
            try {
                workSourceToken = Binder.setCallingWorkSourceUid(virtualUid);
                workSourceChanged = true;
            } catch (Throwable ignored) {
            }
        }
        try {
            Object result = method.invoke(mBase, args);
            result = ClassInvocationStub.normalizeSettingsCallResult(method.getName(), args, result);
            return ClassInvocationStub.coerceReturnValue(method, result);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        } finally {
            if (workSourceChanged) {
                try { Binder.restoreCallingWorkSource(workSourceToken); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}