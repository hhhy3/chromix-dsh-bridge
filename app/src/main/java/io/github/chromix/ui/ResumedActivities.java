// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Tracks every Activity that is currently resumed. Android can keep more than
 * one Activity resumed (for example in multi-window mode), so a single
 * "current" reference incorrectly reports no foreground when one pauses.
 */
final class ResumedActivities<T> {
    interface Alive<T> {
        boolean test(T activity);
    }

    private final Map<T, Boolean> activities = new WeakHashMap<>();
    private final Alive<T> alive;

    ResumedActivities(Alive<T> alive) {
        this.alive = alive;
    }

    /** Adds an Activity and returns true when foreground transitions from empty to non-empty. */
    synchronized boolean resume(T activity) {
        prune();
        boolean wasEmpty = activities.isEmpty();
        if (activity != null) activities.put(activity, Boolean.TRUE);
        return wasEmpty && !activities.isEmpty();
    }

    /** Removes an Activity and returns true when foreground transitions from non-empty to empty. */
    synchronized boolean pause(T activity) {
        prune();
        boolean hadForeground = !activities.isEmpty();
        activities.remove(activity);
        prune();
        return hadForeground && activities.isEmpty();
    }

    synchronized boolean hasForeground() {
        prune();
        return !activities.isEmpty();
    }

    private void prune() {
        var iterator = activities.keySet().iterator();
        while (iterator.hasNext()) {
            T activity = iterator.next();
            if (activity == null || !alive.test(activity)) iterator.remove();
        }
    }
}
