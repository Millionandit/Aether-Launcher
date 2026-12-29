package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.util.Log;

import java.lang.reflect.Field;

import black.android.app.BRActivity;
import black.android.app.BRActivityThread;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.IInjectHook;
import top.niunaijun.blackbox.fake.service.HCallbackProxy;
import top.niunaijun.blackbox.fake.service.IActivityClientProxy;
import top.niunaijun.blackbox.utils.HackAppUtils;
import top.niunaijun.blackbox.utils.compat.ActivityCompat;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

public final class AppInstrumentation extends BaseInstrumentationDelegate implements IInjectHook {

    private static final String TAG = AppInstrumentation.class.getSimpleName();

    private static AppInstrumentation sAppInstrumentation;

    public static AppInstrumentation get() {
        if (sAppInstrumentation == null) {
            synchronized (AppInstrumentation.class) {
                if (sAppInstrumentation == null) {
                    sAppInstrumentation = new AppInstrumentation();
                }
            }
        }
        return sAppInstrumentation;
    }

    public AppInstrumentation() {
    }

    @Override
    public void injectHook() {
        try {
            Instrumentation mInstrumentation = getCurrInstrumentation();
            if (mInstrumentation == this || checkInstrumentation(mInstrumentation))
                return;
            mBaseInstrumentation = (Instrumentation) mInstrumentation;
            BRActivityThread.get(BlackBoxCore.mainThread())._set_mInstrumentation(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Instrumentation getCurrInstrumentation() {
        Object currentActivityThread = BlackBoxCore.mainThread();
        return BRActivityThread.get(currentActivityThread).mInstrumentation();
    }

    @Override
    public boolean isBadEnv() {
        return !checkInstrumentation(getCurrInstrumentation());
    }

    private boolean checkInstrumentation(Instrumentation instrumentation) {
        if (instrumentation == null) {
            // During handleBindApplication() on some OEM builds (EMUI/Android 12) the
            // ActivityThread.mInstrumentation field is not published yet while Dagger/Hilt
            // Application.onCreate() initializes system services. Reporting "bad env" here
            // makes checkEnv() re-inject mid-startup and NPEs inside the app's onCreate().
            // Treat it as already-injected so startup is never disrupted.
            return true;
        }
        if (instrumentation instanceof AppInstrumentation) {
            return true;
        }
        Class<?> clazz = instrumentation.getClass();
        if (Instrumentation.class.equals(clazz)) {
            return false;
        }
        do {
            assert clazz != null;
            Field[] fields = clazz.getDeclaredFields();
            for (Field field : fields) {
                if (Instrumentation.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    try {
                        Object obj = field.get(instrumentation);
                        if ((obj instanceof AppInstrumentation)) {
                            return true;
                        }
                    } catch (Exception e) {
                        return false;
                    }
                }
            }
            clazz = clazz.getSuperclass();
        } while (!Instrumentation.class.equals(clazz));
        return false;
    }

    private void checkHCallback() {
        HookManager.get().checkEnv(HCallbackProxy.class);
    }

    private void checkActivity(Activity activity) {
        Log.d(TAG, "callActivityOnCreate: " + activity.getClass().getName());
        HackAppUtils.enableQQLogOutput(activity.getPackageName(), activity.getClassLoader());
        checkHCallback();
        HookManager.get().checkEnv(IActivityClientProxy.class);
        ActivityInfo info = BRActivity.get(activity).mActivityInfo();
        ContextCompat.fixApplicationContext(activity);
        ContextCompat.ensureNonNullSystemServices();
        ActivityCompat.fix(activity);
        if (info != null) {
            if (info.theme != 0) {
                try {
                    activity.getTheme().applyStyle(info.theme, true);
                } catch (Throwable ignored) {
                }
            }
            ActivityManagerCompat.setActivityOrientation(activity, info.screenOrientation);
        }
    }

    @Override
    public Application newApplication(ClassLoader cl, String className, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ContextCompat.fixApplicationContext(context);
        ContextCompat.ensureNonNullSystemServices();
        try {
            BActivityThread.currentActivityThread().loadXposed(context);
        } catch (Throwable t) {
            Log.w(TAG, "loadXposed failed: " + t);
        }
        return super.newApplication(cl, className, context);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
        checkActivity(activity);
        super.callActivityOnCreate(activity, icicle, persistentState);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        checkActivity(activity);
                try {
            if (activity != null && activity.getAssets() != null) {
                java.io.File appDir = top.niunaijun.blackbox.core.env.BEnvironment.getAppDir(activity.getPackageName());
                if (appDir != null && appDir.isDirectory()) {
                    java.lang.reflect.Method addAssetPath = android.content.res.AssetManager.class.getDeclaredMethod("addAssetPath", String.class);
                    addAssetPath.setAccessible(true);
                    java.io.File[] files = appDir.listFiles();
                    if (files != null) {
                        for (java.io.File f : files) {
                            if (f.isFile() && f.getName().endsWith(".apk") && !f.getName().equals("base.apk")) {
                                addAssetPath.invoke(activity.getAssets(), f.getAbsolutePath());
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        super.callActivityOnCreate(activity, icicle);
    }

    @Override
    public void callApplicationOnCreate(Application app) {
        try {
            ContextCompat.fixApplicationContext(app);
            ContextCompat.ensureNonNullSystemServices();
        } catch (Throwable ignored) {
        }
        try {
            checkHCallback();
        } catch (Throwable ignored) {
        }
        super.callApplicationOnCreate(app);
    }

    public Activity newActivity(ClassLoader cl, String className, Intent intent) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            return super.newActivity(cl, className, intent);
        } catch (ClassNotFoundException e) {
            return mBaseInstrumentation.newActivity(cl, className, intent);
        }
    }
}
