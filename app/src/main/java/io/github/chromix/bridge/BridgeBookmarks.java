// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Pure bookmark-file parsing and filtering, kept free of Android dependencies for unit tests. */
final class BridgeBookmarks {
    private BridgeBookmarks() { }

    static JSONObject search(String json, String query, int max) throws BridgeCommandException {
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception failure) {
            throw new BridgeCommandException("书签文件不是有效的 JSON", failure);
        }
        JSONObject roots = root.optJSONObject("roots");
        if (roots == null) throw new BridgeCommandException("书签文件没有 roots");
        List<JSONObject> all = new ArrayList<>();
        Iterator<String> keys = roots.keys();
        while (keys.hasNext()) collect(roots.opt(keys.next()), all);
        String needle = query == null ? "" : query.toLowerCase(Locale.ROOT);
        if (!needle.isEmpty()) {
            all.removeIf(item -> !item.optString("title").toLowerCase(Locale.ROOT).contains(needle)
                    && !item.optString("url").toLowerCase(Locale.ROOT).contains(needle));
        }
        all.sort(Comparator.comparingLong((JSONObject item) -> item.optLong("_added", 0)).reversed());
        JSONArray items = new JSONArray();
        for (int i = 0; i < all.size() && i < max; i++) {
            JSONObject item = all.get(i);
            item.remove("_added");
            items.put(item);
        }
        try {
            return new JSONObject().put("count", items.length()).put("items", items);
        } catch (Exception failure) {
            throw new BridgeCommandException("生成书签结果失败", failure);
        }
    }

    private static void collect(Object nodeValue, List<JSONObject> out) {
        if (!(nodeValue instanceof JSONObject)) return;
        JSONObject node = (JSONObject) nodeValue;
        if ("url".equals(node.optString("type"))) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", node.optString("id", ""));
                item.put("title", node.optString("name", ""));
                item.put("url", node.optString("url", ""));
                item.put("_added", parseLong(node.optString("date_added", "0")));
            } catch (Exception ignored) { }
            out.add(item);
            return;
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) for (int i = 0; i < children.length(); i++) collect(children.opt(i), out);
    }

    private static long parseLong(String value) {
        try { return Long.parseLong(value); } catch (NumberFormatException ignored) { return 0; }
    }
}
