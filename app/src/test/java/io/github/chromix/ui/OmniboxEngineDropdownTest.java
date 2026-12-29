// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;

import io.github.chromix.R;
import io.github.chromix.ui.SiteSearchDialogHooks.ValidationError;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public final class OmniboxEngineDropdownTest {
    @Test public void hidesWhenDisabledInactiveSingleEngineOrHubSearch() {
        assertTrue(OmniboxEngineDropdown.shouldShow(true, true, 7, 3, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(false, true, 7, 3, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, false, 7, 3, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, true, 7, 1, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, true, 7, 0, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, true, 7, 3, false));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, true, 29, 3, true));
        assertFalse(OmniboxEngineDropdown.shouldShow(true, true, 40, 3, true));
    }

    @Test public void distinguishesSearchQueriesFromUrls() {
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("https://github.com/foo"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("http://example.com"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("chrome://settings"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("javascript:void(0)"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("view-source:https://a.com"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("github.com/openai"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("localhost"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("localhost:3000"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("127.0.0.1:8080/api"));
        assertTrue(OmniboxEngineDropdown.looksLikeUrl("example.com:8080/foo"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("127.0"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("foo:bar"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("天气"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("android hook"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("中文搜索"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("foo.bar baz"));
        assertFalse(OmniboxEngineDropdown.looksLikeUrl("   "));
    }

    @Test public void guardsTemporaryEngineInterceptionAndStripsPrefix() {
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("", "baidu.com"));
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("   ", "baidu.com"));
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("example.com", "baidu.com"));
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("localhost:3000", "baidu.com"));
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("baidu.com weather", "baidu.com"));
        assertFalse(ChromeSearchEngineHooks.shouldInterceptTempQuery("weather", ""));
        assertTrue(ChromeSearchEngineHooks.shouldInterceptTempQuery("weather", "baidu.com"));
        assertTrue(ChromeSearchEngineHooks.shouldInterceptTempQuery("天气预报", "baidu.com"));

        assertEquals("天气预报", ChromeSearchEngineHooks.stripKeywordPrefix("baidu.com 天气预报", "baidu.com"));
        assertEquals("", ChromeSearchEngineHooks.stripKeywordPrefix("baidu.com ", "baidu.com"));
        assertEquals("bing.com 天气", ChromeSearchEngineHooks.stripKeywordPrefix("bing.com 天气", "baidu.com"));
        assertEquals("baidu.com", ChromeSearchEngineHooks.stripKeywordPrefix("baidu.com", "baidu.com"));
        assertEquals("baidu.com 天气", ChromeSearchEngineHooks.stripKeywordPrefix("baidu.com 天气", ""));
        assertNull(ChromeSearchEngineHooks.stripKeywordPrefix(null, "baidu.com"));
    }

    @Test public void extractsSafeMonogram() {
        assertEquals("G", OmniboxEngineDropdown.monogram("github"));
        assertEquals("百", OmniboxEngineDropdown.monogram(" 百度 "));
        assertEquals("?", OmniboxEngineDropdown.monogram(""));
        assertEquals("?", OmniboxEngineDropdown.monogram(null));
    }

    @Test public void clampsPopupWidthToBounds() {
        assertEquals(624, OmniboxEngineDropdown.resolvePopupWidth(300, 624, 780, 1080, 48));
        assertEquals(700, OmniboxEngineDropdown.resolvePopupWidth(700, 624, 780, 1080, 48));
        assertEquals(780, OmniboxEngineDropdown.resolvePopupWidth(950, 624, 780, 1080, 48));
        assertEquals(624, OmniboxEngineDropdown.resolvePopupWidth(750, 624, 780, 680, 48));
        assertEquals(680, OmniboxEngineDropdown.resolvePopupWidth(750, 600, 780, 776, 48));
    }

    @Test public void validatesAddSearchEngineInputs() {
        Set<String> existing = Set.of("google.com", "baidu.com");
        assertEquals(ValidationError.NONE, SiteSearchDialogHooks.validateInput(
                "DuckDuckGo", "ddg", "https://duckduckgo.com/?q=%s", existing));
        assertEquals(ValidationError.NONE, SiteSearchDialogHooks.validateInput(
                "Wikipedia", "wk", "https://en.wikipedia.org/wiki/Special:Search?search={searchTerms}", existing));
        assertEquals(ValidationError.NAME_REQUIRED, SiteSearchDialogHooks.validateInput(
                "   ", "ddg", "https://duckduckgo.com/?q=%s", existing));
        assertEquals(ValidationError.KEYWORD_INVALID, SiteSearchDialogHooks.validateInput(
                "Tabs", "@tabs", "https://example.com/?q=%s", existing));
        assertEquals(ValidationError.KEYWORD_INVALID, SiteSearchDialogHooks.validateInput(
                "Bad", "a b", "https://example.com/?q=%s", existing));
        assertEquals(ValidationError.KEYWORD_EXISTS, SiteSearchDialogHooks.validateInput(
                "Google Dup", "google.com", "https://google.com/search?q=%s", existing));
        assertEquals(ValidationError.URL_INVALID, SiteSearchDialogHooks.validateInput(
                "Bad", "bd", "ftp://example.com/?q=%s", existing));
        assertEquals(ValidationError.URL_INVALID, SiteSearchDialogHooks.validateInput(
                "Bad", "bd", "https://example.com/search", existing));
    }

    @Test public void positionsPopupBelowTopToolbarAboveBottomToolbarAndClamps() {
        // Top toolbar: plenty of room below anchor.
        assertEquals(216, OmniboxEngineDropdown.resolvePopupY(100, 200, 80, 1400, 420, 16));
        // Bottom toolbar: plenty of room above anchor.
        assertEquals(964, OmniboxEngineDropdown.resolvePopupY(1400, 1500, 80, 1600, 420, 16));
        // Cramped screen: picks larger side and clamps inside visible top/bottom bounds.
        assertEquals(96, OmniboxEngineDropdown.resolvePopupY(260, 360, 80, 500, 420, 16));
        // Horizontal LTR alignment and right-edge clamping.
        assertEquals(36, OmniboxEngineDropdown.resolvePopupX(36, 136, 0, 1080, 660, 24, false));
        assertEquals(396, OmniboxEngineDropdown.resolvePopupX(900, 1000, 0, 1080, 660, 24, false));
        // Horizontal RTL alignment and left-edge clamping.
        assertEquals(340, OmniboxEngineDropdown.resolvePopupX(900, 1000, 0, 1080, 660, 24, true));
        assertEquals(24, OmniboxEngineDropdown.resolvePopupX(40, 140, 0, 1080, 660, 24, true));
    }

    @Test public void resolvesSearchEngineSettingsTitleAndSummary() {
        assertEquals(R.string.custom_search_engines,
                ChromeSettingsPages.titleResource("search_engine_settings", false));
        java.util.function.IntFunction<String> idStr = String::valueOf;
        assertEquals(String.valueOf(R.string.off),
                ChromeSettingsPage.customSearchEnginesSummary(idStr, false, false, false));
        assertEquals(String.valueOf(R.string.custom_search_engines_summary),
                ChromeSettingsPage.customSearchEnginesSummary(idStr, true, false, true));
        assertEquals(String.valueOf(R.string.omnibox_engine_bar),
                ChromeSettingsPage.customSearchEnginesSummary(idStr, true, true, true));
        assertEquals(String.valueOf(R.string.enabled),
                ChromeSettingsPage.customSearchEnginesSummary(idStr, true, true, false));
    }
}
