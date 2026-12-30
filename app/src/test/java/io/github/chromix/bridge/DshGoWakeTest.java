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
}
