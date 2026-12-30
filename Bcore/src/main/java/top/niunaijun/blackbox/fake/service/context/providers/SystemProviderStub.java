package top.niunaijun.blackbox.fake.service.context.providers;

import android.os.IInterface;

import java.lang.reflect.Method;

import black.android.content.BRAttributionSource;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

/**
 * Created by Milk on 4/8/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class SystemProviderStub extends ClassInvocationStub implements BContentProvider {
    private IInterface mBase;

    @Override
    public IInterface wrapper(IInterface contentProviderProxy, String appPkg) {
        mBase = contentProviderProxy;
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
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) {
            return method.invoke(mBase, args);
        }
        if (args != null && args.length > 0) {
            final String hostPkg = BlackBoxCore.getHostPkg();
            final int hostUid = BlackBoxCore.getHostUid();
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg == null) continue;
                if (BRAttributionSource.getRealClass() != null
                        && arg.getClass().getName().equals(BRAttributionSource.getRealClass().getName())) {
                    ContextCompat.fixAttributionSourceState(arg, hostPkg, hostUid);
                } else if (i == 0 && arg instanceof String) {
                    args[0] = hostPkg;
                }
            }

        }
        try {
            Object result = method.invoke(mBase, args);
            result = ClassInvocationStub.normalizeSettingsCallResult(method.getName(), args, result);
            return ClassInvocationStub.coerceReturnValue(method, result);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }
}
