// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.content.Context;
import android.content.Intent;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Process;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Runs inside the DSH Go app process (Chromix LSPosed scope). The browser plugin
 * connects to this abstract Unix socket before browser actions and asks us to
 * bring Chrome up. We only start the Activity; the system_server hook is
 * responsible for turning that start into a HyperOS freeform launch.
 *
 * The engine and the DSH Go app share the same UID and SELinux domain, so the
 * socket works without TCP and without changing SELinux policy.
 */
public final class DshGoWake {
    private static final String TAG = "ChromixDshWake";
    private static volatile boolean started;
    private static volatile boolean starting;
    private static volatile String lastResult = "";

    private DshGoWake() { }

    public static String lastResult() { return lastResult; }

    public static void install(Context context) {
        if (context == null) return;
        synchronized (DshGoWake.class) {
            if (started || starting) return;
            starting = true;
        }
        Context application = context.getApplicationContext() == null ? context : context.getApplicationContext();
        Thread thread = new Thread(() -> serve(application), "chromix-dshgo-wake");
        thread.setDaemon(true);
        try {
            thread.start();
        } catch (Throwable failure) {
            synchronized (DshGoWake.class) { starting = false; }
            Log.w(TAG, "start failed: " + failure.getClass().getSimpleName());
        }
    }

    private static void serve(Context context) {
        long retryDelayMs = 1000L;
        LocalServerSocket server = null;
        while (server == null) {
            try {
                server = new LocalServerSocket(WakeProtocol.SOCKET_NAME);
            } catch (Throwable failure) {
                Log.w(TAG, "listen failed: " + failure.getClass().getSimpleName()
                        + "; retry in " + retryDelayMs + "ms");
                if (!pause(retryDelayMs)) {
                    synchronized (DshGoWake.class) { starting = false; }
                    return;
                }
                retryDelayMs = nextRetryDelayMs(retryDelayMs);
            }
        }
        synchronized (DshGoWake.class) {
            started = true;
            starting = false;
        }
        Log.i(TAG, "listening " + WakeProtocol.SOCKET_NAME);
        while (true) {
            LocalSocket client = null;
            try {
                client = server.accept();
                Credentials credentials = client.getPeerCredentials();
                if (credentials == null || credentials.getUid() != Process.myUid()) {
                    Log.w(TAG, "rejected peer uid=" + (credentials == null ? -1 : credentials.getUid()));
                    continue;
                }
                client.setSoTimeout(2000);
                handle(context, client);
            } catch (Throwable failure) {
                Log.w(TAG, "accept/handle failed: " + failure.getClass().getSimpleName());
            } finally {
                if (client != null) try { client.close(); } catch (Throwable ignored) { }
            }
        }
    }

    static long nextRetryDelayMs(long currentDelayMs) {
        return Math.min(Math.max(1000L, currentDelayMs) * 2L, 30000L);
    }

    private static boolean pause(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void handle(Context context, LocalSocket client) throws Exception {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        String line = reader.readLine();
        if (line == null) return;
        String command = line.trim();
        String reply;
        if ("ping".equals(command)) {
            reply = "{\"ok\":true,\"pong\":true}";
        } else if ("wake".equals(command) || "wake-chrome".equals(command)) {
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
            intent = context.getPackageManager().getLaunchIntentForPackage(WakeProtocol.CHROME_PACKAGE);
        } catch (Throwable ignored) { }
        if (intent == null) {
            intent = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(WakeProtocol.CHROME_PACKAGE);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(WakeProtocol.EXTRA_OPEN_FREEFORM, true);
        try {
            context.startActivity(intent);
            lastResult = "started";
            return "{\"ok\":true}";
        } catch (Throwable failure) {
            lastResult = "failed:" + failure.getClass().getSimpleName();
            Log.w(TAG, "start Chrome failed: " + failure.getClass().getSimpleName());
            return "{\"ok\":false,\"error\":\"start-failed\"}";
        }
    }
}
