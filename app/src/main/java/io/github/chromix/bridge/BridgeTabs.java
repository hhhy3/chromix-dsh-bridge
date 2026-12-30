// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.app.Activity;

import io.github.chromix.core.CdpClient;
import io.github.chromix.core.RemoteUrls;
import io.github.chromix.host.ChromeHost;
import io.github.chromix.host.ChromeHostResolver;
import io.github.chromix.host.ScriptBrowser;
import io.github.chromix.ui.ChromeUiHooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tab lookup and control using the same ChromeHost contracts as the userscript engine. */
final class BridgeTabs {
    static final class Tab {
        final int id;
        final Object raw;
        final Object model;
        final int modelIndex;
        final boolean incognito;
        final boolean active;
        final String title;
        final String url;

        Tab(int id, Object raw, Object model, int modelIndex, boolean incognito,
            boolean active, String title, String url) {
            this.id = id;
            this.raw = raw;
            this.model = model;
            this.modelIndex = modelIndex;
            this.incognito = incognito;
            this.active = active;
            this.title = title == null ? "" : title;
            this.url = url == null ? "" : url;
        }

    }

    private BridgeTabs() { }

    static Activity activity() throws BridgeCommandException {
        // Chrome settings runs in its own activity without a TabModelSelector.
        // Prefer the most recent ChromeTabbedActivity so bridge commands still work
        // while the user is on the DSH bridge settings page.
        Activity activity = ChromeUiHooks.lastTabbedActivity();
        if (activity == null) activity = ChromeUiHooks.lastResumedActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            throw new BridgeCommandException("Chrome 没有可用的前台窗口", "NO_FOREGROUND_WINDOW");
        }
        return activity;
    }

    static List<Tab> list() throws BridgeCommandException {
        return list(activity(), targets());
    }

    static List<Tab> list(Activity activity) throws BridgeCommandException {
        return list(activity, targets());
    }

    static List<Tab> list(Map<Integer, CdpClient.Target> targets) throws BridgeCommandException {
        return list(activity(), targets);
    }

    /** Pending Chrome startup restore entries, or 0 when the queue is unavailable. */
    static int pendingRestoreCount() {
        try {
            return ChromeHostResolver.pendingTabRestores(activity());
        } catch (Throwable failure) {
            return -1;
        }
    }

    /** 1/0 DEX-bound tab-state true/false; -1 unavailable. */
    static int tabStateInitialized() {
        try {
            return ChromeHostResolver.tabStateInitialized(activity());
        } catch (Throwable failure) {
            return -1;
        }
    }

    static String tabStateDebug() {
        try {
            return ChromeHostResolver.tabStateDebug(activity());
        } catch (Throwable failure) {
            return "err=" + failure.getClass().getSimpleName();
        }
    }

    /** Diagnostic per-model tab counts; -1 means the model count could not be read. */
    static int[] modelTabCounts() {
        int[] counts = {-1, -1};
        try {
            Activity activity = activity();
            for (int i = 0; i < 2; i++) {
                try {
                    Object model = ChromeHost.model(activity, i == 1);
                    if (model != null) counts[i] = ChromeHost.tabCount(model);
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return counts;
    }

    private static List<Tab> list(Activity activity, Map<Integer, CdpClient.Target> targets) throws BridgeCommandException {
        List<Tab> tabs = enumerate(activity, false);
        if (targets.isEmpty()) return decorate(tabs);
        List<Tab> out = new ArrayList<>(tabs.size());
        for (Tab tab : tabs) {
            CdpClient.Target target = targets.get(tab.id);
            if (target == null) { out.add(withDetails(tab)); continue; }
            String title = target.title().isEmpty() ? tab.title : target.title();
            String url = target.url().isEmpty() ? tab.url : target.url();
            out.add(new Tab(tab.id, tab.raw, tab.model, tab.modelIndex, tab.incognito,
                    tab.active, title, url));
        }
        return out;
    }

    private static List<Tab> decorate(List<Tab> tabs) {
        if (tabs.isEmpty()) return tabs;
        List<Tab> out = new ArrayList<>(tabs.size());
        for (Tab tab : tabs) out.add(withDetails(tab));
        return out;
    }

    static Map<Integer, CdpClient.Target> targets() {
        try {
            Map<Integer, CdpClient.Target> targets = CdpClient.pageTargets();
            return targets == null || targets.isEmpty() ? Map.of() : targets;
        } catch (Throwable failure) {
            return Map.of();
        }
    }

    private static List<Tab> enumerate(Activity activity, boolean details) throws BridgeCommandException {
        int activeId = -1;
        try {
            Object activeTab = ChromeHost.activeTab(activity);
            if (activeTab != null) activeId = ChromeHost.tabId(activeTab);
        } catch (Throwable ignored) {
            // The current activity may not have a tab model yet.
        }
        Map<Integer, Tab> tabs = new LinkedHashMap<>();
        for (boolean incognito : new boolean[]{false, true}) {
            Object model;
            try {
                model = ChromeHost.model(activity, incognito);
            } catch (Throwable failure) {
                continue;
            }
            if (model == null) continue;
            int count;
            try {
                count = ChromeHost.tabCount(model);
            } catch (Throwable failure) {
                continue;
            }
            for (int index = 0; index < count; index++) {
                Object tab;
                try {
                    tab = ChromeHost.tabAt(model, index);
                } catch (Throwable failure) {
                    continue;
                }
                if (tab == null || ScriptBrowser.closed(tab)) continue;
                int id;
                try {
                    id = ChromeHost.tabId(tab);
                } catch (Throwable failure) {
                    continue;
                }
                boolean actualIncognito;
                try {
                    actualIncognito = ChromeHost.tabIncognito(tab);
                } catch (Throwable failure) {
                    actualIncognito = incognito;
                }
                String title = "";
                String url = "";
                if (details) {
                    try { title = ChromeHost.tabTitle(tab); } catch (Throwable ignored) { }
                    try { url = ChromeHost.tabUrl(tab); } catch (Throwable ignored) { }
                }
                tabs.putIfAbsent(id, new Tab(id, tab, model, index, actualIncognito,
                        id == activeId, title, url));
            }
        }
        return new ArrayList<>(tabs.values());
    }

    static Tab find(int id) throws BridgeCommandException {
        for (Tab tab : enumerate(activity(), false)) if (tab.id == id) return withDetails(tab);
        throw new BridgeCommandException("标签页不存在或已关闭：" + id);
    }

    static boolean exists(int id) throws BridgeCommandException {
        for (Tab tab : enumerate(activity(), false)) if (tab.id == id) return true;
        return false;
    }

    static int activeId() throws BridgeCommandException {
        for (Tab tab : enumerate(activity(), false)) if (tab.active) return tab.id;
        throw new BridgeCommandException("Chrome 没有活动标签页", "NO_ACTIVE_TAB");
    }

    static Tab active() throws BridgeCommandException {
        for (Tab tab : enumerate(activity(), false)) if (tab.active) return withDetails(tab);
        throw new BridgeCommandException("Chrome 没有活动标签页", "NO_ACTIVE_TAB");
    }

    private static Tab withDetails(Tab tab) {
        String title = "";
        String url = "";
        try { title = ChromeHost.tabTitle(tab.raw); } catch (Throwable ignored) { }
        try { url = ChromeHost.tabUrl(tab.raw); } catch (Throwable ignored) { }
        return new Tab(tab.id, tab.raw, tab.model, tab.modelIndex, tab.incognito,
                tab.active, title, url);
    }

    static Tab open(String address, boolean active, Boolean incognitoChoice) throws BridgeCommandException {
        Activity activity = activity();
        String url = RemoteUrls.navigationUrl(address);
        if (url == null) throw new BridgeCommandException("无效的网址");
        boolean incognito = incognitoChoice != null ? incognitoChoice : false;
        if (incognitoChoice == null) {
            try {
                incognito = active().incognito;
            } catch (BridgeCommandException ignored) {
                // No active tab: open in the regular model.
            }
        }
        try {
            Object model = ChromeHost.model(activity, incognito);
            int position = ChromeHost.tabCount(model);
            Object created = ChromeHost.open(activity, url, null, position, active, incognito);
            if (created == null) throw new BridgeCommandException("Chrome 未创建标签页");
            String title = "";
            String openedUrl = "";
            try { title = ChromeHost.tabTitle(created); } catch (Throwable ignored) { }
            try { openedUrl = ChromeHost.tabUrl(created); } catch (Throwable ignored) { }
            return new Tab(ChromeHost.tabId(created), created, model, position, incognito,
                    active, title, openedUrl);
        } catch (BridgeCommandException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new BridgeCommandException("打开标签页失败：" + shortMessage(failure), failure);
        }
    }

    static void activate(int id) throws BridgeCommandException {
        Tab tab = find(id);
        try {
            ScriptBrowser.focus(ChromeHost.tabContents(tab.raw));
        } catch (Throwable failure) {
            throw new BridgeCommandException("切换到标签页失败：" + shortMessage(failure), failure);
        }
    }

    static void close(int id) throws BridgeCommandException {
        Tab tab = find(id);
        try {
            ChromeHost.closeTab(tab.raw);
        } catch (Throwable failure) {
            throw new BridgeCommandException("关闭标签页失败：" + shortMessage(failure), failure);
        }
    }

    static void reload(int id) throws BridgeCommandException {
        if (!CdpClient.reloadTab(id)) throw new BridgeCommandException("刷新标签页失败：" + id);
    }

    static Tab pickAgent(int preferId) throws BridgeCommandException {
        return pickAgent(preferId, targets());
    }

    static Tab pickAgent(int preferId, Map<Integer, CdpClient.Target> targets) throws BridgeCommandException {
        List<Tab> tabs = enumerate(activity(), false);
        if (tabs.isEmpty()) throw new BridgeCommandException("没有可用的标签页", "NO_TABS");
        if (preferId > 0) {
            for (Tab tab : tabs) if (tab.id == preferId) return withDetails(tab);
        }
        if (!targets.isEmpty()) return pickAgentFromTargets(tabs, targets);
        Tab fallback = null;
        for (Tab tab : tabs) {
            String url = "";
            try { url = ChromeHost.tabUrl(tab.raw); } catch (Throwable ignored) { }
            boolean injectable = url != null && (url.startsWith("http://") || url.startsWith("https://"));
            if (injectable && !tab.active) return withDetails(tab);
            if (fallback == null && injectable) fallback = tab;
        }
        if (fallback != null) return withDetails(fallback);
        for (Tab tab : tabs) if (!tab.active) return withDetails(tab);
        return withDetails(tabs.get(0));
    }

    private static Tab pickAgentFromTargets(List<Tab> tabs, Map<Integer, CdpClient.Target> targets) {
        Tab fallback = null;
        for (Tab tab : tabs) {
            CdpClient.Target target = targets.get(tab.id);
            if (target == null) continue;
            String url = target.url();
            boolean injectable = url != null && (url.startsWith("http://") || url.startsWith("https://"));
            if (injectable && !tab.active) return withDetails(tab);
            if (fallback == null && injectable) fallback = tab;
        }
        if (fallback != null) return withDetails(fallback);
        for (Tab tab : tabs) if (!tab.active) return withDetails(tab);
        return withDetails(tabs.get(0));
    }

    private static String shortMessage(Throwable failure) {
        String message = failure == null ? "" : failure.getMessage();
        return message == null || message.isEmpty() ? String.valueOf(failure) : message;
    }
}
