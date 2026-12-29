// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * In-memory bridge diagnostics. The shape matches the dsh-go-browse-use
 * extension's diag.log/diag.clear replies, and lines never contain command
 * arguments, URLs or page content.
 */
final class BridgeDiag {
    private static final int MAX = 200;
    private static final ArrayDeque<JSONObject> LINES = new ArrayDeque<>();

    private BridgeDiag() { }

    static synchronized void log(String level, String message) {
        try {
            String text = message == null ? "" : message;
            if (text.length() > 300) text = text.substring(0, 300);
            JSONObject line = new JSONObject();
            line.put("t", Instant.ofEpochMilli(System.currentTimeMillis()).toString());
            line.put("level", level == null ? "info" : level);
            line.put("msg", text);
            LINES.addLast(line);
            while (LINES.size() > MAX) LINES.removeFirst();
        } catch (Throwable ignored) {
            // Diagnostics must never break the bridge loop.
        }
    }

    static void info(String message) { log("info", message); }

    static void warn(String message) { log("warn", message); }

    static synchronized JSONObject read(int limit) throws Exception {
        int cap = limit <= 0 ? 80 : Math.min(limit, MAX);
        JSONArray out = new JSONArray();
        int skip = Math.max(0, LINES.size() - cap);
        int index = 0;
        for (Iterator<JSONObject> it = LINES.iterator(); it.hasNext(); ) {
            JSONObject line = it.next();
            if (index++ >= skip) out.put(line);
        }
        return new JSONObject().put("total", LINES.size()).put("lines", out);
    }

    static synchronized JSONObject clear() throws Exception {
        LINES.clear();
        return new JSONObject().put("ok", true);
    }
}
