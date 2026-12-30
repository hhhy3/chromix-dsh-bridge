package io.github.chromix;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MainActivityActionTest {
    @Test public void heroActionFollowsActivationScopeAndChromeState() {
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(false, false, false));
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(false, true, false));
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(true, false, false));
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(true, false, true));
        assertEquals(MainActivity.HeroAction.REQUEST_SCOPE,
                MainActivity.resolveHeroAction(true, true, false));
        assertEquals(MainActivity.HeroAction.OPEN_CHROME,
                MainActivity.resolveHeroAction(true, true, true));
    }

    @Test public void preferredBrowserFallsBackThroughChromeChannels() {
        assertEquals("com.chrome.beta", MainActivity.preferredBrowser(
                List.of("com.chrome.beta", "com.chrome.dev")));
        assertEquals("com.android.chrome", MainActivity.preferredBrowser(
                List.of("com.android.chrome", "com.chrome.beta")));
        assertEquals(null, MainActivity.preferredBrowser(List.of()));
    }

    @Test public void browserScopeMatchesAnyChromeChannel() {
        assertTrue(MainActivity.hasBrowserScope(List.of("com.chrome.dev")));
        assertTrue(MainActivity.hasBrowserScope(List.of("com.android.chrome")));
        assertFalse(MainActivity.hasBrowserScope(List.of("com.example.other")));
        assertFalse(MainActivity.hasBrowserScope(null));
    }
}
