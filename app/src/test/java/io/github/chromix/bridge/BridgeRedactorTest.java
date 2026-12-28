package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BridgeRedactorTest {
    @Test
    public void masksCommonSecretsAndKeepsNonSecrets() throws Exception {
        JSONObject input = new JSONObject()
                .put("phone", "13812345678")
                .put("email", "alice@example.com")
                .put("idcard", "11010519491231002X")
                .put("note", "普通文本 13812345678")
                .put("password", "password=abc123")
                .put("token", "token: \"secret-value\"")
                .put("count", 42)
                .put("nested", new JSONArray().put("alice@example.com"));
        JSONObject output = BridgeRedactor.redact("page.text", input);
        assertEquals("138****5678", output.getString("phone"));
        assertEquals("a***@example.com", output.getString("email"));
        assertEquals("110105********002X", output.getString("idcard"));
        assertEquals("普通文本 138****5678", output.getString("note"));
        assertEquals("password=******", output.getString("password"));
        assertEquals("token: \"************\"", output.getString("token"));
        assertEquals(42, output.getInt("count"));
        assertEquals("a***@example.com", output.getJSONArray("nested").getString(0));
    }

    @Test
    public void skipsScreenshotBase64AndCookieJar() throws Exception {
        String image = "13812345678";
        JSONObject shot = new JSONObject().put("base64", image).put("title", "alice@example.com");
        JSONObject output = BridgeRedactor.redact("screenshot", shot);
        assertEquals(image, output.getString("base64"));
        assertEquals("a***@example.com", output.getString("title"));

        JSONObject jar = new JSONObject().put("pairs",
                new JSONArray().put(new JSONObject().put("name", "session").put("value", "13812345678")));
        assertEquals("13812345678", BridgeRedactor.redact("cookies.jar", jar)
                .getJSONArray("pairs").getJSONObject(0).getString("value"));
    }

    @Test
    public void skipsPingAndTabMetadataAndHandlesDeepJson() throws Exception {
        JSONObject input = new JSONObject().put("phone", "13812345678");
        assertEquals("13812345678", BridgeRedactor.redact("ping", input).getString("phone"));
        assertEquals("13812345678", BridgeRedactor.redact("tabs.list", input).getString("phone"));

        Object value = input;
        for (int i = 0; i < 14; i++) value = new JSONObject().put("nested", value);
        String text = BridgeRedactor.redact("page.text", new JSONObject().put("root", value)).toString();
        assertTrue(text.contains("too deep"));
        assertFalse(text.contains("13812345678"));
    }
}
