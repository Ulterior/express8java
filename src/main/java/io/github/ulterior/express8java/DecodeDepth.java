// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** How hard to search. */
public enum DecodeDepth {
    /** One stage, basic error correction. */
    FAST(DEPTH_FAST),
    /** Three stages, stronger error correction. */
    NORMAL(DEPTH_NORMAL),
    /** All of that, then weaker candidates and harder error correction on what is left. */
    DEEP(DEPTH_DEEP);

    final int level;

    DecodeDepth(int level) { this.level = level; }
}
