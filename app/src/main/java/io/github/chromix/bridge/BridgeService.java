// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.content.Context;

import io.github.chromix.core.CdpErrors;
import io.github.chromix.core.ModuleLog;
import io.github.chromix.ui.ChromeUiHooks;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * dsh-go-browse-use's "virtual extension" inside Chrome.
 *
 * The bridge remains unchanged: this service pairs for a token, long-polls
 * /poll, executes the command through Chromix, and posts /result. Tokens
 * stay in Chrome's private SharedPreferences and are never logged.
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

    private static final String EXTENSION_VERSION = "1.16.0";
    private static final String ORIGIN = "chrome-extension://chromix.local";
    private static final int RECENT_LIMIT = 64;
    private static final int MAX_RECENT_CHARS = 256 * 1024;

    private static volatile BridgeService current;

    public static BridgeService current() {
        return current;
    }

    private final BridgeConfig config;
    private final BridgeHttp http;
    private final BridgeCommandExecutor executor;
    private final ModuleLog log;
    private final String hostPackage;
    private final Object lock = new Object();
    private final Object sleepLock = new Object();
    private volatile boolean wakeRequested;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<String, JSONObject> recent = new LinkedHashMap<String, JSONObject>(RECENT_LIMIT + 1, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) {
            return size() > RECENT_LIMIT;
        }
    };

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
            running.set(false);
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
    }

    /** Called when Chrome's effective foreground state changes: wake the poll loop so it reports fg right away. */
    public void wakeUp() {
        synchronized (sleepLock) {
            wakeRequested = true;
            sleepLock.notifyAll();
        }
        /* Only a hanging /poll needs to be interrupted. Pairing, token rotation
         * and result uploads may be in flight at the same time and must finish. */
        http.abortPoll();
    }

    /** Manual pairing from the Chromix settings page. */
    public synchronized PairResult pairWithCode(String code) {
        String normalized = code == null ? "" : code.trim();
        if (normalized.isEmpty()) return new PairResult(false, "请输入 6 位配对码", 0);
        try {
            JSONObject body = new JSONObject().put("code", normalized).put("sid", config.sid());
            BridgeHttp.Response response = http.post("/pair", body, null, null, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                config.setToken(response.json.optString("token", ""),
                        response.json.optLong("exp", System.currentTimeMillis() + 24 * 60 * 60 * 1000L));
                paired = Math.max(paired, 1);
                updateStatus(BridgeStatus.State.CONNECTED, "配对完成");
                start();
                return new PairResult(true, "", 200);
            }
            return new PairResult(false, response.error(), response.status);
        } catch (Exception failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    /** Used by the "retry auto pair" row; only explicit when no token and no other paired client exists. */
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
                updateStatus(BridgeStatus.State.CONNECTED, "自动配对完成");
                start();
            }
            return paired;
        } catch (IOException failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    private void runLoop() {
        Thread self = Thread.currentThread();
        long backoff = 1000L;
        while (running.get() && self == worker) {
            if (!config.enabled()) {
                updateStatus(BridgeStatus.State.DISABLED, "");
                break;
            }
            try {
                String token = config.token();
                if (token.isEmpty()) {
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
                    if (pairedCount == 0) {
                        updateStatus(BridgeStatus.State.AUTO_PAIRING, "桥接没有已配对实例");
                        PairResult pairedNow = autoPair();
                        if (pairedNow.ok) {
                            backoff = 1000L;
                            updateStatus(BridgeStatus.State.CONNECTED, "自动配对完成");
                            continue;
                        }
                        updateStatus(BridgeStatus.State.WAITING_CODE,
                                "自动配对未成功：" + pairedNow.error);
                        backoff = sleep(backoff, 5000L);
                        continue;
                    }
                    updateStatus(BridgeStatus.State.WAITING_CODE,
                            "桥接已有 " + pairedCount + " 个已配对实例，等待配对窗口或 6 位配对码");
                    /* The bridge may still have tokens for other clients while
                     * the user opens a one-shot auto-pair window for this Chrome.
                     * Try the window, falling back to the manual code path. */
                    PairResult pairedNow = autoPair();
                    if (pairedNow.ok) {
                        backoff = 1000L;
                        updateStatus(BridgeStatus.State.CONNECTED, "自动配对完成");
                        continue;
                    }
                    backoff = sleep(1000L, 1000L);
                    continue;
                }

                long expires = config.tokenExpiresAt();
                if (expires > 0 && System.currentTimeMillis() > expires - 60 * 60 * 1000L) {
                    PairResult rotated = rotate();
                    if (!rotated.ok && rotated.status == 403) {
                        config.clearToken();
                        updateStatus(BridgeStatus.State.WAITING_CODE, "令牌失效，请重新配对");
                        continue;
                    }
                    token = config.token();
                }

                BridgeHttp.Response poll;
                try {
                    poll = http.get(pollPath(), token, null, 35000);
                } catch (IOException failure) {
                    updateStatus(BridgeStatus.State.WAITING_BRIDGE, "与桥接的连接断开");
                    backoff = sleep(backoff, 20000L);
                    continue;
                }
                if (!running.get() || self != worker) break;
                backoff = 1000L;
                if (poll.status == 204) {
                updateStatus(BridgeStatus.State.CONNECTED, "轮询中");
                    continue;
                }
                if (poll.status == 403) {
                    PairResult rotated = rotate();
                    if (rotated.ok) {
                        updateStatus(BridgeStatus.State.CONNECTED, "令牌已刷新");
                        continue;
                    }
                    config.clearToken();
                    updateStatus(BridgeStatus.State.WAITING_CODE, "令牌失效，请重新配对");
                    continue;
                }
                if (poll.status != 200 || poll.json == null) {
                    updateStatus(BridgeStatus.State.ERROR, "桥接返回 HTTP " + poll.status);
                    sleep(1000L, 1000L);
                    continue;
                }
                acceptCommand(poll.json);
            } catch (Throwable failure) {
                if (!running.get()) break;
                updateStatus(BridgeStatus.State.ERROR, "桥接循环异常：" + safeMessage(failure));
                backoff = sleep(backoff, 20000L);
            }
        }
        synchronized (lock) {
            if (worker == self) worker = null;
        }
    }

    private void acceptCommand(JSONObject command) throws Exception {
        String id = command.optString("id", "");
        if (id.isEmpty()) return;
        String name = command.optString("cmd", "");
        JSONObject args = command.optJSONObject("args");
        if (args == null) args = new JSONObject();
        lastCommand = name;
        lastCommandAt = System.currentTimeMillis();
        publishStatus();
        long started = System.nanoTime();
        JSONObject response = recent.get(id);
        if (response == null) {
            try {
                JSONObject data = executor.execute(name, args);
                if (args.optBoolean("raw", false)) {
                    // The command itself decides whether to mask. The executor never masks;
                    // BridgeService applies the default outbound mask unless raw is set.
                    response = new JSONObject().put("id", id).put("ok", true).put("data", data);
                } else {
                    JSONObject masked = BridgeRedactor.redact(name, data);
                    response = new JSONObject().put("id", id).put("ok", true).put("data", masked);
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
                response = new JSONObject().put("id", id).put("ok", false).put("error", message);
                if (code != null) response.put("code", code);
            }
            recent.put(id, compactResponse(response));
        }
        postResult(response);
        BridgeDiag.info("cmd " + name + " ok=" + response.optBoolean("ok", false)
                + " ms=" + (System.nanoTime() - started) / 1_000_000L);
        updateStatus(BridgeStatus.State.CONNECTED, "轮询中");
    }

    private JSONObject compactResponse(JSONObject response) throws Exception {
        try {
            if (response.toString().length() <= MAX_RECENT_CHARS) return response;
            return new JSONObject().put("id", response.optString("id", ""))
                    .put("ok", response.optBoolean("ok", false))
                    .put("data", new JSONObject().put("note", "结果过大，重复命令未重放"));
        } catch (Throwable failure) {
            return new JSONObject().put("id", response.optString("id", ""))
                    .put("ok", false).put("error", "结果缓存失败");
        }
    }

    private void postResult(JSONObject response) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                BridgeHttp.Response reply = http.post("/result", response,
                        config.token(), null, 8000);
                if (reply.status >= 200 && reply.status < 300) return;
            } catch (IOException ignored) {
                // The bridge may have restarted; the next poll will recover.
            }
        }
    }

    private PairResult autoPair() {
        try {
            JSONObject body = new JSONObject().put("code", "").put("sid", config.sid()).put("auto", true);
            BridgeHttp.Response response = http.post("/pair", body, null, ORIGIN, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                config.setToken(response.json.optString("token", ""),
                        response.json.optLong("exp", System.currentTimeMillis() + 24 * 60 * 60 * 1000L));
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
            BridgeHttp.Response response = http.post("/rotate", new JSONObject(), token, null, 8000);
            if (response.status == 200 && response.json != null
                    && !response.json.optString("token", "").isEmpty()) {
                config.setToken(response.json.optString("token", ""),
                        response.json.optLong("exp", System.currentTimeMillis() + 24 * 60 * 60 * 1000L));
                paired = Math.max(paired, 1);
                return new PairResult(true, "", 200);
            }
            return new PairResult(false, response.error(), response.status);
        } catch (Exception failure) {
            return new PairResult(false, "连接桥接失败", 0);
        }
    }

    private String pollPath() {
        String foreground = ChromeUiHooks.hasForegroundActivity() ? "1" : "0";
        try {
            String pkg = URLEncoder.encode(hostPackage, "UTF-8");
            return "/poll?sid=" + URLEncoder.encode(config.sid(), "UTF-8")
                    + "&v=" + EXTENSION_VERSION + "&n=Chromix&fg=" + foreground + "&pkg=" + pkg;
        } catch (java.io.UnsupportedEncodingException impossible) {
            return "/poll?sid=" + config.sid() + "&v=" + EXTENSION_VERSION + "&n=Chromix&fg=" + foreground
                    + "&pkg=" + hostPackage;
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
        BridgeDiag.info("state " + state.name() + (detail.isEmpty() ? "" : " " + detail));
        publishStatus();
    }

    private synchronized void publishStatus() {
        BridgeStatus previous = status;
        BridgeStatus next = new BridgeStatus(state, detail, !config.token().isEmpty(), paired,
                bridgeOnline, extName, extVer, served, lastCommand, lastCommandAt,
                System.currentTimeMillis());
        status = next;
        if (previous != null && previous.state == next.state && previous.detail.equals(next.detail)) {
            return;
        }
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
                    running.set(false);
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
