package top.niunaijun.blackbox.fake.service;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import black.android.app.BRActivityClient;
import black.android.app.BRActivityClientActivityClientControllerSingleton;
import black.android.util.BRSingleton;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.frameworks.BActivityManager;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.compat.TaskDescriptionCompat;

/**
 * Created by BlackBox on 2022/2/22.
 */
public class IActivityClientProxy extends ClassInvocationStub {
    public static final String TAG = "IActivityClientProxy";
    private final Object who;

    public IActivityClientProxy(Object who) {
        this.who = who;
    }

    @Override
    protected Object getWho() {
        if (who != null) {
            return who;
        }
        Object instance = BRActivityClient.get().getInstance();
        Object singleton = BRActivityClient.get(instance).INTERFACE_SINGLETON();
        Object base = BRSingleton.get(singleton).get();
        if (base == null) {
            base = BRActivityClient.get().getActivityClientController();
        }
        return base;
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        try {
            Object instance = BRActivityClient.get().getInstance();
            Object singleton = BRActivityClient.get(instance).INTERFACE_SINGLETON();
            try {
                BRSingleton.get(singleton)._set_mInstance(proxyInvocation);
            } catch (Throwable ignored) {
            }
            try {
                BRActivityClientActivityClientControllerSingleton.get(singleton)._set_mKnownInstance(proxyInvocation);
            } catch (Throwable ignored) {
            }
            try {
                Field f = singleton.getClass().getDeclaredField("mKnownInstance");
                f.setAccessible(true);
                f.set(singleton, proxyInvocation);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object getProxyInvocation() {
        return super.getProxyInvocation();
    }

    @Override
    public void onlyProxy(boolean o) {
        super.onlyProxy(o);
    }

    private static IBinder tokenOf(Object[] args) {
        if (args != null && args.length > 0 && args[0] instanceof IBinder) {
            return (IBinder) args[0];
        }
        return null;
    }

    @ProxyMethod("getCallingPackage")
    public static class GetCallingPackage extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = tokenOf(args);
            try {
                String pkg = BActivityManager.get().getCallingPackage(token, BActivityThread.getUserId());
                if (pkg != null && !pkg.isEmpty() && !pkg.equals(BlackBoxCore.getHostPkg())) {
                    return pkg;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object r = method.invoke(who, args);
                if (r != null && !r.toString().equals(BlackBoxCore.getHostPkg())) {
                    return r;
                }
            } catch (Throwable ignored) {
            }
            return BlackBoxCore.getHostPkg();
        }
    }

    @ProxyMethod("getLaunchedFromPackage")
    public static class GetLaunchedFromPackage extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = tokenOf(args);
            try {
                String pkg = BActivityManager.get().getLaunchedFromPackage(token, BActivityThread.getUserId());
                if (pkg != null && !pkg.isEmpty() && !pkg.equals(BlackBoxCore.getHostPkg())) {
                    return pkg;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object r = method.invoke(who, args);
                if (r != null && !r.toString().equals(BlackBoxCore.getHostPkg())) {
                    return r;
                }
            } catch (Throwable ignored) {
            }
            return BlackBoxCore.getHostPkg();
        }
    }

    @ProxyMethod("getCallingActivity")
    public static class GetCallingActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = tokenOf(args);
            try {
                ComponentName cn = BActivityManager.get().getCallingActivity(token, BActivityThread.getUserId());
                if (cn != null && !BlackBoxCore.getHostPkg().equals(cn.getPackageName())) {
                    return cn;
                }
            } catch (Throwable ignored) {
            }
            try {
                return method.invoke(who, args);
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    @ProxyMethod("getLaunchedFromUid")
    public static class GetLaunchedFromUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = tokenOf(args);
            try {
                int uid = BActivityManager.get().getLaunchedFromUid(token, BActivityThread.getUserId());
                if (uid > 0 && uid != BlackBoxCore.getHostUid()) {
                    return uid;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object r = method.invoke(who, args);
                if (r instanceof Integer) {
                    int uid = (Integer) r;
                    if (uid > 0 && uid != BlackBoxCore.getHostUid()) return uid;
                }
            } catch (Throwable ignored) {
            }
            // Keep UserHandle.getUserId(uid) valid (virtual user id) when only host fallback exists.
            return top.niunaijun.blackbox.core.system.user.BUserHandle.getUid(BActivityThread.getUserId(), 10000);
        }
    }

    @ProxyMethod("finishActivity")
    public static class FinishActivity extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IBinder token = tokenOf(args);
            try {
                BActivityManager.get().onFinishActivity(token);
            } catch (Throwable ignored) {
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityResumed")
    public static class ActivityResumed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                BActivityManager.get().onActivityResumed(tokenOf(args));
            } catch (Throwable ignored) {
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("activityDestroyed")
    public static class ActivityDestroyed extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                BActivityManager.get().onActivityDestroyed(tokenOf(args));
            } catch (Throwable ignored) {
            }
            return method.invoke(who, args);
        }
    }

    // for >= Android 12
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                if (args != null && args.length > 1 && args[1] instanceof ActivityManager.TaskDescription) {
                    args[1] = TaskDescriptionCompat.fix((ActivityManager.TaskDescription) args[1]);
                }
            } catch (Throwable ignored) {
            }
            return method.invoke(who, args);
        }
    }
}
