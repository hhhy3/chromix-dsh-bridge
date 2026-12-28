// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Outbound masking equivalent to the dsh-go-browse-use extension's redact.js.
 *
 * It is deliberately deterministic and one-way (not a substitute for encryption).
 * Screenshot base64 and the internal cookie export are exempt: their bytes are
 * consumed by the bridge rather than shown to the model, and regexes must not
 * corrupt binary data or stored cookies.
 */
final class BridgeRedactor {
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("ping", "tabs.list", "tab.get", "cookies.jar"));
    private static final Pattern ID_CARD = Pattern.compile("\\b(\\d{6})(\\d{8})(\\d{3}[\\dXx])\\b");
    private static final Pattern BANK_CARD = Pattern.compile("\\b(\\d{12,15})(\\d{4})\\b");
    private static final Pattern PHONE = Pattern.compile("\\b(1[3-9]\\d)\\d{4}(\\d{4})\\b");
    private static final Pattern EMAIL = Pattern.compile("\\b([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b");
    private static final Pattern KV = Pattern.compile(
            "\\b(password|passwd|pwd|secret|token|apikey|api_key|api-key|authorization|auth|session|sessionid|csrf|xsrf|otp|pin|cvv)\\b(\\s*[:=]\\s*)([\"']?)([^\\s\"',;}\\]]{3,})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JWT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b");
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]{20,}?-----END [A-Z ]*PRIVATE KEY-----");

    private BridgeRedactor() { }

    static JSONObject redact(String command, JSONObject data) throws org.json.JSONException {
        if (data == null || SKIP.contains(command)) return data;
        Object value = redactValue(data, 0);
        return value instanceof JSONObject ? (JSONObject) value : data;
    }

    private static Object redactValue(Object value, int depth) throws org.json.JSONException {
        if (depth > 12) return "[too deep]";
        if (value == null || value == JSONObject.NULL) return value;
        if (value instanceof String) return redactString((String) value);
        if (value instanceof JSONArray) {
            JSONArray input = (JSONArray) value;
            JSONArray output = new JSONArray();
            for (int i = 0; i < input.length(); i++) {
                output.put(redactValue(input.opt(i), depth + 1));
            }
            return output;
        }
        if (value instanceof JSONObject) {
            JSONObject input = (JSONObject) value;
            JSONObject output = new JSONObject();
            Iterator<String> keys = input.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object item = input.opt(key);
                if ("base64".equals(key)) {
                    output.put(key, item);
                } else {
                    output.put(key, redactValue(item, depth + 1));
                }
            }
            return output;
        }
        return value;
    }

    private static String redactString(String input) {
        if (input == null || input.isEmpty()) return input;
        String value = replace(ID_CARD, input, match -> match.group(1) + "********" + match.group(3));
        value = replace(BANK_CARD, value, match -> repeat('*', match.group(1).length()) + match.group(2));
        value = replace(PHONE, value, match -> match.group(1) + "****" + match.group(2));
        value = replace(EMAIL, value, match -> match.group(1) + "***" + match.group(2));
        value = replace(KV, value, match -> match.group(1) + match.group(2) + match.group(3)
                + repeat('*', Math.min(match.group(4).length(), 12)));
        value = replace(JWT, value, match -> "eyJ***.***.***");
        return replace(PRIVATE_KEY, value, match -> "[REDACTED PRIVATE KEY]");
    }

    private static String replace(Pattern pattern, String input, Function<Matcher, String> replacement) {
        Matcher matcher = pattern.matcher(input);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(output, Matcher.quoteReplacement(replacement.apply(matcher)));
        }
        matcher.appendTail(output);
        return output.toString();
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(Math.max(0, count));
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }
}
