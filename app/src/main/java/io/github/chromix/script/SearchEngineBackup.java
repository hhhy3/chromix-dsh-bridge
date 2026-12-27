// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.script;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Validated backup payload for user-defined Chrome custom search engines. */
public final class SearchEngineBackup {
    public static final int MAX_ENGINES = 200;
    public static final int MAX_NAME_LENGTH = 128;
    public static final int MAX_KEYWORD_LENGTH = 64;
    public static final int MAX_URL_LENGTH = 2048;
    public static final SearchEngineBackup EMPTY = new SearchEngineBackup(List.of());

    public record Entry(String name, String keyword, String url) {}

    private final List<Entry> entries;

    private SearchEngineBackup(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    public static SearchEngineBackup of(List<Entry> rawEntries) {
        if (rawEntries == null || rawEntries.isEmpty()) return EMPTY;
        if (rawEntries.size() > MAX_ENGINES) {
            throw new IllegalArgumentException("自定义搜索引擎数量超过上限（" + MAX_ENGINES + "）");
        }
        List<Entry> valid = new ArrayList<>(rawEntries.size());
        Set<String> seen = new LinkedHashSet<>();
        for (Entry raw : rawEntries) {
            if (raw == null) throw new IllegalArgumentException("自定义搜索引擎条目无效");
            Entry entry = validateAndNormalize(raw.name(), raw.keyword(), raw.url());
            if (seen.add(entry.keyword())) valid.add(entry);
        }
        return valid.isEmpty() ? EMPTY : new SearchEngineBackup(valid);
    }

    public static Entry validateAndNormalize(String name, String keyword, String url) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > MAX_NAME_LENGTH || hasControlChars(cleanName)) {
            throw new IllegalArgumentException("自定义搜索引擎名称无效");
        }
        String cleanKeyword = keyword == null ? "" : keyword.trim();
        if (cleanKeyword.isEmpty() || cleanKeyword.length() > MAX_KEYWORD_LENGTH
                || cleanKeyword.startsWith("@") || hasWhitespaceOrControl(cleanKeyword)) {
            throw new IllegalArgumentException("自定义搜索引擎快捷词无效");
        }
        String cleanUrl = normalizeUrl(url);
        return new Entry(cleanName, cleanKeyword, cleanUrl);
    }

    public static String normalizeUrl(String url) {
        String raw = url == null ? "" : url.trim();
        if (raw.isEmpty() || raw.length() > MAX_URL_LENGTH || hasWhitespaceOrControl(raw)) {
            throw new IllegalArgumentException("自定义搜索引擎网址无效");
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        int schemeEnd;
        if (lower.startsWith("https://")) schemeEnd = 8;
        else if (lower.startsWith("http://")) schemeEnd = 7;
        else throw new IllegalArgumentException("自定义搜索引擎网址仅支持 http 或 https");

        int authorityEnd = raw.length();
        for (int i = schemeEnd; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                authorityEnd = i;
                break;
            }
        }
        String host = raw.substring(schemeEnd, authorityEnd);
        if (host.isEmpty() || host.equals(":")) {
            throw new IllegalArgumentException("自定义搜索引擎网址缺少域名");
        }
        String normalized = raw.replace("{searchTerms}", "%s");
        if (!normalized.contains("%s")) {
            throw new IllegalArgumentException("自定义搜索引擎网址缺少 %s 占位符");
        }
        return normalized;
    }

    public List<Entry> entries() {
        return entries;
    }

    public int size() {
        return entries.size();
    }

    public JSONObject toJson() throws JSONException {
        JSONArray array = new JSONArray();
        for (Entry entry : entries) {
            array.put(new JSONObject()
                    .put("name", entry.name())
                    .put("keyword", entry.keyword())
                    .put("url", entry.url()));
        }
        return new JSONObject().put("engines", array);
    }

    public static SearchEngineBackup parse(JSONObject data) throws JSONException {
        if (data == null) throw new IllegalArgumentException("自定义搜索引擎备份无效");
        Object rawList = data.opt("engines");
        if (!(rawList instanceof JSONArray array)) {
            throw new IllegalArgumentException("自定义搜索引擎备份缺少 engines 列表");
        }
        if (array.length() > MAX_ENGINES) {
            throw new IllegalArgumentException("自定义搜索引擎数量超过上限（" + MAX_ENGINES + "）");
        }
        List<Entry> parsed = new ArrayList<>(array.length());
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (!(item instanceof JSONObject obj)) {
                throw new IllegalArgumentException("自定义搜索引擎条目格式无效");
            }
            Object name = obj.opt("name");
            Object keyword = obj.opt("keyword");
            Object url = obj.opt("url");
            if (!(name instanceof String n) || !(keyword instanceof String k) || !(url instanceof String u)) {
                throw new IllegalArgumentException("自定义搜索引擎字段类型无效");
            }
            Entry entry = validateAndNormalize(n, k, u);
            if (seen.add(entry.keyword())) parsed.add(entry);
        }
        return parsed.isEmpty() ? EMPTY : new SearchEngineBackup(parsed);
    }

    private static boolean hasControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7f) return true;
        }
        return false;
    }

    private static boolean hasWhitespaceOrControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7f || Character.isWhitespace(ch)) return true;
        }
        return false;
    }
}
