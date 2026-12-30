package io.github.chromix.bridge;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class BridgeHttpTest {
    @Test
    public void sendsTokenAndOriginAndParsesJsonAnd204() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> first = accept(server, 200, "{\"paired\":0}");
            BridgeHttp http = new BridgeHttp(server.getLocalPort());
            BridgeHttp.Response response = http.get("/health", "tok-1", "chrome-extension://test", 3000);
            assertEquals(200, response.status);
            assertNotNull(response.json);
            assertEquals(0, response.json.getInt("paired"));
            String request = first.get(3, TimeUnit.SECONDS);
            assertTrue(request.startsWith("GET /health HTTP/1.1\r\n"));
            assertTrue(request.contains("x-bb-token: tok-1\r\n"));
            assertTrue(request.contains("Origin: chrome-extension://test\r\n"));

            CompletableFuture<String> second = accept(server, 204, "");
            BridgeHttp.Response empty = http.get("/poll", "tok-2", null, 3000);
            assertEquals(204, empty.status);
            assertTrue(empty.text.isEmpty());
            assertTrue(second.get(3, TimeUnit.SECONDS).contains("x-bb-token: tok-2\r\n"));
        }
    }

    @Test
    public void postsJsonWithContentLength() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> requestFuture = accept(server, 200, "{\"ok\":true}");
            BridgeHttp http = new BridgeHttp(server.getLocalPort());
            BridgeHttp.Response response = http.post("/pair",
                    new org.json.JSONObject().put("code", "123456"), null, null, 3000);
            assertEquals(200, response.status);
            assertTrue(response.json.getBoolean("ok"));
            String request = requestFuture.get(3, TimeUnit.SECONDS);
            assertTrue(request.startsWith("POST /pair HTTP/1.1\r\n"));
            assertTrue(request.contains("Content-Type: application/json\r\n"));
            assertTrue(request.contains("\r\n\r\n{\"code\":\"123456\"}"));
        }
    }

    @Test
    public void rejectsMalformedChunkedBody() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
                try (Socket socket = server.accept()) {
                    readRequest(socket.getInputStream());
                    String response = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                            + "zz\r\nabc\r\n";
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                } catch (IOException ignored) {
                    // The assertion below observes the client failure.
                }
            });
            BridgeHttp http = new BridgeHttp(server.getLocalPort());
            try {
                http.get("/health", null, null, 3000);
                throw new AssertionError("expected malformed chunk failure");
            } catch (IOException expected) {
                assertNotNull(expected.getMessage());
            }
            writer.get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    public void abortPollLeavesPairingRequestAlone() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> received = new CompletableFuture<>();
            CompletableFuture<Void> release = new CompletableFuture<>();
            CompletableFuture<Void> serverDone = CompletableFuture.runAsync(() -> {
                try (Socket socket = server.accept()) {
                    readRequest(socket.getInputStream());
                    received.complete(null);
                    release.get(3, TimeUnit.SECONDS);
                    sendJson(socket, 200, "{\"ok\":true}");
                } catch (Exception failure) {
                    throw new CompletionException(failure);
                }
            });
            try {
                BridgeHttp http = new BridgeHttp(server.getLocalPort());
                org.json.JSONObject body = new org.json.JSONObject().put("code", "123456");
                CompletableFuture<BridgeHttp.Response> response = CompletableFuture.supplyAsync(() -> {
                    try {
                        return http.post("/pair", body, null, null, 3000);
                    } catch (IOException failure) {
                        throw new CompletionException(failure);
                    }
                });
                received.get(3, TimeUnit.SECONDS);
                http.abortPoll();
                release.complete(null);
                BridgeHttp.Response paired = response.get(3, TimeUnit.SECONDS);
                assertEquals(200, paired.status);
                assertNotNull(paired.json);
                assertTrue(paired.json.getBoolean("ok"));
                serverDone.get(3, TimeUnit.SECONDS);
            } finally {
                release.complete(null);
            }
        }
    }

    @Test
    public void abortPollClosesHangingPoll() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Socket> accepted = CompletableFuture.supplyAsync(() -> {
                try {
                    Socket socket = server.accept();
                    readRequest(socket.getInputStream());
                    return socket;
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            });
            BridgeHttp http = new BridgeHttp(server.getLocalPort());
            CompletableFuture<BridgeHttp.Response> response = CompletableFuture.supplyAsync(() -> {
                try {
                    return http.get("/poll?sid=test&fg=1", null, null, 3000);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            });
            try (Socket held = accepted.get(3, TimeUnit.SECONDS)) {
                http.abortPoll();
                try {
                    response.get(3, TimeUnit.SECONDS);
                    throw new AssertionError("expected hanging poll to fail");
                } catch (ExecutionException expected) {
                    assertTrue(expected.getCause() instanceof IOException);
                }
            }
        }
    }

    private static void sendJson(Socket socket, int status, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + " OK\r\n"
                + "Content-Length: " + payload.length + "\r\nConnection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(payload);
        out.flush();
    }

    private static CompletableFuture<String> accept(ServerSocket server, int status, String body) {
        return CompletableFuture.supplyAsync(() -> {
            try (Socket socket = server.accept()) {
                String request = readRequest(socket.getInputStream());
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                String header = "HTTP/1.1 " + status + (status == 204 ? " No Content" : " OK")
                        + "\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n";
                OutputStream out = socket.getOutputStream();
                out.write(header.getBytes(StandardCharsets.US_ASCII));
                out.write(payload);
                out.flush();
                return request;
            } catch (IOException failure) {
                throw new RuntimeException(failure);
            }
        });
    }

    private static String readRequest(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int matched = 0;
        byte[] marker = {'\r', '\n', '\r', '\n'};
        int value;
        while ((value = input.read()) != -1) {
            out.write(value);
            if (value == marker[matched]) {
                matched++;
                if (matched == marker.length) break;
            } else {
                matched = value == '\r' ? 1 : 0;
            }
        }
        String header = out.toString(StandardCharsets.ISO_8859_1.name());
        int length = 0;
        for (String line : header.split("\r\n")) {
            if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                length = Integer.parseInt(line.substring(15).trim());
            }
        }
        byte[] body = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(body, offset, length - offset);
            if (read < 0) break;
            offset += read;
        }
        return header + new String(body, StandardCharsets.UTF_8);
    }
}
