// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.chromix.core.ChromixPolicy;
import io.github.libxposed.api.XposedInterface;

/**
 * Installed in system_server. It watches ActivityStarter.Request for the one-shot
 * marker placed by DshGoWake for our own Chrome wake, then replaces that request's
 * options with HyperOS freeform options before the launch proceeds.
 *
 * The hook only changes requests carrying our private marker and targeting a
 * supported Chrome channel; every other Activity start is untouched.
 */
public final class SystemServerFreeform {
    private static final String TAG = "ChromixFreeform";
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static final int MIUI_CONFIG_FLAG_FREEFORM = 2;

    private static volatile boolean installed;
    private static volatile XposedInterface.HookHandle hookHandle;

    private SystemServerFreeform() { }

    public static boolean install(XposedInterface api, ClassLoader loader) {
        if (api == null || loader == null) return false;
        if (installed) return true;
        synchronized (SystemServerFreeform.class) {
            if (installed) return true;
            try {
                Class<?> starter = Class.forName("com.android.server.wm.ActivityStarter", false, loader);
                Class<?> request = Class.forName("com.android.server.wm.ActivityStarter$Request", false, loader);
                Method execute = starter.getDeclaredMethod("executeRequest", request);
                execute.setAccessible(true);
                Bridge bridge = new Bridge(loader, starter, request);
                hookHandle = api.hook(execute)
                        .setId("chromix_system_freeform")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try {
                                Object req = chain.getArg(0);
                                Object starterObj = chain.getThisObject();
                                if (req != null && starterObj != null) bridge.apply(req, starterObj);
                            } catch (Throwable failure) {
                                Log.w(TAG, "hook callback failed: " + failure.getClass().getSimpleName());
                            }
                            return chain.proceed();
                        });
                installed = true;
                Log.i(TAG, "ActivityStarter hook installed");
                return true;
            } catch (Throwable failure) {
                Log.w(TAG, "hook install failed: " + failure.getClass().getSimpleName());
                return false;
            }
        }
    }

    private static final class Bridge {
        private final ClassLoader loader;
        private final Field intentField;
        private final Field activityOptionsField;
        private final Field activityInfoField;
        private final Field callingPackageField;
        private final Field callingPidField;
        private final Field callingUidField;
        private final Field serviceField;
        private final Field contextField;
        private final Field supportsFreeformField;
        private final Field windowingModeField;
        private final Field launchBoundsField;
        private final Field miuiConfigFlagField;
        private final Field originalPidField;
        private final Field originalUidField;
        private final Constructor<?> safeConstructor;
        private final Method safeFromBundle;

        Bridge(ClassLoader loader, Class<?> starter, Class<?> request) throws Exception {
            this.loader = loader;
            intentField = field(request, "intent");
            activityOptionsField = field(request, "activityOptions");
            activityInfoField = field(request, "activityInfo");
            callingPackageField = field(request, "callingPackage");
            callingPidField = field(request, "callingPid");
            callingUidField = field(request, "callingUid");
            if (intentField == null || activityOptionsField == null || callingPackageField == null) {
                throw new NoSuchFieldException("ActivityStarter.Request fields");
            }
            serviceField = field(starter, "mService");
            if (serviceField == null) throw new NoSuchFieldException("ActivityStarter.mService");
            contextField = field(serviceField.getType(), "mContext");
            if (contextField == null) throw new NoSuchFieldException("ActivityTaskManagerService.mContext");
            supportsFreeformField = field(serviceField.getType(), "mSupportsFreeformWindowManagement");
            Class<?> safe = Class.forName("com.android.server.wm.SafeActivityOptions", false, loader);
            Constructor<?> ctor = null;
            try {
                ctor = safe.getDeclaredConstructor(ActivityOptions.class, int.class, int.class);
                ctor.setAccessible(true);
            } catch (NoSuchMethodException missing) { }
            safeConstructor = ctor;
            Method fromBundle = null;
            try {
                fromBundle = safe.getDeclaredMethod("fromBundle", Bundle.class, int.class, int.class);
                fromBundle.setAccessible(true);
            } catch (NoSuchMethodException missing) { }
            safeFromBundle = fromBundle;
            if (safeConstructor == null && safeFromBundle == null) {
                throw new NoSuchMethodException("SafeActivityOptions constructor/fromBundle");
            }
            Field origOptions = field(safe, "mOriginalOptions");
            if (origOptions == null) throw new NoSuchFieldException("SafeActivityOptions.mOriginalOptions");
            originalPidField = field(safe, "mOriginalCallingPid");
            originalUidField = field(safe, "mOriginalCallingUid");
            windowingModeField = field(ActivityOptions.class, "mLaunchWindowingMode");
            launchBoundsField = field(ActivityOptions.class, "mLaunchBounds");
            miuiConfigFlagField = field(ActivityOptions.class, "mMiuiConfigFlag");
            if (windowingModeField == null || launchBoundsField == null) {
                throw new NoSuchFieldException("ActivityOptions launch windowing fields");
            }
        }

        void apply(Object request, Object starter) throws Exception {
            Intent intent = (Intent) intentField.get(request);
            if (intent == null) return;
            if (!intent.getBooleanExtra(WakeProtocol.EXTRA_OPEN_FREEFORM, false)) return;
            Object caller = callingPackageField.get(request);
            if (!ChromixPolicy.DSH_GO.equals(caller)) return;
            intent.removeExtra(WakeProtocol.EXTRA_OPEN_FREEFORM);
            String target = targetPackage(intent, request);
            if (!ChromixPolicy.isBrowser(target)) return;

            Object service = serviceField.get(starter);
            if (service == null) return;
            if (supportsFreeformField != null) {
                try {
                    if (!supportsFreeformField.getBoolean(service)) return;
                } catch (Throwable ignored) { }
            }
            Context context = (Context) contextField.get(service);
            if (context == null) return;

            ActivityOptions options = MiuiFreeformOptions.create(context, target, loader);
            ActivityOptions base = options != null ? options : ActivityOptions.makeBasic();
            windowingModeField.setInt(base, WINDOWING_MODE_FREEFORM);
            Rect bounds = null;
            if (options != null) {
                try { bounds = (Rect) launchBoundsField.get(options); } catch (Throwable ignored) { }
            }
            if (bounds == null) bounds = MiuiFreeformOptions.freeformRect(context, loader);
            if (bounds != null) {
                try { launchBoundsField.set(base, new Rect(bounds)); } catch (Throwable ignored) { }
            }
            if (miuiConfigFlagField != null) {
                try {
                    int flag = miuiConfigFlagField.getInt(base);
                    if (options != null) flag |= miuiConfigFlagField.getInt(options);
                    miuiConfigFlagField.setInt(base, flag | MIUI_CONFIG_FLAG_FREEFORM);
                } catch (Throwable ignored) { }
            }

            Object oldSafe = activityOptionsField.get(request);
            int pid = readInt(originalPidField, oldSafe);
            int uid = readInt(originalUidField, oldSafe);
            if (pid == Integer.MIN_VALUE) pid = readInt(callingPidField, request);
            if (uid == Integer.MIN_VALUE) uid = readInt(callingUidField, request);
            if (pid == Integer.MIN_VALUE) pid = 0;
            if (uid == Integer.MIN_VALUE) uid = 0;

            Object newSafe;
            if (safeConstructor != null) {
                newSafe = safeConstructor.newInstance(base, pid, uid);
            } else {
                newSafe = safeFromBundle.invoke(null, base.toBundle(), pid, uid);
            }
            activityOptionsField.set(request, newSafe);
            Log.i(TAG, "freeform injected");
        }

        private String targetPackage(Intent intent, Object request) throws Exception {
            ComponentName component = intent.getComponent();
            if (component != null) return component.getPackageName();
            String target = intent.getPackage();
            if (target != null) return target;
            if (activityInfoField != null) {
                Object info = activityInfoField.get(request);
                if (info instanceof ActivityInfo) return ((ActivityInfo) info).packageName;
            }
            return null;
        }

        private static int readInt(Field field, Object owner) {
            if (field == null || owner == null) return Integer.MIN_VALUE;
            try {
                return field.getInt(owner);
            } catch (Throwable failure) {
                return Integer.MIN_VALUE;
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
    }
}
