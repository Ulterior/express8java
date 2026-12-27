// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** A decoded message.
 *
 * @param text decoded text
 * @param snr signal-to-noise ratio in dB in 2500 Hz bandwidth, not below -24
 * @param timeOffset start time in seconds relative to the nominal start, which is 0.5 s into the slot
 * @param frequency frequency of the lowest tone in Hz
 * @param sync strength of the synchronisation tones relative to the noise
 * @param quality near 1 is a clean decode, near 0 or negative is marginal and more likely false
 * @param aprioriType type of a-priori information used, 0 if none
 * @param extraDeep only the extra deep steps found it */
public record Ft8Message(String text, int snr, float timeOffset, float frequency, float sync, float quality, int aprioriType,
    boolean extraDeep) { }
