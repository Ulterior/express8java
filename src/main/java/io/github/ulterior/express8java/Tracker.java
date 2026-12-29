// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** The channel tracker: soft bits that use all 79 symbols together. An object is for one thread.
 *
 * <p>The other soft bits compare tones within groups of 1, 2 or 3 symbols, and know nothing of the phase from one group to the
 * next. But the phase of a transmission is continuous, and it only drifts slowly on its way, so what the other symbols say
 * about the phase helps to tell the tones of this one apart. The 21 sync symbols, whose tones are known, help most.
 *
 * <p>The channel multiplies the signal by a complex gain: one of TRACK_LEVELS amplitudes and TRACK_PHASES phases, which wander
 * from symbol to symbol. The forward-backward algorithm gives the probability of every tone of every symbol, given all the
 * others. How fast the gain wanders is not known, nor the last bit of frequency offset, so several models are run and averaged,
 * each with the probability that it explains the recording. That probability against noise alone also tells if there is a
 * signal at all.
 *
 * <p>There are two of them that do the same: PlainTracker for every JVM, and VectorTracker with vector instructions. */
abstract class Tracker {
    static final int PHASES = TRACK_PHASES, HALF = PHASES/2, SETS = TRACK_LEVELS + 1;
    /** The likelihoods of a tone: of a steady signal, then of each amplitude of a fading one, for each phase. */
    static final int TONE_ROW = SETS*PHASES, SYMBOL_ROW = TONES*TONE_ROW;

    /** The amplitudes: 1 for a steady signal, then those of fading, equally likely with a Rayleigh distribution of mean square 1. */
    static final float[] AMPLITUDES = new float[SETS];
    /** The number of a symbol in its Costas array, or -1; the number of a data symbol among those. */
    static final int[] SYNC_OF = new int[SYMBOLS], DATA_OF = new int[SYMBOLS];
    /** The bits a tone stands for. */
    static final int[] BITS_OF = new int[TONES];


    static {
        AMPLITUDES[0] = 1;
        for (int l = 0; l < TRACK_LEVELS; l++) AMPLITUDES[1 + l] = (float)Math.sqrt(-Math.log(1 - (l + 0.5)/TRACK_LEVELS));
        Arrays.fill(SYNC_OF, -1);
        for (int a = 0; a < COSTAS_ARRAYS; a++) for (int i = 0; i < COSTAS_LEN; i++) SYNC_OF[a*COSTAS_STEP + i] = i;
        for (int k = 0, n = 0; k < SYMBOLS; k++) if (SYNC_OF[k] < 0) DATA_OF[k] = n++;
        for (int b = 0; b < TONES; b++) BITS_OF[GRAY_MAP[b]] = b;
    }

    /** How the gain changes from one symbol to the next.
     *
     * @param step standard deviation of the phase
     * @param stay probability that the amplitude stays
     * @param offset of the frequency, in steps
     * @param odds logarithm of the probability of this model */
    record Model(float step, float stay, int offset, float odds) {
        /** The probability of a turn by h - HALF phases, for each h. */
        double[] turns() {
            double[] p = new double[PHASES];
            for (int h = 0; h < PHASES; h++) {
                for (int whole = -1; whole <= 1; whole++) {
                    double x = (TWO_PI*((h - HALF)/(double)PHASES + whole) - offset*TRACK_OFFSET)/step;
                    p[h] += Math.exp(-0.5*x*x);
                }
            }
            double all = Arrays.stream(p).sum();
            for (int h = 0; h < PHASES; h++) if (h == 0 || p[h] < TRACK_TAP_MIN*all) p[h] = 0;   // half a turn has no direction
            double kept = Arrays.stream(p).sum();
            for (int h = 0; h < PHASES; h++) p[h] /= kept;
            return p;
        }
    }

    static Model[] models(float step, float stay, int offsets) {
        Model[] models = new Model[2*offsets + 1];
        Arrays.setAll(models, i -> new Model(step, stay, i - offsets, (float)-Math.log(models.length)));
        return models;
    }

    static Model[] join(Model[]... parts) { return Arrays.stream(parts).flatMap(Arrays::stream).toArray(Model[]::new); }

    float noise, signal;                                      // power of the noise in a tone, and of the signal

    // The one of the Java library is exact on every computer; Math.log may differ in the last digit.
    static double ln(double x) { return StrictMath.log(x); }

    /** Is the symbol outside the recording? */
    static boolean isErased(float[] power, int o) { return power[o] + power[o + 1] == 0; }

    static float total(float[] power, int o) {
        return power[o] + power[o + 1] + power[o + 2] + power[o + 3] + (power[o + 4] + power[o + 5] + power[o + 6] + power[o + 7]);
    }

    static float strongest(float[] power, int o) {
        float most = power[o];
        for (int t = 1; t < TONES; t++) most = Math.max(most, power[o + t]);
        return most;
    }

    /** Measures noise and signal in the sync symbols. Symbols with far more noise than most, from a pulse, do not count. */
    final void measure(float[] power) {
        float[] on = new float[COSTAS_ARRAYS*COSTAS_LEN], off = new float[on.length];
        int n = 0;
        for (int k = 0; k < SYMBOLS; k++) {
            if (SYNC_OF[k] < 0 || isErased(power, k*TONES)) continue;
            on[n] = power[k*TONES + COSTAS[SYNC_OF[k]]];
            off[n] = total(power, k*TONES) - on[n];
            n++;
        }
        float[] sorted = Arrays.copyOf(off, n);
        Arrays.sort(sorted);
        float sumOn = 0, sumOff = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (off[i] > TRACK_PULSE*sorted[n/2]) continue;
            sumOff += off[i];
            sumOn += on[i];
            count++;
        }
        count = Math.max(count, 1);
        noise = sumOff/((TONES - 1)*count);
        signal = Math.max(sumOn/count - noise, TRACK_SNR_MIN*noise);
        noise = Math.max(noise, signal/TRACK_SNR_MAX);        // no need to tell strong signals apart
        if (!(noise > 0)) noise = 1;
    }

    /** How much more noise a symbol has than usual: 1 unless it is far more, which is a pulse. */
    final float pulse(float[] power, int o) {
        float more = (total(power, o) - strongest(power, o))/(TRACK_WEAK_TONES*noise);
        return more < TRACK_PULSE ? 1 : more;
    }

    /** The noise next to a known message, for each tone, and the power of its signal. */
    final void measureAround(float[] power, byte[] tones, float[] noises) {
        float all = 0, on = 0;
        int count = 0, heard = 0;
        for (int t = 0; t < TONES; t++) {
            float sum = 0;
            int n = 0;
            for (int k = 0; k < SYMBOLS; k++) {
                if (tones[k] == t || isErased(power, k*TONES)) continue;
                sum += power[k*TONES + t];
                n++;
            }
            if (n > 0) noises[t] = sum/n;
            all += sum;
            count += n;
        }
        if (count > 0) noise = all/count;
        for (int t = 0; t < TONES; t++) noises[t] = Math.max(noises[t], TRACK_TONE_NOISE_MIN*noise);
        for (int k = 0; k < SYMBOLS; k++) {
            if (isErased(power, k*TONES)) continue;
            on += power[k*TONES + tones[k]] - noises[tones[k]];
            heard++;
        }
        signal = Math.max(heard > 0 ? on/heard : 0, TRACK_SNR_MIN*noise);
        float low = signal/(TRACK_SNR_MAX*noise);
        if (low > 1) for (int t = 0; t < TONES; t++) noises[t] *= low;
    }


    /** A quick test for a signal: the log of its probability against noise alone, from the powers of the tones, as if the gain
     * changed completely from symbol to symbol. */
    abstract float quickTest(float[] power);

    abstract void prepare(float[] power, float[] ampR, float[] ampI, byte[] tones, float[] uneven, boolean hit);
    void prepare(float[] power, float[] ampR, float[] ampI, byte[] tones) { prepare(power, ampR, ampI, tones, null, false); }
    abstract float trackFirst();
    abstract float track(byte[] tones, float[] prior, float[] soft);

    static Tracker make() { return Vectors.USED ? Vectors.CODE.tracker() : new PlainTracker(); }
}
