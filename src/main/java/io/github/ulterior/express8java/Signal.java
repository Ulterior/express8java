// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** A decoded signal. Time: start in s from the beginning of the recording. Extra: null, or only the methods that came last have found
 * it, see Ft8Decoder; then this is how it would have failed without them. */
record Signal(byte[] bits, byte[] tones, float freq, float time, float snr, float sync, int errors, float distance, int ap, Band.Failure extra) {
    Signal withExtra(Band.Failure failure) { return new Signal(bits, tones, freq, time, snr, sync, errors, distance, ap, failure); }
}
