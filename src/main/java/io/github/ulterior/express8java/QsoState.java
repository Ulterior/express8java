// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** How far a contact has got, for a-priori decoding. */
public enum QsoState {
    /** Calling CQ, or listening. */
    CALLING,
    /** Replying to a call. */
    REPLYING,
    /** Sending a report. */
    REPORT,
    /** Sending R and a report. */
    ROGER_REPORT,
    /** Sending RRR or RR73. */
    ROGERS,
    /** Sending 73. */
    SIGNOFF
}
