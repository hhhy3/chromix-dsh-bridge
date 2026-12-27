// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.host;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ChromeCommandLineFeaturesTest {
    private static final ChromeCommandLineFeatures.Feature NTP =
            new ChromeCommandLineFeatures.Feature(ChromeCommandLineFeatures.NTP_FEATURE, ChromeCommandLineFeatures.NTP_SPEC);
    private static final ChromeCommandLineFeatures.Feature SITE =
            new ChromeCommandLineFeatures.Feature(ChromeCommandLineFeatures.SITE_SEARCH_FEATURE, ChromeCommandLineFeatures.SITE_SEARCH_FEATURE);

    @Test public void mergesMultipleFeaturesIntoSingleEnableFlag() {
        var r = ChromeCommandLineFeatures.merge(new String[]{"chrome", "--enable-features=Foo"}, List.of(NTP, SITE));
        assertArrayEquals(new String[]{"chrome", "--enable-features=Foo," + NTP.spec() + "," + SITE.spec()}, r.args());
        assertEquals(List.of(NTP.name(), SITE.name()), r.applied());
    }

    @Test public void createsEnableFlagWhenAbsent() {
        var r = ChromeCommandLineFeatures.merge(null, List.of(SITE));
        assertArrayEquals(new String[]{"", "--enable-features=OmniboxSiteSearch"}, r.args());
        assertEquals(List.of(SITE.name()), r.applied());
    }

    @Test public void skipsOnlyConflictingFeatureIndependently() {
        String[] input = {"chrome", "--disable-features=OmniboxSiteSearch", "--enable-features=Other"};
        var r = ChromeCommandLineFeatures.merge(input, List.of(NTP, SITE));
        assertArrayEquals(new String[]{"chrome", "--disable-features=OmniboxSiteSearch", "--enable-features=Other," + NTP.spec()}, r.args());
        assertEquals(List.of(NTP.name()), r.applied());
        assertEquals("--enable-features=Other", input[2]);
    }

    @Test public void doesNotTreatSubstringAsConflict() {
        String[] input = {"chrome", "--enable-features=OmniboxSiteSearchExtra"};
        var r = ChromeCommandLineFeatures.merge(input, List.of(SITE));
        assertArrayEquals(new String[]{"chrome", "--enable-features=OmniboxSiteSearchExtra,OmniboxSiteSearch"}, r.args());
        assertEquals(List.of(SITE.name()), r.applied());
    }

    @Test public void respectsEndOfOptionsAndDuplicateEnableFlags() {
        String[] stop = {"chrome", "--", "--enable-features=Foo"};
        assertSame(stop, ChromeCommandLineFeatures.merge(stop, List.of(NTP, SITE)).args());
        String[] dup = {"chrome", "--enable-features=A", "--enable-features=B"};
        assertSame(dup, ChromeCommandLineFeatures.merge(dup, List.of(NTP, SITE)).args());
        assertTrue(ChromeCommandLineFeatures.merge(new String[]{"chrome"}, List.of()).applied().isEmpty());
    }
}
