// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import io.github.chromix.core.CdpClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** One connection to a single Chrome tab, with page-command helpers. */
final class BridgePage implements AutoCloseable {
    interface EventSink {
        void accept(JSONObject event);
    }

    private final int tabId;
    private final CdpClient client;
    private final String bundle;

    BridgePage(int tabId, EventSink events) throws Exception {
        this.tabId = tabId;
        this.client = new CdpClient(tabId, event -> {
            if (events != null) events.accept(event);
        }, ignored -> { });
        try {
            this.bundle = BridgePageScripts.bundle();
        } catch (Exception failure) {
            client.close();
            throw failure;
        }
    }

    int tabId() { return tabId; }

    JSONObject call(String method, JSONObject params, long timeoutMs) throws Exception {
        long wait = Math.max(1000L, timeoutMs);
        try {
            return client.commandAsync("", method, params, wait, false)
                    .get(wait + 5000L, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            throw new BridgeCommandException("Chrome 命令超时：" + method);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            String message = cause == null || cause.getMessage() == null
                    ? String.valueOf(cause) : cause.getMessage();
            throw new BridgeCommandException("Chrome 命令失败：" + message, cause);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new BridgeCommandException("Chrome 命令被中断：" + method, failure);
        }
    }

    JSONObject info() throws Exception {
        return callFunction("info", new JSONObject(), false, 12000);
    }

    JSONObject callFunction(String name, JSONObject args, boolean mainWorld, long timeoutMs) throws Exception {
        String expression = "(async()=>{try{const api=" + bundle
                + ";const r=await api[" + JSONObject.quote(name) + "](" + args.toString()
                + ");return JSON.stringify({__ok:true,value:r===undefined?null:r});}"
                + "catch(e){return JSON.stringify({__ok:false,error:String((e&&e.message)||e)});}})()";
        Object value = evaluate(expression, mainWorld ? null : isolatedContext(), timeoutMs);
        if (!(value instanceof String)) throw new BridgeCommandException("页面脚本没有返回结果");
        JSONObject result;
        try {
            result = new JSONObject((String) value);
        } catch (JSONException failure) {
            throw new BridgeCommandException("页面脚本返回了无效结果", failure);
        }
        if (!result.optBoolean("__ok", false)) {
            throw new BridgeCommandException(result.optString("error", "页面脚本执行失败"));
        }
        Object data = result.opt("value");
        if (data instanceof JSONObject) return (JSONObject) data;
        if (data instanceof JSONArray) return new JSONObject().put("items", data);
        if (data instanceof String) return new JSONObject().put("value", data);
        return data == null || data == JSONObject.NULL ? new JSONObject() : new JSONObject().put("value", data);
    }

    JSONObject evaluateCode(String code, int timeoutMs) throws Exception {
        long ms = Math.max(200, Math.min(timeoutMs, 30000));
        String expression = "(async()=>{try{const __v=await Promise.race([Promise.resolve().then(()=>("
                + code + ")),new Promise((_,rej)=>setTimeout(()=>rej(new Error('eval 超时（" + ms
                + "ms 内没 settle）'))," + ms + "))]);try{return JSON.stringify({result:__v===undefined?null:__v});}"
                + "catch(e){return JSON.stringify({result:String(__v)});}}"
                + "catch(e){return JSON.stringify({error:String((e&&e.message)||e)});}})()";
        try {
            return parseEval(evaluate(expression, null, ms + 5000));
        } catch (Exception expressionFailure) {
            String statement = "(async()=>{try{const __v=await Promise.race([(async()=>{"
                    + code + "\n})(),new Promise((_,rej)=>setTimeout(()=>rej(new Error('eval 超时（" + ms
                    + "ms 内没 settle）'))," + ms + "))]);try{return JSON.stringify({result:__v===undefined?null:__v});}"
                    + "catch(e){return JSON.stringify({result:String(__v)});}}"
                    + "catch(e){return JSON.stringify({error:String((e&&e.message)||e)});}})()";
            try {
                return parseEval(evaluate(statement, null, ms + 5000));
            } catch (Exception statementFailure) {
                return new JSONObject().put("error", "页面脚本没有返回结果（执行被中断或页面拦截）");
            }
        }
    }

    private JSONObject parseEval(Object value) throws JSONException {
        if (!(value instanceof String)) return new JSONObject().put("error", "页面脚本没有返回结果");
        JSONObject parsed = new JSONObject((String) value);
        if (parsed.has("error")) return parsed;
        if (parsed.has("result")) return parsed;
        return new JSONObject().put("error", "页面脚本返回了无效结果");
    }

    String captureScreenshot(String format, int quality) throws Exception {
        String actual = "jpeg".equalsIgnoreCase(format) ? "jpeg" : "png";
        JSONObject params = new JSONObject().put("format", actual);
        if ("jpeg".equals(actual)) {
            params.put("quality", Math.max(1, Math.min(100, quality)));
        }
        try { call("Page.bringToFront", new JSONObject(), 3000); } catch (Exception ignored) { }
        try { call("Page.enable", new JSONObject(), 5000); } catch (Exception ignored) { }
        JSONObject reply;
        try {
            // On Android Chrome the surface capture path can stall; the view-backed
            // path is the one used by DevTools' own Android screenshot flow.
            reply = call("Page.captureScreenshot",
                    new JSONObject(params.toString()).put("fromSurface", false)
                            .put("captureBeyondViewport", false), 15000);
        } catch (Exception first) {
            reply = call("Page.captureScreenshot", params, 15000);
        }
        String data = reply.optString("data", "");
        if (data.isEmpty()) throw new BridgeCommandException("页面截图没有返回数据");
        return data;
    }

    JSONObject locationAndTitle() throws Exception {
        Object value = evaluate(
                "JSON.stringify({url:location.href,title:document.title,readyState:document.readyState})",
                null, 5000);
        if (!(value instanceof String)) return new JSONObject();
        try {
            return new JSONObject((String) value);
        } catch (JSONException failure) {
            return new JSONObject();
        }
    }

    private int isolatedContext() throws Exception {
        JSONObject tree = call("Page.getFrameTree", new JSONObject(), 5000);
        JSONObject frameTree = tree.optJSONObject("frameTree");
        JSONObject frame = frameTree == null ? null : frameTree.optJSONObject("frame");
        if (frame == null || frame.optString("id", "").isEmpty()) {
            throw new BridgeCommandException("无法定位页面主框架");
        }
        JSONObject reply = call("Page.createIsolatedWorld",
                new JSONObject().put("frameId", frame.getString("id"))
                        .put("worldName", "chromix-dsh-bridge")
                        .put("grantUniveralAccess", false), 5000);
        return reply.getInt("executionContextId");
    }

    private Object evaluate(String expression, Integer contextId, long timeoutMs) throws Exception {
        JSONObject params = new JSONObject()
                .put("expression", expression)
                .put("awaitPromise", true)
                .put("returnByValue", true)
                .put("allowUnsafeEvalBlockedByCSP", true)
                .put("userGesture", true);
        if (contextId != null) params.put("contextId", contextId);
        JSONObject reply = call("Runtime.evaluate", params, timeoutMs);
        if (reply.has("exceptionDetails")) {
            JSONObject details = reply.optJSONObject("exceptionDetails");
            String text = details == null ? "页面脚本异常" : details.optString("text", "页面脚本异常");
            throw new BridgeCommandException(text);
        }
        JSONObject result = reply.optJSONObject("result");
        return result == null ? null : result.opt("value");
    }

    @Override
    public void close() {
        client.close();
    }
}
