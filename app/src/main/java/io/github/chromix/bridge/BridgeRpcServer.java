// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Token-protected loopback HTTP/JSON RPC server hosted inside Chrome.
 *
 * This is the B1 transport: dsh-go-browse-use posts commands straight to
 * {@code 127.0.0.1:8791/8794/8795} instead of long-polling the extension
 * protocol. Commands run one at a time on a dedicated worker; callers can
 * cancel queued work and repeated ids are answered from a small cache.
 */
public final class BridgeRpcServer {
    public interface Handler {
        /** Executes one command and returns an {ok, data|error} envelope. */
        JSONObject handle(String command, JSONObject args);
    }

    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final int RECENT_LIMIT = 128;
    private static final int RECENT_MAX_CHARS = 256 * 1024;
    private static final int LOG_LIMIT = 60;
    private static final int RPC_MAX_MS = 90_000;

    private final String channel;
    private final String version;
    private final String appVersion;
    private final Supplier<String> tokenSupplier;
    private final LongSupplier tokenExpiresAt;
    private final BooleanSupplier foreground;
    private final Handler handler;
    private final Object lock = new Object();
    private final Object acceptLock = new Object();
    private final ArrayDeque<Task> queue = new ArrayDeque<>();
    private final Map<String, JSONObject> recent = new LinkedHashMap<>(RECENT_LIMIT + 1, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) {
            return size() > RECENT_LIMIT;
        }
    };
    private final ArrayDeque<JSONObject> log = new ArrayDeque<>();
    private final AtomicLong served = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final long startedAt = System.currentTimeMillis();

    private volatile ServerSocket server;
    private volatile Thread worker;
    private volatile Thread acceptor;
    private volatile Task current;
    private volatile long lastCommandAt;
    private volatile String lastCommand = "";

    public BridgeRpcServer(String channel, String version, String appVersion,
                           Supplier<String> tokenSupplier,
                           LongSupplier tokenExpiresAt, BooleanSupplier foreground, Handler handler) {
        this.channel = channel == null ? "" : channel;
        this.version = version == null ? "" : version;
        this.appVersion = appVersion == null ? "" : appVersion;
        this.tokenSupplier = tokenSupplier;
        this.tokenExpiresAt = tokenExpiresAt;
        this.foreground = foreground;
        this.handler = handler;
    }

    public int start() throws IOException {
        return start(rpcPortForPackage(channel));
    }

    /** Binds an explicit port; tests use 0/another loopback port. */
    public int start(int port) throws IOException {
        synchronized (acceptLock) {
            if (server != null && !server.isClosed()) return server.getLocalPort();
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8);
            server = socket;
            running.set(true);
            worker = new Thread(this::runWorker, "chromix-rpc-worker");
            worker.setDaemon(true);
            worker.start();
            acceptor = new Thread(this::acceptLoop, "chromix-rpc-accept");
            acceptor.setDaemon(true);
            acceptor.start();
            return socket.getLocalPort();
        }
    }

    public int port() {
        ServerSocket value = server;
        return value == null ? -1 : value.getLocalPort();
    }

    public void close() {
        running.set(false);
        ServerSocket value;
        synchronized (acceptLock) {
            value = server;
            server = null;
        }
        if (value != null) {
            try {
                value.close();
            } catch (IOException ignored) {
                // Closing the loopback listener is best effort.
            }
        }
        List<Task> pending;
        synchronized (lock) {
            pending = new ArrayList<>(queue);
            queue.clear();
            lock.notifyAll();
        }
        for (Task task : pending) finishCancelled(task);
        Task active = current;
        if (active != null) finishCancelled(active);
        Thread w = worker;
        if (w != null) w.interrupt();
    }

    public static int rpcPortForPackage(String packageName) {
        /* 8792 belongs to dsh-go-workbuddy on this phone, so leave 8792/8793
         * alone and use the next free pair for Beta/Dev. */
        if ("com.chrome.beta".equals(packageName)) return 8794;
        if ("com.chrome.dev".equals(packageName)) return 8795;
        return 8791;
    }

    private void acceptLoop() {
        Thread self = Thread.currentThread();
        while (running.get() && acceptor == self) {
            ServerSocket value = server;
            if (value == null) break;
            try {
                Socket client = value.accept();
                Thread thread = new Thread(() -> handleClient(client), "chromix-rpc-client");
                thread.setDaemon(true);
                thread.start();
            } catch (IOException failure) {
                if (!running.get() || value.isClosed()) break;
            }
        }
    }

    private void runWorker() {
        Thread self = Thread.currentThread();
        /* When close()/start() quickly toggles the bridge, an older worker may
         * still be inside a slow handler. It must never consume tasks for the
         * new server generation alongside the new worker. */
        while (running.get() && worker == self) {
            Task task;
            synchronized (lock) {
                while (running.get() && queue.isEmpty()) {
                    try {
                        lock.wait();
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (!running.get()) return;
                task = queue.pollFirst();
            }
            if (task == null || task.result.isDone()) continue;
            current = task;
            long started = System.nanoTime();
            JSONObject response;
            try {
                response = handler.handle(task.cmd, task.args);
                if (response == null) response = failure("命令没有返回结果", "ERROR");
            } catch (Throwable failure) {
                response = failure(safeMessage(failure), "ERROR");
            }
            long elapsed = (System.nanoTime() - started) / 1_000_000L;
            set(response, "elapsedMs", elapsed);
            current = null;
            lastCommand = task.cmd;
            lastCommandAt = System.currentTimeMillis();
            if (task.result.complete(response)) {
                served.incrementAndGet();
                putRecent(task.id, response);
                record(task.cmd, response.optBoolean("ok", false), response.optString("code", ""), elapsed);
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(15000);
            InputStream input = new BufferedInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();
            Request request;
            try {
                request = readRequest(input);
            } catch (IOException failure) {
                send(output, 400, failure("bad request", "BAD_REQUEST"));
                return;
            }
            String path = request.path;
            if ("GET".equals(request.method) && "/health".equals(path)) {
                String auth = authorize(request);
                send(output, 200, auth == null ? authorized(health()) : publicHealth(auth));
                return;
            }
            if (!"POST".equals(request.method)) {
                send(output, 404, failure("not found", "NOT_FOUND"));
                return;
            }
            String auth = authorize(request);
            if (auth != null) {
                send(output, 403, authEnvelope(auth));
                return;
            }
            JSONObject body = request.json;
            if (body == null) {
                send(output, 400, failure("bad json", "BAD_REQUEST"));
                return;
            }
            if ("/rpc".equals(path)) {
                handleRpc(output, body);
                return;
            }
            if ("/cancel".equals(path)) {
                String id = body.optString("id", "");
                if (id.isEmpty()) {
                    send(output, 400, failure("id required", "BAD_REQUEST"));
                    return;
                }
                send(output, 200, cancel(id));
                return;
            }
            send(output, 404, failure("not found", "NOT_FOUND"));
        } catch (IOException ignored) {
            // The client may have gone away while a command was running.
        }
    }

    private void handleRpc(OutputStream output, JSONObject body) throws IOException {
        String id = body.optString("id", "");
        if (id.isEmpty()) id = Long.toHexString(System.nanoTime());
        String command = body.optString("cmd", "");
        if (command.isEmpty()) {
            send(output, 400, failure("cmd required", "BAD_REQUEST"));
            return;
        }
        JSONObject args = body.optJSONObject("args");
        if (args == null) args = new JSONObject();
        long timeout = Math.max(1000L, Math.min(body.optLong("timeout", 30_000L), RPC_MAX_MS));

        JSONObject cached;
        synchronized (lock) {
            cached = recent.get(id);
        }
        if (cached != null) {
            send(output, 200, cached);
            return;
        }

        Task task = new Task(id, command, args);
        synchronized (lock) {
            queue.addLast(task);
            lock.notifyAll();
        }
        JSONObject response;
        try {
            response = task.result.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            response = timeout(id, timeout);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            response = failure("已取消", "CANCELLED");
        } catch (Exception failure) {
            response = failure(safeMessage(failure), "ERROR");
        }
        ensureId(response, id);
        if (response.has("ok") && response.optBoolean("ok", false)) {
            send(output, 200, response);
        } else if ("TIMEOUT".equals(response.optString("code", ""))) {
            send(output, 504, response);
        } else {
            send(output, 200, response);
        }
    }

    private JSONObject timeout(String id, long timeout) {
        JSONObject response = failure("命令超时（" + timeout + "ms）", "TIMEOUT");
        set(response, "id", id);
        boolean queued = false;
        Task task = null;
        synchronized (lock) {
            Iterator<Task> it = queue.iterator();
            while (it.hasNext()) {
                Task item = it.next();
                if (id.equals(item.id)) {
                    task = item;
                    it.remove();
                    queued = true;
                    break;
                }
            }
        }
        if (task != null && queued) {
            /* Not delivered yet: complete it so the worker skips it, and
             * keep the timeout answer for duplicate ids. */
            putRecent(id, response);
            task.result.complete(response);
            record(task.cmd, false, "TIMEOUT", 0);
        }
        return response;
    }

    private void ensureId(JSONObject response, String id) {
        if (response != null && !response.has("id")) set(response, "id", id);
    }

    private JSONObject cancel(String id) {
        JSONObject out = set(new JSONObject(), "ok", true);
        Task task = null;
        boolean queued = false;
        synchronized (lock) {
            Iterator<Task> it = queue.iterator();
            while (it.hasNext()) {
                Task item = it.next();
                if (id.equals(item.id)) {
                    task = item;
                    it.remove();
                    queued = true;
                    break;
                }
            }
            if (task == null && current != null && id.equals(current.id)) task = current;
        }
        if (task == null) {
            return set(out, "cancelled", false);
        }
        boolean wasDone = task.result.isDone();
        finishCancelled(task);
        set(out, "cancelled", true);
        set(out, "queued", queued);
        set(out, "alreadyFinished", wasDone);
        return out;
    }

    private void finishCancelled(Task task) {
        JSONObject response = failure("命令已被取消", "CANCELLED");
        set(response, "cancelled", true);
        if (task.result.complete(response)) {
            task.cancelled = true;
            putRecent(task.id, response);
            record(task.cmd, false, "CANCELLED", 0);
        }
    }

    private void putRecent(String id, JSONObject response) {
        try {
            JSONObject stored = response.has("id") ? new JSONObject(response.toString()) : new JSONObject(response.toString());
            stored.put("id", id);
            if (stored.toString().length() > RECENT_MAX_CHARS) {
                stored = new JSONObject().put("id", id).put("ok", stored.optBoolean("ok", false))
                        .put("data", new JSONObject().put("note", "结果过大，重复命令未重放"));
            }
            synchronized (lock) {
                recent.put(id, stored);
            }
        } catch (Throwable ignored) {
            // Cache failure must not fail the command.
        }
    }

    private void record(String cmd, boolean ok, String code, long elapsedMs) {
        try {
            JSONObject entry = new JSONObject().put("at", java.time.Instant.now().toString())
                    .put("cmd", cmd).put("ok", ok ? "ok" : "fail")
                    .put("elapsedMs", elapsedMs);
            if (code != null && !code.isEmpty()) entry.put("note", code);
            synchronized (lock) {
                log.addFirst(entry);
                while (log.size() > LOG_LIMIT) log.removeLast();
            }
        } catch (Throwable ignored) {
            // Diagnostics must never break command execution.
        }
    }

    private JSONObject health() {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", true).put("name", "Chromix").put("channel", channel).put("pkg", channel)
                    .put("version", version).put("protocol", 1).put("appVersion", appVersion)
                    .put("foreground", foreground.getAsBoolean())
                    .put("served", served.get())
                    .put("busy", current != null || !queue.isEmpty())
                    .put("lastCommand", lastCommand)
                    .put("lastCommandAt", lastCommandAt)
                    .put("uptimeSec", (System.currentTimeMillis() - startedAt) / 1000);
            JSONArray entries = new JSONArray();
            synchronized (lock) {
                for (JSONObject entry : log) entries.put(entry);
            }
            out.put("log", entries);
        } catch (Throwable ignored) {
            // JSONObject.put only throws on non-finite numbers.
        }
        return out;
    }

    private JSONObject publicHealth(String authError) {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", true).put("name", "Chromix").put("pkg", channel)
                    .put("channel", channel).put("version", version).put("protocol", 1)
                    .put("appVersion", appVersion)
                    .put("foreground", foreground.getAsBoolean())
                    .put("served", served.get())
                    .put("busy", current != null || !queue.isEmpty())
                    .put("authorized", false).put("auth", authError == null ? "" : authError)
                    .put("uptimeSec", (System.currentTimeMillis() - startedAt) / 1000);
        } catch (Throwable ignored) {
            // JSONObject.put only throws on non-finite numbers.
        }
        return out;
    }

    private static JSONObject authorized(JSONObject health) {
        set(health, "authorized", true);
        set(health, "auth", "");
        return health;
    }

    private static JSONObject set(JSONObject obj, String key, Object value) {
        try {
            obj.put(key, value);
        } catch (Throwable ignored) {
            // Non-finite numbers cannot be placed in JSON; drop the field.
        }
        return obj;
    }

    private String authorize(Request request) {
        String expected = tokenSupplier == null ? null : tokenSupplier.get();
        if (expected == null || expected.isEmpty()) return "token-missing";
        long expires = tokenExpiresAt == null ? 0 : tokenExpiresAt.getAsLong();
        if (expires > 0 && System.currentTimeMillis() > expires) return "token-expired";
        String actual = request.headers.get("x-bb-token");
        if (actual == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
            return "bad-token";
        }
        return null;
    }

    private static JSONObject authEnvelope(String reason) {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", false).put("error", reason).put("code", "AUTH").put("auth", reason);
        } catch (Throwable ignored) {
            // Non-finite values are never inserted.
        }
        return out;
    }

    private static JSONObject failure(String message, String code) {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", false).put("error", message == null ? "unknown" : message);
            if (code != null) out.put("code", code);
        } catch (Throwable ignored) {
            // Non-finite values are never inserted.
        }
        return out;
    }

    private static String safeMessage(Throwable failure) {
        String message = failure == null ? "" : failure.getMessage();
        return message == null || message.isEmpty() ? String.valueOf(failure) : message;
    }

    private static final class Task {
        final String id;
        final String cmd;
        final JSONObject args;
        final CompletableFuture<JSONObject> result = new CompletableFuture<>();
        volatile boolean cancelled;

        Task(String id, String cmd, JSONObject args) {
            this.id = id;
            this.cmd = cmd;
            this.args = args;
        }
    }

    private static final class Request {
        String method = "";
        String path = "";
        final Map<String, String> headers = new LinkedHashMap<>();
        JSONObject json;
    }

    private static Request readRequest(InputStream input) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        byte[] marker = {'\r', '\n', '\r', '\n'};
        int value;
        while ((value = input.read()) != -1) {
            head.write(value);
            if (head.size() > MAX_HEADER_BYTES) throw new IOException("headers too large");
            if (value == marker[matched]) {
                matched++;
                if (matched == marker.length) break;
            } else {
                matched = value == '\r' ? 1 : 0;
            }
        }
        if (matched != marker.length) throw new IOException("incomplete headers");
        String rawHead = head.toString(StandardCharsets.ISO_8859_1.name());
        String[] lines = rawHead.split("\r\n");
        if (lines.length == 0) throw new IOException("empty request");
        String[] requestLine = lines[0].split(" ");
        if (requestLine.length < 2) throw new IOException("bad request line");
        Request request = new Request();
        request.method = requestLine[0].toUpperCase(Locale.ROOT);
        request.path = requestLine[1];
        int query = request.path.indexOf('?');
        if (query >= 0) request.path = request.path.substring(0, query);
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            request.headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    line.substring(colon + 1).trim());
        }
        String transfer = request.headers.get("transfer-encoding");
        if (transfer != null && !transfer.isEmpty()) throw new IOException("chunked body unsupported");
        int length = 0;
        String header = request.headers.get("content-length");
        if (header != null && !header.isEmpty()) {
            try {
                length = Integer.parseInt(header);
            } catch (NumberFormatException failure) {
                throw new IOException("bad content-length");
            }
        }
        if (length < 0 || length > MAX_BODY_BYTES) throw new IOException("body too large");
        if (length > 0) {
            byte[] body = readExactly(input, length);
            String text = new String(body, StandardCharsets.UTF_8);
            try {
                request.json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (Throwable failure) {
                throw new IOException("bad json");
            }
        } else if ("POST".equals(request.method)) {
            request.json = new JSONObject();
        }
        return request;
    }

    private static byte[] readExactly(InputStream input, int length) throws IOException {
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(out, offset, length - offset);
            if (read < 0) throw new IOException("truncated body");
            offset += read;
        }
        return out;
    }

    private static void send(OutputStream output, int status, JSONObject body) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.toString().getBytes(StandardCharsets.UTF_8);
        String reason = switch (status) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 504 -> "Gateway Timeout";
            default -> "Error";
        };
        String header = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + payload.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        output.write(header.getBytes(StandardCharsets.US_ASCII));
        output.write(payload);
        output.flush();
        output.close();
    }
}
