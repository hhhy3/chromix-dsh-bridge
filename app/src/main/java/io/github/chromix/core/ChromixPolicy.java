package io.github.chromix.core;

public final class ChromixPolicy {
    public static final String PACKAGE = "com.android.chrome";
    public static final java.util.List<String> BROWSERS = java.util.List.of(PACKAGE, "com.chrome.beta", "com.chrome.dev");
    public static boolean isBrowser(String name) { return name != null && BROWSERS.contains(name); }
    public static final String SYSTEM_UI = "com.android.systemui";
    public static boolean isSystemUi(String name) { return SYSTEM_UI.equals(name); }
    public static final String DSH_GO = "io.github.ccch1mneyyy.dsh_app";
    public static boolean isDshGo(String name) { return DSH_GO.equals(name); }
    public static final String LOG_TAG = "Chromix";
    private ChromixPolicy() { }
}
