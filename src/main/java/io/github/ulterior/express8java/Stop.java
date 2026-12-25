// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** Ends a program with a message and an exit code. */
final class Stop extends RuntimeException {
    private static final long serialVersionUID = 1;

    final int code;

    Stop(int code, String message) {
        super(message);
        this.code = code;
    }
}
