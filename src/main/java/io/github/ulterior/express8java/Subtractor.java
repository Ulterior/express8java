// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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
 * <p>The second stage of extraDeep uses a longer window. It follows a changing amplitude less well, but leaves alone what a second
 * station only a few Hz away adds to it. removeTogether, for the last stage, does better: it finds the amplitudes of stations that
 * overlap together. */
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

    // The filter that cuts out the band around a bin of the spectrum of the whole recording. It is 0 in the middle of each band that
    // lands on the wanted one when only every 15th sample is kept, and below 1e-4 in all of them. What it does to the wanted band is
    // known and undone.
    private static final double[] ZOOM_SHAPE = new double[ZOOM_ORDER*ZOOM];   // its taps for a band around 0 Hz
    private static final float[] ZOOM_UNDO = new float[ZOOM_GAINS];           // for the power, by the distance from the middle

    static {
        ZOOM_SHAPE[0] = 1;
        for (int k = 0; k < ZOOM_ORDER; k++) {
            for (int i = ZOOM_SHAPE.length - 1; i >= 0; i--) for (int j = Math.max(i - ZOOM + 1, 0); j < i; j++) ZOOM_SHAPE[i] += ZOOM_SHAPE[j];
        }
        for (int k = 0; k < ZOOM_GAINS; k++) {
            double a = Math.PI*k/SLOT_SAMPLES;
            ZOOM_UNDO[k] = (float)Math.pow(k == 0 ? 1.0/ZOOM : Math.sin(a)/Math.sin(ZOOM*a), 2*ZOOM_ORDER);
        }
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
        Fft trial, zoom;                                      // for that, and for the corrected one
    }

    /** Working memory of one thread: numbers for each sample of a symbol. */
    private static final class Scratch {
        final float[] a = new float[SYMBOL_SAMPLES], b = new float[SYMBOL_SAMPLES], c = new float[SYMBOL_SAMPLES];
        final int[] quarter = new int[SYMBOL_SAMPLES];
        final float[] re = new float[SYMBOL_SAMPLES], im = new float[SYMBOL_SAMPLES];     // a phasor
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
        Turns turns = new Turns(signal);
        int start = known != NO_START ? known : startOf(signal, 0);
        boolean search = refine && known == NO_START;
        if (search) {
            forSymbols((s, my) -> makePhasor(s, turns, my, phasorR, phasorI, s*SYMBOL_SAMPLES));
            float[] power = new float[TRIALS];
            workers.run(TRIALS, (t, worker) -> power[t] = powerLeft(audio, at, startOf(signal, (t - 1)*TRIAL_STEP), signal.freq(), fix, trials[t]));
            // the lowest point of a parabola through the three
            float slope = (power[2] - power[0])/2, bend = (power[2] + power[0] - 2*power[1])/2, shift = -slope/(2*bend);
            if (!(Math.abs(shift) <= 1)) return NO_START;
            start = startOf(signal, Sums.round(TRIAL_STEP*shift));
        }
        int from = start;
        forSymbols((s, my) -> {
            if (!search) makePhasor(s, turns, my, phasorR, phasorI, s*SYMBOL_SAMPLES);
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

    /** The phase of a signal. */
    private static final class Turns {
        final byte[] tones;
        final double speed;
        final double[] phases = new double[SYMBOLS];          // at the start of each symbol

        Turns(Signal signal) {
            tones = signal.tones();
            speed = TWO_PI*signal.freq()/SAMPLE_RATE;
            double phase = 0;
            for (int s = 0; s < SYMBOLS; s++) {
                phases[s] = phase;
                phase += speed*SYMBOL_SAMPLES + pulses(tones, s, PHASE_BLOCKS);
                phase %= TWO_PI;
            }
        }
    }

    /** The phasor of symbol s, to outR[at ...] and outI[at ...]. */
    private static void makePhasor(int s, Turns turns, Scratch my, float[] outR, float[] outI, int at) {
        byte[] tones = turns.tones;
        double phase = turns.phases[s], speed = turns.speed;
        float[] x = my.a, startAt = my.b;
        for (int b = 0; b < PHASE_BLOCKS; b++) {
            // the phase at the start of the block in double precision, then small steps in single precision
            double p = phase + speed*(b*PHASE_BLOCK) + pulses(tones, s, b);
            float start = (float)(p - TWO_PI*Math.floor(p/TWO_PI));
            if (Vectors.USED) startAt[b] = start; else Arrays.fill(startAt, b*PHASE_BLOCK, (b + 1)*PHASE_BLOCK, start);
        }
        if (Vectors.USED) {
            Vectors.CODE.phasor(startAt, (float)speed, before(tones, s), tones[s], after(tones, s), PHASE_IN[2], PHASE_IN[1], PHASE_IN[0], COUNT, outR, outI, at);
        } else {
            addPhase(x, startAt, (float)speed, before(tones, s), tones[s], after(tones, s));
            sinCos(x, my, outR, outI, at);
        }
        if (s == 0) {
            for (int i = 0; i < RAMP.length; i++) {
                outR[at + i] *= RAMP[i];
                outI[at + i] *= RAMP[i];
            }
        }
        if (s == SYMBOLS - 1) {
            for (int i = 0, u = at + SYMBOL_SAMPLES - RAMP.length; i < RAMP.length; i++, u++) {
                outR[u] *= 1 - RAMP[i];
                outI[u] *= 1 - RAMP[i];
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
        sumSymbol(audio, at, s, phasorR, phasorI, s*SYMBOL_SAMPLES, filter, estimate, my);
    }

    /** The same with the phasor of the symbol in re[from ...] and im[from ...]. */
    private static void sumSymbol(float[] audio, int at, int s, float[] re, float[] im, int from, Filter filter, Estimate estimate, Scratch my) {
        int first = s*SYMBOL_SAMPLES, out = s*SYMBOL_BLOCKS*SUMS;
        if (Vectors.USED) {
            Vectors.CODE.sumSymbol(audio, at + first, re, im, from, filter.blockCos, filter.blockSin, estimate.sums, out, my.a);
            return;
        }
        multiply(audio, at + first, re, from, my.a);
        multiply(audio, at + first, im, from, my.b);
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
        if (Vectors.USED && from == first && to == first + SYMBOL_SAMPLES) {
            Vectors.CODE.subtract(audio, at + start + first, estimate.re, estimate.im, s*SYMBOL_BLOCKS, LINE, phasorR, phasorI, first, output, out + first, SYMBOL_BLOCKS);
            return;
        }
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
     * <p>With fix, that is the power of the whole signal, as in WSJT-X, see bandPower. By default it is what the original express8 measured:
     * an FFT over the first 7.5 s only, read at twice the frequency of the signal, and raw samples past the end of the FFT. */
    private float powerLeft(float[] audio, int at, int start, float freq, boolean fix, Estimate estimate) {
        final int half = TRIAL_FFT;
        if (estimate.rest == null) estimate.rest = new float[REST_LENGTH];
        if (estimate.z == null) estimate.z = new float[2*TRIAL_FFT];
        float[] rest = estimate.rest, z = estimate.z;
        for (int s = 0; s < SYMBOLS; s++) sumSymbol(audio, at + start, s, NORMAL, estimate, estimate.scratch);
        amplitude(NORMAL, estimate);
        // silence where the signal is outside the recording; after the signal it always is
        Arrays.fill(rest, 0, Math.min(Math.max(-start, 0), SIGNAL_SAMPLES), 0);
        Arrays.fill(rest, Math.max(Math.min(SLOT_SAMPLES - start, SIGNAL_SAMPLES), 0), SIGNAL_SAMPLES, 0);
        for (int s = 0; s < SYMBOLS; s++) removeSymbol(audio, at, start, s, estimate, rest, 0, estimate.scratch);
        final float df = (float)SAMPLE_RATE/SLOT_SAMPLES;
        int low = (int)((freq - BAND_BELOW*BAUD)/df), high = (int)((freq + BAND_ABOVE*BAUD)/df);
        if (fix) {
            if (estimate.zoom == null) estimate.zoom = Fft.of(ZOOM_FFT);
            return bandPower(rest, z, low, high, estimate.zoom);
        }
        System.arraycopy(rest, 0, z, 0, 2*half);
        if (estimate.trial == null) estimate.trial = Fft.of(TRIAL_FFT);
        estimate.trial.forward(z);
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

    private static float product(float[] x, int at, float[] taps, int row) {
        final int a = row*ZOOM_ROW;
        float s0 = 0, s1 = 0, s2 = 0, s3 = 0, s4 = 0, s5 = 0, s6 = 0, s7 = 0;
        for (int i = 0; i < ZOOM_ROW; i += LANES) {
            s0 += x[at + i]*taps[a + i];
            s1 += x[at + i + 1]*taps[a + i + 1];
            s2 += x[at + i + 2]*taps[a + i + 2];
            s3 += x[at + i + 3]*taps[a + i + 3];
            s4 += x[at + i + 4]*taps[a + i + 4];
            s5 += x[at + i + 5]*taps[a + i + 5];
            s6 += x[at + i + 6]*taps[a + i + 6];
            s7 += x[at + i + 7]*taps[a + i + 7];
        }
        return Sums.fold(s0, s1, s2, s3, s4, s5, s6, s7);
    }

    /** The power of the signal in x between two bins of the spectrum of the whole recording, both included. */
    private static float bandPower(float[] x, float[] z, int from, int to, Fft fft) {
        final int middle = (from + to)/2, blocks = SIGNAL_SAMPLES/ZOOM;
        float[] taps = new float[2*ZOOM_ORDER*ZOOM_ROW], now = new float[2*ZOOM_ORDER*(1 + LANES)];     // the six products of a block, and working memory
        for (int n = 0; n < ZOOM_ORDER*ZOOM; n++) {           // the latest sample has the first tap
            double angle = TWO_PI*(middle*n%SLOT_SAMPLES)/SLOT_SAMPLES;
            int at = 2*ZOOM_ROW*(n/ZOOM) + ZOOM - 1 - n%ZOOM;
            taps[at] = (float)(ZOOM_SHAPE[n]*Math.cos(angle));
            taps[ZOOM_ROW + at] = (float)(ZOOM_SHAPE[n]*Math.sin(angle));
        }
        float oneR = 0, oneI = 0, twoR = 0, twoI = 0;         // what the next two outputs have so far
        for (int b = 0; b < blocks; b++) {
            int at = b*ZOOM;
            if (Vectors.USED) Vectors.CODE.products(x, at, taps, now);
            else for (int row = 0; row < 2*ZOOM_ORDER; row++) now[row] = product(x, at, taps, row);
            z[2*b] = oneR + now[0];
            z[2*b + 1] = oneI + now[1];
            oneR = twoR + now[2];
            oneI = twoI + now[3];
            twoR = now[4];
            twoI = now[5];
        }
        Arrays.fill(z, 2*blocks, 2*ZOOM_FFT, 0);
        z[2*blocks] = oneR;
        z[2*blocks + 1] = oneI;
        z[2*blocks + 2] = twoR;
        z[2*blocks + 3] = twoI;
        fft.forward(z);
        double sum = 0;
        for (int i = from; i <= to; i++) {
            float r = z[2*(i%ZOOM_FFT)], q = z[2*(i%ZOOM_FFT) + 1];
            sum += (r*r + q*q)*ZOOM_UNDO[Math.abs(i - middle)];
        }
        return (float)sum;
    }

    // ---- all signals at once ---------------------------------------------------------------

    private static final int SLOT_BLOCKS = SLOT_SAMPLES/SUB_BLOCK, POINT_BLOCKS = TOGETHER_STEP/SUB_BLOCK, POINTS = SLOT_SAMPLES/TOGETHER_STEP + 2;
    private static final int SOLVE_TASKS = (POINTS + TOGETHER_TASK - 1)/TOGETHER_TASK, POINT_ROOM = SOLVE_TASKS*TOGETHER_TASK;

    /** One of the signals that are removed together. */
    private static final class Station {
        Signal signal;
        Turns turns;
        int start;
        /** Its amplitude at its own block edges. */
        final float[] re = new float[SUB_BLOCKS + 1], im = new float[SUB_BLOCKS + 1];
        /** If it overlaps another one: one sample of c for each block of the recording, and the blocks it is in, ... */
        final float[] cos = new float[SLOT_BLOCKS], sin = new float[SLOT_BLOCKS];
        int firstBlock, endBlock;
        /** ... and at the points: 1/F(|c|^2), or 0 where the signal is not, the amplitude, and what it is without the others. */
        final float[] share = new float[POINT_ROOM], pointR = new float[POINT_ROOM], pointI = new float[POINT_ROOM];
        final float[] solvedR = new float[POINT_ROOM], solvedI = new float[POINT_ROOM];
        final List<Other> others = new ArrayList<>();
    }

    /** Another station that overlaps this one, their share, and its sign, as G_lk is the conjugate of G_kl. */
    private record Other(Station station, float[] re, float[] im, float sign) { }

    private record Pair(Station k, Station l, float[] re, float[] im) { }

    private final List<Station> stations = new ArrayList<>(); // their memory is used again
    private Estimate[] estimates;                             // one for each thread

    private static boolean areNear(Station k, Station l) { return k != l && Math.abs(k.signal.freq() - l.signal.freq()) < TOGETHER_NEAR; }

    /** Removes all signals from the audio, which has all of them. One without a start is left out.
     *
     * <p>With F the low-pass filter, F(x c_k*) is the amplitude a_k of signal k, but where signal l overlaps it that also has the share
     * a_l F(c_l c_k*) of the other one, which is known but for a_l:
     * <pre>
     * F(x c_k*) = a_k + sum over l of a_l G_kl,     G_kl = F(c_l c_k*)
     * </pre>
     * At every point of time these are as many equations as unknown amplitudes. They are solved in rounds: each amplitude from the
     * newest values of the others (Gauss-Seidel). G is smooth and the phases of the signals differ slowly, so for G one sample of c in
     * each block is enough, and one point in TOGETHER_STEP samples. */
    void removeTogether(float[] audio, int at, List<Signal> signals, int[] starts) {
        if (estimates == null) {
            estimates = new Estimate[workers.count];
            Arrays.setAll(estimates, w -> new Estimate());
        }
        int count = 0;
        for (int i = 0; i < signals.size(); i++) {
            if (starts[i] == NO_START) continue;
            if (count == stations.size()) stations.add(new Station());
            Station station = stations.get(count++);
            station.signal = signals.get(i);
            station.start = starts[i];
            station.others.clear();
        }
        List<Station> list = stations.subList(0, count);
        workers.run(count, (k, worker) -> {
            Station station = list.get(k);
            boolean overlaps = false;
            for (Station other : list) overlaps |= areNear(station, other);
            measureStation(audio, at, station, overlaps, estimates[worker], scratch[worker]);
        });
        List<Pair> pairs = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            for (Station l : list.subList(k + 1, count)) {
                if (!areNear(list.get(k), l)) continue;
                Pair pair = new Pair(list.get(k), l, new float[POINT_ROOM], new float[POINT_ROOM]);
                pairs.add(pair);
                pair.k.others.add(new Other(l, pair.re, pair.im, 1));
                l.others.add(new Other(pair.k, pair.re, pair.im, -1));
            }
        }
        workers.run(pairs.size(), (p, worker) -> shareOf(pairs.get(p).k, pairs.get(p).l, pairs.get(p).re, pairs.get(p).im));
        Station[] overlapping = list.stream().filter(station -> !station.others.isEmpty()).toArray(Station[]::new);
        if (overlapping.length > 0) workers.run(SOLVE_TASKS, (t, worker) -> solve(overlapping, t*TOGETHER_TASK));
        for (Station station : list) {
            if (!station.others.isEmpty()) addChange(station);
            System.arraycopy(station.re, 0, signalEstimate.re, 0, station.re.length);
            System.arraycopy(station.im, 0, signalEstimate.im, 0, station.im.length);
            forSymbols((s, my) -> {
                makePhasor(s, station.turns, my, phasorR, phasorI, s*SYMBOL_SAMPLES);
                removeSymbol(audio, at, station.start, s, signalEstimate, audio, at + station.start, my);
            });
        }
    }

    /** What the others have changed, to the amplitude at the block edges. */
    private static void addChange(Station station) {
        for (int q = 0; q <= SUB_BLOCKS; q++) {
            int t = station.start + q*SUB_BLOCK;
            if (t < 0 || t >= SLOT_SAMPLES) continue;
            int p = t/TOGETHER_STEP;
            float v = t%TOGETHER_STEP/(float)TOGETHER_STEP;
            float r0 = station.solvedR[p] - station.pointR[p], r1 = station.solvedR[p + 1] - station.pointR[p + 1];
            float i0 = station.solvedI[p] - station.pointI[p], i1 = station.solvedI[p + 1] - station.pointI[p + 1];
            station.re[q] += r0 + v*(r1 - r0);
            station.im[q] += i0 + v*(i1 - i0);
        }
    }

    /** The first block of the recording whose middle is not before this sample. */
    private static int blockFrom(int sample) {
        return Math.min(Math.max(Math.floorDiv(sample + SUB_BLOCK/2 - 1, SUB_BLOCK), 0), SLOT_BLOCKS);
    }

    private static void measureStation(float[] audio, int at, Station station, boolean overlaps, Estimate estimate, Scratch my) {
        final int start = station.start;
        station.turns = new Turns(station.signal);
        station.firstBlock = blockFrom(start);
        station.endBlock = blockFrom(start + SIGNAL_SAMPLES);
        float[] re = my.re, im = my.im;
        for (int s = 0; s < SYMBOLS; s++) {
            makePhasor(s, station.turns, my, re, im, 0);
            sumSymbol(audio, at + start, s, re, im, 0, NORMAL, estimate, my);
            if (!overlaps) continue;
            int first = start + s*SYMBOL_SAMPLES, end = blockFrom(first + SYMBOL_SAMPLES);  // the samples that are in the middle of a block of the recording
            for (int b = blockFrom(first); b < end; b++) {
                int i = b*SUB_BLOCK + SUB_BLOCK/2 - first;
                station.cos[b] = re[i];
                station.sin[b] = im[i];
            }
        }
        amplitude(NORMAL, estimate);
        System.arraycopy(estimate.re, 0, station.re, 0, station.re.length);
        System.arraycopy(estimate.im, 0, station.im, 0, station.im.length);
        if (!overlaps) return;
        float[] filled = new float[POINT_ROOM];
        shareOf(station, station, filled, station.pointI);
        for (int p = 0; p < POINT_ROOM; p++) {
            float u = (p*TOGETHER_STEP - start)/(float)SUB_BLOCK, q = (float)Math.floor(u);
            station.share[p] = station.pointR[p] = station.pointI[p] = 0;
            if (q < 0 || q >= SUB_BLOCKS || filled[p] <= TOGETHER_LEAST) continue;
            int n = (int)q;
            station.share[p] = 1/filled[p];
            station.pointR[p] = station.re[n] + (u - q)*(station.re[n + 1] - station.re[n]);
            station.pointI[p] = station.im[n] + (u - q)*(station.im[n + 1] - station.im[n]);
        }
    }

    /** F(c_l c_k*) at the points, from one sample in the middle of each block of the recording. */
    private static void shareOf(Station k, Station l, float[] re, float[] im) {
        final int from = Math.max(k.firstBlock, l.firstBlock), to = Math.max(Math.min(k.endBlock, l.endBlock), from);
        final int blocks = NORMAL.blocks, half = blocks/2;
        final double halfSin = Math.sin(Math.PI/blocks), halfCos = Math.cos(Math.PI/blocks);   // from the edge of a block to its middle
        double[] turnCos = NORMAL.turnCos, turnSin = NORMAL.turnSin;
        // sums of y = c_l c_k*, y cos and y sin over the blocks low ... high - 1; sign: into the window, and out of it again
        double yr = 0, yi = 0, cr = 0, ci = 0, sr = 0, si = 0;
        int low = from, high = from;
        for (int p = 0; p < POINTS; p++) {
            int at = p*POINT_BLOCKS, start = Math.max(at - half, from), end = Math.min(at + half, to);
            while (high < end || low < start && low < high) {
                double sign = high < end ? 1 : -1;
                int b = high < end ? high++ : low++;
                float kr = k.cos[b], ki = k.sin[b], lr = l.cos[b], li = l.sin[b];
                double r = sign*(lr*kr + li*ki), i = sign*(li*kr - lr*ki), c = turnCos[b%blocks], s = turnSin[b%blocks];
                yr += r;
                yi += i;
                cr += r*c;
                ci += i*c;
                sr += r*s;
                si += i*s;
            }
            if (low >= high) yr = yi = cr = ci = sr = si = 0;
            double c = turnCos[at%blocks], s = turnSin[at%blocks], cos = c*halfCos + s*halfSin, sin = s*halfCos - c*halfSin;
            re[p] = (float)((yr + cr*cos + sr*sin)/blocks);
            im[p] = (float)((yi + ci*cos + si*sin)/blocks);
        }
    }

    /** The amplitudes of the stations that overlap, at the points from ... from + TOGETHER_TASK - 1. */
    private static void solve(Station[] stations, int from) {
        float[] r = new float[TOGETHER_TASK], i = new float[TOGETHER_TASK];
        for (Station station : stations) {
            Arrays.fill(station.solvedR, from, from + TOGETHER_TASK, 0);
            Arrays.fill(station.solvedI, from, from + TOGETHER_TASK, 0);
        }
        for (int round = 0; round < TOGETHER_ROUNDS; round++) {
            for (Station station : stations) {
                Arrays.fill(r, 0);
                Arrays.fill(i, 0);
                for (Other other : station.others) addShare(other.re, other.im, other.sign, other.station.solvedR, other.station.solvedI, from, r, i);
                rest(station.pointR, station.share, r, station.solvedR, from);
                rest(station.pointI, station.share, i, station.solvedI, from);
            }
        }
    }

    private static void addShare(float[] gr, float[] gi, float sign, float[] zr, float[] zi, int from, float[] r, float[] i) {
        for (int p = 0; p < TOGETHER_TASK; p++) {
            float g = gr[from + p], h = sign*gi[from + p], a = zr[from + p], b = zi[from + p];
            r[p] += g*a - h*b;
            i[p] += g*b + h*a;
        }
    }

    private static void rest(float[] measured, float[] share, float[] others, float[] solved, int from) {
        for (int p = 0; p < TOGETHER_TASK; p++) solved[from + p] = (measured[from + p] - share[from + p]*others[p])/(1 + TOGETHER_DAMP);
    }
}
