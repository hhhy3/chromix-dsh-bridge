// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/** Persistent settings for the Android Chrome side of the dsh-go browser bridge. */
final class BridgeConfig {
    private static final String FILE = "chromix_bridge";
    private static final String ENABLED = "enabled";
    private static final String PORT = "port";
    private static final String TOKEN = "token";
    private static final String TOKEN_EXPIRES = "token_expires";
    private static final String TOKEN_REPORTED = "token_reported";
    private static final String SID = "sid";
    private static final String AGENT_TAB = "agent_tab";
    private static final String AGENT_TAB_SESSION = "agent_tab_session";
    private static final String PROCESS_SESSION = UUID.randomUUID().toString();

    private final SharedPreferences prefs;

    BridgeConfig(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    boolean enabled() {
        return prefs.getBoolean(ENABLED, true);
    }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(ENABLED, enabled).apply();
    }

    int port() {
        return prefs.getInt(PORT, 8790);
    }

    String token() {
        return prefs.getString(TOKEN, "");
    }

    long tokenExpiresAt() {
        return prefs.getLong(TOKEN_EXPIRES, 0L);
    }

    void setToken(String token, long expiresAt) {
        prefs.edit().putString(TOKEN, token == null ? "" : token)
                .putLong(TOKEN_EXPIRES, expiresAt).apply();
    }

    void clearToken() {
        prefs.edit().remove(TOKEN).remove(TOKEN_EXPIRES).remove(TOKEN_REPORTED).apply();
    }

    boolean tokenReported() {
        return prefs.getBoolean(TOKEN_REPORTED, false);
    }

    void setTokenReported(boolean reported) {
        prefs.edit().putBoolean(TOKEN_REPORTED, reported).apply();
    }

    String sid() {
        String sid = prefs.getString(SID, "");
        if (!sid.isEmpty()) return sid;
        String generated = "chromix-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        prefs.edit().putString(SID, generated).apply();
        return generated;
    }

    int agentTab() {
        if (!PROCESS_SESSION.equals(prefs.getString(AGENT_TAB_SESSION, ""))) return 0;
        return prefs.getInt(AGENT_TAB, 0);
    }

    void setAgentTab(int id) {
        prefs.edit().putInt(AGENT_TAB, Math.max(0, id))
                .putString(AGENT_TAB_SESSION, PROCESS_SESSION).apply();
    }
}
