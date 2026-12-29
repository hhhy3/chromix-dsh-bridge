// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public final class BridgeBookmarksTest {
    private static final String SAMPLE = "{"
            + "\"checksum\":\"abc\","
            + "\"roots\":{"
            + "\"bookmark_bar\":{\"type\":\"folder\",\"name\":\"Bookmarks bar\",\"children\":["
            + "{\"type\":\"url\",\"id\":\"1\",\"name\":\"GitHub\",\"url\":\"https://github.com/\",\"date_added\":\"100\"},"
            + "{\"type\":\"url\",\"id\":\"2\",\"name\":\"Docs\",\"url\":\"https://example.com/docs\",\"date_added\":\"200\"}]},"
            + "\"other\":{\"type\":\"folder\",\"name\":\"Other\",\"children\":["
            + "{\"type\":\"folder\",\"name\":\"Nested\",\"children\":["
            + "{\"type\":\"url\",\"id\":\"3\",\"name\":\"GitHub Actions\",\"url\":\"https://github.com/actions\",\"date_added\":\"300\"}]}]}"
            + "}}";

    @Test public void flattensFoldersAndSortsByDateAdded() throws Exception {
        JSONObject result = BridgeBookmarks.search(SAMPLE, "", 10);
        assertEquals(3, result.getInt("count"));
        assertEquals("3", result.getJSONArray("items").getJSONObject(0).getString("id"));
        assertEquals("GitHub Actions", result.getJSONArray("items").getJSONObject(0).getString("title"));
        assertFalse(result.getJSONArray("items").getJSONObject(0).has("_added"));
    }

    @Test public void filtersByTitleOrUrlCaseInsensitively() throws Exception {
        JSONObject result = BridgeBookmarks.search(SAMPLE, "github", 10);
        assertEquals(2, result.getInt("count"));
        for (int i = 0; i < result.getJSONArray("items").length(); i++) {
            assertTrue(result.getJSONArray("items").getJSONObject(i).getString("url").contains("github"));
        }
        assertEquals(0, BridgeBookmarks.search(SAMPLE, "missing-keyword", 10).getInt("count"));
    }

    @Test public void respectsMaxAndMissingFolderChildren() throws Exception {
        JSONObject result = BridgeBookmarks.search(SAMPLE, "", 1);
        assertEquals(1, result.getInt("count"));
        assertEquals("3", result.getJSONArray("items").getJSONObject(0).getString("id"));

        JSONObject empty = BridgeBookmarks.search("{\"roots\":{}}", "", 10);
        assertEquals(0, empty.getInt("count"));
        assertEquals(0, empty.getJSONArray("items").length());
    }

    @Test public void rejectsMalformedOrRootlessFiles() {
        assertThrows(BridgeCommandException.class, () -> BridgeBookmarks.search("not json", "", 10));
        assertThrows(BridgeCommandException.class, () -> BridgeBookmarks.search("{}", "", 10));
    }
}
