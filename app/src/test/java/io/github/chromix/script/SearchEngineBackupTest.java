// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.script;

import io.github.chromix.core.BackupArchive;
import java.io.ByteArrayInputStream;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SearchEngineBackupTest {
    @Test public void preservesOldBackupsAndRoundTripsNewFlags() throws Exception {
        JSONObject old = new JSONObject().put("disableWebRtc", false);
        var parsedOld = ChromeBackup.parse(old);
        assertFalse(parsedOld.flags().containsKey(ChromeFlag.CUSTOM_SEARCH_ENGINES));
        assertFalse(parsedOld.flags().containsKey(ChromeFlag.OMNIBOX_ENGINE_BAR));
        assertFalse(parsedOld.flags().containsKey(ChromeFlag.OMNIBOX_ENGINE_DIRECT_SEARCH));

        JSONObject next = new JSONObject()
                .put("disableWebRtc", false)
                .put("customSearchEngines", true)
                .put("omniboxEngineBar", true)
                .put("omniboxEngineDirectSearch", false);
        var parsed = ChromeBackup.parse(next);
        assertEquals(Boolean.TRUE, parsed.flags().get(ChromeFlag.CUSTOM_SEARCH_ENGINES));
        assertEquals(Boolean.TRUE, parsed.flags().get(ChromeFlag.OMNIBOX_ENGINE_BAR));
        assertEquals(Boolean.FALSE, parsed.flags().get(ChromeFlag.OMNIBOX_ENGINE_DIRECT_SEARCH));
    }

    @Test public void roundTripsNormalizedCustomEnginesAndDeduplicatesKeywords() throws Exception {
        var backup = SearchEngineBackup.of(List.of(
                new SearchEngineBackup.Entry(" GitHub ", " gh ", "https://github.com/search?q={searchTerms}"),
                new SearchEngineBackup.Entry("GitHub Dup", "gh", "https://example.com/?q=%s"),
                new SearchEngineBackup.Entry("DuckDuckGo", "ddg", "http://duckduckgo.com/?q=%s")
        ));
        assertEquals(2, backup.size());
        var parsed = SearchEngineBackup.parse(backup.toJson());
        assertEquals(2, parsed.size());
        assertEquals("GitHub", parsed.entries().get(0).name());
        assertEquals("gh", parsed.entries().get(0).keyword());
        assertEquals("https://github.com/search?q=%s", parsed.entries().get(0).url());
        assertEquals("ddg", parsed.entries().get(1).keyword());
    }

    @Test public void rejectsInvalidSchemesPlaceholdersKeywordsAndTypes() throws Exception {
        List<String[]> invalid = List.of(
                new String[]{"Bad", "js", "javascript:alert(%s)"},
                new String[]{"Bad", "ch", "chrome://settings?q=%s"},
                new String[]{"Bad", "fl", "file:///%s"},
                new String[]{"Bad", "nohost", "https:///search?q=%s"},
                new String[]{"Bad", "nop", "https://example.com/search?q=test"},
                new String[]{"Bad", "@tabs", "https://example.com/search?q=%s"},
                new String[]{"Bad", "a b", "https://example.com/search?q=%s"},
                new String[]{"Bad", "ws", "https://example.com/search?q=%s&x=1 2"},
                new String[]{"Bad\nLine", "nl", "https://example.com/search?q=%s"},
                new String[]{"", "empty", "https://example.com/search?q=%s"}
        );
        for (String[] item : invalid) {
            assertThrows("Expected rejection for " + item[2],
                    IllegalArgumentException.class,
                    () -> SearchEngineBackup.validateAndNormalize(item[0], item[1], item[2]));
        }
        assertThrows(IllegalArgumentException.class, () -> SearchEngineBackup.parse(new JSONObject()));
        assertThrows(IllegalArgumentException.class, () -> SearchEngineBackup.parse(
                new JSONObject().put("engines", "not-array")));
        assertThrows(IllegalArgumentException.class, () -> SearchEngineBackup.parse(
                new JSONObject().put("engines", new JSONArray().put(
                        new JSONObject().put("name", 123).put("keyword", "k").put("url", "https://a.test/?q=%s")))));

        var tooMany = new java.util.ArrayList<SearchEngineBackup.Entry>();
        for (int i = 0; i <= SearchEngineBackup.MAX_ENGINES; i++) {
            tooMany.add(new SearchEngineBackup.Entry("E" + i, "k" + i, "https://example.com/?q=%s"));
        }
        assertThrows(IllegalArgumentException.class, () -> SearchEngineBackup.of(tooMany));
    }

    @Test public void archiveRoundTripsSearchEnginesAloneAndWithOtherParts() throws Exception {
        var section = new JSONObject()
                .put("format", "chrome-enhancements-section")
                .put("version", 1)
                .put("section", BackupArchive.Part.SEARCH_ENGINES.key)
                .put("data", SearchEngineBackup.of(List.of(
                        new SearchEngineBackup.Entry("GitHub", "gh", "https://github.com/search?q=%s")
                )).toJson()).toString();
        byte[] zip = BackupArchive.write(Map.of(BackupArchive.Part.SEARCH_ENGINES, section));
        var preview = ScriptStore.previewBackup(new ByteArrayInputStream(zip), EnumSet.of(BackupArchive.Part.SEARCH_ENGINES));
        assertTrue(preview.includesSearchEngines);
        assertEquals(1, preview.searchEngineCount);
        assertEquals(EnumSet.of(BackupArchive.Part.SEARCH_ENGINES), preview.availableParts());
        assertEquals("gh", preview.searchEngines().entries().get(0).keyword());

        byte[] legacy = BackupArchive.write(Map.of(BackupArchive.Part.CHROME,
                new JSONObject().put("format", "chrome-enhancements-section").put("version", 1)
                        .put("section", BackupArchive.Part.CHROME.key)
                        .put("data", new JSONObject().put("disableWebRtc", false)).toString()));
        var legacyPreview = ScriptStore.previewBackup(new ByteArrayInputStream(legacy),
                EnumSet.allOf(BackupArchive.Part.class));
        assertFalse(legacyPreview.includesSearchEngines);
        assertEquals(0, legacyPreview.searchEngineCount);
        assertTrue(legacyPreview.includesChrome);
    }
}
