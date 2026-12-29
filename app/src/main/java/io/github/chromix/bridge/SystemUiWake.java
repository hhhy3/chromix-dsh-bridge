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
        String how = tryMiuiFreeform(context, intent, bounds);
        if (how == null) how = tryWindowingMode(context, intent, bounds);
        if (how == null) how = tryBundle(context, intent, bounds);
        if (how == null) how = tryPlain(context, intent);
        lastResult = how == null ? "failed" : how;
        if (how == null) return "{\"ok\":false,\"error\":\"start-failed\"}";
        return "{\"ok\":true,\"how\":\"" + how + "\"}";
    }

    private static String tryMiuiFreeform(Context context, Intent intent, Rect bounds) {
        try {
            Class<?> manager = Class.forName("miui.app.MiuiFreeFormManager", false, context.getClassLoader());
            for (Method method : manager.getDeclaredMethods()) {
                if (!"getActivityOptions".equals(method.getName()) || method.getParameterCount() != 4) continue;
                method.setAccessible(true);
                Object result = method.invoke(null, context, CHROME, true, false);
                if (result instanceof ActivityOptions) {
                    ActivityOptions options = (ActivityOptions) result;
                    try { options.setLaunchBounds(bounds); } catch (Throwable ignored) { }
                    context.startActivity(intent, options.toBundle());
                    return "miui_freeform";
                }
            }
        } catch (Throwable failure) {
            Log.i(TAG, "miui_freeform unavailable: " + failure.getClass().getSimpleName());
        }
        return null;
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
