package io.github.chromix.bridge;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BridgeRpcServerTest {
    @Test
    public void channelPortsAreSeparated() {
        assertEquals(8791, BridgeRpcServer.rpcPortForPackage("com.android.chrome"));
        assertEquals(8794, BridgeRpcServer.rpcPortForPackage("com.chrome.beta"));
        assertEquals(8795, BridgeRpcServer.rpcPortForPackage("com.chrome.dev"));
    }

    @Test
    public void healthRequiresTokenAndReportsForeground() throws Exception {
        AtomicBoolean foreground = new AtomicBoolean(false);
        AtomicReference<String> token = new AtomicReference<>("tok-1");
        BridgeRpcServer server = new BridgeRpcServer("com.android.chrome", "1.16.0", "0.4.126",
                token::get, () -> 0L, foreground::get,
                (cmd, args) -> ok("pong"));
        try {
            int port = server.start(0);
            Response publicHealth = request(port, "GET", "/health", null, null);
            assertEquals(200, publicHealth.status);
            assertFalse(publicHealth.json.getBoolean("authorized"));
            assertEquals("Chromix", publicHealth.json.getString("name"));
            assertEquals("com.android.chrome", publicHealth.json.getString("pkg"));
            assertEquals("0.4.126", publicHealth.json.getString("appVersion"));
            assertEquals("1.16.0", publicHealth.json.getString("version"));

            Response authorized = request(port, "GET", "/health", "tok-1", null);
            assertEquals(200, authorized.status);
            assertTrue(authorized.json.getBoolean("authorized"));
            assertEquals("com.android.chrome", authorized.json.getString("pkg"));
            assertFalse(authorized.json.getBoolean("foreground"));

            foreground.set(true);
            Response foregroundHealth = request(port, "GET", "/health", "tok-1", null);
            assertTrue(foregroundHealth.json.getBoolean("foreground"));

            Response wrongToken = request(port, "GET", "/health", "nope", null);
            assertEquals(200, wrongToken.status);
            assertFalse(wrongToken.json.getBoolean("authorized"));
        } finally {
            server.close();
        }
    }

    @Test
    public void rpcExecutesAuthorizesAndDeduplicates() throws Exception {
        AtomicReference<String> token = new AtomicReference<>("tok-2");
        AtomicLong clock = new AtomicLong(0);
        BridgeRpcServer server = new BridgeRpcServer("com.chrome.beta", "1.16.0", "0.4.126",
                token::get, clock::get, () -> true,
                (cmd, args) -> ok(cmd, args.optInt("n", 0)));
        try {
            int port = server.start(0);
            JSONObject body = new JSONObject().put("id", "one").put("cmd", "page.text")
                    .put("args", new JSONObject().put("n", 42)).put("timeout", 5000);
            Response first = request(port, "POST", "/rpc", "tok-2", body);
            assertEquals(200, first.status);
            assertTrue(first.json.getBoolean("ok"));
            assertEquals("page.text", first.json.getJSONObject("data").getString("echo"));
            assertEquals(42, first.json.getJSONObject("data").getInt("n"));

            Response duplicate = request(port, "POST", "/rpc", "tok-2", body);
            assertEquals(200, duplicate.status);
            assertTrue(duplicate.json.getBoolean("ok"));
            assertEquals("page.text", duplicate.json.getJSONObject("data").getString("echo"));

            Response unauthorized = request(port, "POST", "/rpc", null, body);
            assertEquals(403, unauthorized.status);
            assertEquals("AUTH", unauthorized.json.getString("code"));

            Response wrongToken = request(port, "POST", "/rpc", "bad", body);
            assertEquals(403, wrongToken.status);

            token.set("");
            Response noToken = request(port, "POST", "/rpc", "tok-2", new JSONObject().put("id", "two").put("cmd", "tabs.list"));
            assertEquals(403, noToken.status);
            assertEquals("token-missing", noToken.json.getString("auth"));
        } finally {
            server.close();
        }
    }

    @Test
    public void expiredTokenIsRejected() throws Exception {
        AtomicLong clock = new AtomicLong(1000L);
        BridgeRpcServer server = new BridgeRpcServer("com.android.chrome", "1.16.0", "0.4.126",
                () -> "tok-3", () -> 2000L, () -> false,
                (cmd, args) -> ok(null));
        try {
            int port = server.start(0);
            Response response = request(port, "POST", "/rpc", "tok-3",
                    new JSONObject().put("id", "expired").put("cmd", "tabs.list"));
            assertEquals(403, response.status);
            assertEquals("token-expired", response.json.getString("auth"));
            clock.set(0L);
        } finally {
            server.close();
        }
    }

    @Test
    public void queuedCommandCanBeCancelledBeforeExecution() throws Exception {
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger executed = new java.util.concurrent.atomic.AtomicInteger();
        BridgeRpcServer server = new BridgeRpcServer("com.android.chrome", "1.16.0", "0.4.126",
                () -> "tok-4", () -> 0L, () -> true,
                (cmd, args) -> {
                    executed.incrementAndGet();
                    started.countDown();
                    try {
                        release.await(3, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return ok(null);
                });
        try {
            int port = server.start(0);
            java.util.concurrent.CompletableFuture<Response> first = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return request(port, "POST", "/rpc", "tok-4",
                            new JSONObject().put("id", "first").put("cmd", "page.wait").put("timeout", 5000));
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
            assertTrue(started.await(3, java.util.concurrent.TimeUnit.SECONDS));
            java.util.concurrent.CompletableFuture<Response> second = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return request(port, "POST", "/rpc", "tok-4",
                            new JSONObject().put("id", "second").put("cmd", "page.text").put("timeout", 5000));
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
            Thread.sleep(100);
            Response cancelled = request(port, "POST", "/cancel", "tok-4",
                    new JSONObject().put("id", "second"));
            assertEquals(200, cancelled.status);
            assertTrue(cancelled.json.getBoolean("cancelled"));
            Response secondResult = second.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(secondResult.json.getBoolean("ok"));
            assertEquals("CANCELLED", secondResult.json.getString("code"));
            release.countDown();
            Response firstResult = first.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(firstResult.json.getBoolean("ok"));
            /* Only the first command reached the executor. */
            assertEquals(1, executed.get());
        } finally {
            server.close();
        }
    }

    @Test
    public void commandTimeoutDoesNotLeaveQueuedWork() throws Exception {
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger executed = new java.util.concurrent.atomic.AtomicInteger();
        BridgeRpcServer server = new BridgeRpcServer("com.android.chrome", "1.16.0", "0.4.126",
                () -> "tok-5", () -> 0L, () -> true,
                (cmd, args) -> {
                    executed.incrementAndGet();
                    if ("slow".equals(cmd)) {
                        try {
                            release.await(3, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return ok(null);
                });
        try {
            int port = server.start(0);
            java.util.concurrent.CompletableFuture<Response> slow = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return request(port, "POST", "/rpc", "tok-5",
                            new JSONObject().put("id", "slow").put("cmd", "slow").put("timeout", 1000));
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
            Thread.sleep(100);
            java.util.concurrent.CompletableFuture<Response> queued = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return request(port, "POST", "/rpc", "tok-5",
                            new JSONObject().put("id", "queued").put("cmd", "queued").put("timeout", 1000));
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
            Response timeout = slow.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(504, timeout.status);
            assertEquals("TIMEOUT", timeout.json.getString("code"));
            Response queuedTimeout = queued.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(504, queuedTimeout.status);
            release.countDown();
            Thread.sleep(200);
            /* The timed-out queued request must never run. */
            assertEquals(1, executed.get());
        } finally {
            server.close();
        }
    }

    private static JSONObject ok(String pong) {
        JSONObject data = new JSONObject();
        try {
            data.put("pong", true);
            if (!"pong".equals(pong)) data.put("echo", pong);
            return new JSONObject().put("ok", true).put("data", data);
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    private static JSONObject ok(String echo, int n) {
        JSONObject data = new JSONObject();
        try {
            data.put("echo", echo).put("n", n);
            return new JSONObject().put("ok", true).put("data", data);
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    private static final class Response {
        final int status;
        final JSONObject json;

        Response(int status, JSONObject json) {
            this.status = status;
            this.json = json;
        }
    }

    private static Response request(int port, String method, String path, String token, JSONObject body)
            throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(8000);
            byte[] payload = body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8);
            StringBuilder head = new StringBuilder();
            head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                    .append("Host: 127.0.0.1:").append(port).append("\r\n")
                    .append("Connection: close\r\n");
            if (token != null) head.append("x-bb-token: ").append(token).append("\r\n");
            if (payload != null) {
                head.append("Content-Type: application/json\r\n")
                        .append("Content-Length: ").append(payload.length).append("\r\n");
            }
            head.append("\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            if (payload != null) out.write(payload);
            out.flush();
            InputStream input = socket.getInputStream();
            String raw = new String(readAll(input), StandardCharsets.UTF_8);
            int split = raw.indexOf("\r\n\r\n");
            String responseHead = split >= 0 ? raw.substring(0, split) : raw;
            String bodyText = split >= 0 ? raw.substring(split + 4) : "";
            int status = 0;
            String[] firstLine = responseHead.split("\r\n", 2)[0].split(" ");
            if (firstLine.length > 1) status = Integer.parseInt(firstLine[1]);
            JSONObject json = null;
            if (!bodyText.isEmpty()) {
                try {
                    json = new JSONObject(bodyText);
                } catch (Exception ignored) {
                    // The assertions report missing JSON.
                }
            }
            return new Response(status, json);
        }
    }

    private static byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }
}
