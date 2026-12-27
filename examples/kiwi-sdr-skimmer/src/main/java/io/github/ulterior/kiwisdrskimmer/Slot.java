// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import java.time.Instant;

/** 15 s of audio for the decoder.
 *
 * @param start start of the slot
 * @param coverage part of the slot that has audio
 * @param level mean S-meter reading, dBm
 * @param delay of the audio in s, already corrected in this slot
 * @param receiver its label
 * @param samples 12000 per second */
record Slot(Instant start, double coverage, double level, double delay, String receiver, short[] samples) { }
