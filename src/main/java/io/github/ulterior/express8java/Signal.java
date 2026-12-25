// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** A decoded signal. Time: start in s from the beginning of the recording. */
record Signal(byte[] bits, byte[] tones, float freq, float time, float snr, float sync, int errors, float distance, int ap) { }
