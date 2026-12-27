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
 * <p>The compiler makes vector instructions of long simple loops only, so models that are alike run side by side, see Family. */
final class Tracker {
    private static final int PHASES = TRACK_PHASES, HALF = PHASES/2, SETS = TRACK_LEVELS + 1, TAPS = 4;
    /** The likelihoods of a tone: of a steady signal, then of each amplitude of a fading one, for each phase. */
    private static final int TONE_ROW = SETS*PHASES, SYMBOL_ROW = TONES*TONE_ROW;

    /** The amplitudes: 1 for a steady signal, then those of fading, equally likely with a Rayleigh distribution of mean square 1. */
    private static final float[] AMPLITUDES = new float[SETS];
    private static final float[] COS = new float[TONE_ROW], SIN = new float[TONE_ROW];
    /** The number of a symbol in its Costas array, or -1; the number of a data symbol among those. */
    private static final int[] SYNC_OF = new int[SYMBOLS], DATA_OF = new int[SYMBOLS];
    /** The bits a tone stands for. */
    private static final int[] BITS_OF = new int[TONES];

    static {
        AMPLITUDES[0] = 1;
        for (int l = 0; l < TRACK_LEVELS; l++) AMPLITUDES[1 + l] = (float)Math.sqrt(-Math.log(1 - (l + 0.5)/TRACK_LEVELS));
        for (int i = 0; i < TONE_ROW; i++) {
            COS[i] = (float)Math.cos(TWO_PI*(i%PHASES)/PHASES);
            SIN[i] = (float)Math.sin(TWO_PI*(i%PHASES)/PHASES);
        }
        Arrays.fill(SYNC_OF, -1);
        for (int a = 0; a < COSTAS_ARRAYS; a++) for (int i = 0; i < COSTAS_LEN; i++) SYNC_OF[a*COSTAS_STEP + i] = i;
        for (int k = 0, n = 0; k < SYMBOLS; k++) if (SYNC_OF[k] < 0) DATA_OF[k] = n++;
        for (int b = 0; b < TONES; b++) BITS_OF[GRAY_MAP[b]] = b;
    }

    // ---- models ----------------------------------------------------------------------------

    /** How the gain changes from one symbol to the next.
     *
     * @param step standard deviation of the phase
     * @param stay probability that the amplitude stays
     * @param offset of the frequency, in steps
     * @param odds logarithm of the probability of this model */
    private record Model(float step, float stay, int offset, float odds) {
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

    private static Model[] models(float step, float stay, int offsets) {
        Model[] models = new Model[2*offsets + 1];
        Arrays.setAll(models, i -> new Model(step, stay, i - offsets, (float)-Math.log(models.length)));
        return models;
    }

    private static Model[] join(Model[]... parts) { return Arrays.stream(parts).flatMap(Arrays::stream).toArray(Model[]::new); }

    /** Models with the same amplitudes that run side by side. Their states are tables with one block for each amplitude, in it
     * a row for each phase, and in it a number for each model, filled up with zeros to a multiple of LANES. */
    private static final class Family {
        final Model[] models;
        final int levels, firstSet, width, block, size, low;
        /** The probability of a turn by low + h phases, by row and model. They are used TAPS at a time. */
        final float[][] taps;
        final float[] start, stay, share;

        Family(int levels, int firstSet, Model... models) {
            this.models = models;
            this.levels = levels;
            this.firstSet = firstSet;
            width = (models.length + LANES - 1)/LANES*LANES;
            block = PHASES*width;
            size = levels*block;
            double[][] turns = Arrays.stream(models).map(Model::turns).toArray(double[][]::new);
            int from = 0, to = PHASES - 1;
            while (isEmpty(turns, from)) from++;
            while (isEmpty(turns, to)) to--;
            taps = new float[(to - from + TAPS)/TAPS*TAPS][];
            from = Math.min(from, PHASES - taps.length);
            low = from - HALF;
            for (int h = 0; h < taps.length; h++) {
                int at = from + h;
                taps[h] = table(m -> (float)turns[m][at]);
            }
            start = table(m -> 1f/(levels*PHASES));
            stay = table(m -> models[m].stay);
            share = table(m -> (1 - models[m].stay)/levels);
        }

        private static boolean isEmpty(double[][] turns, int h) { return Arrays.stream(turns).allMatch(t -> t[h] == 0); }

        private interface OfModel { float get(int m); }
        private float[] table(OfModel value) {
            float[] v = new float[block];
            for (int i = 0; i < block; i++) if (i%width < models.length) v[i] = value.get(i%width);
            return v;
        }
    }

    // The first model of the first family, where the gain fades fast, serves alone for a first test.
    private static final Family FADING = new Family(TRACK_LEVELS, 1, join(models(TRACK_FAST_STEP, TRACK_FAST_STAY, 0),
        models(TRACK_SLOW_STEP, TRACK_SLOW_STAY, TRACK_SLOW_OFFSETS), models(TRACK_LOOSE_STEP, TRACK_LOOSE_STAY, 0)));
    private static final Family STEADY = new Family(1, 0, models(TRACK_STEADY_STEP, 1, TRACK_STEADY_OFFSETS));

    /** The working space of a family. */
    private static final class Run {
        final Family family;
        /** By symbol, amplitude, phase and model. */
        final float[] forward;
        /** By amplitude, then phase and model. */
        final float[][] gain, emitted, turned;
        final float[][] shifted;
        final float[] wide, sum, scale, least, half;
        /** For each symbol the likelihood summed over the tones, times TRACK_SCALE, by amplitude, phase and model. */
        final float[] sums;
        final double[] log, product;
        final float[] evidence;
        /** Models that are not far less likely than the best. */
        final boolean[] useful;
        boolean ready;                                        // forward and evidence are still right

        Run(Family family) {
            this.family = family;
            forward = new float[SYMBOLS*family.size];
            sums = new float[SYMBOLS*family.size];
            gain = new float[family.levels][family.block];
            emitted = new float[family.levels][family.block];
            turned = new float[family.levels][family.block];
            shifted = new float[TAPS][family.block];
            wide = new float[3*family.block];
            sum = new float[family.block];
            scale = new float[family.block];
            least = new float[family.block];
            half = new float[family.block];
            log = new double[family.models.length];
            product = new double[family.models.length];
            evidence = new float[family.models.length];
            useful = new boolean[family.models.length];
        }

        boolean isUseful() {
            for (boolean u : useful) if (u) return true;
            return false;
        }
    }

    private final Run fading = new Run(FADING), steady = new Run(STEADY);
    private final Run[] runs = {fading, steady};

    // ---- the likelihoods -------------------------------------------------------------------

    // for each symbol, the bits a tone stands for, amplitude and phase: the likelihood, divided by the largest one of the
    // symbol, whose logarithm is in top
    private final float[] like = new float[SYMBOLS*SYMBOL_ROW];
    private final float[] topSteady = new float[SYMBOLS], topFading = new float[SYMBOLS];
    private final float[] slope = new float[TONE_ROW], base = new float[TONE_ROW];
    private float noise, signal;                              // power of the noise in a tone, and of the signal

    /** v = e^v for v from TRACK_LOG_MIN to 0: a series for v/EXP_PARTS, and then the power of EXP_PARTS, by squaring. Everything below counts as
     * TRACK_LOG_MIN: a symbol that is hit by something else must not rule out the right tones. */
    private static void exp(float[] v, int at, int count) {
        for (int i = at; i < at + count; i++) {
            float x = Math.max(v[i], TRACK_LOG_MIN)/EXP_PARTS;
            float y = (((((EXP_X6*x + EXP_X5)*x + EXP_X4)*x + EXP_X3)*x + EXP_X2)*x + 1)*x + 1;
            y *= y; y *= y; y *= y; y *= y;
            y *= y; y *= y; y *= y; y *= y;
            v[i] = y;
        }
    }

    // The one of the Java library is exact on every computer; Math.log may differ in the last digit.
    private static double ln(double x) { return StrictMath.log(x); }

    /** Is the symbol outside the recording? */
    private static boolean isErased(float[] power, int o) { return power[o] + power[o + 1] == 0; }

    private static float total(float[] power, int o) {
        return power[o] + power[o + 1] + power[o + 2] + power[o + 3] + (power[o + 4] + power[o + 5] + power[o + 6] + power[o + 7]);
    }

    private static float strongest(float[] power, int o) {
        float most = power[o];
        for (int t = 1; t < TONES; t++) most = Math.max(most, power[o + t]);
        return most;
    }

    /** Measures noise and signal in the sync symbols. Symbols with far more noise than most, from a pulse, do not count. */
    private void measure(float[] power) {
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
    private float pulse(float[] power, int o) {
        float more = (total(power, o) - strongest(power, o))/(TRACK_WEAK_TONES*noise);
        return more < TRACK_PULSE ? 1 : more;
    }

    /** A quick test for a signal: the log of its probability against noise alone, from the powers of the tones, as if the gain
     * changed completely from symbol to symbol. */
    float quickTest(float[] power) {
        measure(power);
        float[] e = new float[TONES];
        float sum = 0;
        double product = 1;
        for (int k = 0; k < SYMBOLS; k++) {
            int o = k*TONES;
            if (isErased(power, o)) continue;
            float n = noise*pulse(power, o), snr = signal/n, g = snr/(1 + snr)/n, most = strongest(power, o);
            for (int t = 0; t < TONES; t++) e[t] = (power[o + t] - most)*g;
            exp(e, 0, TONES);
            product *= (SYNC_OF[k] >= 0 ? e[COSTAS[SYNC_OF[k]]] : total(e, 0)/TONES)/(1 + snr);
            sum += most*g;
            if (product < TINY_PRODUCT) {
                sum += (float)ln(product);
                product = 1;
            }
        }
        return sum + (float)ln(product);
    }

    /** Prepares the likelihoods of the symbols.
     *
     * @param power of the tones
     * @param ampR amplitudes of the tones, in the order of the bits they stand for
     * @param ampI imaginary part
     * @param tones those of the message, if one is known, or null; the noise is then measured on all the others, for each tone
     *     by itself */
    void prepare(float[] power, float[] ampR, float[] ampI, byte[] tones) { prepare(power, ampR, ampI, tones, null, false); }

    /** The same if there may be other stations in the way.
     *
     * @param uneven the noise of each tone relative to the mean, or null
     * @param hit a small share of the tones may have far more noise than usual. A tone much stronger than the signal can be then
     *     says little, instead of being strong evidence. */
    void prepare(float[] power, float[] ampR, float[] ampI, byte[] tones, float[] uneven, boolean hit) {
        measure(power);
        float[] noises = new float[TONES];
        Arrays.fill(noises, noise);
        for (Run run : runs) {
            Arrays.fill(run.useful, true);
            run.ready = false;
        }
        if (tones != null) measureAround(power, tones, noises);
        if (uneven != null) for (int t = 0; t < TONES; t++) noises[t] *= uneven[t];
        float[] less = new float[TONES];                      // log of the likelihood of noise alone, against the usual noise
        boolean same = tones == null && uneven == null && !hit;               // all tones have the same noise
        float root = (float)Math.sqrt(signal);
        for (int k = 0; k < SYMBOLS; k++) {
            int o = k*TONES, at = k*SYMBOL_ROW;
            if (isErased(power, o)) {
                Arrays.fill(like, at, at + SYMBOL_ROW, 1);
                topSteady[k] = topFading[k] = 0;
                continue;
            }
            float more = 1;
            if (tones == null) more = pulse(power, o);
            else {
                float sum = 0;
                for (int t = 0; t < TONES; t++) if (t != tones[k]) sum += power[o + t]/noises[t];
                sum /= TONES - 1;
                if (sum >= TRACK_PULSE) more = sum;
            }
            if (hit) lessLikely(power, o, noises, more, less);
            float most = Float.NEGATIVE_INFINITY, mostSteady = most;
            for (int l = 0; l < SETS; l++) {
                float a = root*AMPLITUDES[l];
                for (int t = 0; t < TONES; t++) {
                    float e = (2*a*(float)Math.sqrt(power[o + t]) - a*a)/(noises[t]*more) + less[t];
                    if (l == 0) mostSteady = Math.max(mostSteady, e); else most = Math.max(most, e);
                }
            }
            topSteady[k] = mostSteady;
            topFading[k] = most;
            for (int b = 0; b < TONES; b++) {
                int t = GRAY_MAP[b];
                if (b == 0 || !same) setSlopes(root, noises[t]*more, mostSteady - less[t], most - less[t]);
                exponents(ampR[o + b], ampI[o + b], slope, base, like, at + b*TONE_ROW);
            }
            exp(like, at, SYMBOL_ROW);
        }
    }

    /** The log of the likelihood of each power of a symbol if there is only noise and a few tones are hit, against the usual noise. */
    private static void lessLikely(float[] power, int o, float[] noises, float more, float[] less) {
        float[] alone = new float[TONES];
        for (int t = 0; t < TONES; t++) alone[t] = -power[o + t]/(noises[t]*more)*(1 - 1/TRACK_HIT_NOISE);
        System.arraycopy(alone, 0, less, 0, TONES);
        exp(alone, 0, TONES);
        for (int t = 0; t < TONES; t++) less[t] -= (float)ln((1 - TRACK_HIT)*alone[t] + TRACK_HIT/TRACK_HIT_NOISE);
    }

    /** The noise next to a known message, for each tone, and the power of its signal. */
    private void measureAround(float[] power, byte[] tones, float[] noises) {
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

    private void setSlopes(float root, float n, float mostSteady, float most) {
        for (int l = 0; l < SETS; l++) {
            float a = root*AMPLITUDES[l], z = -a*a/n - (l == 0 ? mostSteady : most);
            for (int q = l*PHASES; q < (l + 1)*PHASES; q++) {
                slope[q] = 2*a/n;
                base[q] = z;
            }
        }
    }

    private static void exponents(float r, float i, float[] slope, float[] base, float[] out, int at) {
        for (int q = 0; q < TONE_ROW; q++) out[at + q] = base[q] + slope[q]*(r*COS[q] + i*SIN[q]);
    }

    // ---- from symbol to symbol -------------------------------------------------------------
    //
    // These loops take nearly all the time. The compiler only makes vector instructions of them if they start at the
    // beginning of the arrays, but for one factor or summand. Copying numbers there first is worth it.

    private static void multiply(float[] a, float[] b, int with, float[] out, int count) {
        for (int i = 0; i < count; i++) out[i] = a[i]*b[with + i];
    }
    private static void add(float[] a, int from, float[] sum, int count) {
        for (int i = 0; i < count; i++) sum[i] += a[from + i];
    }
    private static void mix(float[] stay, float[] v, float[] share, float[] sum, float[] least, float[] scale, float[] out, int count) {
        for (int i = 0; i < count; i++) out[i] = Math.max(stay[i]*v[i] + share[i]*sum[i] - least[i], 0)*scale[i];
    }
    private static void scale(float[] v, float[] least, float[] scale, float[] out, int count) {
        for (int i = 0; i < count; i++) out[i] = Math.max(v[i] - least[i], 0)*scale[i];
    }
    private static void addProducts(float[] a0, float[] a1, float[] a2, float[] a3, float[] b0, float[] b1, float[] b2, float[] b3, float[] sum, int count) {
        for (int i = 0; i < count; i++) sum[i] += a0[i]*b0[i] + a1[i]*b1[i] + (a2[i]*b2[i] + a3[i]*b3[i]);
    }
    private static void addScaled(float c0, float c1, float c2, float c3, float[] b0, float[] b1, float[] b2, float[] b3, float[] sum, int count) {
        for (int i = 0; i < count; i++) sum[i] += c0*b0[i] + c1*b1[i] + (c2*b2[i] + c3*b3[i]);
    }

    /** The sums of a state table over amplitudes and phases, one for each model, to the start of run.half. */
    private static void sumStates(Run run, float[][] v) {
        Family f = run.family;
        System.arraycopy(v[0], 0, run.half, 0, f.block);
        for (int l = 1; l < f.levels; l++) add(v[l], 0, run.half, f.block);
        for (int count = f.block/2; count >= f.width; count /= 2) add(run.half, count, run.half, count);
    }

    /** The gain one symbol further, or back, from run.emitted to run.gain. What is less than TRACK_GAIN_MIN becomes 0; taking
     * this limit from the others as well changes nothing, because they are so much larger. The scale for each model is at the start of
     * run.scale. */
    private static void wander(Run run, boolean back) {
        Family f = run.family;
        int block = f.block;
        float[][] from = run.shifted, taps = f.taps;
        for (int m = 0; m < f.width; m++) run.least[m] = run.scale[m] > 0 ? TRACK_GAIN_MIN/run.scale[m] : 0;
        for (int count = f.width; count < block; count *= 2) {
            System.arraycopy(run.scale, 0, run.scale, count, count);
            System.arraycopy(run.least, 0, run.least, count, count);
        }
        for (int l = 0; l < f.levels; l++) {
            for (int i = 0; i < 3; i++) System.arraycopy(run.emitted[l], 0, run.wide, i*block, block);
            Arrays.fill(run.turned[l], 0);
            for (int t = 0; t < taps.length; t += TAPS) {
                for (int i = 0; i < TAPS; i++) {              // turned by h phases: phase q gets what was at q - h
                    int h = f.low + t + i;
                    System.arraycopy(run.wide, block + (back ? h : -h)*f.width, from[i], 0, block);
                }
                addProducts(taps[t], taps[t + 1], taps[t + 2], taps[t + 3], from[0], from[1], from[2], from[3], run.turned[l], block);
            }
        }
        if (f.levels == 1) {
            scale(run.turned[0], run.least, run.scale, run.gain[0], block);
            return;
        }
        System.arraycopy(run.turned[0], 0, run.sum, 0, block);
        for (int l = 1; l < f.levels; l++) add(run.turned[l], 0, run.sum, block);
        for (int l = 0; l < f.levels; l++) mix(f.stay, run.turned[l], f.share, run.sum, run.least, run.scale, run.gain[l], block);
    }

    /** Through all symbols. Sets the evidence: the log of the probability of the recording against noise alone. */
    private static void runForward(Run run, float top) {
        Family f = run.family;
        int models = f.models.length;
        if (!run.isUseful()) {
            Arrays.fill(run.evidence, Float.NEGATIVE_INFINITY);
            return;
        }
        for (int m = 0; m < models; m++) run.log[m] = f.models[m].odds + top;
        Arrays.fill(run.product, 1);
        for (float[] g : run.gain) System.arraycopy(f.start, 0, g, 0, f.block);
        for (int k = 0; k < SYMBOLS; k++) {
            for (int l = 0; l < f.levels; l++) {
                int at = k*f.size + l*f.block;
                System.arraycopy(run.gain[l], 0, run.forward, at, f.block);
                multiply(run.gain[l], run.sums, at, run.emitted[l], f.block);
            }
            sumStates(run, run.emitted);
            Arrays.fill(run.scale, 0, f.width, 0);
            for (int m = 0; m < models; m++) {
                float s = run.half[m] > 0 ? run.half[m] : TINY;
                run.scale[m] = 1/s;
                run.product[m] *= s/(double)TRACK_SCALE;
                if (run.product[m] < TINY_PRODUCT) {
                    run.log[m] += ln(run.product[m]);
                    run.product[m] = 1;
                }
            }
            wander(run, false);
        }
        for (int m = 0; m < models; m++) run.evidence[m] = run.useful[m] ? (float)(run.log[m] + ln(run.product[m])) : Float.NEGATIVE_INFINITY;
    }

    // probability of each tone of each symbol, from elsewhere and then from the recording
    private final float[] toneChance = new float[SYMBOLS*TONES], post = new float[DATA_SYMBOLS*TONES];
    private final float[] states = new float[SYMBOLS*TONE_ROW], tonesSummed = new float[TONE_ROW];
    private final float[][] toneRows = new float[4][TONE_ROW];

    /** The way back, with the results of runForward. Adds the probability of the gain of every data symbol without its own
     * tones to states, for each model as much as its share. */
    private void runBackward(Run run, float most) {
        Family f = run.family;
        int models = f.models.length;
        float[] shares = new float[models];
        for (int m = 0; m < models; m++) shares[m] = run.useful[m] ? (float)StrictMath.exp(run.evidence[m] - most) : 0;
        for (float[] g : run.gain) Arrays.fill(g, 1);
        for (int k = SYMBOLS - 1; k >= COSTAS_LEN; k--) {
            int at = k*f.size, block = f.block;
            if (SYNC_OF[k] < 0) {
                for (int l = 0; l < f.levels; l++) {
                    multiply(run.gain[l], run.forward, at + l*block, run.turned[l], block);
                    multiply(run.turned[l], run.sums, at + l*block, run.emitted[l], block);
                }
                sumStates(run, run.emitted);
                for (int m = 0; m < models; m++) run.scale[m] = run.half[m] > 0 ? shares[m]*(TRACK_SCALE/run.half[m]) : 0;
                int to = k*TONE_ROW + f.firstSet*PHASES;
                for (int l = 0; l < f.levels; l++) {
                    for (int q = 0; q < PHASES; q++) {
                        float s = 0;
                        for (int m = 0; m < models; m++) s += run.turned[l][q*f.width + m]*run.scale[m];
                        states[to + l*PHASES + q] = s;
                    }
                }
            }
            for (int l = 0; l < f.levels; l++) multiply(run.gain[l], run.sums, at + l*block, run.emitted[l], block);
            sumStates(run, run.emitted);
            Arrays.fill(run.scale, 0, f.width, 0);
            for (int m = 0; m < models; m++) run.scale[m] = run.half[m] > 0 ? 1/run.half[m] : 1;
            wander(run, true);
        }
    }

    /** Sets the probabilities of the tones before the recording is heard, and sums the likelihoods over the tones. */
    private void sumTones(byte[] tones, float[] prior) {
        float[] x = new float[TONES];
        for (int k = 0; k < SYMBOLS; k++) {
            int c = SYNC_OF[k], is = c >= 0 ? BITS_OF[COSTAS[c]] : tones != null ? BITS_OF[tones[k]] : -1, o = k*TONES;
            if (is >= 0 || prior == null) for (int t = 0; t < TONES; t++) toneChance[o + t] = is < 0 ? 1f/TONES : t == is ? 1 : 0;
            else {
                int i = SYMBOL_BITS*DATA_OF[k];
                float most = Float.NEGATIVE_INFINITY;
                for (int t = 0; t < TONES; t++) {
                    x[t] = 0.5f*(((t & 4) != 0 ? prior[i] : -prior[i]) + ((t & 2) != 0 ? prior[i + 1] : -prior[i + 1]) + ((t & 1) != 0 ? prior[i + 2] : -prior[i + 2]));
                    most = Math.max(most, x[t]);
                }
                for (int t = 0; t < TONES; t++) x[t] -= most;
                exp(x, 0, TONES);
                float all = total(x, 0);
                for (int t = 0; t < TONES; t++) toneChance[o + t] = x[t]/all;
            }
            if (is >= 0) System.arraycopy(like, k*SYMBOL_ROW + is*TONE_ROW, tonesSummed, 0, TONE_ROW);
            else {
                Arrays.fill(tonesSummed, 0);
                for (int t = 0; t < TONES; t += 4) {
                    for (int i = 0; i < 4; i++) System.arraycopy(like, k*SYMBOL_ROW + (t + i)*TONE_ROW, toneRows[i], 0, TONE_ROW);
                    addScaled(toneChance[o + t], toneChance[o + t + 1], toneChance[o + t + 2], toneChance[o + t + 3],
                        toneRows[0], toneRows[1], toneRows[2], toneRows[3], tonesSummed, TONE_ROW);
                }
            }
            for (Run run : runs) {
                Family f = run.family;
                int at = k*f.size, from = f.firstSet*PHASES;
                for (int row = 0; row < f.levels*PHASES; row++) {
                    float s = tonesSummed[from + row]*TRACK_SCALE;
                    for (int m = 0; m < f.width; m++) run.sums[at + row*f.width + m] = s;
                }
            }
        }
    }

    private static float sum(float[] v) {
        float sum = 0;
        for (float x : v) sum += x;
        return sum;
    }

    /** The evidence of the first model alone, for a first test. */
    float trackFirst() {
        sumTones(null, null);
        runForward(fading, sum(topFading));
        fading.ready = true;
        return fading.evidence[0];
    }

    /** Runs all models that were likely enough every time since prepare.
     *
     * @param tones the tones are these, or null
     * @param prior if not, the log-likelihood ratios of the bits that are known from elsewhere, or null
     * @param soft gets those of the data bits without prior, or null
     * @return the log of the probability of the recording against noise alone */
    float track(byte[] tones, float[] prior, float[] soft) {
        if (!fading.ready || tones != null || prior != null) {
            sumTones(tones, prior);
            runForward(fading, sum(topFading));
        }
        fading.ready = false;
        runForward(steady, sum(topSteady));
        float most = Float.NEGATIVE_INFINITY;
        for (Run run : runs) for (float e : run.evidence) most = Math.max(most, e);
        double all = 0;
        for (Run run : runs) {
            for (int m = 0; m < run.evidence.length; m++) {
                if (run.evidence[m] < most - TRACK_UNLIKELY) run.useful[m] = false;
                else all += StrictMath.exp(run.evidence[m] - most);
            }
        }
        if (soft != null) {
            Arrays.fill(states, 0);
            for (Run run : runs) if (run.isUseful()) runBackward(run, most);
            softBits(prior, soft);
        }
        return most + (float)ln(all);
    }

    private void softBits(float[] prior, float[] soft) {
        for (int k = 0; k < SYMBOLS; k++) {
            if (SYNC_OF[k] >= 0) continue;
            int o = DATA_OF[k]*TONES, i = DATA_OF[k]*SYMBOL_BITS, at = k*TONE_ROW;
            for (int t = 0; t < TONES; t++) post[o + t] = dot(states, at, like, k*SYMBOL_ROW + t*TONE_ROW)*toneChance[k*TONES + t];
            for (int b = 0; b < SYMBOL_BITS; b++) {
                float on = TINY, off = TINY;
                for (int t = 0; t < TONES; t++) if ((t >> SYMBOL_BITS - 1 - b & 1) != 0) on += post[o + t]; else off += post[o + t];
                soft[i + b] = (float)ln(on/off) - (prior == null ? 0 : prior[i + b]);
            }
        }
    }

    private static float dot(float[] a, int i, float[] b, int j) {
        float s0 = 0, s1 = 0, s2 = 0, s3 = 0;
        for (int q = 0; q < TONE_ROW; q += 4) {
            s0 += a[i + q]*b[j + q];
            s1 += a[i + q + 1]*b[j + q + 1];
            s2 += a[i + q + 2]*b[j + q + 2];
            s3 += a[i + q + 3]*b[j + q + 3];
        }
        return s0 + s1 + (s2 + s3);
    }
}
