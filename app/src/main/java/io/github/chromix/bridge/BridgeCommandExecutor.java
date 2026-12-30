// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.chromix.core.RemoteUrls;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** Executes dsh-go-browse-use commands inside Chromix's Chrome process. */
final class BridgeCommandExecutor {
    private static volatile boolean tabsRestoreSettled;
    private static final String MARK_ICON = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BridgeConfig config;
    private final Context context;
    private final AtomicInteger agentTabId = new AtomicInteger(0);

    BridgeCommandExecutor(BridgeConfig config, Context context) {
        this.config = config;
        this.context = context;
        if (config != null) agentTabId.set(config.agentTab());
    }

    JSONObject execute(String command, JSONObject rawArgs) throws Exception {
        JSONObject args = rawArgs == null ? new JSONObject() : rawArgs;
        switch (command) {
            case "ping": return ping();
            case "tabs.list": return tabsList();
            case "tab.get": return tabGet();
            case "tab.open": return tabOpen(args);
            case "tab.close": return tabClose(args);
            case "tab.activate": return tabActivate(args);
            case "tab.reload": return tabReload(args);
            case "tab.agent": return tabAgent(args);
            case "tab.group": return tabGroup(args);
            case "nav.probe": return navProbe(args);
            case "nav.goto": return navGoto(args);
            case "nav.back": return navHistory(args, true);
            case "nav.forward": return navHistory(args, false);
            case "page.info": return pageInfo(args);
            case "page.text": return pageFunction("text", args, false, 20000);
            case "page.html": return pageFunction("html", withMax(args), false, 20000);
            case "page.links": return pageFunction("links", withMax(args), false, 20000);
            case "page.query": return pageQuery(args);
            case "page.snapshot": return pageFunction("snapshot", withMax(args), false, 25000);
            case "page.meta": return pageFunction("meta", args, false, 15000);
            case "page.click": return pageQueryAction("click", args);
            case "page.fill": return pageQueryAction("fill", args);
            case "page.scroll": return pageFunction("scroll", args, false, 15000);
            case "page.wait": return pageWait(args);
            case "page.press": return pageFunction("press", args, false, 20000);
            case "page.select": return pageFunction("select", args, false, 15000);
            case "page.scrollTo": return pageQueryAction("scrollTo", args);
            case "page.waitFor": return pageWaitFor(args);
            case "page.dialog": return pageFunction("dialog", args, true, 20000);
            case "page.help": return pageHelp(args);
            case "page.eval": return pageEval(args);
            case "page.observe": return pageObserve(args);
            case "page.mark": return pageMark(args, true);
            case "page.unmark": return pageMark(args, false);
            case "page.bar": return pageToggle("bar", args);
            case "page.ring": return pageToggle("ring", args);
            case "extract.emails": return pageFunction("emails", withMax(args), false, 20000);
            case "extract.phones": return pageFunction("phones", withMax(args), false, 20000);
            case "screenshot": return screenshot(args);
            case "cookies.get": return cookies(args, false);
            case "cookies.jar": return cookies(args, true);
            case "net.fetch": return netFetch(args);
            case "diag.log": return BridgeDiag.read(args.optInt("limit", 80));
            case "diag.clear": return BridgeDiag.clear();
            case "history.search": return BridgeSearch.historySearch(context, args);
            case "bookmarks.search": return BridgeSearch.bookmarksSearch(context, args);
            default:
                throw new BridgeCommandException("未知桥接命令：" + command);
        }
    }

    private JSONObject ping() throws Exception {
        return new JSONObject().put("pong", true).put("agent", "Chromix")
                .put("platform", "Android").put("version", io.github.chromix.BuildConfig.VERSION_NAME);
    }

    private JSONObject tabsList() throws Exception {
        long start = System.nanoTime();
        java.util.Map<Integer, io.github.chromix.core.CdpClient.Target> targets = BridgeTabs.targets();
        long entered = System.nanoTime();
        boolean canWait = Looper.myLooper() != Looper.getMainLooper() && !tabsRestoreSettled;
        long emptyDeadline = entered + 2_000_000_000L;
        long restoreDeadline = entered + 15_000_000_000L;
        List<BridgeTabs.Tab> tabs;
        int pendingTabs = 0;
        int tabState = -1;
        while (true) {
            tabs = onMain(() -> BridgeTabs.list(targets));
            if (tabs.isEmpty()) {
                if (!canWait || System.nanoTime() >= emptyDeadline) break;
                pauseForTabs();
                continue;
            }
            pendingTabs = onMain(BridgeTabs::pendingRestoreCount);
            tabState = onMain(BridgeTabs::tabStateInitialized);
            if (!canWait || !(pendingTabs > 0 || tabState == 0)
                    || System.nanoTime() >= restoreDeadline) break;
            pauseForTabs();
        }
        if (tabs.isEmpty()) {
            throw new BridgeCommandException("Chrome 标签页还没加载出来，请稍后再试", "NO_TABS");
        }
        tabsRestoreSettled = true;
        final List<BridgeTabs.Tab> found = tabs;
        final int pendingLeft = pendingTabs;
        final int tabStateLeft = tabState;
        String debug;
        try {
            debug = onMain(BridgeTabs::tabStateDebug);
        } catch (Throwable failure) {
            debug = "err=" + failure.getClass().getSimpleName();
        }
        final String tabStateDebug = debug.length() > 600 ? debug.substring(0, 600) : debug;
        int[] modelCounts;
        try {
            modelCounts = onMain(BridgeTabs::modelTabCounts);
        } catch (Throwable failure) {
            modelCounts = new int[]{-1, -1};
        }
        final int regularModelTabs = modelCounts[0];
        final int incognitoModelTabs = modelCounts[1];
        long listed = System.nanoTime();
        return onMain(() -> {
            int agent = agentTabId.get();
            if (agent > 0) {
                boolean present = false;
                for (BridgeTabs.Tab tab : found) if (tab.id == agent) { present = true; break; }
                if (!present) {
                    clearAgent(agent);
                    BridgeDiag.warn("agent tab " + agent + " is gone");
                }
            }
            JSONArray list = new JSONArray();
            for (BridgeTabs.Tab tab : found) {
                list.put(new JSONObject()
                        .put("id", tab.id)
                        .put("index", tab.modelIndex)
                        .put("active", tab.active)
                        .put("pinned", false)
                        .put("title", tab.title)
                        .put("url", tab.url)
                        .put("status", "complete")
                        .put("favIconUrl", JSONObject.NULL)
                        .put("controlled", false)
                        .put("agent", tab.id == agent)
                        .put("glowing", false)
                        .put("ringed", false)
                        .put("grouped", false)
                        .put("groupId", JSONObject.NULL)
                        .put("incognito", tab.incognito));
            }
            JSONObject result = new JSONObject().put("count", list.length())
                    .put("agentTabId", agent > 0 ? agent : JSONObject.NULL)
                    .put("tabs", list);
            long finished = System.nanoTime();
            long waitMs = (entered - start) / 1_000_000L;
            long readMs = (listed - entered) / 1_000_000L;
            long buildMs = (finished - listed) / 1_000_000L;
            if (list.length() >= 20 || waitMs + readMs + buildMs >= 200) {
                BridgeDiag.info("tabs.list count=" + list.length() + " pendingTabs=" + pendingLeft
                        + " tabState=" + tabStateLeft + " modelTabs=" + regularModelTabs
                        + "/" + incognitoModelTabs + " stateDebug=" + tabStateDebug + " waitMs=" + waitMs
                        + " readMs=" + readMs + " buildMs=" + buildMs);
            }
            return result;
        });
    }

    private static void pauseForTabs() throws BridgeCommandException {
        try {
            Thread.sleep(100L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BridgeCommandException("等待标签页加载被中断");
        }
    }

    private JSONObject tabGet() throws Exception {
        return onMain(() -> {
            BridgeTabs.Tab tab = BridgeTabs.active();
            return new JSONObject().put("id", tab.id).put("title", tab.title)
                    .put("url", tab.url).put("status", "complete").put("incognito", tab.incognito);
        });
    }

    private JSONObject tabOpen(JSONObject args) throws Exception {
        String url = args.optString("url", "");
        if (url.isEmpty()) throw new BridgeCommandException("tab.open 需要 url");
        boolean active = args.optBoolean("active", true);
        Boolean incognito = args.has("incognito") ? args.optBoolean("incognito", false) : null;
        return onMain(() -> {
            BridgeTabs.Tab tab = BridgeTabs.open(url, active, incognito);
            return new JSONObject().put("id", tab.id).put("url", tab.url).put("title", tab.title);
        });
    }

    private JSONObject tabClose(JSONObject args) throws Exception {
        int id = args.optInt("tabId", 0);
        if (id <= 0) id = targetTab(args);
        final int closing = id;
        return onMain(() -> {
            BridgeTabs.close(closing);
            clearAgent(closing);
            return new JSONObject().put("closed", closing);
        });
    }

    private JSONObject tabActivate(JSONObject args) throws Exception {
        int id = args.optInt("tabId", 0);
        if (id <= 0) id = targetTab(args);
        final int active = id;
        return onMain(() -> {
            BridgeTabs.activate(active);
            return new JSONObject().put("active", active);
        });
    }

    private JSONObject tabReload(JSONObject args) throws Exception {
        int id = args.optInt("tabId", 0);
        if (id <= 0) id = targetTab(args);
        BridgeTabs.reload(id);
        return new JSONObject().put("reloaded", id);
    }

    private JSONObject tabAgent(JSONObject args) throws Exception {
        String op = args.optString("op", "pick");
        if ("release".equals(op)) {
            int old = agentTabId.getAndSet(0);
            if (config != null) config.setAgentTab(0);
            BridgeDiag.info("agent release tab=" + old);
            return new JSONObject().put("ok", true).put("released", old);
        }
        int id;
        if ("use".equals(op)) {
            id = args.optInt("tabId", 0);
            if (id <= 0) id = onMain(BridgeTabs::activeId);
            final int selected = id;
            if (!onMain(() -> BridgeTabs.exists(selected))) throw new BridgeCommandException("标签页不存在或已关闭：" + selected);
        } else {
            final int prefer = agentTabId.get();
            java.util.Map<Integer, io.github.chromix.core.CdpClient.Target> targets = BridgeTabs.targets();
            BridgeTabs.Tab tab = onMain(() -> BridgeTabs.pickAgent(prefer, targets));
            id = tab.id;
        }
        final int chosen = id;
        BridgeTabs.Tab tab = onMain(() -> BridgeTabs.find(chosen));
        agentTabId.set(chosen);
        if (config != null) config.setAgentTab(chosen);
        BridgeDiag.info("agent " + op + " tab=" + chosen);
        return new JSONObject().put("ok", true).put("tabId", chosen)
                .put("url", tab.url).put("title", tab.title).put("active", tab.active);
    }

    private JSONObject tabGroup(JSONObject args) throws Exception {
        String op = args.optString("op", "status");
        JSONObject result = new JSONObject().put("supported", false)
                .put("reason", "Android Chrome 没有标签组 API，无法收纳");
        if ("status".equals(op)) return result.put("ok", true);
        return result.put("ok", false);
    }

    private JSONObject navProbe(JSONObject args) throws Exception {
        String url = args.optString("url", "");
        int timeout = clamp(args.optInt("timeout", 6000), 500, 15000);
        return probe(url, timeout);
    }

    private JSONObject navGoto(JSONObject args) throws Exception {
        String url = args.optString("url", "");
        if (RemoteUrls.navigationUrl(url) == null) throw new BridgeCommandException("goto 只支持 http(s) 网址");
        if (args.optBoolean("probe", true)) {
            JSONObject probe = probe(url, 6000);
            if (!probe.optBoolean("ok", false)) {
                return new JSONObject().put("ok", false).put("skipped", true).put("url", url)
                        .put("error", "目标不可达，已取消跳转（页面保留）：" + probe.optString("error", "unknown"));
            }
        }
        if (args.optBoolean("newTab", false)) {
            BridgeTabs.Tab tab = onMain(() -> BridgeTabs.open(url, true, null));
            return new JSONObject().put("ok", true).put("url", tab.url).put("tabId", tab.id).put("opened", true);
        }
        int tab = targetTab(args);
        String waitUntil = args.optString("waitUntil", "load").toLowerCase(java.util.Locale.ROOT);
        if (!"load".equals(waitUntil) && !"domcontentloaded".equals(waitUntil) && !"none".equals(waitUntil)) {
            waitUntil = "load";
        }
        long timeout = clamp(args.optInt("timeoutMs", 20000), 500, 30000);
        CompletableFuture<String> dom = new CompletableFuture<>();
        CompletableFuture<String> load = new CompletableFuture<>();
        BridgePage page = new BridgePage(tab, event -> {
            String method = event.optString("method", "");
            if ("Page.domContentEventFired".equals(method)) dom.complete("dom");
            else if ("Page.loadEventFired".equals(method)) load.complete("load");
        });
        try {
            page.call("Page.enable", new JSONObject(), 5000);
            JSONObject navigation = page.call("Page.navigate", new JSONObject().put("url", url), 15000);
            String error = navigation.optString("errorText", "");
            if (!error.isEmpty()) throw new BridgeCommandException("导航失败：" + error);
            long started = System.currentTimeMillis();
            boolean timedOut = false;
            if (!"none".equals(waitUntil)) {
                try {
                    ("domcontentloaded".equals(waitUntil) ? dom : load).get(timeout, TimeUnit.MILLISECONDS);
                } catch (TimeoutException failure) {
                    timedOut = true;
                }
            }
            JSONObject info = new JSONObject();
            for (int attempt = 0; attempt < 8; attempt++) {
                try {
                    info = page.locationAndTitle();
                    if (!info.optString("readyState", "").isEmpty()) break;
                } catch (Exception ignored) {
                    // A navigation can temporarily have no inspectable context.
                }
                Thread.sleep(100);
            }
            return new JSONObject().put("ok", true)
                    .put("url", info.optString("url", url))
                    .put("tabId", tab)
                    .put("readyState", info.optString("readyState", ""))
                    .put("title", info.optString("title", ""))
                    .put("waitedMs", System.currentTimeMillis() - started)
                    .put("navigation", timedOut ? "pending" : "done")
                    .put("timedOut", timedOut);
        } finally {
            page.close();
        }
    }

    private JSONObject navHistory(JSONObject args, boolean back) throws Exception {
        int tab = targetTab(args);
        try (BridgePage page = new BridgePage(tab, null)) {
            JSONObject history = page.call("Page.getNavigationHistory", new JSONObject(), 5000);
            JSONArray entries = history.optJSONArray("entries");
            int current = history.optInt("currentIndex", -1);
            int target = current + (back ? -1 : 1);
            if (entries == null || target < 0 || target >= entries.length()) {
                throw new BridgeCommandException(back ? "没有可后退的历史" : "没有可前进的历史");
            }
            JSONObject entry = entries.optJSONObject(target);
            if (entry == null) throw new BridgeCommandException("导航历史为空");
            page.call("Page.navigateToHistoryEntry",
                    new JSONObject().put("entryId", entry.optInt("id")), 5000);
            return new JSONObject().put("ok", true).put("via", "cdp");
        }
    }

    private JSONObject probe(String url, int timeout) throws Exception {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return new JSONObject().put("ok", false).put("url", url).put("error", "only http(s)");
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return new JSONObject().put("ok", false).put("url", url).put("error", "无效主机");
            }
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(scheme) ? 443 : 80);
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), timeout);
                return new JSONObject().put("ok", true).put("url", url).put("via", "tcp");
            }
        } catch (Throwable failure) {
            return new JSONObject().put("ok", false).put("url", url)
                    .put("error", shortMessage(failure));
        }
    }

    private JSONObject pageInfo(JSONObject args) throws Exception {
        int tab = targetTab(args);
        JSONObject info = pageCall(tab, "info", new JSONObject(), false, 12000);
        info.put("tabId", tab);
        info.put("agent", agentTabId.get() == tab);
        info.put("active", isActive(tab));
        return info;
    }

    private JSONObject pageFunction(String name, JSONObject args, boolean mainWorld, long timeout) throws Exception {
        int tab = targetTab(args);
        return pageCall(tab, name, copyArgs(args), mainWorld, timeout);
    }

    private JSONObject pageQuery(JSONObject args) throws Exception {
        if (args.optString("selector", "").isEmpty() && args.optString("text", "").isEmpty()) {
            throw new BridgeCommandException("selector 或 text 至少需要一个");
        }
        JSONObject copy = copyArgs(args);
        if (!copy.has("max") && args.has("limit")) copy.put("max", args.optInt("limit"));
        if (!args.has("selector") && !args.optString("text", "").isEmpty()) {
            copy.put("selector", "text=" + args.optString("text", ""));
        }
        return pageFunction("query", copy, false, 20000);
    }

    private JSONObject pageQueryAction(String name, JSONObject args) throws Exception {
        if (args.optString("selector", "").isEmpty() && args.optString("text", "").isEmpty()) {
            throw new BridgeCommandException("selector 或 text 至少需要一个");
        }
        JSONObject copy = copyArgs(args);
        if (!args.has("selector") && !args.optString("text", "").isEmpty()) {
            copy.put("selector", "text=" + args.optString("text", ""));
        }
        return pageFunction(name, copy, false, 20000);
    }

    private JSONObject pageWait(JSONObject args) throws Exception {
        if (args.optString("selector", "").isEmpty()) throw new BridgeCommandException("selector required");
        long ms = clamp(args.optInt("ms", 8000), 200, 20000);
        JSONObject copy = copyArgs(args);
        copy.put("ms", (int) ms);
        return pageFunction("wait", copy, false, ms + 5000);
    }

    private JSONObject pageWaitFor(JSONObject args) throws Exception {
        long ms = clamp(args.optInt("ms", 15000), 200, 25000);
        JSONObject copy = copyArgs(args);
        copy.put("ms", (int) ms);
        return pageFunction("waitFor", copy, false, ms + 5000);
    }

    private JSONObject pageHelp(JSONObject args) throws Exception {
        long ms = clamp(args.optInt("ms", 120000), 500, 80000);
        JSONObject copy = copyArgs(args);
        copy.put("ms", (int) ms);
        return pageFunction("help", copy, false, ms + 5000);
    }

    private JSONObject pageEval(JSONObject args) throws Exception {
        int tab = targetTab(args);
        String code = args.optString("code", args.optString("js", ""));
        if (code.isEmpty()) throw new BridgeCommandException("page.eval 需要 code");
        int timeout = clamp(args.optInt("timeout", 8000), 200, 30000);
        try (BridgePage page = new BridgePage(tab, null)) {
            return page.evaluateCode(code, timeout);
        }
    }

    private JSONObject pageObserve(JSONObject args) throws Exception {
        int tab = targetTab(args);
        try (BridgePage page = new BridgePage(tab, null)) {
            JSONObject info = page.callFunction("info", new JSONObject(), false, 12000);
            JSONObject snapshotArgs = new JSONObject();
            if (args.has("max")) snapshotArgs.put("max", args.optInt("max"));
            else if (args.has("limit")) snapshotArgs.put("max", args.optInt("limit"));
            if (args.optBoolean("rect", false)) snapshotArgs.put("rect", true);
            if (!args.optString("scope", "").isEmpty()) snapshotArgs.put("scope", args.optString("scope"));
            JSONObject snapshot = page.callFunction("snapshot", snapshotArgs, false, 25000);
            JSONObject result = new JSONObject().put("info", info).put("snapshot", snapshot);
            if (args.optBoolean("shot", false)) {
                try {
                    result.put("screenshot", screenshotJson(page, tab, info, args));
                } catch (Throwable failure) {
                    result.put("shotError", shortMessage(failure));
                }
            }
            return result;
        }
    }

    private JSONObject pageMark(JSONObject args, boolean on) throws Exception {
        JSONObject copy = copyArgs(args);
        copy.put("on", on).put("prefix", "\u25c6 ");
        if (on) {
            copy.put("icon", MARK_ICON);
            copy.put("frameMs", 90);
        }
        return pageFunction("mark", copy, false, 12000);
    }

    private JSONObject pageToggle(String name, JSONObject args) throws Exception {
        JSONObject copy = copyArgs(args);
        copy.put("on", args.optBoolean("on", true));
        return pageFunction(name, copy, false, 12000);
    }

    private JSONObject screenshot(JSONObject args) throws Exception {
        int tab = targetTab(args);
        try (BridgePage page = new BridgePage(tab, null)) {
            JSONObject info = new JSONObject();
            try {
                info = page.callFunction("info", new JSONObject(), false, 12000);
            } catch (Exception ignored) {
                info = page.locationAndTitle();
            }
            return screenshotJson(page, tab, info, args);
        }
    }

    private JSONObject screenshotJson(BridgePage page, int tab, JSONObject info, JSONObject args) throws Exception {
        String format = args.optString("format", "png");
        int quality = args.optInt("quality", 90);
        String data = page.captureScreenshot(format, quality);
        String actual = "jpeg".equalsIgnoreCase(format) ? "jpeg" : "png";
        return new JSONObject().put("tabId", tab)
                .put("url", info.optString("url", ""))
                .put("title", info.optString("title", ""))
                .put("mime", "jpeg".equals(actual) ? "image/jpeg" : "image/png")
                .put("bytes", Math.round(data.length() * 0.75))
                .put("base64", data);
    }

    private JSONObject pageCall(int tab, String name, JSONObject args, boolean mainWorld, long timeout) throws Exception {
        try (BridgePage page = new BridgePage(tab, null)) {
            return page.callFunction(name, args, mainWorld, timeout);
        }
    }

    private JSONObject cookies(JSONObject args, boolean jar) throws Exception {
        int tab = targetTab(args);
        try (BridgePage page = new BridgePage(tab, null)) {
            String url = args.optString("url", "");
            if (url.isEmpty()) {
                JSONObject info = page.callFunction("info", new JSONObject(), false, 12000);
                url = info.optString("url", "");
            }
            if (url.isEmpty()) throw new BridgeCommandException("无法确定当前页面地址");
            JSONObject reply = page.call("Network.getCookies",
                    new JSONObject().put("urls", new JSONArray().put(url)), 10000);
            JSONArray input = reply.optJSONArray("cookies");
            String name = args.optString("name", "");
            JSONArray output = new JSONArray();
            if (jar) {
                if (input != null) for (int i = 0; i < input.length(); i++) {
                    JSONObject cookie = input.optJSONObject(i);
                    if (cookie == null) continue;
                    if (!name.isEmpty() && !name.equals(cookie.optString("name", ""))) continue;
                    output.put(new JSONObject().put("name", cookie.optString("name", ""))
                            .put("value", cookie.optString("value", ""))
                            .put("domain", cookie.optString("domain", ""))
                            .put("path", cookie.optString("path", "/")));
                }
                return new JSONObject().put("url", url).put("count", output.length()).put("pairs", output);
            }
            if (input != null) for (int i = 0; i < input.length(); i++) {
                JSONObject cookie = input.optJSONObject(i);
                if (cookie == null) continue;
                if (!name.isEmpty() && !name.equals(cookie.optString("name", ""))) continue;
                String value = cookie.optString("value", "");
                double expires = cookie.optDouble("expires", -1);
                boolean session = expires <= 0;
                JSONObject item = new JSONObject()
                        .put("name", cookie.optString("name", ""))
                        .put("length", value.length())
                        .put("fp", fingerprint(value))
                        .put("domain", cookie.optString("domain", ""))
                        .put("path", cookie.optString("path", "/"))
                        .put("secure", cookie.optBoolean("secure", false))
                        .put("httpOnly", cookie.optBoolean("httpOnly", false))
                        .put("sameSite", sameSite(cookie.optString("sameSite", "")))
                        .put("session", session);
                if (!session) item.put("expirationDate", expires);
                output.put(item);
            }
            return new JSONObject().put("url", url).put("count", output.length())
                    .put("valueMode", "metadata-only")
                    .put("note", "值不外传；需要带 cookie 取页面请用 cookies.jar + fetch")
                    .put("cookies", output);
        }
    }

    private JSONObject netFetch(JSONObject args) throws Exception {
        String url = args.optString("url", "");
        if (RemoteUrls.navigationUrl(url) == null) throw new BridgeCommandException("net.fetch 只支持 http(s) 网址");
        int tab = targetTab(args);
        int timeout = clamp(args.optInt("timeout", 30000), 1000, 60000);
        JSONObject input = new JSONObject().put("url", url)
                .put("method", args.optString("method", "GET").toUpperCase(java.util.Locale.ROOT))
                .put("timeout", timeout);
        if (args.has("body")) input.put("body", args.optString("body", ""));
        if (args.optJSONObject("headers") != null) input.put("headers", args.optJSONObject("headers"));
        JSONObject raw = pageCall(tab, "fetch", input, false, timeout + 5000);
        if (raw.has("error")) {
            return new JSONObject().put("ok", false).put("url", url).put("error", raw.optString("error", "fetch failed"));
        }
        if (raw.optBoolean("binary", false)) {
            return new JSONObject().put("ok", raw.optBoolean("ok", false))
                    .put("status", raw.optInt("status", 0))
                    .put("url", raw.optString("url", url))
                    .put("contentType", raw.optString("contentType", ""))
                    .put("bytes", raw.optInt("bytes", 0))
                    .put("binary", true)
                    .put("note", "二进制内容不进上下文");
        }
        String body = raw.optString("body", "");
        String text;
        try {
            text = body.isEmpty() ? "" : new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException failure) {
            throw new BridgeCommandException("net.fetch 返回了无效正文", failure);
        }
        return new JSONObject().put("ok", raw.optBoolean("ok", false))
                .put("status", raw.optInt("status", 0))
                .put("statusText", raw.optString("statusText", ""))
                .put("url", raw.optString("url", url))
                .put("contentType", raw.optString("contentType", ""))
                .put("bytes", raw.optInt("bytes", 0))
                .put("text", text)
                .put("usedBrowserCookies", true)
                .put("note", "cookie 由浏览器附带，值没有进入扩展也没有进入上下文");
    }

    private int targetTab(JSONObject args) throws Exception {
        int explicit = args.optInt("tabId", 0);
        if (explicit > 0) return explicit;
        int agent = agentTabId.get();
        if (agent > 0) {
            try {
                if (!onMain(() -> BridgeTabs.exists(agent))) throw new BridgeCommandException("标签页不存在或已关闭");
                return agent;
            } catch (Exception ignored) {
                agentTabId.compareAndSet(agent, 0);
                if (config != null) config.setAgentTab(0);
            }
        }
        return onMain(BridgeTabs::activeId);
    }

    private boolean isActive(int tabId) {
        try {
            return onMain(BridgeTabs::activeId) == tabId;
        } catch (Exception failure) {
            return false;
        }
    }

    private void clearAgent(int id) {
        if (id != 0 && agentTabId.compareAndSet(id, 0) && config != null) config.setAgentTab(0);
    }

    private <T> T onMain(Callable<T> task) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return task.call();
        CompletableFuture<T> future = new CompletableFuture<>();
        main.post(() -> {
            try {
                future.complete(task.call());
            } catch (Throwable failure) {
                future.completeExceptionally(failure);
            }
        });
        try {
            return future.get(15000, TimeUnit.MILLISECONDS);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof BridgeCommandException) throw (BridgeCommandException) cause;
            if (cause instanceof Exception) throw (Exception) cause;
            throw failure;
        } catch (TimeoutException failure) {
            throw new BridgeCommandException("Chrome 主线程等待超时");
        }
    }

    private JSONObject copyArgs(JSONObject args) throws Exception {
        JSONObject copy = new JSONObject();
        java.util.Iterator<String> keys = args.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            copy.put(key, args.opt(key));
        }
        return copy;
    }

    private JSONObject withMax(JSONObject args) throws Exception {
        JSONObject copy = copyArgs(args);
        if (!copy.has("max") && args.has("limit")) copy.put("max", args.optInt("limit"));
        return copy;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String sameSite(String value) {
        String normalized = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
        switch (normalized) {
            case "none": return "no_restriction";
            case "lax": return "lax";
            case "strict": return "strict";
            default: return "unspecified";
        }
    }

    private static String fingerprint(String value) {
        int hash = 0x811c9dc5;
        String text = value == null ? "" : value;
        for (int i = 0; i < text.length(); i++) {
            hash ^= text.charAt(i);
            hash = (hash * 0x01000193) >>> 0;
        }
        return String.format(java.util.Locale.ROOT, "%08x", hash);
    }

    private static String shortMessage(Throwable failure) {
        String message = failure == null ? "" : failure.getMessage();
        return message == null || message.isEmpty() ? String.valueOf(failure) : message;
    }
}
