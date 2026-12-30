package top.niunaijun.blackbox.fake.hook;

import android.text.TextUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import top.niunaijun.blackbox.utils.MethodParameterUtils;

/**
 * Created by Milk on 3/30/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public abstract class ClassInvocationStub implements InvocationHandler, IInjectHook {
    public static final String TAG = ClassInvocationStub.class.getSimpleName();

    private final Map<String, MethodHook> mMethodHookMap = new HashMap<>();
    private Object mBase;
    private Object mProxyInvocation;
    private boolean onlyProxy;

    protected abstract Object getWho();

    protected abstract void inject(Object baseInvocation, Object proxyInvocation);

    protected void onBindMethod() {

    }

    protected Object getProxyInvocation() {
        return mProxyInvocation;
    }

    protected Object getBase() {
        return mBase;
    }

    protected void onlyProxy(boolean o) {
        onlyProxy = o;
    }

    @Override
    public void injectHook() {
        mBase = getWho();
        mProxyInvocation = Proxy.newProxyInstance(mBase.getClass().getClassLoader(), MethodParameterUtils.getAllInterface(mBase.getClass()), this);
        if (!onlyProxy) {
            inject(mBase, mProxyInvocation);
        }

        onBindMethod();
        Class<?>[] declaredClasses = this.getClass().getDeclaredClasses();
        for (Class<?> declaredClass : declaredClasses) {
            initAnnotation(declaredClass);
        }
        ScanClass scanClass = this.getClass().getAnnotation(ScanClass.class);
        if (scanClass != null) {
            for (Class<?> aClass : scanClass.value()) {
                for (Class<?> declaredClass : aClass.getDeclaredClasses()) {
                    initAnnotation(declaredClass);
                }
            }
        }
    }

    protected void initAnnotation(Class<?> clazz) {
        ProxyMethod proxyMethod = clazz.getAnnotation(ProxyMethod.class);
        if (proxyMethod != null) {
            final String name = proxyMethod.value();
            if (!TextUtils.isEmpty(name)) {
                try {
                    addMethodHook(name, (MethodHook) clazz.newInstance());
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        }
        ProxyMethods proxyMethods = clazz.getAnnotation(ProxyMethods.class);
        if (proxyMethods != null) {
            String[] value = proxyMethods.value();
            for (String name : value) {
                try {
                    addMethodHook(name, (MethodHook) clazz.newInstance());
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        }
    }

    protected void addMethodHook(MethodHook methodHook) {
        mMethodHookMap.put(methodHook.getMethodName(), methodHook);
    }

    protected void addMethodHook(String name, MethodHook methodHook) {
        mMethodHookMap.put(name, methodHook);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        MethodHook methodHook = mMethodHookMap.get(method.getName());
        if (methodHook == null || !methodHook.isEnable()) {
            try {
                return coerceReturnValue(method, method.invoke(mBase, args));
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }

        Object result = methodHook.beforeHook(mBase, method, args);
        if (result != null) {
            return coerceReturnValue(method, result);
        }
        result = methodHook.hook(mBase, method, args);
        result = methodHook.afterHook(result);
        return coerceReturnValue(method, result);
    }

    /**
     * Settings.System / Settings.Secure / Settings.Global call() reads return a Bundle whose
     * values must be Strings ("1"/"0"), never Boolean. Normalize defensively in case a provider
     * or hook returned a Boolean for an integer setting (accelerometer_rotation, user_rotation,
     * haptic_feedback_enabled, sound_effects_enabled, adb_enabled, etc.).
     */
    public static Object normalizeSettingsCallResult(String methodName, Object[] args, Object result) {
        if (!(result instanceof android.os.Bundle) || args == null || args.length < 2) return result;
        String call = args[1] instanceof String ? (String) args[1] : null;
        if (call == null || !("GET_system".equals(call) || "GET_secure".equals(call) || "GET_global".equals(call))) {
            return result;
        }
        android.os.Bundle bundle = (android.os.Bundle) result;
        for (String key : bundle.keySet()) {
            Object value = bundle.get(key);
            if (value instanceof Boolean) {
                bundle.putString(key, ((Boolean) value) ? "1" : "0");
            }
        }
        return result;
    }

    /**
     * Normalize a hook result to the proxied method's declared return type before ART unboxes it.
     * Android framework interfaces vary between OEM/SDK builds (e.g. an int-returning method where
     * a hook supplies Boolean), and ART's generated Proxy throws
     * "ClassCastException: Couldn't convert result of type boolean to int" instead of coercing.
     * This is what crashed apps such as Among Us (com.innersloth.spacemafia) during Activity.onCreate.
     */
    public static Object coerceReturnValue(Method method, Object result) {
        if (method == null || result == null) return result;
        Class<?> returnType = method.getReturnType();
        if (returnType == void.class || returnType == Void.class) return null;
        if (returnType.isInstance(result)) return result;

        // Boolean <-> int is the exact crash case; keep Settings-style "1"/"0" semantics.
        if ((returnType == int.class || returnType == Integer.class) && result instanceof Boolean) {
            return ((Boolean) result) ? 1 : 0;
        }
        if ((returnType == boolean.class || returnType == Boolean.class) && result instanceof Number) {
            return ((Number) result).intValue() != 0;
        }
        if (result instanceof Number) {
            Number n = (Number) result;
            if (returnType == long.class || returnType == Long.class) return n.longValue();
            if (returnType == int.class || returnType == Integer.class) return n.intValue();
            if (returnType == short.class || returnType == Short.class) return n.shortValue();
            if (returnType == byte.class || returnType == Byte.class) return n.byteValue();
            if (returnType == double.class || returnType == Double.class) return n.doubleValue();
            if (returnType == float.class || returnType == Float.class) return n.floatValue();
            if (returnType == char.class || returnType == Character.class) return (char) n.intValue();
        }
        if ((returnType == int.class || returnType == Integer.class) && result instanceof CharSequence) {
            try {
                return Integer.parseInt(result.toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        if (returnType == boolean.class || returnType == Boolean.class) {
            if (result instanceof CharSequence) {
                String s = result.toString().trim();
                if ("1".equals(s) || "true".equalsIgnoreCase(s)) return Boolean.TRUE;
                if ("0".equals(s) || "false".equalsIgnoreCase(s)) return Boolean.FALSE;
            }
        }
        // Last line of defense: never let a primitive return type throw ClassCastException.
        if (returnType.isPrimitive()) {
            if (returnType == boolean.class) return Boolean.FALSE;
            if (returnType == char.class) return (char) 0;
            if (returnType == long.class) return 0L;
            if (returnType == float.class) return 0f;
            if (returnType == double.class) return 0d;
            if (returnType == short.class) return (short) 0;
            if (returnType == byte.class) return (byte) 0;
            return 0;
        }
        return result;
    }
}
