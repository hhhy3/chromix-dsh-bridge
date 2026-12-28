package io.github.chromix.bridge;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BridgePageScriptsTest {
    @Test
    public void bundleContainsTheExpectedCommands() throws Exception {
        String script = BridgePageScripts.bundle();
        assertTrue(script.contains("function fSnapshot"));
        assertTrue(script.contains("function netFetch"));
        assertTrue(script.contains("return Object.freeze({"));
        assertFalse(script.contains("__CHECK__"));
        assertFalse(script.contains("__REALM__"));
    }
}
