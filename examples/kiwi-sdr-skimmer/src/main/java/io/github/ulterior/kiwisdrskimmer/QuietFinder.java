// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

/** Notices when a receiver brings no messages: it may have no antenna, or the band is closed. */
final class QuietFinder {
    private String receiver = "";
    private int empty;

    /** Takes the number of messages of a slot. Returns whether QUIET_SLOTS slots in a row had none. */
    boolean add(String label, int messages) {
        if (!label.equals(receiver)) {
            receiver = label;
            empty = 0;
        }
        empty = messages == 0 ? empty + 1 : 0;
        if (empty < QUIET_SLOTS) return false;
        empty = 0;
        return true;
    }
}
