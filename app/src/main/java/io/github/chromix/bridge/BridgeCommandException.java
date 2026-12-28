// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

/** A user-visible failure from one bridge command. */
final class BridgeCommandException extends Exception {
    BridgeCommandException(String message) {
        super(message);
    }

    BridgeCommandException(String message, Throwable cause) {
        super(message, cause);
    }
}
