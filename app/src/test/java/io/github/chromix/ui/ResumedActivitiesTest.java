package io.github.chromix.ui;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ResumedActivitiesTest {
    @Test
    public void pausingOneOfTwoResumedActivitiesKeepsForeground() {
        Map<String, Boolean> alive = new HashMap<>();
        alive.put("window-a", true);
        alive.put("window-b", true);
        ResumedActivities<String> tracker = new ResumedActivities<>(name -> alive.getOrDefault(name, false));

        assertTrue(tracker.resume("window-a"));
        assertFalse(tracker.resume("window-b"));
        assertFalse(tracker.pause("window-a"));
        assertTrue(tracker.hasForeground());
        assertTrue(tracker.pause("window-b"));
        assertFalse(tracker.hasForeground());
    }

    @Test
    public void finishingActivityIsPrunedWithoutAnExplicitPause() {
        Map<String, Boolean> alive = new HashMap<>();
        alive.put("window-a", true);
        alive.put("window-b", true);
        ResumedActivities<String> tracker = new ResumedActivities<>(name -> alive.getOrDefault(name, false));

        tracker.resume("window-a");
        tracker.resume("window-b");
        alive.put("window-a", false);
        assertTrue(tracker.hasForeground());
        alive.put("window-b", false);
        assertFalse(tracker.hasForeground());
    }

    @Test
    public void repeatedPauseDoesNotReportALostForegroundTwice() {
        ResumedActivities<String> tracker = new ResumedActivities<>(name -> true);
        assertTrue(tracker.resume("window-a"));
        assertTrue(tracker.pause("window-a"));
        assertFalse(tracker.pause("window-a"));
        assertFalse(tracker.hasForeground());
    }
}
