// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

/** A user-visible failure from one bridge command. */
final class BridgeCommandException extends Exception {
    final String code;

    BridgeCommandException(String message) {
        super(message);
        this.code = null;
    }

    BridgeCommandException(String message, Throwable cause) {
        super(message, cause);
        this.code = null;
    }

    BridgeCommandException(String message, String code) {
        super(message);
        this.code = code;
    }

    BridgeCommandException(String message, String code, Throwable cause) {
        super(message, cause);
        this.code = code;
    }
}
