// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.chromix.core.ChromixPolicy;
import io.github.libxposed.api.XposedInterface;

/**
 * system_server-side allowance for DSH Go's background Activity starts.
 *
 * Android's BackgroundActivityStartController normally rejects an Activity start
 * when the caller is in the background. DSH Go is the caller in this workflow, so
 * we return an allow verdict for its package at that gate. MIUI's own permission
 * check is bypassed for the same package too. Only DSH Go is affected.
 */
public final class SystemServerBackgroundAllow {
    private static final String TAG = "ChromixBgAllow";
    private static final String DSH_GO = ChromixPolicy.DSH_GO;
    private static final List<XposedInterface.HookHandle> HANDLES = new ArrayList<>();
    private static volatile boolean installed;

    private SystemServerBackgroundAllow() { }

    public static boolean install(XposedInterface api, ClassLoader loader) {
        if (api == null || loader == null) return false;
        synchronized (SystemServerBackgroundAllow.class) {
            if (installed) return true;
            int count = 0;
            deoptimizeBalCaller(api, loader);
            try {
                count += installAosp(api, loader);
            } catch (Throwable failure) {
                Log.w(TAG, "AOSP background allow failed: " + failure.getClass().getSimpleName());
            }
            count += installMiui(api, loader, "com.android.server.wm.ActivityStarterImpl");
            count += installMiui(api, loader, "com.android.server.wm.ActivityStarterStub");
            if (count > 0) {
                installed = true;
                Log.i(TAG, "background allow hooks installed: " + count);
                return true;
            }
            Log.w(TAG, "no background allow hooks installed");
            return false;
        }
    }

    private static int installAosp(XposedInterface api, ClassLoader loader) {
        Class<?> controller;
        try {
            controller = Class.forName("com.android.server.wm.BackgroundActivityStartController", false, loader);
        } catch (Throwable failure) {
            Log.w(TAG, "BackgroundActivityStartController unavailable");
            return 0;
        }
        int count = 0;
        Method abort = methodWithParams(controller, "abortLaunch", 1);
        if (abort != null) {
            Class<?> stateType = abort.getParameterTypes()[0];
            Field calling = field(stateType, "mCallingPackage");
            Field realCalling = field(stateType, "mRealCallingPackage");
            VerdictFactory verdict = VerdictFactory.from(abort.getReturnType());
            if (verdict != null && (calling != null || realCalling != null)) {
                try {
                    abort.setAccessible(true);
                    deoptimize(api, abort);
                    HANDLES.add(api.hook(abort)
                            .setId("chromix_bg_abort")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                try {
                                    Object state = chain.getArg(0);
                                    if (isDshGoState(state, calling, realCalling)) {
                                        return verdict.create();
                                    }
                                } catch (Throwable failure) {
                                    Log.w(TAG, "abortLaunch hook failed: " + failure.getClass().getSimpleName());
                                }
                                return chain.proceed();
                            }));
                    count++;
                } catch (Throwable failure) {
                    Log.w(TAG, "abortLaunch hook unavailable: " + failure.getClass().getSimpleName());
                }
            }
        }
        // Also hook the larger, call-entry BAL method. It is less likely to be
        // inlined into ActivityStarter than the private abortLaunch helper.
        Method check = methodWithParams(controller, "checkBackgroundActivityStart", 11);
        VerdictFactory checkVerdict = check == null ? null : VerdictFactory.from(check.getReturnType());
        if (check != null && checkVerdict != null) {
            try {
                check.setAccessible(true);
                deoptimize(api, check);
                HANDLES.add(api.hook(check)
                        .setId("chromix_bg_check")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try {
                                if (DSH_GO.equals(chain.getArg(2))) {
                                    return checkVerdict.create();
                                }
                            } catch (Throwable failure) {
                                Log.w(TAG, "BAL check hook failed: " + failure.getClass().getSimpleName());
                            }
                            return chain.proceed();
                        }));
                count++;
            } catch (Throwable failure) {
                Log.w(TAG, "BAL check hook unavailable: " + failure.getClass().getSimpleName());
            }
        }
        return count;
    }

    /**
     * The background checks live below ActivityStarter.executeRequest. Deoptimize
     * that caller so its compiled body cannot keep an inlined copy of the checks
     * and bypass our callbacks.
     */
    private static void deoptimizeBalCaller(XposedInterface api, ClassLoader loader) {
        try {
            Class<?> starter = Class.forName("com.android.server.wm.ActivityStarter", false, loader);
            Class<?> request = Class.forName("com.android.server.wm.ActivityStarter$Request", false, loader);
            Method execute = starter.getDeclaredMethod("executeRequest", request);
            if (!api.deoptimize(execute)) {
                Log.i(TAG, "deoptimize returned false: ActivityStarter#executeRequest");
            }
        } catch (Throwable failure) {
            Log.w(TAG, "ActivityStarter deoptimize failed: " + failure.getClass().getSimpleName());
        }
    }

    private static int installMiui(XposedInterface api, ClassLoader loader, String className) {
        Class<?> type;
        try {
            type = Class.forName(className, false, loader);
        } catch (Throwable failure) {
            return 0;
        }
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (!"isAllowedStartActivity".equals(method.getName())) continue;
            int packageIndex = packageArgIndex(method);
            if (packageIndex < 0) continue;
            try {
                method.setAccessible(true);
                deoptimize(api, method);
                HANDLES.add(api.hook(method)
                        .setId("chromix_bg_" + type.getSimpleName() + "_" + method.getParameterCount())
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try {
                                if (DSH_GO.equals(chain.getArg(packageIndex))) {
                                    return Boolean.TRUE;
                                }
                            } catch (Throwable failure) {
                                Log.w(TAG, "MIUI start hook failed: " + failure.getClass().getSimpleName());
                            }
                            return chain.proceed();
                        }));
                count++;
            } catch (Throwable failure) {
                Log.w(TAG, "MIUI start hook unavailable: " + failure.getClass().getSimpleName());
            }
        }
        if (count > 0) {
            Log.i(TAG, "MIUI background hooks " + type.getSimpleName() + ": " + count);
        }
        return count;
    }

    private static int packageArgIndex(Method method) {
        Class<?>[] types = method.getParameterTypes();
        if (types.length == 3 && types[2] == String.class) return 2;
        if (types.length == 9 && types[3] == String.class) return 3;
        return -1;
    }

    private static boolean isDshGoState(Object state, Field calling, Field realCalling) {
        return state != null
                && (DSH_GO.equals(readString(calling, state)) || DSH_GO.equals(readString(realCalling, state)));
    }

    private static String readString(Field field, Object owner) {
        if (field == null || owner == null) return null;
        try {
            Object value = field.get(owner);
            return value instanceof String ? (String) value : null;
        } catch (Throwable failure) {
            return null;
        }
    }

    private static Method methodWithParams(Class<?> type, String name, int params) {
        for (Method method : type.getDeclaredMethods()) {
            if (name.equals(method.getName()) && method.getParameterCount() == params) {
                return method;
            }
        }
        return null;
    }

    private static void deoptimize(XposedInterface api, Method method) {
        try {
            if (!api.deoptimize(method)) {
                Log.i(TAG, "deoptimize returned false: " + method.getDeclaringClass().getSimpleName()
                        + "#" + method.getName());
            }
        } catch (Throwable failure) {
            Log.w(TAG, "deoptimize failed: " + failure.getClass().getSimpleName());
        }
    }

    private static Field field(Class<?> type, String name) {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            try {
                Field value = cursor.getDeclaredField(name);
                value.setAccessible(true);
                return value;
            } catch (NoSuchFieldException ignored) { }
        }
        return null;
    }

    /** Creates an allow-by-default BAL verdict, matching the runtime's own default. */
    private static final class VerdictFactory {
        private final Object fixed;
        private final Constructor<?> constructor;
        private final Object[] args;

        private VerdictFactory(Object fixed, Constructor<?> constructor, Object[] args) {
            this.fixed = fixed;
            this.constructor = constructor;
            this.args = args;
        }

        static VerdictFactory from(Class<?> type) {
            if (type == null) return null;
            for (String name : new String[]{"ALLOW_BY_DEFAULT", "BAL_ALLOW_DEFAULT"}) {
                Field field = field(type, name);
                if (field == null) continue;
                try {
                    Object value = field.get(null);
                    if (value != null) return new VerdictFactory(value, null, null);
                } catch (Throwable ignored) { }
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                Class<?>[] parameters = constructor.getParameterTypes();
                try {
                    if (parameters.length == 3 && parameters[0] == int.class
                            && parameters[1] == String.class && parameters[2] == boolean.class) {
                        constructor.setAccessible(true);
                        return new VerdictFactory(null, constructor, new Object[]{1, "Default", true});
                    }
                    if (parameters.length == 3 && parameters[0] == int.class
                            && parameters[1] == boolean.class && parameters[2] == String.class) {
                        constructor.setAccessible(true);
                        return new VerdictFactory(null, constructor, new Object[]{1, false, "Default"});
                    }
                    if (parameters.length == 2 && parameters[0] == int.class
                            && parameters[1] == String.class) {
                        constructor.setAccessible(true);
                        return new VerdictFactory(null, constructor, new Object[]{1, "Default"});
                    }
                } catch (Throwable ignored) { }
            }
            return null;
        }

        Object create() throws Exception {
            return fixed != null ? fixed : constructor.newInstance(args);
        }
    }
}
