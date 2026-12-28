// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

/** Immutable status snapshot for the bridge settings page and diagnostics. */
public final class BridgeStatus {
    public enum State {
        DISABLED,
        WAITING_BRIDGE,
        AUTO_PAIRING,
        WAITING_CODE,
        CONNECTED,
        ERROR
    }

    public final State state;
    public final String detail;
    public final boolean tokenPresent;
    public final int paired;
    public final boolean bridgeOnline;
    public final String extName;
    public final String extVer;
    public final long served;
    public final String lastCommand;
    public final long lastCommandAt;
    public final long updatedAt;

    BridgeStatus(State state, String detail, boolean tokenPresent, int paired,
                 boolean bridgeOnline, String extName, String extVer, long served,
                 String lastCommand, long lastCommandAt, long updatedAt) {
        this.state = state;
        this.detail = detail == null ? "" : detail;
        this.tokenPresent = tokenPresent;
        this.paired = paired;
        this.bridgeOnline = bridgeOnline;
        this.extName = extName == null ? "" : extName;
        this.extVer = extVer == null ? "" : extVer;
        this.served = served;
        this.lastCommand = lastCommand == null ? "" : lastCommand;
        this.lastCommandAt = lastCommandAt;
        this.updatedAt = updatedAt;
    }
}
