package io.github.chromix.bridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class DshGoWakeTest {
    @Test
    public void bindRetryBacksOffAndCaps() {
        assertEquals(2000L, DshGoWake.nextRetryDelayMs(1000L));
        assertEquals(4000L, DshGoWake.nextRetryDelayMs(2000L));
        assertEquals(30000L, DshGoWake.nextRetryDelayMs(20000L));
        assertEquals(30000L, DshGoWake.nextRetryDelayMs(30000L));
        assertEquals(2000L, DshGoWake.nextRetryDelayMs(0L));
    }

    @Test
    public void targetCandidatesPreferRequestedThenSavedThenDefault() {
        assertEquals(java.util.List.of("com.chrome.beta", "com.chrome.dev", "com.android.chrome"),
                DshGoWake.targetCandidates("com.chrome.beta", "com.chrome.dev", "com.android.chrome"));
        assertEquals(java.util.List.of("com.android.chrome", "com.chrome.beta", "com.chrome.dev"),
                DshGoWake.targetCandidates("bad.package", null, "com.android.chrome"));
    }
}
