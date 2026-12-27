// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** Removes a decoded signal from the audio.
 *
 * <p>The message gives the transmitted waveform, so the signal is c(t) a(t), with c the known unit phasor and a the unknown
 * amplitude and phase, which only change slowly. a is estimated by low-pass filtering x(t) c*(t) with a cos^2 window of 4001
 * samples, and 2 Re(a c) is subtracted.
 *
 * <p>The filter passes a few Hz, so its output is computed at every 16th sample, with straight lines between. With
 * cos^2(pi j/N) = 1/2 + 1/2 cos(2 pi j/N) it is a combination of three window sums (of y, y cos and y sin, y = x c*), and each
 * comes from sums over blocks of 16 samples as the difference of two running totals.
 *
 * <p>The last stage of extraDeep uses a longer window. It follows a changing amplitude less well, but leaves alone what a second
 * station only a few Hz away adds to it. */
final class Subtractor {
    private static final int SUMS = 6, SYMBOL_BLOCKS = SYMBOL_SAMPLES/SUB_BLOCK;
    private static final int TASKS = (SYMBOLS + SYMBOL_TASK - 1)/SYMBOL_TASK, PHASE_BLOCKS = SYMBOL_SAMPLES/PHASE_BLOCK;

    // ---- tables ----------------------------------------------------------------------------

    // Phase from the pulses of the next (0), this (1) and the previous symbol (2), integrated from the start of the symbol: at
    // the start of each phase block, and from there on.
    private static final double[][] PHASE_AT = new double[PULSE_SYMBOLS][PHASE_BLOCKS + 1];
    private static final float[][] PHASE_IN = new float[PULSE_SYMBOLS][SYMBOL_SAMPLES];
    private static final float[] RAMP = new float[SYMBOL_SAMPLES/RAMP_FRACTION];
    private static final float[] LINE = new float[SYMBOL_SAMPLES];            // how far a sample is between the edges of its block

    /** A low-pass filter. */
    private static final class Filter {
        final int length, blocks;
        /** For each sample of a symbol, the turn over the window since the start of its block; and the turn at each block. */
        final float[] blockCos = new float[SYMBOL_SAMPLES], blockSin = new float[SYMBOL_SAMPLES];
        final double[] turnCos, turnSin;
        /** Gain at the q-th block edge from the start and from the end, where part of the window hangs over it. */
        final double[] startGain, stopGain;

        Filter(int length) {
            this.length = length;
            blocks = length/SUB_BLOCK;
            for (int i = 0; i < SYMBOL_SAMPLES; i++) {
                blockCos[i] = (float)Math.cos(TWO_PI*(i%SUB_BLOCK)/length);
                blockSin[i] = (float)Math.sin(TWO_PI*(i%SUB_BLOCK)/length);
            }
            turnCos = new double[blocks];
            turnSin = new double[blocks];
            for (int i = 0; i < blocks; i++) {
                turnCos[i] = Math.cos(TWO_PI*i/blocks);
                turnSin[i] = Math.sin(TWO_PI*i/blocks);
            }
            startGain = gains(0);
            stopGain = gains(1);
        }

        private double[] gains(int last) {
            double[] gains = new double[blocks/2 + 1];
            double over = 0;
            for (int q = blocks/2, j = length/2; q >= 0; q--) {
                for (; j >= q*SUB_BLOCK - last; j--) over += Math.pow(Math.cos(Math.PI*j/length), 2);
                gains[q] = 1/(1 - over/(length/2));
            }
            return gains;
        }
    }
    private static final Filter NORMAL = new Filter(FILTER_LEN), LONG = new Filter(FILTER_LEN_LONG);

    static {
        for (int part = 0; part < PULSE_SYMBOLS; part++) {
            double sum = 0, atBlock = 0;
            for (int u = 0; u < SYMBOL_SAMPLES; u++) {
                if (u%PHASE_BLOCK == 0) PHASE_AT[part][u/PHASE_BLOCK] = atBlock = sum;
                PHASE_IN[part][u] = (float)(sum - atBlock);
                sum += TWO_PI/SYMBOL_SAMPLES*Gfsk.pulse((part*SYMBOL_SAMPLES + u + 1)/(double)SYMBOL_SAMPLES - PULSE_SYMBOLS/2.0);
            }
            PHASE_AT[part][PHASE_BLOCKS] = sum;
        }
        for (int i = 0; i < RAMP.length; i++) RAMP[i] = (float)((1 - Math.cos(TWO_PI*i/(2*RAMP.length)))/2);
        for (int i = 0; i < SYMBOL_SAMPLES; i++) LINE[i] = i%SUB_BLOCK/(float)SUB_BLOCK;
    }

    // ---- working memory --------------------------------------------------------------------

    /** For one start time of the signal: sums over the blocks, and the amplitude at their edges. */
    private static final class Estimate {
        final float[] sums = new float[SUB_BLOCKS*SUMS], re = new float[SUB_BLOCKS + 1], im = new float[SUB_BLOCKS + 1];
        final double[][] ring = new double[FILTER_LEN_LONG/SUB_BLOCK + 1][SUMS];
        final Scratch scratch = new Scratch();
        float[] rest, z;                                      // for the refinement of the start time
    }

    /** Working memory of one thread: numbers for each sample of a symbol. */
    private static final class Scratch {
        final float[] a = new float[SYMBOL_SAMPLES], b = new float[SYMBOL_SAMPLES], c = new float[SYMBOL_SAMPLES];
        final int[] quarter = new int[SYMBOL_SAMPLES];
    }

    private final Workers workers;
    private final Scratch[] scratch;
    private final float[] phasorR = new float[SIGNAL_SAMPLES], phasorI = new float[SIGNAL_SAMPLES];
    private final Estimate signalEstimate = new Estimate();
    private final Estimate[] trials = new Estimate[TRIALS];

    Subtractor(Workers workers) {
        this.workers = workers;
        scratch = new Scratch[workers.count];
        Arrays.setAll(scratch, w -> new Scratch());
        Arrays.setAll(trials, t -> new Estimate());
    }

    // ---- the signal ------------------------------------------------------------------------

    /** Removes a signal.
     *
     * @param audio the recording starts at audio[at]; there are zeros before and after it
     * @param refine first find the start time that leaves the least power
     * @param fix see powerLeft
     * @param known the start time if it is known already, as this method returned it, or NO_START
     * @param longer use the longer filter
     * @return the first sample of the signal in the recording, or NO_START if no start time was found */
    int remove(float[] audio, int at, Signal signal, boolean refine, boolean fix, int known, boolean longer) {
        Filter filter = longer ? LONG : NORMAL;
        byte[] tones = signal.tones();
        double speed = TWO_PI*signal.freq()/SAMPLE_RATE, phase = 0;
        double[] phases = new double[SYMBOLS];
        for (int s = 0; s < SYMBOLS; s++) {
            phases[s] = phase;
            phase += speed*SYMBOL_SAMPLES + pulses(tones, s, PHASE_BLOCKS);
            phase %= TWO_PI;
        }
        int start = known != NO_START ? known : startOf(signal, 0);
        boolean search = refine && known == NO_START;
        if (search) {
            forSymbols((s, my) -> makePhasor(s, phases[s], speed, tones, my));
            float[] power = new float[TRIALS];
            workers.run(TRIALS, (t, worker) -> power[t] = powerLeft(audio, at, startOf(signal, (t - 1)*TRIAL_STEP), signal.freq(), fix, trials[t]));
            // the lowest point of a parabola through the three
            float slope = (power[2] - power[0])/2, bend = (power[2] + power[0] - 2*power[1])/2, shift = -slope/(2*bend);
            if (!(Math.abs(shift) <= 1)) return NO_START;
            start = startOf(signal, Sums.round(TRIAL_STEP*shift));
        }
        int from = start;
        forSymbols((s, my) -> {
            if (!search) makePhasor(s, phases[s], speed, tones, my);
            sumSymbol(audio, at + from, s, filter, signalEstimate, my);
        });
        amplitude(filter, signalEstimate);
        forSymbols((s, my) -> removeSymbol(audio, at, from, s, signalEstimate, audio, at + from, my));
        return start;
    }

    /** The first sample of the signal if it is moved by shift samples. */
    private static int startOf(Signal signal, int shift) { return (int)(signal.time()*SAMPLE_RATE + 1f + shift) - 1; }

    private interface SymbolTask { void run(int symbol, Scratch my); }

    private void forSymbols(SymbolTask task) {
        workers.run(TASKS, (t, worker) -> {
            for (int s = t*SYMBOL_TASK; s < Math.min((t + 1)*SYMBOL_TASK, SYMBOLS); s++) task.run(s, scratch[worker]);
        });
    }

    private static int before(byte[] tones, int s) { return tones[Math.max(s - 1, 0)]; }
    private static int after(byte[] tones, int s) { return tones[Math.min(s + 1, SYMBOLS - 1)]; }

    /** Phase from the pulses at the start of a phase block of symbol s. */
    private static double pulses(byte[] tones, int s, int block) {
        return before(tones, s)*PHASE_AT[2][block] + tones[s]*PHASE_AT[1][block] + after(tones, s)*PHASE_AT[0][block];
    }

    /** The phasor of symbol s, whose phase at the start is phase. */
    private void makePhasor(int s, double phase, double speed, byte[] tones, Scratch my) {
        float[] x = my.a, startAt = my.b;
        for (int b = 0; b < PHASE_BLOCKS; b++) {
            // the phase at the start of the block in double precision, then small steps in single precision
            double p = phase + speed*(b*PHASE_BLOCK) + pulses(tones, s, b);
            Arrays.fill(startAt, b*PHASE_BLOCK, (b + 1)*PHASE_BLOCK, (float)(p - TWO_PI*Math.floor(p/TWO_PI)));
        }
        addPhase(x, startAt, (float)speed, before(tones, s), tones[s], after(tones, s));
        int at = s*SYMBOL_SAMPLES;
        sinCos(x, my, phasorR, phasorI, at);
        if (s == 0) {
            for (int i = 0; i < RAMP.length; i++) {
                phasorR[i] *= RAMP[i];
                phasorI[i] *= RAMP[i];
            }
        }
        if (s == SYMBOLS - 1) {
            for (int i = 0, u = SIGNAL_SAMPLES - RAMP.length; i < RAMP.length; i++, u++) {
                phasorR[u] *= 1 - RAMP[i];
                phasorI[u] *= 1 - RAMP[i];
            }
        }
    }

    private static final float[] COUNT = new float[SYMBOL_SAMPLES];           // samples since the start of the phase block
    static { for (int i = 0; i < SYMBOL_SAMPLES; i++) COUNT[i] = i%PHASE_BLOCK; }

    private static void addPhase(float[] x, float[] startAt, float speed, float left, float tone, float right) {
        float[] after = PHASE_IN[0], now = PHASE_IN[1], before = PHASE_IN[2], count = COUNT;
        for (int u = 0; u < SYMBOL_SAMPLES; u++) x[u] = startAt[u] + (speed*count[u] + (left*before[u] + tone*now[u] + right*after[u]));
    }

    /** cos and sin of x, 0 ... 200, to outR[at ...] and outI[at ...]. In steps, because the JVM can use vectors for some. */
    private static void sinCos(float[] x, Scratch my, float[] outR, float[] outI, int at) {
        int[] quarter = my.quarter;
        float[] sin = my.b, cos = my.c;
        for (int i = 0; i < SYMBOL_SAMPLES; i++) quarter[i] = (int)(x[i]*TWO_OVER_PI + 0.5f);
        for (int i = 0; i < SYMBOL_SAMPLES; i++) {
            float k = quarter[i], r = x[i] - k*HALF_PI_A - k*HALF_PI_B - k*HALF_PI_C, y = r*r;
            sin[i] = r + r*y*(SIN_X3 + y*(SIN_X5 + y*SIN_X7));
            cos[i] = 1 + y*COS_X2 + y*y*(COS_X4 + y*(COS_X6 + y*COS_X8));
        }
        for (int i = 0; i < SYMBOL_SAMPLES; i++) {            // exchanged in odd quarters, with their signs, without branches
            int n = quarter[i], s = Float.floatToRawIntBits(sin[i]), c = Float.floatToRawIntBits(cos[i]), swap = (s ^ c) & -(n & 1);
            outR[at + i] = Float.intBitsToFloat(c ^ swap ^ (n + 1 & 2) << SIGN_SHIFT);
            outI[at + i] = Float.intBitsToFloat(s ^ swap ^ (n & 2) << SIGN_SHIFT);
        }
    }

    // ---- the filter ------------------------------------------------------------------------

    private static void multiply(float[] a, int atA, float[] b, int atB, float[] product) {
        for (int i = 0; i < SYMBOL_SAMPLES; i++) product[i] = a[atA + i]*b[atB + i];
    }

    /** For each block of 16 samples of y = x c*, with x from at on: the sums of y, y cos and y sin. */
    private void sumSymbol(float[] audio, int at, int s, Filter filter, Estimate estimate, Scratch my) {
        int first = s*SYMBOL_SAMPLES, out = s*SYMBOL_BLOCKS*SUMS;
        multiply(audio, at + first, phasorR, first, my.a);
        multiply(audio, at + first, phasorI, first, my.b);
        sumBlocks(my.a, estimate.sums, out, 1);
        sumBlocks(my.b, estimate.sums, out + 1, -1);
        multiply(my.a, 0, filter.blockCos, 0, my.c);
        sumBlocks(my.c, estimate.sums, out + 2, 1);
        multiply(my.b, 0, filter.blockCos, 0, my.c);
        sumBlocks(my.c, estimate.sums, out + 3, -1);
        multiply(my.a, 0, filter.blockSin, 0, my.c);
        sumBlocks(my.c, estimate.sums, out + 4, 1);
        multiply(my.b, 0, filter.blockSin, 0, my.c);
        sumBlocks(my.c, estimate.sums, out + 5, -1);
    }

    private static void sumBlocks(float[] v, float[] sums, int out, float sign) {
        for (int i = 0; i < SYMBOL_SAMPLES; i += SUB_BLOCK, out += SUMS) sums[out] = sign*Sums.of16(v, i);
    }

    /** The amplitude of the signal at the edges of the blocks. */
    private static void amplitude(Filter filter, Estimate estimate) {
        int blocks = filter.blocks, half = blocks/2, rows = blocks + 1;
        double[] turnCos = filter.turnCos, turnSin = filter.turnSin;
        float[] sums = estimate.sums;
        double yr = 0, yi = 0, cr = 0, ci = 0, sr = 0, si = 0;                // running totals of y, y cos and y sin
        for (int edge = 0, slot = 0; edge <= SUB_BLOCKS + half; edge++) {
            double[] now = estimate.ring[slot];               // the totals at the last edges
            slot = slot + 1 == rows ? 0 : slot + 1;
            now[0] = yr; now[1] = yi; now[2] = cr; now[3] = ci; now[4] = sr; now[5] = si;
            int q = edge - half;                              // its window covers the blocks q - half ... q + half - 1
            if (q >= 0) {
                double ar = yr, ai = yi, br = cr, bi = ci, dr = sr, di = si;
                if (q >= half) {
                    double[] old = estimate.ring[slot];
                    ar -= old[0]; ai -= old[1]; br -= old[2]; bi -= old[3]; dr -= old[4]; di -= old[5];
                }
                double gain = 0.5/(filter.length/2), cos = turnCos[q%blocks], sin = turnSin[q%blocks];
                if (q <= half) gain *= filter.startGain[q];
                if (SUB_BLOCKS - q <= half) gain *= filter.stopGain[SUB_BLOCKS - q];
                estimate.re[q] = (float)((ar + br*cos + dr*sin)*gain);
                estimate.im[q] = (float)((ai + bi*cos + di*sin)*gain);
            }
            if (edge < SUB_BLOCKS) {
                int b = edge*SUMS;
                double c = turnCos[edge%blocks], s = turnSin[edge%blocks];
                yr += sums[b];
                yi += sums[b + 1];
                cr += sums[b + 2]*c + -sums[b + 4]*s;
                ci += sums[b + 3]*c + -sums[b + 5]*s;
                sr += sums[b + 4]*c + sums[b + 2]*s;
                si += sums[b + 5]*c + sums[b + 3]*s;
            }
        }
    }

    /** Writes symbol s of the audio, without the signal, to output[out + s*1920 ...]. Only for samples that are in the
     * recording, which starts at audio[at]. */
    private void removeSymbol(float[] audio, int at, int start, int s, Estimate estimate, float[] output, int out, Scratch my) {
        int first = s*SYMBOL_SAMPLES, from = Math.max(first, -start), to = Math.min(first + SYMBOL_SAMPLES, SLOT_SAMPLES - start);
        float[] ampR = my.a, ampI = my.b;
        for (int b = 0; b < SYMBOL_BLOCKS; b++) {
            int edge = s*SYMBOL_BLOCKS + b;
            float r = estimate.re[edge], q = estimate.im[edge], dr = estimate.re[edge + 1] - r, dq = estimate.im[edge + 1] - q;
            for (int i = b*SUB_BLOCK; i < (b + 1)*SUB_BLOCK; i++) {
                ampR[i] = r + dr*LINE[i];
                ampI[i] = q + dq*LINE[i];
            }
        }
        subtract(audio, at + start + from, ampR, ampI, from - first, phasorR, phasorI, from, output, out + from, to - from);
    }

    private static void subtract(float[] x, int atX, float[] ampR, float[] ampI, int atAmp, float[] re, float[] im, int atPhasor,
            float[] output, int out, int count) {
        for (int i = 0; i < count; i++) {
            output[out + i] = x[atX + i] - 2*(ampR[atAmp + i]*re[atPhasor + i] - ampI[atAmp + i]*im[atPhasor + i]);
        }
    }

    // ---- the start time --------------------------------------------------------------------

    /** Power that is left in the band of the signal if it is removed at a start time.
     *
     * <p>With fix, that is the power of the whole signal, as in WSJT-X. By default it is what the original express8 measured:
     * an FFT over the first 7.5 s only, read at twice the frequency of the signal, and raw samples past the end of the FFT. */
    private float powerLeft(float[] audio, int at, int start, float freq, boolean fix, Estimate estimate) {
        int half = fix ? TRIAL_FFT_FIX : TRIAL_FFT;
        if (estimate.rest == null) estimate.rest = new float[REST_LENGTH];
        if (estimate.z == null) estimate.z = new float[2*TRIAL_FFT_FIX];
        float[] rest = estimate.rest, z = estimate.z;
        for (int s = 0; s < SYMBOLS; s++) sumSymbol(audio, at + start, s, NORMAL, estimate, estimate.scratch);
        amplitude(NORMAL, estimate);
        // silence where the signal is outside the recording; after the signal it always is
        Arrays.fill(rest, 0, Math.min(Math.max(-start, 0), SIGNAL_SAMPLES), 0);
        Arrays.fill(rest, Math.max(Math.min(SLOT_SAMPLES - start, SIGNAL_SAMPLES), 0), SIGNAL_SAMPLES, 0);
        for (int s = 0; s < SYMBOLS; s++) removeSymbol(audio, at, start, s, estimate, rest, 0, estimate.scratch);
        System.arraycopy(rest, 0, z, 0, 2*half);
        Fft.trial(fix).complexForward(z);
        final float df = (float)SAMPLE_RATE/SLOT_SAMPLES;
        int low = (int)((freq - BAND_BELOW*BAUD)/df), high = (int)((freq + BAND_ABOVE*BAUD)/df);
        double sum = 0;
        for (int i = low; i <= high; i++) {
            double re, im;
            if (i > half) {
                re = rest[2*i];
                im = rest[2*i + 1];
            } else {
                int a = 2*(i%half), b = 2*((half - i)%half);
                double sin = Math.sin(Math.PI*i/half), cos = Math.cos(Math.PI*i/half);
                double dr = z[a + 1] + z[b + 1], di = z[b] - z[a];
                re = 0.5*(z[a] + z[b] + cos*dr + sin*di);
                im = 0.5*(z[a + 1] - z[b + 1] + cos*di - sin*dr);
            }
            sum += re*re + im*im;
        }
        return (float)sum;
    }
}
