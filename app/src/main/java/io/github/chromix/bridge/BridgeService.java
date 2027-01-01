// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.content.Context;

import io.github.chromix.core.CdpErrors;
import io.github.chromix.core.ModuleLog;
import io.github.chromix.ui.ChromeUiHooks;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * dsh-go browser bridge for Android Chrome.
 *
 * B1: Chrome hosts a token-protected loopback RPC server (8791 stable,
 * 8794 Beta, 8795 Dev) and dsh-go-browse-use calls it directly. The pairing
 * token is the existing bridge token: this service still talks to the
 * dsh-go bridge on 8790 to pair, rotate the token and verify revocation,
 * but no /poll command loop runs.
 */
public final class BridgeService {
    public static final class PairResult {
        public final boolean ok;
        public final String error;
        public final int status;

        PairResult(boolean ok, String error, int status) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.status = status;
        }
    }

    /** Bridge protocol capability version used for compatibility checks. */
    private static final String EXTENSION_VERSION = "1.16.0";
    /** Real Chromix module version (from Gradle), shown in pairing metadata. */
    private static final String MODULE_VERSION = io.github.chromix.BuildConfig.VERSION_NAME;
    private static final String ORIGIN = "chrome-extension://chromix.local";
    private static final long ROTATE_MARGIN_MS = 60 * 60 * 1000L;
    private static final long HEARTBEAT_MS = 60 * 1000L;

    private static volatile BridgeService current;

    public static BridgeService current() {
        return current;
    }

    private final BridgeConfig config;
    private final BridgeHttp http;
    private final BridgeCommandExecutor executor;
    private final ModuleLog log;
    private final String hostPackage;
    private final BridgeRpcServer rpc;
    private final Object lock = new Object();
    private final Object sleepLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean wakeRequested;
    private volatile Thread worker;
    private volatile BridgeStatus.State state;
    private volatile String detail = "";
    private volatile BridgeStatus status;
    private volatile int paired;
    private volatile boolean bridgeOnline;
    private volatile String extName = "";
    private volatile String extVer = "";
    private volatile long served;
    private volatile String lastCommand = "";
    private volatile long lastCommandAt;

    public BridgeService(Context context, ModuleLog log) {
        this.config = new BridgeConfig(context);
        this.hostPackage = context.getPackageName();
        this.executor = new BridgeCommandExecutor(this.config, context);
        this.http = new BridgeHttp(config.port());
        this.log = log;
        this.rpc = new BridgeRpcServer(hostPackage, EXTENSION_VERSION, MODULE_VERSION, config::token,
                config::tokenExpiresAt, ChromeUiHooks::hasForegroundActivity, this::executeRpc);
        this.state = config.enabled() ? BridgeStatus.State.WAITING_BRIDGE : BridgeStatus.State.DISABLED;
        publishStatus();
        current = this;
    }

    public boolean enabled() {
        return config.enabled();
    }

    public BridgeStatus status() {
        BridgeStatus value = status;
        return value == null ? new BridgeStatus(BridgeStatus.State.DISABLED, "", false, 0,
                false, "", "", 0, "", 0, System.currentTimeMillis()) : value;
    }

    public void setEnabled(boolean enabled) {
        boolean previous = config.enabled();
        config.setEnabled(enabled);
        if (!enabled) {
            stop();
            updateStatus(BridgeStatus.State.DISABLED, "");
            return;
        }
        if (!previous) {
            updateStatus(BridgeStatus.State.WAITING_BRIDGE, "正在连接");
        }
        start();
    }

    public void start() {
        if (!config.enabled()) {
            updateStatus(BridgeStatus.State.DISABLED, "");
            return;
        }
        synchronized (lock) {
            running.set(true);
            if (worker != null && worker.isAlive()) return;
            worker = new Thread(this::runLoop, "chromix-bridge");
            worker.setDaemon(true);
            worker.start();
        }
    }

    public void stop() {
        running.set(false);
        synchronized (sleepLock) {
            wakeRequested = true;
            sleepLock.notifyAll();
        }
        rpc.close();
    }

    /** Called when Chrome's effective foreground state changes. */
    public void wakeUp() {
        synchronized (sleepLock) {
            wakeRequested = true;
            sleepLock.notifyAll();
        }
    }

    /** Manual pairing from the Chromix settings page. */
    public synchronized PairResult pairWithCode(String code) {
        String normalized = code == null ? "" : code.trim();
        if (normalized.isEmpty()) return new PairResult(false, "请输入 6 位配对码", 0);
        try {
            JSONObject body = new JSONObject().put("code", normalized).put("sid", config.sid());
            addIdentity(body);
            BridgeHttp.Response response = http.post("/pair", body, null, null, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                saveToken(response.json);
                paired = Math.max(paired, 1);
                startRpc();
                updateStatus(BridgeStatus.State.CONNECTED, rpcDetail());
                start();
                return new PairResult(true, "", 200);
            }
            return new PairResult(false, response.error(), response.status);
        } catch (Exception failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    /** Used by the "retry auto pair" row; only explicit when no token exists. */
    public synchronized PairResult retryAutoPair() {
        if (!config.token().isEmpty()) return new PairResult(false, "已有令牌", 0);
        try {
            BridgeHttp.Response health = http.get("/health", null, null, 3000);
            if (health.status != 200 || health.json == null) {
                return new PairResult(false, "桥接没有响应", health.status);
            }
            updateHealth(health.json);
            if (health.json.optInt("paired", 0) > 0) {
                return new PairResult(false, "桥接已有配对实例，请输入配对码", 0);
            }
            PairResult paired = autoPair();
            if (paired.ok) {
                startRpc();
                updateStatus(BridgeStatus.State.CONNECTED, rpcDetail());
            }
            return paired;
        } catch (IOException failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    private void runLoop() {
        Thread self = Thread.currentThread();
        long backoff = 1000L;
        long nextHeartbeat = 0L;
        while (running.get() && self == worker) {
            if (!config.enabled()) {
                rpc.close();
                updateStatus(BridgeStatus.State.DISABLED, "");
                break;
            }
            try {
                String token = config.token();
                if (token.isEmpty()) {
                    rpc.close();
                    nextHeartbeat = 0L;
                    BridgeHttp.Response health;
                    try {
                        health = http.get("/health", null, null, 3000);
                    } catch (IOException failure) {
                        updateStatus(BridgeStatus.State.WAITING_BRIDGE,
                                "127.0.0.1:" + config.port());
                        backoff = sleep(backoff, 5000L);
                        continue;
                    }
                    if (health.status != 200 || health.json == null) {
                        updateStatus(BridgeStatus.State.WAITING_BRIDGE,
                                "127.0.0.1:" + config.port());
                        backoff = sleep(backoff, 5000L);
                        continue;
                    }
                    updateHealth(health.json);
                    int pairedCount = health.json.optInt("paired", 0);
                    updateStatus(BridgeStatus.State.WAITING_CODE,
                            pairedCount == 0
                                    ? "等待 dsh-go 打开自动配对窗口或输入配对码"
                                    : "桥接已有 " + pairedCount + " 个已配对实例，等待配对窗口或 6 位配对码");
                    PairResult pairedNow = autoPair();
                    if (pairedNow.ok) {
                        backoff = 1000L;
                        startRpc();
                        updateStatus(BridgeStatus.State.CONNECTED, rpcDetail());
                        continue;
                    }
                    backoff = sleep(1000L, 1000L);
                    continue;
                }

                if (rpc.port() < 0) startRpc();
                if (!config.tokenReported()) {
                    /* Upgrade from A1: rotate once so the bridge token carries
                     * Chromix's channel/version metadata for B1 discovery. */
                    PairResult reported = rotate();
                    if (reported.ok) {
                        token = config.token();
                    } else if (reported.status == 403) {
                        config.clearToken();
                        rpc.close();
                        updateStatus(BridgeStatus.State.WAITING_CODE, "令牌失效，请重新配对");
                        continue;
                    }
                }
                long expires = config.tokenExpiresAt();
                if (expires > 0 && System.currentTimeMillis() > expires - ROTATE_MARGIN_MS) {
                    PairResult rotated = rotate();
                    if (rotated.ok) {
                        /* The bridge revoked the old token. Using the old
                         * value for the next heartbeat would return 403 and
                         * clear this fresh token, losing the pairing. */
                        token = config.token();
                        expires = config.tokenExpiresAt();
                    } else if (rotated.status == 403) {
                        config.clearToken();
                        rpc.close();
                        updateStatus(BridgeStatus.State.WAITING_CODE, "令牌失效，请重新配对");
                        continue;
                    }
                }
                long now = System.currentTimeMillis();
                if (now >= nextHeartbeat) {
                    nextHeartbeat = now + HEARTBEAT_MS;
                    /* /tokens is token-authenticated: a revoked token gets 403
                     * and the local RPC server must shut down. Transport errors
                     * are ignored so direct RPC keeps working without 8790. */
                    try {
                        BridgeHttp.Response tokens = http.get("/tokens", token, null, 5000);
                        if (tokens.status == 403) {
                            /* An expired bridge token can still be rotated to a
                             * fresh one; only a revoked/unknown token forces a
                             * new pairing. */
                            if ("token-expired".equals(tokens.error())) {
                                PairResult renewed = rotate();
                                if (renewed.ok) {
                                    token = config.token();
                                    expires = config.tokenExpiresAt();
                                    nextHeartbeat = 0L;
                                } else if (renewed.status != 403) {
                                    // Transient bridge failure: keep the token
                                    // and retry renewal on the next loop.
                                } else {
                                    config.clearToken();
                                    rpc.close();
                                    updateStatus(BridgeStatus.State.WAITING_CODE, "令牌已过期，请重新配对");
                                    continue;
                                }
                            } else {
                                config.clearToken();
                                rpc.close();
                                updateStatus(BridgeStatus.State.WAITING_CODE, "令牌已被吊销，请重新配对");
                                continue;
                            }
                        }
                        if (tokens.status == 200 && tokens.json != null
                                && tokenNeedsIdentity(tokens.json)) {
                            /* The token was minted before B1 (or by an older
                             * plugin). Rotate once the bridge understands
                             * identity metadata so the plugin can find the RPC
                             * port without restarting Chrome. */
                            PairResult reported = rotate();
                            if (reported.ok) {
                                token = config.token();
                                expires = config.tokenExpiresAt();
                            } else if (reported.status == 403) {
                                config.clearToken();
                                rpc.close();
                                updateStatus(BridgeStatus.State.WAITING_CODE, "令牌失效，请重新配对");
                                continue;
                            }
                        }
                    } catch (IOException ignored) {
                        // The bridge may be closed; direct RPC does not need it.
                    }
                }
                if (rpc.port() > 0) {
                    updateStatus(BridgeStatus.State.CONNECTED, rpcDetail());
                } else {
                    updateStatus(BridgeStatus.State.ERROR,
                            "本地 RPC 端口 " + BridgeRpcServer.rpcPortForPackage(hostPackage) + " 无法监听");
                }
                backoff = 1000L;
                long wait = Math.min(HEARTBEAT_MS, Math.max(1000L, expires - System.currentTimeMillis() - ROTATE_MARGIN_MS));
                sleep(wait, wait);
            } catch (Throwable failure) {
                if (!config.enabled()) break;
                updateStatus(BridgeStatus.State.ERROR, "桥接控制循环异常：" + safeMessage(failure));
                backoff = sleep(backoff, 20000L);
            }
        }
        synchronized (lock) {
            if (worker == self) worker = null;
        }
    }

    private void startRpc() {
        if (!config.enabled() || config.token().isEmpty()) return;
        try {
            int port = rpc.start();
            BridgeDiag.info("rpc listening 127.0.0.1:" + port);
        } catch (IOException failure) {
            BridgeDiag.warn("rpc bind failed: " + safeMessage(failure));
            updateStatus(BridgeStatus.State.ERROR,
                    "本地 RPC 端口 " + BridgeRpcServer.rpcPortForPackage(hostPackage) + " 无法监听");
        }
    }

    private String rpcDetail() {
        int port = rpc.port();
        return port > 0 ? "本地 RPC · 127.0.0.1:" + port : "本地 RPC 未启动";
    }

    /** Command envelope for BridgeRpcServer: executes, masks and classifies errors. */
    private JSONObject executeRpc(String name, JSONObject args) {
        lastCommand = name;
        lastCommandAt = System.currentTimeMillis();
        publishStatus();
        long started = System.nanoTime();
        JSONObject response;
        try {
            JSONObject data = executor.execute(name, args);
            if (args.optBoolean("raw", false)) {
                response = new JSONObject().put("ok", true).put("data", data);
            } else {
                JSONObject masked = BridgeRedactor.redact(name, data);
                response = new JSONObject().put("ok", true).put("data", masked);
            }
        } catch (Throwable failure) {
            String message = safeMessage(failure);
            if (!args.optBoolean("raw", false)) {
                try {
                    message = BridgeRedactor.redact("error",
                            new JSONObject().put("error", message)).optString("error", message);
                } catch (Throwable ignored) {
                    // Keep the original diagnostic if masking itself fails.
                }
            }
            if (message.length() > 4000) message = message.substring(0, 4000) + "…";
            String code = errorCode(failure);
            response = new JSONObject();
            try {
                response.put("ok", false).put("error", message);
                if (code != null) response.put("code", code);
            } catch (Throwable ignored) {
                // Never return a half-built envelope.
            }
        }
        BridgeDiag.info("cmd " + name + " ok=" + response.optBoolean("ok", false)
                + " ms=" + (System.nanoTime() - started) / 1_000_000L);
        return response;
    }

    private boolean tokenNeedsIdentity(JSONObject listing) {
        JSONArray items = listing.optJSONArray("tokens");
        if (items == null) return false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || !item.optBoolean("current", false)) continue;
            /* A bridge that predates B1 does not report 'current' at all, so
             * this loop only runs against a plugin that can store 'pkg'. */
            return !hostPackage.equals(item.optString("pkg", ""));
        }
        return false;
    }

    private void saveToken(JSONObject reply) throws Exception {
        config.setToken(reply.optString("token", ""),
                reply.optLong("exp", System.currentTimeMillis() + 24 * 60 * 60 * 1000L));
        config.setTokenReported(true);
    }

    private void addIdentity(JSONObject body) throws Exception {
        body.put("name", "Chromix").put("ver", EXTENSION_VERSION)
                .put("appVer", MODULE_VERSION).put("pkg", hostPackage);
    }

    private PairResult autoPair() {
        try {
            JSONObject body = new JSONObject().put("code", "").put("sid", config.sid()).put("auto", true);
            addIdentity(body);
            BridgeHttp.Response response = http.post("/pair", body, null, ORIGIN, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                saveToken(response.json);
                paired = Math.max(paired, 1);
                updateHealthFields(response.json);
                return new PairResult(true, "", 200);
            }
            return new PairResult(false, response.error(), response.status);
        } catch (Exception failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    private PairResult rotate() {
        String token = config.token();
        if (token.isEmpty()) return new PairResult(false, "没有令牌", 403);
        try {
            JSONObject body = new JSONObject();
            addIdentity(body);
            BridgeHttp.Response response = http.post("/rotate", body, token, null, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                saveToken(response.json);
                paired = Math.max(paired, 1);
                return new PairResult(true, "", 200);
            }
            return new PairResult(false, response.error(), response.status);
        } catch (Exception failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    private void updateHealth(JSONObject health) {
        updateHealthFields(health);
        publishStatus();
    }

    private void updateHealthFields(JSONObject health) {
        paired = health.optInt("paired", paired);
        bridgeOnline = health.optBoolean("online", bridgeOnline);
        served = health.optLong("served", served);
        extName = health.optString("extName", extName);
        extVer = health.optString("extVer", extVer);
    }

    private void updateStatus(BridgeStatus.State nextState, String nextDetail) {
        state = nextState;
        detail = nextDetail == null ? "" : nextDetail;
        publishStatus();
    }

    private synchronized void publishStatus() {
        BridgeStatus previous = status;
        BridgeStatus next = new BridgeStatus(state, detail, !config.token().isEmpty(), paired,
                bridgeOnline, "Chromix", EXTENSION_VERSION, served, lastCommand, lastCommandAt,
                System.currentTimeMillis());
        status = next;
        if (previous != null && previous.state == next.state && previous.detail.equals(next.detail)) {
            return;
        }
        BridgeDiag.info("state " + next.state.name() + (next.detail.isEmpty() ? "" : " " + next.detail));
        if (log != null) {
            try {
                log.event(ModuleLog.Source.MODULE, "DSH 桥接", next.state.name(), next.detail);
            } catch (Throwable ignored) {
                // Diagnostic storage must never break the bridge loop.
            }
        }
    }

    private long sleep(long current, long max) {
        long next = Math.min(Math.max(current * 2, 1000L), max);
        long delay = Math.min(current, max);
        synchronized (sleepLock) {
            if (!wakeRequested) {
                try {
                    sleepLock.wait(delay);
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                }
            }
            wakeRequested = false;
        }
        return next;
    }

    private static String safeMessage(Throwable failure) {
        String message = failure == null ? "" : failure.getMessage();
        return message == null || message.isEmpty() ? String.valueOf(failure) : message;
    }

    /**
     * Classifies command failures that occur before any page action, so the
     * browser plugin can retry them without matching localized error text.
     */
    private static String errorCode(Throwable failure) {
        Throwable cursor = failure;
        for (int depth = 0; cursor != null && depth < 8; depth++, cursor = cursor.getCause()) {
            if (cursor instanceof BridgeCommandException) {
                String code = ((BridgeCommandException) cursor).code;
                if (code != null) return code;
            }
            if (cursor instanceof CdpErrors.ServiceUnavailableException) {
                return "LOCAL_SCRIPT_SERVICE_UNAVAILABLE";
            }
        }
        return null;
    }
}
