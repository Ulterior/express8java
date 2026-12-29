// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Finds places in time and frequency that correlate with the Costas arrays, in 372 spectra at steps of 1/4 symbol, and the
 * noise baseline, from 92 other spectra. */
final class Search {
    private static final int STEPS = SYMBOL_STEPS*COSTAS_STEP, TOP_TONE = 2*(COSTAS_LEN - 1);
    private static final int SPEC_TASKS = (SYNC_SPECTRA + SPEC_TASK - 1)/SPEC_TASK, BASE_TASKS = (BASE_SPECTRA + BASE_TASK - 1)/BASE_TASK;

    /** Working memory of one thread. */
    private static final class Scratch {
        final float[] x = new float[SPEC_FFT + 2], power = new float[SPEC_BINS];
        // for each bin of a task: the 7 sync tones of each array, all tones of the same symbols, and the match
        final float[][] sync = new float[COSTAS_ARRAYS][MATCH_TASK], all = new float[COSTAS_ARRAYS][MATCH_TASK];
        final float[] match = new float[MATCH_TASK];
        final Fft fft = Fft.of(SPEC_FFT/2);
        final int[] tones = new int[SYNC_LAGS*COSTAS_ARRAYS*COSTAS_LEN], symbols = new int[SYNC_LAGS*COSTAS_ARRAYS*COSTAS_LEN];     // places of their rows, for each lag
    }

    private final Workers workers;
    private final Scratch[] scratch;
    // Spectra, one row after the other, and the sums of the 7 tones from each bin on. The row after the last stays 0, for
    // symbols that are not in the recording.
    private final float[] spectra = new float[(SYNC_SPECTRA + 1)*SPEC_BINS + LANES], toneSums = new float[(SYNC_SPECTRA + 1)*SPEC_BINS + LANES];
    private final float[][] sums = new float[BASE_TASKS][SPEC_BINS];
    // of each bin: the best match and its lag, within 10 steps of the nominal start and anywhere
    private final float[] near = new float[SPEC_BINS + 1 + LANES], far = new float[SPEC_BINS + 1 + LANES];
    private final int[] nearLag = new int[SPEC_BINS + 1 + LANES], farLag = new int[SPEC_BINS + 1 + LANES];
    private int low, high;                                    // bins searched

    /** The noise level in dB of each bin, from the last call of run. Bin k is at k - 1. */
    final float[] noise = new float[SPEC_BINS];
    /** The same by another way, see Baseline.fit. */
    final float[] noiseInParts = new float[SPEC_BINS];

    Search(Workers workers) {
        this.workers = workers;
        scratch = new Scratch[workers.count];
        Arrays.setAll(scratch, w -> new Scratch());
    }

    /** The match with the sync tones, relative to the noise, from the last call of run. */
    SyncCurve curve(float threshold) { return new SyncCurve(Arrays.copyOfRange(near, low, high + 1), low, threshold); }

    /** Lists the candidates between two frequencies in Hz, the strongest first, or null if the band is too narrow. Also
     * updates the spectrum of the band.
     *
     * @param audio the recording starts at audio[at], with zeros after it up to 16 s
     * @param band gets the spectrum of the audio
     * @param threshold least strength of a candidate
     * @param qsoFreq candidates within 10 Hz of it come first */
    List<Candidate> run(float[] audio, int at, Band band, int lowHz, int highHz, float threshold, int qsoFreq) {
        low = Math.max((int)Math.floor(lowHz/SPEC_DF + 0.5f), 1);
        high = (int)Math.floor(highHz/SPEC_DF + 0.5f);
        int count = high - low + 1;
        if ((int)Math.floor(SYNC_PERCENTILE*count + 0.5f) < 1) return null;
        band.setRange(lowHz, highHz);
        workers.run(1 + SPEC_TASKS + BASE_TASKS, (t, worker) -> {
            if (t == 0) band.update(audio, at);
            else if (t <= SPEC_TASKS) syncSpectra(audio, at, t - 1, scratch[worker]);
            else baseSpectra(audio, at, t - 1 - SPEC_TASKS, scratch[worker]);
        });
        workers.run((count + MATCH_TASK - 1)/MATCH_TASK, (t, worker) -> match(low + t*MATCH_TASK, scratch[worker]));

        for (int t = 1; t < BASE_TASKS; t++) for (int i = 0; i < SPEC_BINS; i++) sums[0][i] += sums[t][i];
        Arrays.fill(noise, 0);
        Arrays.fill(noiseInParts, 0);
        Baseline.fit(sums[0], noise, noiseInParts, low - 1, count);
        return candidates(threshold, qsoFreq);
    }

    /** Spectra of half-overlapped symbols, filled up with zeros. */
    private void syncSpectra(float[] audio, int at, int task, Scratch my) {
        for (int j = task*SPEC_TASK; j < Math.min((task + 1)*SPEC_TASK, SYNC_SPECTRA); j++) {
            int row = j*SPEC_BINS;
            System.arraycopy(audio, at + j*SPEC_STEP, my.x, 0, SYMBOL_SAMPLES);
            Arrays.fill(my.x, SYMBOL_SAMPLES, SPEC_FFT, 0);
            Fft.powerSpectrum(my.fft, my.x, spectra, row, high + TOP_TONE, SPEC_SCALE);
            float[] s = spectra;
            if (Vectors.USED) Vectors.CODE.toneSums(s, toneSums, row + low - 1, row + high);
            else for (int i = row + low - 1; i < row + high; i++) toneSums[i] = s[i] + s[i + 2] + s[i + 4] + s[i + 6] + s[i + 8] + s[i + 10] + s[i + 12];
        }
    }

    private void baseSpectra(float[] audio, int at, int task, Scratch my) {
        float[] sum = sums[task], window = Tables.BASE_WINDOW;
        Arrays.fill(sum, 0);
        for (int j = task*BASE_TASK; j < Math.min((task + 1)*BASE_TASK, BASE_SPECTRA); j++) {
            int from = at + j*(SPEC_FFT/2);
            for (int i = 0; i < SPEC_FFT; i++) my.x[i] = audio[from + i]*window[i];
            Fft.powerSpectrum(my.fft, my.x, my.power, 0, SPEC_BINS, 1);
            for (int i = 0; i < SPEC_BINS; i++) sum[i] += my.power[i];
        }
    }

    /** The sum of 7 parts of s. */
    private static void add7(float[] s, int[] at, int first, float[] sum, int count) {
        int a = at[first], b = at[first + 1], c = at[first + 2], d = at[first + 3], e = at[first + 4], f = at[first + 5], g = at[first + 6];
        for (int i = 0; i < count; i++) sum[i] = s[a + i] + s[b + i] + s[c + i] + s[d + i] + s[e + i] + s[f + i] + s[g + i];
    }

    /** The match, from the sync tones and all tones: the sync tones are compared with the mean of the other 6 of the 7 tones
     * of their symbols, for all arrays and for the last two, in case that the audio starts late. */
    private static void compare(float[][] sync, float[][] all, float[] match, int count) {
        final float others = COSTAS_LEN - 1;
        float[] ta = sync[0], tb = sync[1], tc = sync[2], sa = all[0], sb = all[1], sc = all[2];
        for (int i = 0; i < count; i++) {
            float x = ta[i] + tb[i] + tc[i], y = tb[i] + tc[i];
            match[i] = Math.max(x/((sa[i] + sb[i] + sc[i] - x)/others), y/((sb[i] + sc[i] - y)/others));
        }
    }

    /** The best match of up to 256 bins from first on. */
    private void match(int first, Scratch my) {
        int count = Math.min(high + 1 - first, MATCH_TASK), arrays = COSTAS_ARRAYS*COSTAS_LEN;
        int[] tones = my.tones, symbols = my.symbols;
        for (int lag = -SYNC_LAG_MAX, i = 0; lag <= SYNC_LAG_MAX; lag++) {
            for (int a = 0; a < COSTAS_ARRAYS; a++) {
                for (int n = 0; n < COSTAS_LEN; n++, i++) {
                    int row = lag + SYNC_LAG_START + SYMBOL_STEPS*n - 1 + a*STEPS;
                    symbols[i] = (row < 0 || row >= SYNC_SPECTRA ? SYNC_SPECTRA : row)*SPEC_BINS + first - 1;
                    tones[i] = symbols[i] + 2*COSTAS[n];
                }
            }
        }
        if (Vectors.USED) {
            Vectors.CODE.match(spectra, tones, toneSums, symbols, near, nearLag, far, farLag, first, count);
            return;
        }
        float[] match = my.match;
        for (int lag = -SYNC_LAG_MAX, places = 0; lag <= SYNC_LAG_MAX; lag++, places += arrays) {
            for (int a = 0; a < COSTAS_ARRAYS; a++) {
                add7(spectra, tones, places + a*COSTAS_LEN, my.sync[a], count);
                add7(toneSums, symbols, places + a*COSTAS_LEN, my.all[a], count);
            }
            compare(my.sync, my.all, match, count);
            if (lag == -SYNC_LAG_MAX) begin(match, far, farLag, first, count, lag);
            else improve(match, far, farLag, first, count, lag);
            if (lag == -SYNC_LAG_NEAR) begin(match, near, nearLag, first, count, lag);
            else if (Math.abs(lag) <= SYNC_LAG_NEAR) improve(match, near, nearLag, first, count, lag);
        }
    }

    private static void begin(float[] match, float[] best, int[] bestLag, int first, int count, int lag) {
        System.arraycopy(match, 0, best, first, count);
        Arrays.fill(bestLag, first, first + count, lag);
    }

    private static void improve(float[] match, float[] best, int[] bestLag, int first, int count, int lag) {
        for (int i = 0; i < count; i++) {
            if (match[i] > best[first + i]) {
                best[first + i] = match[i];
                bestLag[first + i] = lag;
            }
        }
    }

    private List<Candidate> candidates(float threshold, int qsoFreq) {
        int count = high - low + 1, rank = (int)Math.floor(SYNC_PERCENTILE*count + 0.5f) - 1;
        int[] order = new int[count];
        Ranking.sort(far, low, count, order);
        float farNoise = far[low + order[rank]];
        Ranking.sort(near, low, count, order);
        float nearNoise = near[low + order[rank]];
        for (int i = low; i <= high; i++) {
            near[i] /= nearNoise;
            far[i] /= farNoise;
        }

        // strongest bins first: the best lag near the nominal time, and the best anywhere if that is another one. All bins
        // count: a strong signal that starts at another time can have one of the lowest values near the nominal one.
        List<Candidate> found = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            int bin = low + order[i];
            add(found, bin, nearLag[bin], near[bin], threshold);
            if (farLag[bin] != nearLag[bin]) add(found, bin, farLag[bin], far[bin], threshold);
        }

        // of two closer than 4 Hz and 40 ms keep the stronger
        int size = found.size();
        float[] sync = new float[size];
        for (int i = 0; i < size; i++) sync[i] = found.get(i).sync();
        for (int i = 1; i < size; i++) {
            Candidate a = found.get(i);
            for (int j = 0; j < i; j++) {
                Candidate b = found.get(j);
                if (!(Math.abs(a.freq() - b.freq()) < DUP_FREQ && Math.abs(a.time() - b.time()) < DUP_TIME)) continue;
                if (sync[i] >= sync[j]) sync[j] = 0;
                if (sync[i] < sync[j]) sync[i] = 0;
            }
        }
        int[] ranks = new int[size];
        Ranking.sort(sync, 0, size, ranks);
        List<Candidate> list = new ArrayList<>();
        for (int i = 0; i < size; i++) {                      // near the QSO frequency
            if (!(Math.abs(found.get(i).freq() - qsoFreq) <= QSO_NEAR && sync[i] >= threshold)) continue;
            list.add(found.get(i));
            sync[i] = 0;
        }
        for (int i = size - 1; i >= 0 && list.size() < MAX_CANDIDATES; i--) if (sync[ranks[i]] >= threshold) list.add(found.get(ranks[i]));
        return list;
    }

    private static void add(List<Candidate> list, int bin, int lag, float sync, float threshold) {
        if (sync >= threshold) list.add(new Candidate(bin*SPEC_DF, (lag - 0.5f)*(SPEC_STEP/(float)SAMPLE_RATE), sync));
    }
}
