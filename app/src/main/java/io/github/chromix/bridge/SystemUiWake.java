// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Runs inside the SystemUI process (Chromix LSPosed scope) and provides a tiny
 * loopback TCP service. dsh-go-browse-use asks it to bring Chrome up in a HyperOS
 * freeform (small) window when the Chrome bridge is frozen in the background.
 *
 * A TCP socket on 127.0.0.1 is used instead of an abstract unix socket because
 * SELinux denies untrusted_app -> systemui unix_stream_socket connectto.
 *
 * All calls are defensive: SystemUI is a core process and must never crash because of us.
 */
public final class SystemUiWake {
    private static final String TAG = "ChromixWake";
    private static final int PORT = 38765;
    private static final String CHROME = "com.android.chrome";
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static final int POS_AUTO = -1073741824;
    private static final String KEY_WINDOWING_MODE = "android.activity.windowingMode";
    private static final String KEY_LAUNCH_BOUNDS = "android.activity.launchBounds";

    private static volatile boolean started;
    private static volatile String lastResult = "";

    private SystemUiWake() { }

    public static String lastResult() { return lastResult; }

    public static void install(Context context) {
        if (context == null || started) return;
        started = true;
        Thread thread = new Thread(() -> serve(context.getApplicationContext() == null ? context : context.getApplicationContext()),
                "chromix-wake");
        thread.setDaemon(true);
        thread.start();
    }

    private static void serve(Context context) {
        ServerSocket server;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
        } catch (Throwable failure) {
            Log.w(TAG, "listen failed: " + failure.getClass().getSimpleName());
            return;
        }
        Log.i(TAG, "listening 127.0.0.1:" + PORT);
        while (true) {
            Socket client = null;
            try {
                client = server.accept();
                client.setSoTimeout(3000);
                handle(context, client);
            } catch (Throwable failure) {
                Log.w(TAG, "accept/handle failed: " + failure.getClass().getSimpleName());
                try { Thread.sleep(200L); } catch (InterruptedException ignored) { }
            } finally {
                if (client != null) try { client.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void handle(Context context, Socket client) throws Exception {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        String line = reader.readLine();
        if (line == null) return;
        String cmd = line.trim();
        String reply;
        if ("ping".equals(cmd)) {
            reply = "{\"ok\":true,\"pong\":true}";
        } else if ("wake".equals(cmd) || "wake-chrome".equals(cmd)) {
            reply = wakeChrome(context);
        } else {
            reply = "{\"ok\":false,\"error\":\"unknown command\"}";
        }
        OutputStream out = client.getOutputStream();
        out.write((reply + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String wakeChrome(Context context) {
        Intent intent = null;
        try {
            intent = context.getPackageManager().getLaunchIntentForPackage(CHROME);
        } catch (Throwable ignored) { }
        if (intent == null) {
            lastResult = "no-chrome";
            return "{\"ok\":false,\"error\":\"no-chrome\"}";
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Rect bounds = defaultBounds(context);
        String how = tryMiuiOptions(context, intent);
        if (how == null) how = tryWindowingMode(context, intent, bounds);
        if (how == null) how = tryBundle(context, intent, bounds);
        if (how == null) how = tryPlain(context, intent);
        lastResult = how == null ? "failed" : how;
        if (how == null) return "{\"ok\":false,\"error\":\"start-failed\"}";
        return "{\"ok\":true,\"how\":\"" + how + "\"}";
    }

    /**
     * Mirrors the ROM's own mini-window launch. SystemUI is a system app, so the
     * authority check inside these hidden MIUI helpers passes; a normal third-party
     * caller would be rejected. Candidate order follows reports from HyperOS 3/4
     * devices: the 4-argument options factory first, then the 3/5-argument overloads
     * and finally the raw makeActivityOptions builder.
     */
    private static String tryMiuiOptions(Context context, Intent intent) {
        Object options = null;
        if (options == null) {
            options = miuiOptions(context, "miui.app.MiuiFreeFormManager", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, boolean.class},
                    new Object[]{context, CHROME, true, false});
        }
        if (options == null) {
            options = miuiOptions(context, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, boolean.class},
                    new Object[]{context, CHROME, true, false});
        }
        if (options == null) {
            options = miuiOptions(context, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class},
                    new Object[]{context, CHROME, true});
        }
        if (options == null) {
            options = miuiOptions(context, "miui.app.MiuiFreeFormManager", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class},
                    new Object[]{context, CHROME, true});
        }
        if (options == null) {
            options = miuiOptions(context, "android.util.MiuiMultiWindowUtils", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, int.class, int.class},
                    new Object[]{context, CHROME, true, POS_AUTO, POS_AUTO});
        }
        if (options == null) {
            options = miuiOptions(context, "miui.app.MiuiFreeFormManager", "getActivityOptions",
                    new Class<?>[]{Context.class, String.class, boolean.class, int.class, int.class},
                    new Object[]{context, CHROME, true, POS_AUTO, POS_AUTO});
        }
        if (options == null) {
            options = miuiOptions(context, "android.util.MiuiMultiWindowUtils", "makeActivityOptions",
                    new Class<?>[]{Context.class, String.class, int.class, int.class},
                    new Object[]{context, CHROME, POS_AUTO, POS_AUTO});
        }
        if (options == null) return null;
        Bundle bundle = null;
        if (options instanceof ActivityOptions) {
            ActivityOptions activityOptions = (ActivityOptions) options;
            setFreeformAnimation(activityOptions);
            try {
                bundle = activityOptions.toBundle();
            } catch (Throwable failure) {
                Log.i(TAG, "miui options bundle failed: " + failure.getClass().getSimpleName());
                return null;
            }
        } else if (options instanceof Bundle) {
            bundle = (Bundle) options;
            if (bundle.isEmpty()) return null;
        }
        if (bundle == null) return null;
        try {
            context.startActivity(intent, bundle);
            return "miui_options";
        } catch (Throwable failure) {
            Log.i(TAG, "miui options start failed: " + failure.getClass().getSimpleName());
        }
        return null;
    }

    private static Object miuiOptions(Context context, String className, String methodName,
                                      Class<?>[] types, Object[] args) {
        try {
            Class<?> type = Class.forName(className, false, context.getClassLoader());
            Method method = null;
            try {
                method = type.getMethod(methodName, types);
            } catch (NoSuchMethodException missing) {
                method = type.getDeclaredMethod(methodName, types);
                method.setAccessible(true);
            }
            Object result = method.invoke(null, args);
            if (result instanceof ActivityOptions) return result;
            if (result instanceof Bundle) {
                Bundle bundle = (Bundle) result;
                return bundle.isEmpty() ? null : bundle;
            }
            return null;
        } catch (Throwable failure) {
            return null;
        }
    }

    private static void setFreeformAnimation(ActivityOptions options) {
        try {
            Method method = ActivityOptions.class.getMethod("setFreeformAnimation", boolean.class);
            method.invoke(options, false);
        } catch (Throwable ignored) { }
    }

    private static String tryWindowingMode(Context context, Intent intent, Rect bounds) {
        try {
            ActivityOptions options = ActivityOptions.makeBasic();
            Method setMode = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
            setMode.invoke(options, WINDOWING_MODE_FREEFORM);
            try { options.setLaunchBounds(bounds); } catch (Throwable ignored) { }
            context.startActivity(intent, options.toBundle());
            return "windowing_mode";
        } catch (Throwable failure) {
            Log.i(TAG, "windowing_mode unavailable: " + failure.getClass().getSimpleName());
        }
        return null;
    }

    private static String tryBundle(Context context, Intent intent, Rect bounds) {
        try {
            Bundle bundle = new Bundle();
            bundle.putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FREEFORM);
            bundle.putParcelable(KEY_LAUNCH_BOUNDS, bounds);
            context.startActivity(intent, bundle);
            return "bundle";
        } catch (Throwable failure) {
            Log.i(TAG, "bundle unavailable: " + failure.getClass().getSimpleName());
        }
        return null;
    }

    private static String tryPlain(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return "plain";
        } catch (Throwable failure) {
            Log.w(TAG, "plain start failed: " + failure.getClass().getSimpleName());
        }
        return null;
    }

    private static Rect defaultBounds(Context context) {
        try {
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            int width = Math.round(metrics.widthPixels * 0.86f);
            int height = Math.round(metrics.heightPixels * 0.62f);
            int left = Math.max(0, (metrics.widthPixels - width) / 2);
            int top = Math.max(0, Math.round(metrics.heightPixels * 0.18f));
            return new Rect(left, top, left + width, top + height);
        } catch (Throwable ignored) {
            return new Rect(100, 200, 900, 1200);
        }
    }
}
