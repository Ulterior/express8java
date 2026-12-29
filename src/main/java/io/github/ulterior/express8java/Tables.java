// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** What is computed once and then only read, by every decoder and thread. */
final class Tables {
    private Tables() { }

    // ---- the LDPC code: see LdpcCode -------------------------------------------------------

    /** The bit at place t of check m: CHECK_BIT[t*CHECK_PAD + m]. A missing one is bit LDPC_N, which is always 0. */
    static final int[] CHECK_BIT = new int[EDGES];
    /** The places where there is no such bit. */
    static final int[] CHECK_MISSING;
    /** The three checks of each bit, as places in tables like CHECK_BIT. Those of the bits past the last one are place EDGES. */
    static final int[] BIT_EDGE = new int[BIT_CHECKS*BIT_PAD];

    // ---- demodulation ----------------------------------------------------------------------

    /** The Costas tones at 200 samples per second, shifted by each frequency offset that is tried. */
    static final float[][] COSTAS_R = new float[FREQ_OFFSETS][COSTAS_LEN*DOWN_SYMBOL], COSTAS_I = new float[FREQ_OFFSETS][COSTAS_LEN*DOWN_SYMBOL];
    /** e^(-2 pi i a k/32), a = 0 ... 3 for each k = 0 ... 7 */
    static final float[] TONE_TWIDDLE_R = new float[TONES*4], TONE_TWIDDLE_I = new float[TONES*4];
    static final float[] TAPER = new float[TAPER_BINS + 1];

    // ---- spectra ---------------------------------------------------------------------------

    static final float[] SPEC_TWIDDLE_R = new float[SPEC_BINS + 1], SPEC_TWIDDLE_I = new float[SPEC_BINS + 1];
    static final float[] BAND_TWIDDLE_R = new float[BAND_MAX_BIN], BAND_TWIDDLE_I = new float[BAND_MAX_BIN];
    /** Window of the spectra for the noise baseline. */
    static final float[] BASE_WINDOW = new float[SPEC_FFT];

    static {
        Arrays.fill(CHECK_BIT, LDPC_N);
        Arrays.fill(BIT_EDGE, EDGES);
        int[] count = new int[LDPC_N];
        for (int m = 0; m < LDPC_M; m++) {
            for (int t = 0; t < LdpcTables.CHECKS[m].length; t++) {
                int bit = LdpcTables.CHECKS[m][t] - 1, edge = t*CHECK_PAD + m;
                CHECK_BIT[edge] = bit;
                BIT_EDGE[count[bit]++*BIT_PAD + bit] = edge;
            }
        }
        int[] missing = new int[EDGES];
        int n = 0;
        for (int e = 0; e < EDGES; e++) if (CHECK_BIT[e] == LDPC_N) missing[n++] = e;
        CHECK_MISSING = Arrays.copyOf(missing, n);

        for (int f = 0; f < FREQ_OFFSETS; f++) {
            for (int i = 0; i < COSTAS_LEN; i++) {
                for (int j = 0; j < DOWN_SYMBOL; j++) {
                    double phase = TWO_PI*(COSTAS[i]*j/(double)DOWN_SYMBOL + (f - FREQ_OFFSETS/2)*(double)FREQ_STEP*j*DOWN/SAMPLE_RATE);
                    COSTAS_R[f][i*DOWN_SYMBOL + j] = (float)Math.cos(phase);
                    COSTAS_I[f][i*DOWN_SYMBOL + j] = (float)Math.sin(phase);
                }
            }
        }
        for (int k = 0; k < TONES; k++) for (int a = 0; a < 4; a++) turn(TONE_TWIDDLE_R, TONE_TWIDDLE_I, 4*k + a, a*k, DOWN_SYMBOL);
        for (int i = 0; i <= TAPER_BINS; i++) TAPER[i] = (float)(0.5*(1 + Math.cos(Math.PI*i/TAPER_BINS)));
        for (int k = 0; k <= SPEC_BINS; k++) turn(SPEC_TWIDDLE_R, SPEC_TWIDDLE_I, k, k, SPEC_FFT);
        for (int k = 0; k < BAND_MAX_BIN; k++) turn(BAND_TWIDDLE_R, BAND_TWIDDLE_I, k, k, BAND_FFT);
        double[] window = nuttallWindow(SPEC_FFT);
        double sum = Arrays.stream(window).sum();
        for (int i = 0; i < SPEC_FFT; i++) BASE_WINDOW[i] = (float)(window[i]/sum*SYMBOL_SAMPLES*2/WINDOW_SCALE);
    }

    /** re[at] + i im[at] = e^(-2 pi i k/n) */
    private static void turn(float[] re, float[] im, int at, int k, int n) {
        re[at] = (float)Math.cos(TWO_PI*k/n);
        im[at] = (float)-Math.sin(TWO_PI*k/n);
    }

    static double[] nuttallWindow(int length) {
        double[] window = new double[length];
        for (int i = 0; i < length; i++) for (int k = 0; k < NUTTALL.length; k++) window[i] += NUTTALL[k]*Math.cos(k*TWO_PI*i/length);
        return window;
    }
}
