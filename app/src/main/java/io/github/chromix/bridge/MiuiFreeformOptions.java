// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.app.ActivityOptions;
import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;

import java.lang.reflect.Method;

/**
 * HyperOS's own freeform ActivityOptions factories, shared by the system_server
 * hook. The candidate order covers the overloads observed on HyperOS 3/4.
 */
public final class MiuiFreeformOptions {
    private static final int POS_AUTO = -1073741824;

    private MiuiFreeformOptions() { }

    public static ActivityOptions create(Context context, String packageName, ClassLoader loader) {
        if (context == null || packageName == null) return null;
        ActivityOptions options = call(loader, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                new Class<?>[]{Context.class, String.class, boolean.class, boolean.class},
                new Object[]{context, packageName, true, false});
        if (options == null) {
            options = call(loader, "miui.app.MiuiFreeFormManager", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, boolean.class},
                    new Object[]{context, packageName, true, false});
        }
        if (options == null) {
            options = call(loader, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class},
                    new Object[]{context, packageName, true});
        }
        if (options == null) {
            options = call(loader, "miui.app.MiuiFreeFormManager", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class},
                    new Object[]{context, packageName, true});
        }
        if (options == null) {
            options = call(loader, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, int.class, int.class},
                    new Object[]{context, packageName, true, POS_AUTO, POS_AUTO});
        }
        if (options == null) {
            options = call(loader, "android.util.MiuiMultiWindowUtils", "makeActivityOptions",
                    new Class<?>[]{Context.class, String.class, int.class, int.class},
                    new Object[]{context, packageName, POS_AUTO, POS_AUTO});
        }
        return options;
    }

    public static Rect freeformRect(Context context, ClassLoader loader) {
        if (context == null) return null;
        try {
            Class<?> type = Class.forName("android.util.MiuiMultiWindowUtils", false, loader);
            Method method = type.getMethod("getFreeformRect", Context.class);
            Object result = method.invoke(null, context);
            return result instanceof Rect ? (Rect) result : null;
        } catch (Throwable failure) {
            return null;
        }
    }

    private static ActivityOptions call(ClassLoader loader, String className, String methodName,
                                        Class<?>[] types, Object[] args) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            Method method;
            try {
                method = type.getMethod(methodName, types);
            } catch (NoSuchMethodException missing) {
                method = type.getDeclaredMethod(methodName, types);
                method.setAccessible(true);
            }
            Object result = method.invoke(null, args);
            if (result instanceof ActivityOptions) return (ActivityOptions) result;
            if (result instanceof Bundle) {
                try {
                    Method fromBundle = ActivityOptions.class.getDeclaredMethod("fromBundle", Bundle.class);
                    fromBundle.setAccessible(true);
                    Object converted = fromBundle.invoke(null, result);
                    if (converted instanceof ActivityOptions) return (ActivityOptions) converted;
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return null;
    }
}
