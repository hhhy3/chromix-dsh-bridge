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
import java.util.List;

/** Read-only Chrome history and bookmarks lookups for the bridge. */
final class BridgeSearch {
    private static final long WEBKIT_EPOCH_OFFSET_MS = 11644473600000L;
    /** Newer Android Chrome stores bookmarks in AccountBookmarks; older builds use Bookmarks. */
    private static final String[] BOOKMARK_FILES = {"AccountBookmarks", "Bookmarks"};

    private BridgeSearch() { }

    static JSONObject historySearch(Context context, JSONObject args) throws Exception {
        String query = BridgeSearchArgs.query(args);
        int max = BridgeSearchArgs.max(args, 30, 200);
        File database = profileFile(context, "History");
        if (database == null) throw new BridgeCommandException("找不到 Chrome 历史记录数据库"
                + "（" + profileRoot(context).getAbsolutePath() + "）");
        SQLiteDatabase db = null;
        Cursor cursor = null;
        try {
            db = SQLiteDatabase.openDatabase(database.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY);
            String pattern = BridgeSearchArgs.likePattern(query);
            cursor = db.rawQuery(
                    "SELECT url, title, last_visit_time, visit_count FROM urls "
                            + "WHERE title LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\' "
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
        String query = BridgeSearchArgs.query(args);
        int max = BridgeSearchArgs.max(args, 30, 100);
        List<File> candidates = new ArrayList<>();
        for (String name : BOOKMARK_FILES) {
            File candidate = profileFile(context, name);
            if (candidate != null) candidates.add(candidate);
        }
        if (candidates.isEmpty()) {
            throw new BridgeCommandException("找不到 Chrome 书签文件（"
                    + profileRoot(context).getAbsolutePath() + "）");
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
        JSONObject result = BridgeBookmarks.search(readUtf8(bookmarks), query, max);
        BridgeDiag.info("bookmarks.search path=" + bookmarks.getAbsolutePath()
                + " count=" + result.optInt("count"));
        return result;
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
