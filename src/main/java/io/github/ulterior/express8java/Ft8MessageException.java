// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** The message cannot be sent exactly as it is. */
public final class Ft8MessageException extends IllegalArgumentException {
    private static final long serialVersionUID = 1;

    /** What a receiver would show, or null. */
    private final String sent;

    Ft8MessageException(String message, String sent) {
        super("cannot encode message\ninput message (" + message.length() + " chars): " + message
            + "\nwhat FT8 can encode (" + (sent == null ? 0 : sent.length()) + " chars): " + (sent == null ? "" : sent));
        this.sent = sent;
    }

    /** What a receiver would show.
     *
     * @return the text, or null if there is none */
    public String sent() { return sent; }
}
