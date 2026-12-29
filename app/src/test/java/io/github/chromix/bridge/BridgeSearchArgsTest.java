// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public final class BridgeSearchArgsTest {
    @Test public void prefersQAndFallsBackToText() throws Exception {
        assertEquals("github", BridgeSearchArgs.query(new JSONObject().put("q", "github").put("text", "other")));
        assertEquals("github", BridgeSearchArgs.query(new JSONObject().put("text", "github")));
        assertEquals("", BridgeSearchArgs.query(new JSONObject()));
    }

    @Test public void clampsMaxAndAcceptsLimitAlias() throws Exception {
        assertEquals(5, BridgeSearchArgs.max(new JSONObject().put("max", 5), 30, 200));
        assertEquals(7, BridgeSearchArgs.max(new JSONObject().put("limit", 7), 30, 200));
        assertEquals(200, BridgeSearchArgs.max(new JSONObject().put("max", 1000), 30, 200));
        assertEquals(30, BridgeSearchArgs.max(new JSONObject().put("max", -5), 30, 200));
        assertEquals(30, BridgeSearchArgs.max(new JSONObject(), 30, 200));
    }

    @Test public void likePatternEscapesWildcards() {
        assertEquals("%github%", BridgeSearchArgs.likePattern("github"));
        assertEquals("%100\\%%", BridgeSearchArgs.likePattern("100%"));
        assertEquals("%a\\_b%", BridgeSearchArgs.likePattern("a_b"));
        assertEquals("%a\\\\b%", BridgeSearchArgs.likePattern("a\\b"));
    }
}
