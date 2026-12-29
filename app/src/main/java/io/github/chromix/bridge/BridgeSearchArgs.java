// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONObject;

/** Normalizes search arguments: the browser tool sends text/limit, raw callers use q/max. */
final class BridgeSearchArgs {
    private BridgeSearchArgs() { }

    static String query(JSONObject args) {
        String query = args.optString("q", "");
        return query.isEmpty() ? args.optString("text", "") : query;
    }

    static int max(JSONObject args, int fallback, int cap) {
        int max = args.optInt("max", 0);
        if (max <= 0) max = args.optInt("limit", 0);
        if (max <= 0) max = fallback;
        return Math.max(1, Math.min(max, cap));
    }
}
