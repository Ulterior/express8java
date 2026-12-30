// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;
import java.util.List;

/** Demodulates and decodes one candidate. An object is for one thread; several of them work at once and only read what they
 * share. */
final class CandidateDecoder {
    /** A message that is partly known. Known: 1 for each known bit of the codeword. */
    record Apriori(int type, byte[] bits, byte[] known) { }

    /** What all candidates of a pass share. */
    record Context(Band band, int depth, boolean extraDeep, Callsigns calls, List<Apriori> apriori, int qsoFreq) { }

    /** Power of the noise in a bin of the sync search: for the SNR, and the lowest it may be. */
    record Noise(float printed, float least) { }

    /** How the tracker is prepared: noise of each tone, or null, and may single tones be hit by other stations? */
    private record Way(float[] uneven, boolean hit) { }

    private static final int GROUP = TONES*TONES;             // patterns of two symbols

    private final LdpcDecoder ldpc = new LdpcDecoder();
    private final Fft fft = Fft.of(DOWN_FFT);
    private final float[] z = new float[2*DOWN_FFT], re = new float[DOWN_SAMPLES + LANES], im = new float[DOWN_SAMPLES + LANES];
    private final float[] productR = new float[DOWN_SYMBOL], productI = new float[DOWN_SYMBOL];
    private final float[] y = new float[2*TONES*4], toneR = new float[TONES], toneI = new float[TONES];
    private final float[] power = new float[SYMBOLS*TONES];   // of each tone of each symbol
    private final float[] ampR = new float[SYMBOLS*TONES], ampI = new float[SYMBOLS*TONES]; // amplitudes, in the order of the bits they stand for
    private final float[][] sets = new float[LLR_SETS][LDPC_N];
    private final float[] certain = new float[LDPC_N];        // soft bits for a-priori decoding
    private final float[] metrics = new float[3*TONES], pairR = new float[GROUP], pairI = new float[GROUP], pairMost = new float[GROUP];
    private static final byte[] NONE = new byte[LDPC_N];
    // The order of the sets of soft bits. Number 0 is from 1 symbol, which is enough for strong signals. After that of the channel
    // tracker the rest finds few more, so depth 2 leaves it out, and depth 3 only tries it if the tracker's promise much.
    private static final int[] SETS_NORMAL = {0, 1, 2, 3}, SETS_EXTRA = {0, TRACK_LLR}, SETS_EXTRA_DEEP = {0, TRACK_LLR, 1, 2, 3}, SETS_NONE = {};
    private static final int[] SETS_SHIFTED = {1, 2}, SET_TRACKED = {TRACK_LLR};       // a small change of frequency only matters over 2 or 3 symbols

    private Tracker tracker;                                  // made when it is first needed
    private final float[] tracked = new float[LDPC_N], learnt = new float[LDPC_N], prior = new float[LDPC_N];

    // A signal that only the lower noise level lets through. What else there is to try may find a better one.
    private Signal kept;
    private int failed;                                       // attempts of the error correction that have failed on the same data in an earlier pass
    private float hope;                                       // what the soft bits of the tracker promised in the first round
    private final float[] firstPower = new float[SYMBOLS*TONES], firstR = new float[SYMBOLS*TONES], firstI = new float[SYMBOLS*TONES];
    private boolean tooWeak;                                  // see accept

    /** Why the last candidate gave no message. */
    Band.Failure failure;

    /** Returns the signal, or null. again: the tracker of depth 2 has failed with it on the same data. */
    Signal decode(Candidate candidate, Noise noise, boolean again, Context context) {
        kept = null;
        failed = again ? TRACK_OSD_TRIES : 0;
        final int middle = FREQ_OFFSETS/2;
        float freq = candidate.freq();
        downsample(context.band, freq);
        int nominal = (int)Math.floor((candidate.time() + NOMINAL_START)*DOWN_RATE + 0.5f), start = 0, offset = middle;
        // time within +-50 ms, then frequency within +-2.5 Hz
        float most = 0;
        for (int i = nominal - TIME_SEARCH; i <= nominal + TIME_SEARCH; i++) {
            float s = syncPower(i, middle);
            if (s > most) { most = s; start = i; }
        }
        most = 0;
        for (int f = 0; f < FREQ_OFFSETS; f++) {
            float s = syncPower(start, f);
            if (s > most) { most = s; offset = f; }
        }
        if (offset != middle) {
            freq += (offset - middle)*FREQ_STEP;
            downsample(context.band, freq);
        }
        // time again, within +-20 ms
        most = -Float.MAX_VALUE;
        int centre = start;
        for (int i = centre - TIME_REFINE; i <= centre + TIME_REFINE; i++) {
            float s = syncPower(i, middle);
            if (s > most) { most = s; start = i; }
        }

        int good = syncSymbols(start);
        failure = Band.Failure.SYNC;
        if (good <= SYNC_REJECT) return null;
        dataSymbols(start);
        softBits();
        boolean extraDeep = context.extraDeep, deep = context.depth == DEPTH_DEEP;
        int[] order = SETS_NORMAL;
        int tries = context.depth == DEPTH_FAST ? OSD_NONE : deep ? OSD_TRIES_DEEP : OSD_ON_BITS;
        if (extraDeep) {
            order = deep ? SETS_EXTRA_DEEP : SETS_EXTRA;
            tries = deep ? OSD_MAX_TRIES : TRACK_OSD_TRIES;
            if (!trackSignal()) {
                if (Math.abs(freq - context.qsoFreq) > QSO_NEAR) return null;
                order = SETS_NONE;                            // near the contact, known bits may still help
            }
        }
        failure = context.apriori.isEmpty() ? Band.Failure.DECODE : Band.Failure.TRY_AGAIN;
        for (int pass = 0; pass < order.length + context.apriori.size(); pass++) {
            Apriori extra = pass < order.length ? null : context.apriori.get(pass - order.length);
            boolean found;
            if (extra != null) {
                if (extra.type >= AP_BOTH_CALLS && Math.abs(freq - context.qsoFreq) > AP_WIDTH) continue;
                insertKnown(extra, extraDeep ? trackKnown(extra) : sets[0]);
                found = ldpc.decode(certain, extra.known, tries);
            } else {
                int set = order[pass];
                if (extraDeep && set > 0 && set < TRACK_LLR && hope < TRACK_LEAST_OTHERS) continue;
                // with the tracker, soft bits from 1 symbol are only for strong signals
                found = set == TRACK_LLR ? decodeTracked(tries, failed) : ldpc.decode(sets[set], NONE, extraDeep && set == 0 ? OSD_NONE : tries);
            }
            if (!found) continue;
            Signal signal = accept(candidate, freq, start, good, extra, false, noise, context);
            if (tooWeak) failure = Band.Failure.TRY_AGAIN;
            if (tooWeak || signal != null) return signal;
        }
        // the tracker has told that there is a signal; without it, enough sync symbols have to be right
        if (context.depth == DEPTH_FAST || (extraDeep ? order == SETS_NONE : good < SYNC_SECOND_TRY)) return null;
        float[] uneven = null;
        if (extraDeep) {
            uneven = unevenNoise();
            Signal found = tryWithInterference(new Way[] {new Way(null, true), new Way(uneven, false)}, candidate, freq, start, good, noise, tries, context);
            if (found != null) return found;
            System.arraycopy(power, 0, firstPower, 0, power.length);
            System.arraycopy(ampR, 0, firstR, 0, ampR.length);
            System.arraycopy(ampI, 0, firstI, 0, ampI.length);
        }
        Signal found = secondTry(candidate, freq, start, noise, tries, context);
        if (found != null) return found;
        if (extraDeep && kept == null) {                      // as it was before the second tries
            System.arraycopy(firstPower, 0, power, 0, power.length);
            System.arraycopy(firstR, 0, ampR, 0, ampR.length);
            System.arraycopy(firstI, 0, ampI, 0, ampI.length);
            found = tryWithInterference(new Way[] {new Way(uneven, true)}, candidate, freq, start, good, noise, tries, context);
            if (found != null) kept = found;
        }
        return kept == null ? null : kept.withExtra(failure);
    }

    /** For the second tries, where a signal that is too weak to be believed does not end the search: returns it, or null and keeps it. */
    private Signal take(Signal signal) {
        if (signal == null || signal.extra() == null) return signal;
        if (kept == null) kept = signal;
        return null;
    }

    /** The error correction has found a codeword: is it a message? Returns the signal, or null; then tooWeak tells if it cannot be
     * believed, and other soft bits will not help. What only depth 3 or a second try finds is checked more strictly. So are a
     * free text, because any random bits are one, and rare kinds of message.
     *
     * @param freq frequency at which it was found
     * @param start its first sample there
     * @param good number of good sync symbols there
     * @param apriori what was known, or null
     * @param second is this a second try? */
    private Signal accept(Candidate candidate, float freq, int start, int good, Apriori apriori, boolean second, Noise noise, Context context) {
        tooWeak = false;
        byte[] bits = Arrays.copyOf(ldpc.word, MSG_BITS);
        if (MessageText.unpack(bits, context.calls, false, "", "") == null) return null;
        byte[] tones = LdpcCode.tones(bits);
        if (ldpc.errors > TRACK_CHECK_ERRORS_RARE) {
            boolean rare = MessageText.isRare(bits), freeText = MessageText.isFreeText(bits);
            boolean strict = rare || freeText || ldpc.errors > TRACK_CHECK_ERRORS && (context.extraDeep || second || context.depth == DEPTH_DEEP);
            float slack = rare ? -TRACK_CHECK_LEAST_RARE : freeText ? -TRACK_CHECK_LEAST_TEXT : TRACK_CHECK_SLACK;
            if (strict && !isBelievable(tones, apriori == null ? NONE : apriori.known, slack, rare || freeText ? 0 : TRACK_CHECK_SHARE)) return null;
        }
        float snr = snrOf(tones, noise.printed);
        boolean weak = good <= SYNC_WEAK && snr < SNR_MIN;
        tooWeak = weak && snrOf(tones, noise.least) < SNR_MIN;
        return tooWeak ? null : new Signal(bits, tones, freq, (start - 1)*(1f/DOWN_RATE), Math.max(snr, SNR_MIN), candidate.sync(), ldpc.errors,
            ldpc.distance, apriori == null ? 0 : apriori.type, weak ? Band.Failure.TRY_AGAIN : null);
    }

    /** Noise of each tone relative to the mean, from the weakest of its powers: the signal is in it only now and then. */
    private float[] unevenNoise() {
        float[] uneven = new float[TONES], powers = new float[SYMBOLS];
        double[] calm = new double[TONES];
        double mean = 0;
        for (int t = 0; t < TONES; t++) {
            int n = 0;
            for (int k = 0; k < SYMBOLS; k++) {
                int o = k*TONES, c = k%COSTAS_STEP;
                boolean inside = power[o] + power[o + 1] != 0; // of the recording
                if (inside && !(c < COSTAS_LEN && COSTAS[c] == t)) powers[n++] = power[o + t];
            }
            Arrays.sort(powers, 0, n);
            int few = (int)(TRACK_CALM*n);
            for (int i = 0; i < few; i++) calm[t] += powers[i];
            if (few > 0) calm[t] /= few;
            mean += calm[t]/TONES;
        }
        for (int t = 0; t < TONES; t++) uneven[t] = mean > 0 ? Math.max((float)(calm[t]/mean), TRACK_UNEVEN_MIN) : 1;
        return uneven;
    }

    /** A signal is there, but it did not decode. Try again as if other stations were in the way. Returns the signal, or null. */
    private Signal tryWithInterference(Way[] ways, Candidate candidate, float freq, int start, int good, Noise noise, int tries, Context context) {
        for (Way way : ways) {
            tracker.prepare(power, ampR, ampI, null, way.uneven, way.hit);
            if (tracker.track(null, null, tracked) < TRACK_ALL || !decodeTracked(tries, failed)) continue;
            Signal signal = take(accept(candidate, freq, start, good, null, true, noise, context));
            if (signal != null) return signal;
        }
        return null;
    }

    /** A signal is there, but it did not decode. The best time and frequency for the sync symbols is not always the best for the
     * others: another signal, noise or fading may have moved it. So try again a little beside it. re and im hold its band.
     * Returns the signal, or null. */
    private Signal secondTry(Candidate candidate, float freq, int start, Noise noise, int tries, Context context) {
        boolean extraDeep = context.extraDeep;
        int[][] steps = extraDeep ? TRACK_TRY_STEPS : SECOND_TRY_STEPS;
        int count = context.depth == DEPTH_DEEP ? steps.length : extraDeep ? TRACK_TRIES : SECOND_TRIES, shift = 0;       // shift: of the band in re and im
        for (int i = 0; i < count; i++) {
            int at = start + steps[i][0];
            float near = freq + steps[i][1]*SECOND_TRY_HZ;
            if (steps[i][1] != shift) downsample(context.band, near);
            shift = steps[i][1];
            int good = syncSymbols(at);
            if (good <= SYNC_REJECT) continue;
            dataSymbols(at);
            if (extraDeep) {
                tracker.prepare(power, ampR, ampI, null);
                if (tracker.track(null, null, tracked) < TRACK_ALL) continue;
            } else softBits();
            for (int set : extraDeep ? SET_TRACKED : shift == 0 ? SETS_NORMAL : SETS_SHIFTED) {
                if (extraDeep ? !decodeTracked(tries, i < TRACK_TRIES ? failed : 0) : !ldpc.decode(sets[set], NONE, OSD_ON_BITS)) continue;
                Signal signal = take(accept(candidate, near, at, good, null, true, noise, context));
                if (signal != null) return signal;
            }
        }
        return null;
    }

    private static int binOf(float freq) { return (int)Math.floor(freq/((float)SAMPLE_RATE/BAND_FFT) + 0.5f); }

    /** Cuts the band freq - 1.5 ... freq + 8.5 tones out of the spectrum of the recording, moves freq to zero and transforms
     * back: 2812 samples, 200 per second. */
    void downsample(Band band, float freq) {
        int zero = binOf(freq), last = binOf(freq + BAND_ABOVE*BAUD), first = binOf(freq - BAND_BELOW*BAUD);
        int count = last - first + 1, below = zero - first;                   // the first ones are negative frequencies
        float[] bandR = band.re(), bandI = band.im();
        Arrays.fill(z, 2*(count - below), 2*(DOWN_FFT - below), 0);
        for (int q = 0; q < count; q++) {
            int at = 2*(q < below ? DOWN_FFT - below + q : q - below);
            z[at] = bandR[first + q];
            z[at + 1] = bandI[first + q];
        }
        for (int q = 0; q <= TAPER_BINS; q++) {               // both edges are tapered over 6.25 Hz
            float t = Tables.TAPER[TAPER_BINS - q];
            int low = 2*((DOWN_FFT - below + q)%DOWN_FFT), high = 2*(count - 1 - q - below);
            z[low] *= t;
            z[low + 1] *= t;
            z[high] *= t;
            z[high + 1] *= t;
        }
        fft.inverse(z);
        float scale = 1/(float)Math.sqrt((float)BAND_FFT*DOWN_FFT);
        if (Vectors.USED) {
            Vectors.CODE.split(z, scale, re, im, DOWN_SAMPLES);
            return;
        }
        for (int i = 0; i < DOWN_SAMPLES; i++) {
            re[i] = z[2*i]*scale;
            im[i] = z[2*i + 1]*scale;
        }
    }

    /** Power in the 21 sync tones, if the signal starts at this sample. */
    private float syncPower(int start, int offset) {
        float sum = 0;
        float[] cr = Tables.COSTAS_R[offset], ci = Tables.COSTAS_I[offset];
        if (Vectors.USED) return Vectors.CODE.syncPower(re, im, start, cr, ci, productR);
        for (int i = 0; i < COSTAS_LEN; i++) {
            for (int a = 0; a < COSTAS_ARRAYS; a++) {
                int at = start + (i + a*COSTAS_STEP)*DOWN_SYMBOL;
                if (at < 0 || at + DOWN_SYMBOL > DOWN_SAMPLES) continue;
                turnBack(re, im, at, cr, ci, i*DOWN_SYMBOL, productR, productI);
                float r = Sums.of32(productR, 0), q = Sums.of32(productI, 0);
                sum += r*r + q*q;
            }
        }
        return sum;
    }

    /** One symbol times the conjugate of a tone. */
    private static void turnBack(float[] re, float[] im, int at, float[] cr, float[] ci, int tone, float[] outR, float[] outI) {
        for (int k = 0; k < DOWN_SYMBOL; k++) {
            float ar = re[at + k], ai = im[at + k], br = cr[tone + k], bi = ci[tone + k];
            outR[k] = ar*br + ai*bi;
            outI[k] = ai*br - ar*bi;
        }
    }

    // ---- demodulation ----------------------------------------------------------------------

    /** Bins 0 ... 7 of a DFT of the 32 samples from at on: with n = a + 4b an FFT of 8 points over b for each a, then a sum
     * over a with twiddle factors. */
    private void symbolTones(int at) {
        final float half = HALF_SQRT2;
        final float[] wr = Tables.TONE_TWIDDLE_R, wi = Tables.TONE_TWIDDLE_I;
        for (int a = 0; a < 4; a++) {
            int p = at + a;
            float s0r = re[p] + re[p + 16], s0i = im[p] + im[p + 16], d0r = re[p] - re[p + 16], d0i = im[p] - im[p + 16];
            float s1r = re[p + 4] + re[p + 20], s1i = im[p + 4] + im[p + 20], d1r = re[p + 4] - re[p + 20], d1i = im[p + 4] - im[p + 20];
            float s2r = re[p + 8] + re[p + 24], s2i = im[p + 8] + im[p + 24], d2r = re[p + 8] - re[p + 24], d2i = im[p + 8] - im[p + 24];
            float s3r = re[p + 12] + re[p + 28], s3i = im[p + 12] + im[p + 28], d3r = re[p + 12] - re[p + 28], d3i = im[p + 12] - im[p + 28];
            float ar = s0r + s2r, ai = s0i + s2i, br = s1r + s3r, bi = s1i + s3i, cr = s0r - s2r, ci = s0i - s2i, dr = s1r - s3r, di = s1i - s3i;
            float mr = (d1r - d3r)*half, mi = (d1i - d3i)*half, pr = (d1r + d3r)*half, pi = (d1i + d3i)*half;
            float er = d0r + d2i, ei = d0i - d2r, fr = mr + pi, fi = mi - pr, gr = d0r - d2i, gi = d0i + d2r, hr = pi - mr, hi = -pr - mi;
            put(a, ar + br, ai + bi, wr, wi);
            put(4 + a, er + fr, ei + fi, wr, wi);
            put(8 + a, cr + di, ci - dr, wr, wi);
            put(12 + a, gr + hr, gi + hi, wr, wi);
            put(16 + a, ar - br, ai - bi, wr, wi);
            put(20 + a, er - fr, ei - fi, wr, wi);
            put(24 + a, cr - di, ci + dr, wr, wi);
            put(28 + a, gr - hr, gi - hi, wr, wi);
        }
        for (int k = 0; k < TONES; k++) {
            int r = 4*k, i = 4*(TONES + k);
            toneR[k] = y[r] + y[r + 2] + (y[r + 1] + y[r + 3]);
            toneI[k] = y[i] + y[i + 2] + (y[i + 1] + y[i + 3]);
        }
    }

    private void put(int at, float r, float i, float[] wr, float[] wi) {
        y[at] = r*wr[at] - i*wi[at];
        y[4*TONES + at] = r*wi[at] + i*wr[at];
    }

    private void demodulate(int start, int symbol) {
        int at = start + symbol*DOWN_SYMBOL, o = symbol*TONES;
        if (at >= 0 && at + DOWN_SYMBOL <= DOWN_SAMPLES) symbolTones(at);
        else {
            Arrays.fill(toneR, 0);
            Arrays.fill(toneI, 0);
        }
        for (int t = 0; t < TONES; t++) {
            power[o + t] = toneR[t]*toneR[t] + toneI[t]*toneI[t];
            ampR[o + t] = toneR[GRAY_MAP[t]];
            ampI[o + t] = toneI[GRAY_MAP[t]];
        }
    }

    /** For ExpectedFinder, after downsample: mean power of a tone in the band. */
    float noiseOfTone() {
        double sum = 0;
        for (int i = 0; i < DOWN_SAMPLES; i++) sum += re[i]*re[i] + im[i]*im[i];
        return (float)(sum/DOWN_SAMPLES*DOWN_SYMBOL*DOWN_RATE/((BAND_BELOW + BAND_ABOVE)*BAUD));
    }

    /** For ExpectedFinder, after downsample: the amplitudes of all tones of a signal that begins at start. Each is divided by the noise: the
     * mean of half the power of the other tones and half of `noise`, which goes to level. 0 outside the recording. */
    void toneAmplitudes(int start, float noise, float[] outR, float[] outI, float[] level) {
        final float share = 0.5f/(TONES - 1);
        for (int k = 0; k < SYMBOLS; k++) {
            int at = start + k*DOWN_SYMBOL, o = k*TONES;
            if (at < 0 || at + DOWN_SYMBOL > DOWN_SAMPLES) {
                Arrays.fill(outR, o, o + TONES, 0);
                Arrays.fill(outI, o, o + TONES, 0);
                continue;
            }
            symbolTones(at);
            float sum = 0;
            for (int t = 0; t < TONES; t++) sum += toneR[t]*toneR[t] + toneI[t]*toneI[t];
            for (int t = 0; t < TONES; t++) {
                float r = toneR[t], q = toneI[t], v = (sum - (r*r + q*q))*share + 0.5f*noise, scale = v > 0 ? 1/root(v) : 0;
                level[o + t] = v;
                outR[o + t] = r*scale;
                outI[o + t] = q*scale;
            }
        }
    }

    /** Demodulates the sync symbols. Returns how many have their strongest tone in the right place. */
    private int syncSymbols(int start) {
        int good = 0;
        for (int a = 0; a < COSTAS_ARRAYS; a++) {
            for (int n = 0; n < COSTAS_LEN; n++) {
                int k = n + a*COSTAS_STEP, best = 0;
                demodulate(start, k);
                for (int t = 1; t < TONES; t++) if (power[k*TONES + t] > power[k*TONES + best]) best = t;
                if (best == COSTAS[n]) good++;
            }
        }
        return good;
    }

    private static float root(float x) { return (float)Math.sqrt(x); }

    /** The three bits of a tone number: the strongest pattern with the bit set, minus the strongest with it clear, from the
     * largest power m[at ...] for each value of the number. They go to bits[bit ...], as far as there are data bits. ratio: gets
     * the same relative to the larger one, or null. */
    private static void bitMetrics(float[] m, int at, float[] bits, int bit, float[] ratio) {
        float a01 = Math.max(m[at], m[at + 1]), a23 = Math.max(m[at + 2], m[at + 3]), a45 = Math.max(m[at + 4], m[at + 5]), a67 = Math.max(m[at + 6], m[at + 7]);
        float a02 = Math.max(m[at], m[at + 2]), a13 = Math.max(m[at + 1], m[at + 3]), a46 = Math.max(m[at + 4], m[at + 6]), a57 = Math.max(m[at + 5], m[at + 7]);
        bitMetric(root(Math.max(a45, a67)), root(Math.max(a01, a23)), bits, bit, ratio);
        bitMetric(root(Math.max(a23, a67)), root(Math.max(a01, a45)), bits, bit + 1, ratio);
        bitMetric(root(Math.max(a13, a57)), root(Math.max(a02, a46)), bits, bit + 2, ratio);
    }

    private static void bitMetric(float set, float clear, float[] bits, int bit, float[] ratio) {
        if (bit >= LDPC_N) return;
        bits[bit] = set - clear;
        if (ratio == null) return;
        float larger = Math.max(set, clear);
        ratio[bit] = larger > 0 ? (set - clear)/larger : 0;
    }

    /** Scales the soft bits to the same spread. */
    private static void normalize(float[] soft) {
        float[] sum = new float[LANES], squares = new float[LANES];
        for (int i = 0; i < LDPC_N; i++) {
            sum[i%LANES] += soft[i];
            squares[i%LANES] += soft[i]*soft[i];
        }
        float mean = fold(sum)/LDPC_N, square = fold(squares)/LDPC_N, variance = square - mean*mean;
        float spread = root(variance > 0 ? variance : square);
        for (int i = 0; i < LDPC_N; i++) soft[i] = LLR_SCALE*(soft[i]/spread);
    }

    private static float fold(float[] v) { return Sums.fold(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7]); }

    /** Power of all patterns of a group whose last symbol has the amplitude (r, i). Returns the largest; most gets that of
     * each pattern of the symbols before. */
    private static float strongest(float[] beforeR, float[] beforeI, int count, float r, float i, float[] most) {
        float largest = -1;
        for (int q = 0; q < count; q++) {
            float a = beforeR[q] + r, b = beforeI[q] + i, p = a*a + b*b;
            most[q] = Math.max(most[q], p);
            largest = Math.max(largest, p);
        }
        return largest;
    }

    private void dataSymbols(int start) {
        for (int k = 0; k < DATA_SYMBOLS/2; k++) {
            demodulate(start, COSTAS_LEN + k);
            demodulate(start, COSTAS_LEN + COSTAS_STEP + k);
        }
    }

    /** Soft bits from the data symbols: for groups of 1, 2 and 3 symbols, the largest power of the sum of tone amplitudes over
     * all tone patterns with a bit set, compared with the same for the bit clear. The largest powers are kept per tone of each
     * symbol, which serves all its bits. A group that runs past the data borrows the next (sync) symbol, as in WSJT-X. */
    private void softBits() {
        final int half = DATA_SYMBOLS/2;
        final float[] m = metrics;
        for (int h = 0; h < 2; h++) {
            int first = COSTAS_LEN + h*COSTAS_STEP, bit = h*half*SYMBOL_BITS;
            for (int k = 0; k < half; k++) {
                int a = (first + k)*TONES;
                for (int t = 0; t < TONES; t++) m[t] = ampR[a + t]*ampR[a + t] + ampI[a + t]*ampI[a + t];
                bitMetrics(m, 0, sets[0], bit + SYMBOL_BITS*k, sets[3]);
            }
            for (int k = 0; k < half; k += 2) {
                int a = (first + k)*TONES, b = a + TONES;
                Arrays.fill(m, 0, 2*TONES, -1);
                for (int i = 0; i < TONES; i++) {
                    for (int j = 0; j < TONES; j++) {
                        float r = ampR[a + i] + ampR[b + j], q = ampI[a + i] + ampI[b + j], p = r*r + q*q;
                        m[i] = Math.max(m[i], p);
                        m[TONES + j] = Math.max(m[TONES + j], p);
                    }
                }
                for (int n = 0; n < 2; n++) bitMetrics(m, n*TONES, sets[1], bit + SYMBOL_BITS*(k + n), null);
            }
            for (int k = 0; k < half; k += 3) {
                int a = (first + k)*TONES, b = a + TONES, c = b + TONES;
                for (int i = 0; i < TONES; i++) {
                    for (int j = 0; j < TONES; j++) {
                        pairR[i*TONES + j] = ampR[a + i] + ampR[b + j];
                        pairI[i*TONES + j] = ampI[a + i] + ampI[b + j];
                    }
                }
                Arrays.fill(pairMost, -1);
                if (Vectors.USED) Vectors.CODE.strongest(pairR, pairI, ampR, ampI, c, pairMost, m, 2*TONES);
                else for (int t = 0; t < TONES; t++) m[2*TONES + t] = strongest(pairR, pairI, GROUP, ampR[c + t], ampI[c + t], pairMost);
                Arrays.fill(m, 0, 2*TONES, -1);
                for (int i = 0; i < TONES; i++) {
                    for (int j = 0; j < TONES; j++) {
                        m[i] = Math.max(m[i], pairMost[i*TONES + j]);
                        m[TONES + j] = Math.max(m[TONES + j], pairMost[i*TONES + j]);
                    }
                }
                for (int n = 0; n < 3; n++) bitMetrics(m, n*TONES, sets[2], bit + SYMBOL_BITS*(k + n), null);
            }
        }
        for (float[] set : sets) normalize(set);
    }

    // ---- with the channel tracker ----------------------------------------------------------

    /** Is there a signal at all? If so, tracked gets the soft bits of the channel tracker. */
    private boolean trackSignal() {
        if (tracker == null) tracker = Tracker.make();
        if (tracker.quickTest(power) < TRACK_QUICK) return false;
        tracker.prepare(power, ampR, ampI, null);
        return tracker.trackFirst() >= TRACK_FIRST && tracker.track(null, null, tracked) >= TRACK_ALL;
    }

    /** Error correction of the soft bits of the tracker. If it fails, what it has learnt about the bits helps the tracker to
     * tell the tones apart, and it tries again, unless the soft bits are hopeless. failed: see LdpcDecoder.decode */
    private boolean decodeTracked(int tries, int failed) {
        Arrays.fill(learnt, 0);                               // belief propagation can end before it is written
        boolean found = ldpc.decode(tracked, NONE, tries, learnt, TRACK_LEAST_FIRST, failed);
        hope = ldpc.hope;
        if (!found && ldpc.promise < TRACK_LEAST_ROUNDS) return false;
        for (int round = 1; round <= TRACK_ROUNDS && !found; round++) {
            for (int i = 0; i < LDPC_N; i++) prior[i] = Math.max(Math.min(TRACK_FEEDBACK*(learnt[i] - tracked[i]), TRACK_FEEDBACK_MAX), -TRACK_FEEDBACK_MAX);
            tracker.track(null, prior, tracked);
            found = ldpc.decode(tracked, NONE, round == TRACK_ROUNDS ? tries : OSD_NONE, learnt, TRACK_LEAST_LAST, failed);
        }
        return found;
    }

    /** The soft bits of the tracker with some bits known. Known bits mean known tones, which help it like the sync symbols
     * do. */
    private float[] trackKnown(Apriori apriori) {
        for (int i = 0; i < LDPC_N; i++) prior[i] = apriori.known[i] == 0 ? 0 : apriori.bits[i] != 0 ? TRACK_KNOWN : -TRACK_KNOWN;
        tracker.prepare(power, ampR, ampI, null);
        tracker.track(null, prior, tracked);
        return tracked;
    }

    /** Is this message a much better explanation of the recording than a random one? The error correction finds some codeword
     * near any soft bits if it searches long enough. Among 2^77 messages one is by chance better than the average by a factor
     * of 2^77, so a real one has to be better than that; by less if some bits were known. slack: a real one between
     * strong neighbours can miss that by a little, and by a share of the evidence for a signal. */
    private boolean isBelievable(byte[] tones, byte[] known, float slack, float share) {
        int unknown = 0;
        for (int i = 0; i < MSG_BITS; i++) unknown += 1 - known[i];
        if (tracker == null) tracker = Tracker.make();
        tracker.prepare(power, ampR, ampI, tones);
        float message = tracker.track(tones, null, null), any = tracker.track(null, null, null);
        tracker.prepare(power, ampR, ampI, null);             // as it was
        return message - any - (float)LN2*unknown >= -slack - share*any;
    }

    /** The soft bits with the known ones made certain. */
    private void insertKnown(Apriori apriori, float[] received) {
        float most = 0;
        for (float v : received) most = Math.max(most, Math.abs(v));
        most *= AP_LLR_GAIN;
        for (int i = 0; i < LDPC_N; i++) certain[i] = apriori.known[i] == 0 ? received[i] : apriori.bits[i] != 0 ? most : -most;
    }

    /** Signal-to-noise ratio in dB. */
    private float snrOf(byte[] tones, float noise) {
        float signal = 0;
        for (int k = 0; k < SYMBOLS; k++) signal += power[k*TONES + tones[k]];
        return snrOfPower(signal, noise);
    }
    static float snrOfPower(float signal, float noise) {
        float ratio = signal/noise/SNR_NOISE_SCALE - 1;
        return DB_PER_BEL*(float)Math.log10(ratio > SNR_RATIO_MIN ? ratio : SNR_RATIO_FLOOR) - SNR_BANDWIDTH_DB;
    }
}
