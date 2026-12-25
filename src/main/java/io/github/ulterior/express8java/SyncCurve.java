// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** How well each frequency matched the sync tones in the first search, for the curve in the spectrogram.
 *
 * @param match strength relative to the noise, for each bin of 3.125 Hz
 * @param firstBin number of the first bin
 * @param threshold strength from which on the decoder tries to decode */
public record SyncCurve(float[] match, int firstBin, float threshold) { }
