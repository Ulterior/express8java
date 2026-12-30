// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;
import java.util.Map;

/** Is one of the messages that are expected from a station there? See Memory. An object is for one thread.
 *
 * <p>With a text all 79 tones are known, so the amplitudes of these tones can be added over several symbols: over 1, 2, 4 and 8, as
 * nobody knows how fast the channel changes. How much of that is chance is measured at the same place with random messages, which gives
 * the result in standard deviations. All 58 data symbols have to be clear enough, and the last 29 of them alone, too. Those are only
 * parity and checksum, so they are different for each text: a station that sends another text to the same partner, whose first half
 * is nearly the same, does not pass. */
final class ExpectedFinder {
    private static final int HALF = DATA_SYMBOLS/2;           // data symbols between two Costas arrays
    private static final byte[] CHANCE = new byte[MEMORY_CHANCE*SYMBOLS];                              // the tones of the random messages

    static {
        int v = MEMORY_SEED;
        for (int c = 0; c < MEMORY_CHANCE; c++) {
            byte[] bits = new byte[MSG_BITS];
            for (int i = 0; i < MSG_BITS; i++) {
                v = v*RANDOM_FACTOR + RANDOM_STEP;
                bits[i] = (byte)(v >>> 16 & 1);
            }
            System.arraycopy(LdpcCode.tones(bits), 0, CHANCE, c*SYMBOLS, SYMBOLS);
        }
    }

    private final CandidateDecoder demodulator;
    private final float[] ampR = new float[SYMBOLS*TONES], ampI = new float[SYMBOLS*TONES], level = new float[SYMBOLS*TONES];
    private final float[] r = new float[HALF], q = new float[HALF], one = new float[MEMORY_GROUPS], two = new float[MEMORY_GROUPS], sync = new float[MEMORY_GROUPS];
    // of each text and size of the groups: the best sum over the data symbols, over the second half of them, with the sync symbols, and its place
    private float[] all = {}, half = {}, total = {};
    private byte[] bestDf = {}, bestDt = {};

    ExpectedFinder(CandidateDecoder demodulator) { this.demodulator = demodulator; }

    /** Looks for the clearest of the texts. Returns null if there is none. */
    Memory.Find find(Band band, Memory.Place place, Map<Text, Boolean> expected) {
        Text[] texts = expected.keySet().toArray(Text[]::new);
        byte[] tones = new byte[texts.length*SYMBOLS];
        for (int i = 0; i < texts.length; i++) System.arraycopy(texts[i].tones, 0, tones, i*SYMBOLS, SYMBOLS);
        float freq = place.freq(), time = place.last().time();
        int start = (int)Math.floor(time*DOWN_RATE + 1.5f);
        demodulator.downsample(band, freq - MEMORY_DF*MEMORY_HZ);
        float noise = demodulator.noiseOfTone();

        compare(band, freq, start, noise, tones, MEMORY_CHANCE_COARSE, MEMORY_COARSE);
        double[] clear = aboveChance(all, texts.length, MEMORY_CHANCE_COARSE);
        if (!(clear[largest(clear)] > MEMORY_LEAST_COARSE)) return null;
        compare(band, freq, start, noise, tones, MEMORY_CHANCE, 1);
        clear = aboveChance(all, texts.length, MEMORY_CHANCE);
        int best = largest(clear);
        boolean report = expected.get(texts[best]);
        if (!(clear[best] > (report ? MEMORY_LEAST_REPORT : MEMORY_LEAST))) return null;
        if (!(aboveChance(half, texts.length, MEMORY_CHANCE)[best] > (report ? MEMORY_LEAST_REPORT_HALF : MEMORY_LEAST_HALF))) return null;
        int at = best*MEMORY_GROUPS + MEMORY_GROUPS/2;
        return describe(band, texts[best], freq + bestDf[at]*MEMORY_HZ, start + bestDt[at], noise, time + bestDt[at]/(float)DOWN_RATE, (float)clear[best]);
    }

    /** Finds the best place for each of the texts and of the first of the random messages, near freq and start. */
    private void compare(Band band, float freq, int start, float noise, byte[] tones, int chances, int step) {
        int texts = tones.length/SYMBOLS, count = texts + chances, size = count*MEMORY_GROUPS;
        if (size > total.length) {
            all = new float[size];
            half = new float[size];
            total = new float[size];
            bestDf = new byte[size];
            bestDt = new byte[size];
        }
        Arrays.fill(total, 0, size, -1);
        for (int df = -MEMORY_DF; df <= MEMORY_DF; df += step) {
            demodulator.downsample(band, freq + df*MEMORY_HZ);
            for (int dt = -MEMORY_DT; dt <= MEMORY_DT; dt += step) {
                demodulator.toneAmplitudes(start + dt, noise, ampR, ampI, level);
                Arrays.fill(sync, 0);
                for (int a = 0; a < COSTAS_ARRAYS; a++) add(CHANCE, 0, a*COSTAS_STEP, COSTAS_LEN, sync);
                for (int i = 0; i < count; i++) {
                    byte[] list = i < texts ? tones : CHANCE;
                    int from = (i < texts ? i : i - texts)*SYMBOLS;
                    Arrays.fill(one, 0);
                    Arrays.fill(two, 0);
                    add(list, from, COSTAS_LEN, HALF, one);
                    add(list, from, COSTAS_STEP + COSTAS_LEN, HALF, two);
                    for (int g = 0, o = i*MEMORY_GROUPS; g < MEMORY_GROUPS; g++, o++) {
                        float data = one[g] + two[g];
                        if (data + sync[g] <= total[o]) continue;
                        total[o] = data + sync[g];
                        all[o] = data;
                        half[o] = two[g];
                        bestDf[o] = (byte)df;
                        bestDt[o] = (byte)dt;
                    }
                }
            }
        }
    }

    /** Adds the power of the sums over groups of 1, 2, 4 and 8 of n symbols from first on, if the tones of the message at list[from ...] are sent. */
    private void add(byte[] list, int from, int first, int n, float[] sums) {
        for (int k = 0; k < n; k++) {
            int i = (first + k)*TONES + list[from + first + k];
            r[k] = ampR[i];
            q[k] = ampI[i];
        }
        int groups = n, last = 1;                             // the last group has the symbols that are left
        for (int g = 0, size = 1; g < MEMORY_GROUPS; g++, size *= 2) {
            float sum = 0, share = 1f/size;
            int end = groups - 1;
            for (int k = 0; k < end; k++) sum += Math.min((r[k]*r[k] + q[k]*q[k])*share, MEMORY_CAP);
            sums[g] += sum + Math.min((r[end]*r[end] + q[end]*q[end])/last, MEMORY_CAP);
            int next = groups + 1 >> 1, pairs = groups >> 1;
            for (int k = 0; k < pairs; k++) {
                r[k] = r[2*k] + r[2*k + 1];
                q[k] = q[2*k] + q[2*k + 1];
            }
            if (pairs < next) {
                r[pairs] = r[2*pairs];
                q[pairs] = q[2*pairs];
            }
            groups = next;
            last = n - (groups - 1)*2*size;
        }
    }

    /** How far each text is above the random messages, in standard deviations of those: for each size of the groups, then for the sum over them. */
    private static double[] aboveChance(float[] values, int texts, int chances) {
        int count = texts + chances;
        double[] sums = new double[count];
        for (int g = 0; g < MEMORY_GROUPS; g++) {
            double sum = 0, squares = 0;
            for (int i = texts; i < count; i++) {
                double v = values[i*MEMORY_GROUPS + g];
                sum += v;
                squares += v*v;
            }
            double mean = sum/chances, spread = Math.sqrt(Math.max(squares/chances - mean*mean, 0)) + MEMORY_SPREAD_MIN;
            for (int i = 0; i < count; i++) sums[i] += (values[i*MEMORY_GROUPS + g] - mean)/spread;
        }
        double squares = 0;
        for (int i = texts; i < count; i++) squares += sums[i]*sums[i];
        double[] clear = new double[texts];
        if (squares > 0) for (int i = 0; i < texts; i++) clear[i] = sums[i]/Math.sqrt(squares/chances);
        return clear;
    }

    private static int largest(double[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) if (values[i] > values[best]) best = i;
        return best;
    }

    /** Its power, and the share of its data symbols whose strongest tone is the right one. */
    private Memory.Find describe(Band band, Text text, float freq, int start, float noise, float time, float clear) {
        float power = 0;
        int right = 0;
        demodulator.downsample(band, freq);
        demodulator.toneAmplitudes(start, noise, ampR, ampI, level);
        for (int k = 0; k < SYMBOLS; k++) {
            int o = k*TONES, best = o, tone = o + text.tones[k];
            for (int t = o + 1; t < o + TONES; t++) if (strength(t) > strength(best)) best = t;
            if (k%COSTAS_STEP >= COSTAS_LEN && best == tone) right++;
            power += strength(tone)*level[tone];
        }
        return new Memory.Find(text, freq, time, clear, right/(float)DATA_SYMBOLS, power);
    }

    private float strength(int i) { return ampR[i]*ampR[i] + ampI[i]*ampI[i]; }
}
