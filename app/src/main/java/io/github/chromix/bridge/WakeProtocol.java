// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

/** Shared constants between the DSH Go wake trigger and the system_server freeform hook. */
public final class WakeProtocol {
    public static final String CHROME_PACKAGE = "com.android.chrome";
    public static final String EXTRA_OPEN_FREEFORM = "io.github.chromix.extra.OPEN_FREEFORM";
    public static final String SOCKET_NAME = "chromix.wake.dshgo";

    private WakeProtocol() { }
}
