// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Read-only Chrome history and bookmarks lookups for the bridge. */
final class BridgeSearch {
    private static final long WEBKIT_EPOCH_OFFSET_MS = 11644473600000L;
    /** Newer Android Chrome stores bookmarks in AccountBookmarks; older builds use Bookmarks. */
    private static final String[] BOOKMARK_FILES = {"AccountBookmarks", "Bookmarks"};

    private BridgeSearch() { }

    static JSONObject historySearch(Context context, JSONObject args) throws Exception {
        String query = args.optString("q", "");
        int max = Math.max(1, Math.min(args.optInt("max", 30), 200));
        File database = profileFile(context, "History");
        if (database == null) throw new BridgeCommandException("找不到 Chrome 历史记录数据库"
                + "（" + profileRoot(context).getAbsolutePath() + "）");
        SQLiteDatabase db = null;
        Cursor cursor = null;
        try {
            db = SQLiteDatabase.openDatabase(database.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY);
            String pattern = "%" + query + "%";
            cursor = db.rawQuery(
                    "SELECT url, title, last_visit_time, visit_count FROM urls "
                            + "WHERE title LIKE ? OR url LIKE ? "
                            + "ORDER BY last_visit_time DESC LIMIT ?",
                    new String[]{pattern, pattern, String.valueOf(max)});
            JSONArray items = new JSONArray();
            while (cursor.moveToNext()) {
                JSONObject item = new JSONObject()
                        .put("title", cursor.getString(1) == null ? "" : cursor.getString(1))
                        .put("url", cursor.getString(0) == null ? "" : cursor.getString(0))
                        .put("visitCount", cursor.getInt(3));
                long visit = cursor.getLong(2);
                if (visit > 0) item.put("lastVisitTime", visit / 1000 - WEBKIT_EPOCH_OFFSET_MS);
                items.put(item);
            }
            BridgeDiag.info("history.search path=" + database.getAbsolutePath() + " count=" + items.length());
            return new JSONObject().put("count", items.length()).put("items", items);
        } catch (Exception failure) {
            throw new BridgeCommandException("读取 Chrome 历史记录失败：" + message(failure), failure);
        } finally {
            if (cursor != null) try { cursor.close(); } catch (Throwable ignored) { }
            if (db != null) try { db.close(); } catch (Throwable ignored) { }
        }
    }

    static JSONObject bookmarksSearch(Context context, JSONObject args) throws Exception {
        String query = args.optString("q", "");
        int max = Math.max(1, Math.min(args.optInt("max", 30), 100));
        List<File> candidates = new ArrayList<>();
        for (String name : BOOKMARK_FILES) {
            File candidate = profileFile(context, name);
            if (candidate != null) candidates.add(candidate);
        }
        if (candidates.isEmpty()) {
            String probe = probeBookmarkCandidates(context);
            BridgeDiag.info("bookmarks probe" + probe);
            throw new BridgeCommandException("找不到 Chrome 书签文件（"
                    + profileRoot(context).getAbsolutePath() + "）" + probe
                    + " files:" + inventory(context, 1400));
        }
        Exception lastFailure = null;
        for (File bookmarks : candidates) {
            try {
                return searchBookmarkFile(bookmarks, query, max);
            } catch (Exception failure) {
                lastFailure = failure;
                BridgeDiag.warn("bookmarks " + bookmarks.getName() + " unreadable: " + message(failure));
            }
        }
        throw new BridgeCommandException("读取 Chrome 书签失败：" + message(lastFailure), lastFailure);
    }

    private static JSONObject searchBookmarkFile(File bookmarks, String query, int max) throws Exception {
        JSONObject root = new JSONObject(readUtf8(bookmarks));
        JSONObject roots = root.optJSONObject("roots");
        if (roots == null) throw new BridgeCommandException("书签文件没有 roots：" + bookmarks.getName());
        List<JSONObject> all = new ArrayList<>();
        java.util.Iterator<String> keys = roots.keys();
        while (keys.hasNext()) collectBookmarks(roots.opt(keys.next()), all);
        if (!query.isEmpty()) {
            String needle = query.toLowerCase(java.util.Locale.ROOT);
            all.removeIf(item -> !item.optString("title").toLowerCase(java.util.Locale.ROOT).contains(needle)
                    && !item.optString("url").toLowerCase(java.util.Locale.ROOT).contains(needle));
        }
        all.sort(Comparator.comparingLong((JSONObject item) -> item.optLong("_added", 0)).reversed());
        JSONArray items = new JSONArray();
        for (int i = 0; i < all.size() && i < max; i++) {
            JSONObject item = all.get(i);
            item.remove("_added");
            items.put(item);
        }
        BridgeDiag.info("bookmarks.search path=" + bookmarks.getAbsolutePath() + " count=" + items.length());
        return new JSONObject().put("count", items.length()).put("items", items);
    }

    private static void collectBookmarks(Object nodeValue, List<JSONObject> out) {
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
        if (children != null) for (int i = 0; i < children.length(); i++) collectBookmarks(children.opt(i), out);
    }

    private static long parseLong(String value) {
        try { return Long.parseLong(value); } catch (NumberFormatException ignored) { return 0; }
    }

    private static File profileFile(Context context, String name) {
        File base = profileRoot(context);
        if (base == null) return null;
        File direct = new File(new File(base, "Default"), name);
        if (direct.isFile()) return direct;
        File[] dirs = base.listFiles();
        if (dirs != null) for (File dir : dirs) {
            File candidate = new File(dir, name);
            if (candidate.isFile()) return candidate;
        }
        return null;
    }

    private static File profileRoot(Context context) {
        File data = new File(context.getDataDir(), "app_chrome");
        if (data.isDirectory()) return data;
        // Context.getDir prepends "app_": getDir("chrome") == <dataDir>/app_chrome.
        return context.getDir("chrome", Context.MODE_PRIVATE);
    }

    private static String inventory(Context context, int limit) {
        StringBuilder out = new StringBuilder(" [");
        scanNames(profileRoot(context), 0, out);
        out.append(']');
        return out.length() > limit ? out.substring(0, limit) + "…" : out.toString();
    }

    private static void scanNames(File dir, int depth, StringBuilder out) {
        if (depth > 3 || out.length() > 3800) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            out.append(file.getName());
            if (file.isDirectory()) out.append('/');
            else out.append('(').append(file.length()).append(')');
            out.append(';');
            if (file.isDirectory()) scanNames(file, depth + 1, out);
        }
    }

    private static String probeBookmarkCandidates(Context context) {
        File defaultDir = new File(profileRoot(context), "Default");
        StringBuilder out = new StringBuilder(" probe:");
        for (String name : new String[]{"AccountBookmarks", "EncryptedAccountBookmarks2"}) {
            File file = new File(defaultDir, name);
            if (!file.isFile()) continue;
            out.append(' ').append(name).append('=').append(peek(file)).append(';');
        }
        return out.toString();
    }

    private static String peek(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[96];
            int read = in.read(bytes);
            if (read <= 0) return "empty";
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < read; i++) {
                int c = bytes[i] & 0xff;
                text.append(c >= 32 && c < 127 ? (char) c : '.');
            }
            return text.toString();
        } catch (Exception failure) {
            return "err:" + message(failure);
        }
    }

    private static String readUtf8(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String message(Throwable failure) {
        String text = failure == null ? "" : failure.getMessage();
        return text == null || text.isEmpty() ? String.valueOf(failure) : text;
    }
}
