// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal HTTP/1.1 client for the bridge's loopback endpoint.
 *
 * The bridge is an ordinary Node HTTP server; using a raw socket avoids Android's
 * cleartext-traffic policy applying to a Java HTTP client inside the Chrome process.
 */
final class BridgeHttp {
    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_BODY_BYTES = 32 * 1024 * 1024;

    static final class Response {
        final int status;
        final JSONObject json;
        final String text;

        Response(int status, JSONObject json, String text) {
            this.status = status;
            this.json = json;
            this.text = text == null ? "" : text;
        }

        String error() {
            if (json != null) {
                String value = json.optString("error", "");
                if (!value.isEmpty()) return value;
            }
            return status == 0 ? "连接失败" : "HTTP " + status;
        }
    }

    private final int port;
    /* Only the long poll may be cut short for foreground refreshes. A shared
     * "active socket" would also abort /result, /pair or /rotate requests that
     * happen to be in flight when Chrome changes Activity. */
    private final Set<Socket> pollSockets = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    BridgeHttp(int port) {
        this.port = port > 0 && port < 65536 ? port : 8790;
    }

    Response get(String path, String token, String origin, int timeoutMs) throws IOException {
        return request("GET", path, null, token, origin, timeoutMs);
    }

    Response post(String path, JSONObject body, String token, String origin, int timeoutMs) throws IOException {
        return request("POST", path, body == null ? new JSONObject() : body, token, origin, timeoutMs);
    }

    private Response request(String method, String path, JSONObject body, String token,
                             String origin, int timeoutMs) throws IOException {
        int timeout = Math.max(1000, timeoutMs);
        byte[] payload = body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8);
        Socket active = new Socket();
        boolean poll = "GET".equalsIgnoreCase(method) && path != null && path.startsWith("/poll");
        if (poll) pollSockets.add(active);
        try (Socket socket = active) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), Math.min(timeout, 2500));
            socket.setSoTimeout(timeout);
            OutputStream out = socket.getOutputStream();
            StringBuilder head = new StringBuilder();
            head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                    .append("Host: 127.0.0.1:").append(port).append("\r\n")
                    .append("Connection: close\r\n")
                    .append("Accept: application/json\r\n")
                    .append("User-Agent: chromix-bridge/1\r\n");
            if (token != null && !token.isEmpty()) {
                head.append("x-bb-token: ").append(token).append("\r\n");
            }
            if (origin != null && !origin.isEmpty()) {
                head.append("Origin: ").append(origin).append("\r\n");
            }
            if (payload != null) {
                head.append("Content-Type: application/json\r\n")
                        .append("Content-Length: ").append(payload.length).append("\r\n");
            }
            head.append("\r\n");
            out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            if (payload != null) out.write(payload);
            out.flush();
            return read(socket.getInputStream());
        } finally {
            if (poll) pollSockets.remove(active);
        }
    }

    /** Closes only in-flight /poll sockets so a wake-up can restart the poll loop without cutting off other requests. */
    void abortPoll() {
        for (Socket socket : pollSockets) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private static Response read(InputStream input) throws IOException {
        ByteArrayOutputStream headerBytes = new ByteArrayOutputStream();
        byte[] marker = {'\r', '\n', '\r', '\n'};
        int matched = 0;
        int value;
        while ((value = input.read()) != -1) {
            headerBytes.write(value);
            if (value == marker[matched]) {
                matched++;
                if (matched == marker.length) break;
            } else {
                matched = value == '\r' ? 1 : 0;
            }
            if (headerBytes.size() > MAX_HEADER_BYTES) throw new IOException("响应头过大");
        }
        if (matched != marker.length) throw new IOException("连接已关闭");
        String header = headerBytes.toString(StandardCharsets.ISO_8859_1.name());
        String[] lines = header.split("\r\n");
        if (lines.length == 0) throw new IOException("空响应");
        String[] statusLine = lines[0].split(" ");
        if (statusLine.length < 2) throw new IOException("无效响应行");
        int status;
        try {
            status = Integer.parseInt(statusLine[1]);
        } catch (NumberFormatException failure) {
            throw new IOException("无效 HTTP 状态", failure);
        }
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    lines[i].substring(colon + 1).trim());
        }
        byte[] body;
        if (status == 204 || status == 304) {
            body = new byte[0];
        } else if (headers.getOrDefault("transfer-encoding", "").toLowerCase(Locale.ROOT).contains("chunked")) {
            body = readChunked(input);
        } else if (headers.containsKey("content-length")) {
            int length;
            try {
                length = Integer.parseInt(headers.get("content-length").trim());
            } catch (NumberFormatException failure) {
                throw new IOException("无效 Content-Length", failure);
            }
            if (length < 0 || length > MAX_BODY_BYTES) throw new IOException("响应体过大");
            body = readExactly(input, length);
        } else {
            body = readToEnd(input);
        }
        String text = new String(body, StandardCharsets.UTF_8);
        JSONObject json = null;
        if (!text.isEmpty()) {
            try {
                json = new JSONObject(text);
            } catch (org.json.JSONException ignored) {
                // Error pages and isolated test servers may return plain text.
            }
        }
        return new Response(status, json, text);
    }

    private static byte[] readExactly(InputStream input, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(data, offset, length - offset);
            if (read < 0) throw new IOException("响应体不完整");
            offset += read;
        }
        return data;
    }

    private static byte[] readToEnd(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (out.size() + read > MAX_BODY_BYTES) throw new IOException("响应体过大");
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static byte[] readChunked(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String line = readLine(input);
            int semicolon = line.indexOf(';');
            String sizeText = (semicolon >= 0 ? line.substring(0, semicolon) : line).trim();
            int size;
            try {
                size = Integer.parseInt(sizeText, 16);
            } catch (NumberFormatException failure) {
                throw new IOException("无效 chunk 长度", failure);
            }
            if (size == 0) {
                // Consume the optional trailer section.
                while (!readLine(input).isEmpty()) {
                    // no-op
                }
                return out.toByteArray();
            }
            if (size < 0 || out.size() + size > MAX_BODY_BYTES) throw new IOException("响应体过大");
            out.write(readExactly(input, size));
            readLine(input);
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') break;
            if (value != '\r') out.write(value);
            if (out.size() > MAX_HEADER_BYTES) throw new IOException("响应行过长");
        }
        return out.toString(StandardCharsets.ISO_8859_1.name());
    }
}
