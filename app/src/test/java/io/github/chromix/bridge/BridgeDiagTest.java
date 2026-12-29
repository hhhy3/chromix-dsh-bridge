// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public final class BridgeDiagTest {
    @Test public void readReturnsMostRecentLinesWithinLimit() throws Exception {
        BridgeDiag.clear();
        BridgeDiag.info("first");
        BridgeDiag.warn("second");
        BridgeDiag.info("third");

        JSONObject all = BridgeDiag.read(80);
        assertEquals(3, all.getInt("total"));
        assertEquals(3, all.getJSONArray("lines").length());

        JSONObject limited = BridgeDiag.read(2);
        JSONArray lines = limited.getJSONArray("lines");
        assertEquals(3, limited.getInt("total"));
        assertEquals(2, lines.length());
        assertEquals("second", lines.getJSONObject(0).getString("msg"));
        assertEquals("third", lines.getJSONObject(1).getString("msg"));
    }

    @Test public void clearRemovesLinesAndLongMessagesAreTruncated() throws Exception {
        BridgeDiag.clear();
        BridgeDiag.info("x".repeat(500));
        JSONObject value = BridgeDiag.read(1);
        assertEquals(300, value.getJSONArray("lines").getJSONObject(0).getString("msg").length());

        assertTrue(BridgeDiag.clear().getBoolean("ok"));
        assertEquals(0, BridgeDiag.read(80).getInt("total"));
    }
}
