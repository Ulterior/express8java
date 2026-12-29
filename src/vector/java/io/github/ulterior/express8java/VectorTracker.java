// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;
import java.util.function.IntToDoubleFunction;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/** The tracker with vector instructions. Models that are alike run side by side, one in each lane of a vector, see Family. */
final class VectorTracker extends Tracker {
    private static final VectorSpecies<Float> V8 = FloatVector.SPECIES_256;
    private static final FloatVector ZERO = FloatVector.zero(V8);
    private static final FloatVector COS = lane(q -> Math.cos(TWO_PI*q/PHASES)), SIN = lane(q -> Math.sin(TWO_PI*q/PHASES));

    private static FloatVector lane(IntToDoubleFunction value) {
        float[] v = new float[LANES];
        for (int i = 0; i < LANES; i++) v[i] = (float)value.applyAsDouble(i);
        return FloatVector.fromArray(V8, v, 0);
    }
    private static FloatVector load(float[] v, int at) { return FloatVector.fromArray(V8, v, at); }

    private final float[] lanes = new float[LANES];
    private float sum(FloatVector v) {
        float[] s = lanes;
        v.intoArray(s, 0);
        return Sums.fold(s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7]);
    }
    private float largest(FloatVector v) {
        float[] s = lanes;
        v.intoArray(s, 0);
        return Math.max(Math.max(Math.max(s[0], s[4]), Math.max(s[2], s[6])), Math.max(Math.max(s[1], s[5]), Math.max(s[3], s[7])));
    }

    // ---- models ----------------------------------------------------------------------------

    /** Models with the same amplitudes that run side by side. Their states are tables with a row for each phase. A row has some
     * vectors with one model per lane: of fading models one for each amplitude, of steady ones as many as it takes for all of them. */
    private static final class Family {
        final Model[] models;
        final boolean fades;
        final int vectors, size, low, turns;
        /** The probability of a turn by low + h phases: for each h, and for steady models each vector. */
        final float[] taps;
        final FloatVector stay, share;

        Family(boolean fades, Model... models) {
            this.models = models;
            this.fades = fades;
            vectors = fades ? TRACK_LEVELS : (models.length + LANES - 1)/LANES;
            size = PHASES*vectors*LANES;
            double[][] all = Arrays.stream(models).map(Model::turns).toArray(double[][]::new);
            int from = 0, to = PHASES - 1, width = fades ? LANES : vectors*LANES;
            while (isEmpty(all, from)) from++;
            while (isEmpty(all, to)) to--;
            low = from - HALF;
            turns = to - from + 1;
            taps = new float[turns*width];
            for (int h = 0; h < turns; h++) for (int m = 0; m < models.length; m++) taps[h*width + m] = (float)all[m][from + h];
            stay = fades ? lane(m -> m < models.length ? models[m].stay() : 0) : ZERO;
            share = fades ? lane(m -> m < models.length ? (1 - models[m].stay())/TRACK_LEVELS : 0) : ZERO;
        }

        private static boolean isEmpty(double[][] turns, int h) { return Arrays.stream(turns).allMatch(t -> t[h] == 0); }
    }

    private static final Family FADING = new Family(true, join(models(TRACK_FAST_STEP, TRACK_FAST_STAY, 0),
        models(TRACK_SLOW_STEP, TRACK_SLOW_STAY, TRACK_SLOW_OFFSETS), models(TRACK_LOOSE_STEP, TRACK_LOOSE_STAY, 0)));
    private static final Family STEADY = new Family(false, models(TRACK_STEADY_STEP, 1, TRACK_STEADY_OFFSETS));

    private static final class Run {
        final Family family;
        final float[] forward, backward, both, wide, total, scale;
        final double[] log, product;
        final float[] evidence;
        final boolean[] useful;
        boolean ready;

        Run(Family family) {
            this.family = family;
            forward = new float[(SYMBOLS + 1)*family.size];
            backward = new float[family.size];
            both = new float[family.size];
            wide = new float[3*family.size];
            total = new float[family.vectors*LANES];
            scale = new float[family.vectors*LANES];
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

    private final float[] like = new float[SYMBOLS*SYMBOL_ROW], sums = new float[SYMBOLS*TONE_ROW], states = new float[SYMBOLS*TONE_ROW];
    private final float[] chance = new float[SYMBOLS*TONES], post = new float[DATA_SYMBOLS*TONES];
    private final float[] topSteady = new float[SYMBOLS], topFading = new float[SYMBOLS];

    /** e^x for x up to 0, with a relative error below 1e-4. */
    private static FloatVector exp(FloatVector x) {
        x = x.max(TRACK_LOG_MIN);
        // adding this number rounds to the nearest whole one, and leaves it in the lowest bits
        FloatVector t = x.mul(ONE_OVER_LN2).add(ROUNDER), k = t.sub(ROUNDER), f = x.sub(k.mul(LN2_A)).sub(k.mul(LN2_B));
        FloatVector p = f.mul(EXP2_X4).add(EXP2_X3).mul(f).add(0.5f).mul(f).add(1).mul(f).add(1);
        return p.viewAsIntegralLanes().add(t.viewAsIntegralLanes().lanewise(VectorOperators.LSHL, FLOAT_EXP_SHIFT)).viewAsFloatingLanes();
    }

    @Override float quickTest(float[] power) {
        measure(power);
        float[] e = new float[LANES];
        float sum = 0;
        double product = 1;
        for (int k = 0; k < SYMBOLS; k++) {
            int o = k*TONES;
            if (isErased(power, o)) continue;
            float n = noise*pulse(power, o), snr = signal/n, g = snr/(1 + snr)/n, most = strongest(power, o);
            exp(load(power, o).sub(most).mul(g)).intoArray(e, 0);
            product *= (SYNC_OF[k] >= 0 ? e[COSTAS[SYNC_OF[k]]] : Sums.fold(e[0], e[1], e[2], e[3], e[4], e[5], e[6], e[7])/TONES)/(1 + snr);
            sum += most*g;
            if (product < TINY_PRODUCT) {
                sum += (float)ln(product);
                product = 1;
            }
        }
        return sum + (float)ln(product);
    }

    @Override void prepare(float[] power, float[] ampR, float[] ampI, byte[] tones, float[] uneven, boolean hit) {
        measure(power);
        float[] noises = new float[TONES], n = new float[TONES], less = new float[TONES];
        Arrays.fill(noises, noise);
        for (Run run : runs) {
            Arrays.fill(run.useful, true);
            run.ready = false;
        }
        if (tones != null) measureAround(power, tones, noises);
        if (uneven != null) for (int t = 0; t < TONES; t++) noises[t] *= uneven[t];
        float root = (float)Math.sqrt(signal);
        for (int k = 0; k < SYMBOLS; k++) {
            int o = k*TONES;
            if (isErased(power, o)) {
                Arrays.fill(like, k*SYMBOL_ROW, (k + 1)*SYMBOL_ROW, 1);
                topSteady[k] = topFading[k] = 0;
                continue;
            }
            float more = 1;
            FloatVector v = load(power, o), noise = load(noises, 0);
            if (tones == null) more = pulse(power, o);
            else {
                float r = (sum(v.div(noise)) - power[o + tones[k]]/noises[tones[k]])/(TONES - 1);
                if (r >= TRACK_PULSE) more = r;
            }
            noise = noise.mul(more);
            noise.intoArray(n, 0);
            if (hit) {
                float[] x = new float[TONES], alone = new float[TONES];
                FloatVector xs = v.div(noise).mul(1 - 1/TRACK_HIT_NOISE);
                xs.intoArray(x, 0);
                exp(xs.neg()).intoArray(alone, 0);
                for (int t = 0; t < TONES; t++) less[t] = -x[t] - (float)ln((1 - TRACK_HIT)*alone[t] + TRACK_HIT/TRACK_HIT_NOISE);
            }
            FloatVector size = v.sqrt(), extra = load(less, 0);
            float top = Float.NEGATIVE_INFINITY;
            for (int l = 0; l < SETS; l++) {
                float a = root*AMPLITUDES[l];
                top = Math.max(top, largest(size.mul(2*a).sub(a*a).div(noise).add(extra)));
                if (l == 0) {
                    topSteady[k] = top;
                    top = Float.NEGATIVE_INFINITY;
                }
            }
            topFading[k] = top;
            for (int l = 0; l < SETS; l++) likelihoods(root*AMPLITUDES[l], l == 0 ? topSteady[k] : top, n, less, ampR, ampI, o, k*SYMBOL_ROW + l*PHASES);
        }
    }

    private void likelihoods(float a, float most, float[] n, float[] less, float[] ampR, float[] ampI, int o, int to) {
        for (int b = 0; b < TONES; b++, to += TONE_ROW) {
            int t = GRAY_MAP[b];
            float slope = 2*a/n[t];
            FloatVector z = FloatVector.broadcast(V8, -a*a/n[t] - most + less[t]);
            FloatVector x = COS.mul(slope*ampR[o + b]).add(SIN.mul(slope*ampI[o + b]));
            exp(z.add(x)).intoArray(like, to);
            exp(z.sub(x)).intoArray(like, to + HALF);         // half a turn further
        }
    }

    // ---- from symbol to symbol -------------------------------------------------------------

    /** product = gain times the likelihood of a symbol, summed over the tones. run.total: its sum for each model, one vector for fading
     * models, else as many as a row has. */
    private static void hear(Run run, float[] gain, int from, float[] sums, int k, float[] product, int to) {
        if (run.family.fades) {
            FloatVector all = FloatVector.zero(V8);
            for (int q = 0; q < PHASES; q++, from += 3*LANES, to += 3*LANES) {
                FloatVector a = load(gain, from).mul(sums[k + PHASES + q]), b = load(gain, from + LANES).mul(sums[k + 2*PHASES + q]);
                FloatVector c = load(gain, from + 2*LANES).mul(sums[k + 3*PHASES + q]);
                a.intoArray(product, to);
                b.intoArray(product, to + LANES);
                c.intoArray(product, to + 2*LANES);
                all = all.add(a).add(b).add(c);
            }
            all.intoArray(run.total, 0);
            return;
        }
        FloatVector all = FloatVector.zero(V8), more = FloatVector.zero(V8);
        for (int q = 0; q < PHASES; q++, from += 2*LANES, to += 2*LANES) {
            FloatVector s = FloatVector.broadcast(V8, sums[k + q]), a = load(gain, from).mul(s), b = load(gain, from + LANES).mul(s);
            a.intoArray(product, to);
            b.intoArray(product, to + LANES);
            all = all.add(a);
            more = more.add(b);
        }
        all.intoArray(run.total, 0);
        more.intoArray(run.total, LANES);
    }

    private static FloatVector above(FloatVector x, FloatVector least) { return FloatVector.zero(V8).blend(x, x.compare(VectorOperators.GT, least)); }

    /** 1/x, or 0 for 0 */
    private static void invert(float[] x) { for (int i = 0; i < x.length; i++) x[i] = x[i] > 0 ? 1/x[i] : 0; }

    /** The gain one symbol further, or back, from the middle of run.wide. What is less than TRACK_GAIN_MIN becomes 0. */
    private static void wander(Run run, float[] scales, float[] to, int at, boolean back) {
        Family f = run.family;
        int row = f.vectors*LANES, size = f.size, step = back ? row : -row, from = size + f.low*step, turns = f.turns;
        float[] wide = run.wide, taps = f.taps;
        System.arraycopy(wide, size, wide, 0, size);
        System.arraycopy(wide, size, wide, 2*size, size);
        if (f.fades) {
            wanderFading(wide, from, step, taps, turns, f.stay, f.share, scales, to, at);
            return;
        }
        for (int v = 0; v < row; v += LANES) wanderSteady(wide, from + v, step, row, taps, v, turns, scales, to, at + v);
    }

    private static void wanderFading(float[] wide, int from, int step, float[] taps, int turns, FloatVector stay, FloatVector share, float[] scales, float[] to, int at) {
        FloatVector factor = load(scales, 0), least = least(factor);
        for (int q = 0; q < PHASES; q++, from += 3*LANES, at += 3*LANES) {
            FloatVector tap = load(taps, 0);                  // a, b, c: one for each of the TRACK_LEVELS
            FloatVector a = tap.mul(load(wide, from)), b = tap.mul(load(wide, from + LANES)), c = tap.mul(load(wide, from + 2*LANES));
            int p = from + step;
            for (int h = 1; h < turns; h++, p += step) {
                tap = load(taps, h*LANES);
                a = a.add(tap.mul(load(wide, p)));
                b = b.add(tap.mul(load(wide, p + LANES)));
                c = c.add(tap.mul(load(wide, p + 2*LANES)));
            }
            FloatVector others = a.add(b).add(c).mul(share);
            above(stay.mul(a).add(others), least).mul(factor).intoArray(to, at);
            above(stay.mul(b).add(others), least).mul(factor).intoArray(to, at + LANES);
            above(stay.mul(c).add(others), least).mul(factor).intoArray(to, at + 2*LANES);
        }
    }

    private static FloatVector least(FloatVector factor) { return FloatVector.zero(V8).blend(FloatVector.broadcast(V8, TRACK_GAIN_MIN).div(factor), factor.compare(VectorOperators.GT, 0)); }

    private static void wanderSteady(float[] wide, int from, int step, int row, float[] taps, int v, int turns, float[] scales, float[] to, int at) {
        FloatVector factor = load(scales, v), least = least(factor);
        for (int q = 0; q < PHASES; q += 4) {
            int p = from + q*row;
            FloatVector tap = load(taps, v), a = tap.mul(load(wide, p)), b = tap.mul(load(wide, p + row)), c = tap.mul(load(wide, p + 2*row)), d = tap.mul(load(wide, p + 3*row));
            p += step;
            for (int h = 1; h < turns; h++, p += step) {
                tap = load(taps, h*row + v);
                a = a.add(tap.mul(load(wide, p)));
                b = b.add(tap.mul(load(wide, p + row)));
                c = c.add(tap.mul(load(wide, p + 2*row)));
                d = d.add(tap.mul(load(wide, p + 3*row)));
            }
            above(a, least).mul(factor).intoArray(to, at + q*row);
            above(b, least).mul(factor).intoArray(to, at + (q + 1)*row);
            above(c, least).mul(factor).intoArray(to, at + (q + 2)*row);
            above(d, least).mul(factor).intoArray(to, at + (q + 3)*row);
        }
    }

    /** Through all symbols. Sets the evidence: the log of the probability of the recording against noise alone. */
    private void runForward(Run run, float top) {
        Family f = run.family;
        int models = f.models.length, size = f.size;
        if (!run.isUseful()) {
            Arrays.fill(run.evidence, Float.NEGATIVE_INFINITY);
            return;
        }
        for (int m = 0; m < models; m++) run.log[m] = f.models[m].odds() + top;
        Arrays.fill(run.product, 1);
        Arrays.fill(run.forward, 0, size, 1f/(PHASES*(f.fades ? TRACK_LEVELS : 1)));
        for (int k = 0; k < SYMBOLS; k++) {
            hear(run, run.forward, k*size, sums, k*TONE_ROW, run.wide, size);
            for (int m = 0; m < models; m++) {
                float s = run.total[m];
                run.product[m] *= (s > 0 ? s : TINY)/(double)TRACK_SCALE;
                if (run.product[m] >= TINY_PRODUCT) continue;
                run.log[m] += ln(run.product[m]);
                run.product[m] = 1;
            }
            invert(run.total);
            wander(run, run.total, run.forward, (k + 1)*size, false);
        }
        for (int m = 0; m < models; m++) run.evidence[m] = run.useful[m] ? (float)(run.log[m] + ln(run.product[m])) : Float.NEGATIVE_INFINITY;
    }

    /** The way back, with the results of runForward. */
    private void runBackward(Run run, float most) {
        Family f = run.family;
        int models = f.models.length, size = f.size;
        float[] shares = run.scale, both = run.both;
        Arrays.fill(shares, 0);
        for (int m = 0; m < models; m++) shares[m] = run.useful[m] ? (float)StrictMath.exp(run.evidence[m] - most) : 0;
        Arrays.fill(run.backward, 1);
        for (int k = SYMBOLS - 1; k >= COSTAS_LEN; k--) {
            int at = k*TONE_ROW;
            if (SYNC_OF[k] < 0) {
                multiply(run.backward, run.forward, k*size, both, size);
                hear(run, both, 0, sums, at, run.wide, size);
                invert(run.total);
                for (int m = 0; m < run.total.length; m++) run.total[m] *= TRACK_SCALE*shares[m];
                if (f.fades) statesFading(both, run.total, at + PHASES); else statesSteady(both, run.total, at);
            }
            hear(run, run.backward, 0, sums, at, run.wide, size);
            invert(run.total);
            wander(run, run.total, run.backward, 0, true);
        }
    }

    private static void multiply(float[] a, float[] b, int from, float[] out, int count) {
        for (int i = 0; i < count; i += LANES) load(a, i).mul(load(b, from + i)).intoArray(out, i);
    }
    private void statesFading(float[] both, float[] total, int to) {
        FloatVector scale = load(total, 0);
        for (int q = 0; q < PHASES; q++) for (int l = 0; l < TRACK_LEVELS; l++) states[to + l*PHASES + q] = sum(load(both, (3*q + l)*LANES).mul(scale));
    }
    private void statesSteady(float[] both, float[] total, int to) {
        FloatVector scale = load(total, 0), more = load(total, LANES);
        for (int q = 0; q < PHASES; q++) states[to + q] = sum(load(both, 2*q*LANES).mul(scale).add(load(both, (2*q + 1)*LANES).mul(more)));
    }

    /** Sets the probabilities of the tones before the recording is heard, and sums the likelihoods over the tones. */
    private void sumTones(byte[] tones, float[] prior) {
        float[] x = new float[TONES];
        for (int k = 0; k < SYMBOLS; k++) {
            int c = SYNC_OF[k], is = c >= 0 ? BITS_OF[COSTAS[c]] : tones != null ? BITS_OF[tones[k]] : -1, o = k*TONES, from = k*SYMBOL_ROW, to = k*TONE_ROW;
            if (is >= 0) {
                for (int t = 0; t < TONES; t++) chance[o + t] = t == is ? 1 : 0;
                for (int i = 0; i < TONE_ROW; i += LANES) load(like, from + is*TONE_ROW + i).mul(TRACK_SCALE).intoArray(sums, to + i);
                continue;
            }
            if (prior == null) Arrays.fill(chance, o, o + TONES, 1f/TONES);
            else {
                int i = SYMBOL_BITS*DATA_OF[k];
                float a = prior[i], b = prior[i + 1], d = prior[i + 2];
                for (int t = 0; t < TONES; t++) x[t] = 0.5f*(((t & 4) != 0 ? a : -a) + ((t & 2) != 0 ? b : -b) + ((t & 1) != 0 ? d : -d));
                FloatVector v = load(x, 0), e = exp(v.sub(largest(v)));
                e.div(sum(e)).intoArray(chance, o);
            }
            for (int i = 0; i < TONE_ROW; i += LANES) {
                FloatVector s = FloatVector.zero(V8);
                for (int t = 0; t < TONES; t++) s = s.add(load(like, from + t*TONE_ROW + i).mul(chance[o + t]));
                s.mul(TRACK_SCALE).intoArray(sums, to + i);
            }
        }
    }

    private static float sum(float[] v) {
        float sum = 0;
        for (float x : v) sum += x;
        return sum;
    }

    @Override float trackFirst() {
        sumTones(null, null);
        runForward(fading, sum(topFading));
        fading.ready = true;
        return fading.evidence[0];
    }

    @Override float track(byte[] tones, float[] prior, float[] soft) {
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
            int o = DATA_OF[k]*TONES, i = DATA_OF[k]*SYMBOL_BITS, at = k*TONE_ROW, from = k*SYMBOL_ROW;
            for (int t = 0; t < TONES; t++, from += TONE_ROW) {
                FloatVector s = FloatVector.zero(V8);
                for (int q = 0; q < TONE_ROW; q += LANES) s = s.add(load(states, at + q).mul(load(like, from + q)));
                post[o + t] = sum(s)*chance[k*TONES + t];
            }
            for (int b = 0; b < SYMBOL_BITS; b++) {
                float on = TINY, off = TINY;
                for (int t = 0; t < TONES; t++) if ((t >> SYMBOL_BITS - 1 - b & 1) != 0) on += post[o + t]; else off += post[o + t];
                soft[i + b] = (float)ln(on/off) - (prior == null ? 0 : prior[i + b]);
            }
        }
    }
}
