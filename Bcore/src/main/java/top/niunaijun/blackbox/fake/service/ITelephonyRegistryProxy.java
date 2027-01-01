package top.niunaijun.blackbox.fake.service;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import black.com.android.internal.telephony.BRITelephonyRegistryStub;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.MethodParameterUtils;

/**
 * Created by Milk on 2021/5/17.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public class ITelephonyRegistryProxy extends BinderInvocationStub {
    public ITelephonyRegistryProxy() {
        super(BRServiceManager.get().getService("telephony.registry"));
    }

    @Override
    protected Object getWho() {
        return BRITelephonyRegistryStub.get().asInterface(BRServiceManager.get().getService("telephony.registry"));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("telephony.registry");
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("listen")
    public static class listen extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                // Some ROMs still reject listener registration for virtualized callers.
                return 0;
            }
        }
    }

    @ProxyMethod("listenForSubscriber")
    public static class listenForSubscriber extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                return 0;
            }
        }
    }

    @ProxyMethod("listenWithEventList")
    public static class listenWithEventList extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                return 0;
            }
        }
    }

    @ProxyMethod("addOnSubscriptionsChangedListener")
    public static class addOnSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                return 0;
            }
        }
    }

    @ProxyMethod("removeOnSubscriptionsChangedListener")
    public static class removeOnSubscriptionsChangedListener extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                return 0;
            }
        }
    }

    @ProxyMethod("notifySubscriptionInfoChanged")
    public static class notifySubscriptionInfoChanged extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                return 0;
            }
        }
    }
}
