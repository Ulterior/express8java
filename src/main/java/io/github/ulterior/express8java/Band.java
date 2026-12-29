// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The spectrum of the whole recording, 1/16 Hz per bin, which the candidates are cut out of, and which of them have failed.
 *
 * <p>Between passes only the signals just decoded are subtracted. Most candidates are far from them in frequency, so the next
 * pass would demodulate the same data and fail in the same way. For every pass the energy of the change in each 1 Hz block of
 * the spectrum is kept. A candidate that failed is skipped if the changes since then, within the band it is demodulated from,
 * add up to less than 1e-8 of that band's energy (-80 dB). Beyond depth 2 every stage subtracts all signals anew and in another
 * way, which changes every band a little, so there the limit is higher. */
final class Band {
    /** Why a candidate gave no message. */
    enum Failure { SYNC, DECODE, TRY_AGAIN }

    private record Attempt(float freq, float time, int pass, int next, Failure failure, int method) { }

    private final Fft fft = Fft.of(BAND_FFT/2);
    private final float[] z = new float[BAND_FFT];
    private final float[][] res = new float[2][BAND_MAX_BIN], ims = new float[2][BAND_MAX_BIN];
    private final float[] energies = new float[BAND_BLOCK], moves = new float[BAND_BLOCK];
    private final double[] energy = new double[BAND_BLOCKS + 1];              // of this pass: sums over the blocks before
    private final double[][] change = new double[MAX_PASSES][BAND_BLOCKS + 1]; // of pass p against p - 1: the same
    private final List<Attempt> attempts = new ArrayList<>();
    private final int[] last = new int[SPEC_BINS + 1];                        // the last attempt near each frequency
    private int current, passes, low, high;

    /** The limit of this stage, see REUSE_CHANGE. */
    double reuse = REUSE_CHANGE;

    float[] re() { return res[current]; }
    float[] im() { return ims[current]; }

    /** For a new recording. */
    void reset() {
        current = passes = 0;
        attempts.clear();
        Arrays.fill(last, -1);
    }

    /** Before update: the band to search, in Hz. */
    void setRange(int lowHz, int highHz) {
        int from = Math.max((lowHz - BAND_MARGIN_LOW)*BAND_BLOCK & -BAND_ALIGN, BAND_ALIGN);
        int to = Math.min((highHz + BAND_MARGIN_HIGH)*BAND_BLOCK + BAND_ALIGN - 1 & -BAND_ALIGN, BAND_MAX_BIN);
        if (from != low || to != high || passes >= MAX_PASSES) reset();
        low = from;
        high = to;
    }

    /** The spectrum of the audio, from audio[at] on, for the next pass, and its change since the last one. */
    void update(float[] audio, int at) {
        int c = passes > 0 ? 1 - current : 0;
        System.arraycopy(audio, at, z, 0, BAND_FFT);
        fft.forward(z);
        float[] re = res[c], im = ims[c], reBefore = res[1 - c], imBefore = ims[1 - c];
        Fft.realBand(z, re, im, low, high);
        double energySum = 0, changeSum = 0;
        for (int b = 0; b < BAND_BLOCKS; b++) {
            int k = b*BAND_BLOCK;
            if (k >= low && k < high) {
                for (int i = 0; i < BAND_BLOCK; i++) {
                    float r = re[k + i], q = im[k + i], dr = r - reBefore[k + i], dq = q - imBefore[k + i];
                    energies[i] = r*r + q*q;
                    moves[i] = dr*dr + dq*dq;
                }
                energySum += Sums.of16(energies, 0);
                changeSum += Sums.of16(moves, 0);
            }
            energy[b + 1] = energySum;
            change[passes][b + 1] = changeSum;
        }
        current = c;
        passes++;
    }

    private static int binOf(float freq) { return Math.min(Math.max((int)(freq/SPEC_DF + 0.5f), 0), SPEC_BINS); }

    /** Has the candidate failed before, and has its band not changed since? apriori: known bits will be tried, which may succeed
     * where nothing else did. */
    boolean wouldFail(Candidate candidate, int method, boolean apriori) {
        // the demodulator reads 1.5 tones below to 8.5 above, after moving the frequency by up to 2.5 Hz
        int from = Math.max((int)(candidate.freq() - FREQ_SEARCH - BAND_BELOW*BAUD) - 1, 0);
        int to = Math.min((int)(candidate.freq() + FREQ_SEARCH + BAND_ABOVE*BAUD) + 2, BAND_BLOCKS);
        for (int i = last[binOf(candidate.freq())]; i >= 0; i = attempts.get(i).next) {
            Attempt a = attempts.get(i);
            if (a.freq != candidate.freq() || a.time != candidate.time() || !(a.failure == Failure.SYNC || !apriori && a.method == method)) continue;
            double moved = 0;                                 // amplitudes add up at worst
            for (int p = a.pass + 1; p < passes; p++) moved += Math.sqrt(change[p][to] - change[p][from]);
            if (moved*moved <= reuse*(energy[to] - energy[from])) return true;
        }
        return false;
    }

    /** Remembers that a candidate failed in this pass. method: what it was tried with, any number */
    void recordFailure(Candidate candidate, int method, Failure failure) {
        int bin = binOf(candidate.freq());
        attempts.add(new Attempt(candidate.freq(), candidate.time(), passes - 1, last[bin], failure, method));
        last[bin] = attempts.size() - 1;
    }
}
