package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;
import android.view.inputmethod.EditorInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;

public class IInputMethodManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IInputMethodManagerProxy";

    public IInputMethodManagerProxy() {
        super(BRServiceManager.get().getService(Context.INPUT_METHOD_SERVICE));
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService(Context.INPUT_METHOD_SERVICE);
            if (binder == null) return null;
            Class<?> stubCls = Class.forName("com.android.internal.view.IInputMethodManager$Stub");
            Method asInterface = stubCls.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.INPUT_METHOD_SERVICE);
        // Also patch already-initialized InputMethodManager singleton mService if present
        try {
            Context ctx = BlackBoxCore.getContext();
            if (ctx != null) {
                Object imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && proxyInvocation instanceof IInterface) {
                    Field f = imm.getClass().getDeclaredField("mService");
                    f.setAccessible(true);
                    f.set(imm, proxyInvocation);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) {
            return super.invoke(proxy, method, args);
        }
        if (args != null) {
            final String hostPkg = BlackBoxCore.getHostPkg();
            final String vPkg = BActivityThread.getAppPackageName();
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg == null) continue;
                if (arg instanceof EditorInfo) {
                    EditorInfo ei = (EditorInfo) arg;
                    if (ei.packageName != null && !hostPkg.equals(ei.packageName)) {
                        ei.packageName = hostPkg;
                    }
                } else if (arg instanceof String && vPkg != null && vPkg.equals(arg)) {
                    args[i] = hostPkg;
                }
            }
        }
        return super.invoke(proxy, method, args);
    }
}