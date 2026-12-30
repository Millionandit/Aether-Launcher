package top.niunaijun.blackbox.utils.compat;

import android.accounts.AccountManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.os.IBinder;
import android.os.Process;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import black.android.app.BRContextImpl;
import black.android.app.BRContextImplKitkat;
import black.android.app.BRLoadedApk;
import black.android.content.AttributionSourceStateContext;
import black.android.content.BRAttributionSource;
import black.android.content.BRAttributionSourceState;
import black.android.content.BRContentResolver;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Created by Milk on 3/31/21.
 */
public class ContextCompat {
    public static final String TAG = "ContextCompat";

    private static final Object sLock = new Object();
    private static volatile boolean sFetchersWrapped = false;
    private static final Set<Object> sWrappedFetchers =
            Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
    private static final Map<Object, Map<String, Object>> sFallbackServices =
            Collections.synchronizedMap(new WeakHashMap<Object, Map<String, Object>>());
    private static Class<?> sServiceFetcherClass;

    public static void fixAttributionSourceState(Object obj, int uid) {
        fixAttributionSourceState(obj, BlackBoxCore.getHostPkg(), uid);
    }

    public static void fixAttributionSourceState(Object obj, String packageName, int uid) {
        int depth = 0;
        while (obj != null && depth++ < 16) {
            try {
                Object mAttributionSourceState = BRAttributionSource.get(obj).mAttributionSourceState();
                if (mAttributionSourceState != null) {
                    AttributionSourceStateContext ctx = BRAttributionSourceState.get(mAttributionSourceState);
                    ctx._set_packageName(packageName);
                    ctx._set_uid(uid);
                }
                obj = BRAttributionSource.get(obj).getNext();
            } catch (Throwable t) {
                break;
            }
        }
    }

    public static void fix(Context context) {
        if (context == null) return;
        try {
            Context base = unwrap(context);
            if (base == null) return;
            String virtualPkg = resolveVirtualPackage(base);
            if (virtualPkg != null) {
                applyVirtualContextFix(base, virtualPkg);
            } else {
                BRContextImpl.get(base)._set_mPackageManager(null);
                try {
                    base.getPackageManager();
                } catch (Throwable ignored) {
                }
                BRContextImpl.get(base)._set_mBasePackageName(BlackBoxCore.getHostPkg());
                BRContextImplKitkat.get(base)._set_mOpPackageName(BlackBoxCore.getHostPkg());
                try {
                    if (base.getContentResolver() != null) {
                        BRContentResolver.get(base.getContentResolver())._set_mPackageName(BlackBoxCore.getHostPkg());
                    }
                } catch (Throwable ignored) {
                }
                if (BuildCompat.isS()) {
                    fixAttributionSourceState(BRContextImpl.get(base).getAttributionSource(),
                            BlackBoxCore.getHostPkg(), Process.myUid());
                }
            }
            ensureNonNullSystemServices();
        } catch (Throwable t) {
            Slog.w(TAG, "fix failed: " + t);
        }
    }

    /**
     * Fix a virtual application/activity/service context without clobbering its package
     * identity with the host launcher package. Keeps LoadedApk package name, op package name
     * and AttributionSource package name consistent with the virtual package while using the
     * real Linux UID for binder/appops compatibility.
     */
    public static void fixApplicationContext(Context context) {
        if (context == null) return;
        try {
            Context base = unwrap(context);
            if (base == null) return;
            String virtualPkg = resolveVirtualPackage(base);
            if (virtualPkg == null) {
                String appPkg = BActivityThread.getAppPackageName();
                if (appPkg != null && isVirtualPackage(appPkg)) {
                    virtualPkg = appPkg;
                }
            }
            if (virtualPkg != null) {
                applyVirtualContextFix(base, virtualPkg);
            } else {
                fix(context);
                return;
            }
            ensureNonNullSystemServices();
        } catch (Throwable t) {
            Slog.w(TAG, "fixApplicationContext failed: " + t);
        }
    }

    private static Context unwrap(Context context) {
        int deep = 0;
        while (context instanceof ContextWrapper) {
            Context next = ((ContextWrapper) context).getBaseContext();
            if (next == null || next == context) return null;
            context = next;
            if (++deep >= 16) return null;
        }
        return context;
    }

    private static boolean isVirtualPackage(String pkg) {
        if (pkg == null || pkg.equals(BlackBoxCore.getHostPkg()) || pkg.equals("android")) return false;
        try {
            return BlackBoxCore.get().isInstalled(pkg, BActivityThread.getUserId())
                    || BlackBoxCore.get().isInstalled(pkg, 0);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String resolveVirtualPackage(Context base) {
        try {
            Object loadedApk = BRContextImpl.get(base).mPackageInfo();
            if (loadedApk != null) {
                ApplicationInfo ai = BRLoadedApk.get(loadedApk).mApplicationInfo();
                if (ai != null && isVirtualPackage(ai.packageName)) {
                    return ai.packageName;
                }
                try {
                    Object pkgName = Reflector.on(loadedApk.getClass()).field("mPackageName").get(loadedApk);
                    if (pkgName instanceof String && isVirtualPackage((String) pkgName)) {
                        return (String) pkgName;
                    }
                } catch (Throwable ignored) {
                }
            }
            String basePkg = BRContextImpl.get(base).mBasePackageName();
            if (isVirtualPackage(basePkg)) return basePkg;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void applyVirtualContextFix(Context base, String virtualPkg) {
        try {
            BRContextImpl.get(base)._set_mPackageManager(null);
            try {
                base.getPackageManager();
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
        try {
            BRContextImpl.get(base)._set_mBasePackageName(virtualPkg);
        } catch (Throwable ignored) {
        }
        try {
            BRContextImplKitkat.get(base)._set_mOpPackageName(virtualPkg);
        } catch (Throwable ignored) {
        }

        ensureLoadedApkDataAndApp(base, virtualPkg);

        try {
            if (base.getContentResolver() != null) {
                BRContentResolver.get(base.getContentResolver())._set_mPackageName(virtualPkg);
            }
        } catch (Throwable ignored) {
        }
        try {
            fixAttributionSourceState(BRContextImpl.get(base).getAttributionSource(), virtualPkg, Process.myUid());
        } catch (Throwable ignored) {
        }
        // Make sure AccountManager caches don't return stale empty account arrays.
        disableAccountManagerCaches(base);
    }

    private static void ensureLoadedApkDataAndApp(Context base, String virtualPkg) {
        try {
            Object loadedApk = BRContextImpl.get(base).mPackageInfo();
            if (loadedApk == null) return;
            ApplicationInfo ai = BRLoadedApk.get(loadedApk).mApplicationInfo();
            if (ai != null) {
                try {
                    File dataDir = BEnvironment.getDataDir(virtualPkg, BActivityThread.getUserId());
                    if (dataDir != null) {
                        String path = dataDir.getAbsolutePath();
                        ai.dataDir = path;
                        ensureDir(path);
                        ensureDir(path + File.separator + "files");
                        ensureDir(path + File.separator + "cache");
                        ensureDir(path + File.separator + "code_cache");
                        ensureDir(path + File.separator + "shared_prefs");
                        setFieldQuietly(loadedApk, "mDataDir", path);
                        setFieldQuietly(loadedApk, "mDataDirFile", dataDir);
                        try {
                            Reflector.on(loadedApk.getClass()).field("mCredentialProtectedDataDirFile").set(loadedApk, dataDir);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (ai.packageName != null) {
                    try {
                        setFieldQuietly(loadedApk, "mPackageName", ai.packageName);
                    } catch (Throwable ignored) {
                    }
                }
            }
            try {
                if (BRLoadedApk.get(loadedApk).mApplication() == null) {
                    android.app.Application app = BActivityThread.getApplication();
                    if (app != null) {
                        BRLoadedApk.get(loadedApk)._set_mApplication(app);
                    }
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
        try {
            base.getFilesDir();
            base.getCacheDir();
            base.getDataDir();
        } catch (Throwable ignored) {
        }
    }

    private static void ensureDir(String path) {
        try {
            File f = new File(path);
            if (!f.exists()) f.mkdirs();
        } catch (Throwable ignored) {
        }
    }

    private static void setFieldQuietly(Object target, String name, Object value) {
        try {
            Reflector.on(target.getClass()).field(name).set(target, value);
        } catch (Throwable ignored) {
        }
    }

    public static void disableAccountManagerCaches(Context context) {
        try {
            Class<?> picClass = Class.forName("android.app.PropertyInvalidatedCache");
            try {
                Field f = picClass.getDeclaredField("sEnabled");
                f.setAccessible(true);
                f.setBoolean(null, false);
            } catch (Throwable ignored) {
            }
            try {
                Field cachesField = picClass.getDeclaredField("sCaches");
                cachesField.setAccessible(true);
                Object cachesObj = cachesField.get(null);
                if (cachesObj instanceof Map) {
                    Field disabledField = picClass.getDeclaredField("mDisabled");
                    disabledField.setAccessible(true);
                    synchronized (cachesObj) {
                        for (Object cache : new ArrayList<>(((Map<?, ?>) cachesObj).values())) {
                            if (cache != null) {
                                try {
                                    disabledField.setBoolean(cache, true);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            Context ctx = context != null ? context : BlackBoxCore.getContext();
            if (ctx != null) {
                AccountManager am = (AccountManager) ctx.getSystemService(Context.ACCOUNT_SERVICE);
                if (am != null) {
                    for (String fieldName : new String[]{"mAccountsForUserCache", "mUserDataCache"}) {
                        try {
                            Field f = am.getClass().getDeclaredField(fieldName);
                            f.setAccessible(true);
                            Object cache = f.get(am);
                            if (cache != null) {
                                Field disabled = picClass.getDeclaredField("mDisabled");
                                disabled.setAccessible(true);
                                disabled.setBoolean(cache, true);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Ensures getSystemService(String) / getSystemService(Class) in guest processes never
     * returns null or a wrong-typed object for known system services. Wraps
     * SystemServiceRegistry.SYSTEM_SERVICE_FETCHERS so delegate failures (missing host
     * binder, SecurityException, etc.) fall back to a constructible instance of the
     * expected service class.
     */
    public static void ensureNonNullSystemServices() {
        disableAccountManagerCaches(null);
        synchronized (sLock) {
            if (sFetchersWrapped) return;
            try {
                Class<?> ssrClass = Class.forName("android.app.SystemServiceRegistry");
                Class<?> fetcherIface = Class.forName("android.app.SystemServiceRegistry$ServiceFetcher");
                sServiceFetcherClass = fetcherIface;

                Map<String, Class<?>> expectedByName = new HashMap<>();
                for (String fieldName : new String[]{"SYSTEM_SERVICE_NAMES", "SYSTEM_SERVICE_CLASS_NAMES"}) {
                    try {
                        Field f = ssrClass.getDeclaredField(fieldName);
                        f.setAccessible(true);
                        Object val = f.get(null);
                        if (!(val instanceof Map)) continue;
                        for (Map.Entry<?, ?> entry : ((Map<?, ?>) val).entrySet()) {
                            Object k = entry.getKey();
                            Object v = entry.getValue();
                            if (k instanceof String && v instanceof Class) {
                                expectedByName.put((String) k, (Class<?>) v);
                            } else if (k instanceof Class && v instanceof String) {
                                expectedByName.put((String) v, (Class<?>) k);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }

                Field mapField = ssrClass.getDeclaredField("SYSTEM_SERVICE_FETCHERS");
                mapField.setAccessible(true);
                Object mapObj = mapField.get(null);
                if (!(mapObj instanceof Map)) return;
                Map<Object, Object> fetcherMap = (Map<Object, Object>) mapObj;

                for (Map.Entry<Object, Object> entry : new ArrayList<Map.Entry<Object, Object>>(fetcherMap.entrySet())) {
                    Object key = entry.getKey();
                    Object fetcher = entry.getValue();
                    if (!(key instanceof String) || fetcher == null) continue;
                    String name = (String) key;
                    if (isFetcherWrapper(fetcher)) continue;
                    Class<?> expected = expectedByName.get(name);
                    Object proxy = buildFetcherProxy(fetcherIface, fetcher, name, expected);
                    if (proxy != null) {
                        try {
                            fetcherMap.put(key, proxy);
                        } catch (Throwable ignored) {
                        }
                    }
                }

                // Also cover names that exist in SYSTEM_SERVICE_NAMES without a fetcher entry.
                for (Map.Entry<String, Class<?>> e : expectedByName.entrySet()) {
                    String name = e.getKey();
                    if (name == null || fetcherMap.get(name) != null) continue;
                    Object proxy = buildFetcherProxy(fetcherIface, null, name, e.getValue());
                    if (proxy != null) {
                        try {
                            fetcherMap.put(name, proxy);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                sFetchersWrapped = true;
            } catch (Throwable t) {
                Slog.w(TAG, "ensureNonNullSystemServices failed: " + t);
            }
        }
    }

    private static boolean isFetcherWrapper(Object fetcher) {
        try {
            return Proxy.isProxyClass(fetcher.getClass()) && sWrappedFetchers.contains(fetcher);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object buildFetcherProxy(Class<?> fetcherIface, final Object delegate,
                                            final String serviceName, final Class<?> expectedClass) {
        try {
            Object proxy = Proxy.newProxyInstance(fetcherIface.getClassLoader(),
                    new Class<?>[]{fetcherIface}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxyObj, Method method, Object[] args) throws Throwable {
                            String mName = method.getName();
                            if ("equals".equals(mName)) {
                                return proxyObj == (args != null && args.length > 0 ? args[0] : null);
                            }
                            if ("hashCode".equals(mName)) {
                                return System.identityHashCode(proxyObj);
                            }
                            if ("toString".equals(mName)) {
                                return "AetherServiceFetcher(" + serviceName + ")";
                            }
                            Object result = null;
                            if (delegate != null) {
                                try {
                                    result = method.invoke(delegate, args);
                                } catch (Throwable ignored) {
                                }
                            }
                            if (result != null && expectedClass != null && !expectedClass.isInstance(result)) {
                                result = null;
                            }
                            if (result == null) {
                                Object ctxImpl = args != null && args.length > 0 ? args[0] : null;
                                result = getOrCreateFallback(ctxImpl, serviceName, expectedClass);
                            }
                            return top.niunaijun.blackbox.fake.hook.ClassInvocationStub.coerceReturnValue(method, result);
                        }
                    });
            sWrappedFetchers.add(proxy);
            return proxy;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object getOrCreateFallback(Object ctxImpl, String serviceName, Class<?> expectedClass) {
        if (expectedClass == null || ctxImpl == null) return null;
        Map<String, Object> perContext = sFallbackServices.get(ctxImpl);
        if (perContext != null && perContext.containsKey(serviceName)) {
            return perContext.get(serviceName);
        }
        Object fallback = createFallbackService(serviceName, expectedClass, ctxImpl);
        if (fallback != null && expectedClass.isInstance(fallback)) {
            if (perContext == null) {
                perContext = new HashMap<>();
                sFallbackServices.put(ctxImpl, perContext);
            }
            perContext.put(serviceName, fallback);
            return fallback;
        }
        return null;
    }

    private static Object createFallbackService(String serviceName, Class<?> expectedClass, Object ctxImpl) {
        if (expectedClass == null || expectedClass.isInterface() || Modifier.isAbstract(expectedClass.getModifiers())) {
            return null;
        }
        Context ctx = null;
        if (ctxImpl instanceof Context) {
            ctx = (Context) ctxImpl;
            try {
                Context outer = (Context) ctxImpl.getClass().getMethod("getOuterContext").invoke(ctxImpl);
                if (outer != null) ctx = outer;
            } catch (Throwable ignored) {
            }
        }

        // 1. (Context) constructor
        if (ctx != null) {
            try {
                Constructor<?> c = expectedClass.getDeclaredConstructor(Context.class);
                c.setAccessible(true);
                Object obj = c.newInstance(ctx);
                if (expectedClass.isInstance(obj)) return obj;
            } catch (Throwable ignored) {
            }
            try {
                Constructor<?> c = expectedClass.getConstructor(Context.class);
                Object obj = c.newInstance(ctx);
                if (expectedClass.isInstance(obj)) return obj;
            } catch (Throwable ignored) {
            }
        }

        // 2. (Context, SomeInterface) constructor using ServiceManager binder
        if (ctx != null) {
            try {
                IBinder binder = BRServiceManager.get().getService(serviceName);
                if (binder != null) {
                    for (Constructor<?> c : expectedClass.getDeclaredConstructors()) {
                        Class<?>[] params = c.getParameterTypes();
                        if (params.length == 2 && params[0].isAssignableFrom(Context.class) && params[1].isInterface()) {
                            try {
                                c.setAccessible(true);
                                Object serviceStub = getStubAsInterface(params[1], binder);
                                if (serviceStub != null && params[1].isInstance(serviceStub)) {
                                    Object obj = c.newInstance(ctx, serviceStub);
                                    if (expectedClass.isInstance(obj)) return obj;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // 3. no-arg constructor
        try {
            Constructor<?> c = expectedClass.getDeclaredConstructor();
            c.setAccessible(true);
            Object obj = c.newInstance();
            if (expectedClass.isInstance(obj)) return obj;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object getStubAsInterface(Class<?> iface, IBinder binder) {
        try {
            ClassLoader cl = iface.getClassLoader();
            Class<?> stubClass = Class.forName(iface.getName() + "$Stub", false, cl);
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable t) {
            try {
                Method asInterface = iface.getMethod("asInterface", IBinder.class);
                return asInterface.invoke(null, binder);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

}
