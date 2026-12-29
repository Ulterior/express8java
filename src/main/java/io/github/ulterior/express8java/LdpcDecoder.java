// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** Finds the codeword for a set of soft bits: belief propagation first, then ordered-statistics decoding. An object is for one
 * thread. */
final class LdpcDecoder {
    /** The codeword found, one byte per bit. */
    final byte[] word = new byte[LDPC_N];
    /** Number of bits corrected, and their weight. */
    int errors;
    float distance;

    /** Returns whether a codeword was found.
     *
     * @param soft soft bits, positive for 1
     * @param known 1 for each bit that is certain, else 0
     * @param tries what the ordered-statistics decoding tries: OSD_NONE, OSD_ON_BITS, or this many sums of belief propagation */
    boolean decode(float[] soft, byte[] known, int tries) { return decode(soft, known, tries, null, Float.NEGATIVE_INFINITY, 0); }

    /** What the last soft bits promised if no codeword was found and there was a limit, else infinite. */
    float promise;
    /** The same, but also if a codeword was found and is no message. */
    float hope;

    /** The information in a soft bit, in bits, by its size: 1 if it is certain, 0 if it may be anything. */
    private static final float[] INFORMATION = new float[INFORMATION_SIZE + 1];
    static {
        for (int i = 0; i <= INFORMATION_SIZE; i++) {
            double wrong = 1/(1 + Math.exp(i/(double)INFORMATION_STEPS));
            INFORMATION[i] = (float)(1 + (wrong*Math.log(wrong) + (1 - wrong)*Math.log(1 - wrong))/LN2);
        }
    }

    private static float information(float[] soft) {
        float sum = 0;
        for (int i = 0; i < LDPC_N; i++) {
            float at = Math.abs(soft[i])*INFORMATION_STEPS;
            if (at >= INFORMATION_SIZE) {
                sum += 1;
                continue;
            }
            int k = (int)at;
            sum += INFORMATION[k] + (at - k)*(INFORMATION[k + 1] - INFORMATION[k]);
        }
        return sum;
    }

    /** The same for the soft bits of the channel tracker. The ordered-statistics decoding takes most of the time, and is left out if
     * they promise too little. All but the first of its attempts need still more.
     *
     * @param learnt gets the soft bits of round BP_LEARNT, or null
     * @param least what they have to promise
     * @param failed leave out this many attempts, which have failed on the same soft bits before */
    boolean decode(float[] soft, byte[] known, int tries, float[] learnt, float least, int failed) {
        errors = 0;
        distance = 0;
        promise = Float.POSITIVE_INFINITY;
        hope = TRACK_LEAST_ROUNDS;
        if (beliefPropagation(soft, known, tries, learnt)) {
            for (int i = 0; i < LDPC_N; i++) if (word[i] != 0 ? soft[i] < 0 : soft[i] > 0) errors++;
        } else {
            float value = Float.POSITIVE_INFINITY;
            if (tries != OSD_NONE && least > Float.NEGATIVE_INFINITY) hope = value = information(soft) - fewest;
            if (value < least) {
                promise = value;
                return false;
            }
            if (tries == OSD_ON_BITS) errors = orderedStatistics(soft, known);
            int attempts = value < OSD_LEAST_MORE ? Math.min(tries, 1) : tries;
            for (int t = failed; t < attempts && errors <= 0; t++) errors = orderedStatistics(kept[t], known);
            if (errors <= 0) {
                promise = value;
                return false;
            }
        }
        int ones = 0;
        for (int i = 0; i < LDPC_N; i++) {
            ones += word[i];
            if ((soft[i] >= 0 ? 1 : 0) != word[i]) distance += Math.abs(soft[i]);
        }
        return errors <= MAX_HARD_ERRORS && ones > 0;
    }

    // ---- belief propagation ----------------------------------------------------------------

    // Soft bits after this round, with one more that is always 0, and their sums over the rounds. The messages between bits
    // and checks are numbered like Tables.CHECK_BIT.
    private final float[] z = new float[BIT_PAD], sum = new float[LDPC_N], toBit = new float[EDGES + 1], toCheck = new float[EDGES];
    private final float[] right = new float[EDGES], left = new float[CHECK_PAD], padded = new float[BIT_PAD], x = new float[EDGES];
    /** The fewest checks that failed in a round. */
    private int fewest;
    /** The sums after the first rounds. */
    private final float[][] kept = new float[OSD_MAX_TRIES][LDPC_N];

    /** v = tanh((from - v)/2), a rational fit with an error below 1e-6 */
    private static void tanh(float[] v, float[] from) {
        final float limit = TANH_LIMIT;
        for (int e = 0; e < EDGES; e++) {
            float x = Math.max(Math.min((v[e] - from[e])*-0.5f, limit), -limit), y = x*x;
            float p = ((((((TANH_P13*y + TANH_P11)*y + TANH_P9)*y + TANH_P7)*y + TANH_P5)*y + TANH_P3)*y + TANH_P1)*x;
            v[e] = p/(((TANH_Q6*y + TANH_Q4)*y + TANH_Q2)*y + TANH_Q0);
        }
    }

    // 2 atanh(z), made of straight lines as in WSJT-X: (factor z - offset)/slope for each piece
    private static final float[] FACTOR = {1, 1, 1, 1, 0}, OFFSET = {0, ATANH_OFFSET_2, ATANH_OFFSET_3, ATANH_OFFSET_4, -ATANH_MAX};
    private static final float[] SLOPE = {ATANH_SLOPE_1, ATANH_SLOPE_2, ATANH_SLOPE_3, ATANH_SLOPE_4, 1};

    /** 1 if z is above the limit, else 0, without a branch */
    private static int above(float z, float limit) { return Float.floatToRawIntBits(limit - z) >>> Integer.SIZE - 1; }

    private static float twiceAtanh(float x) {
        float z = Math.abs(x);
        int piece = above(z, ATANH_LIMIT_1) + above(z, ATANH_LIMIT_2) + above(z, ATANH_LIMIT_3) + above(z, ATANH_LIMIT_4);
        float y = (FACTOR[piece]*z - OFFSET[piece])/SLOPE[piece];
        return Math.copySign(y + y, x);
    }

    /** product[at + i] = a[at + CHECK_PAD + i] b[at + CHECK_PAD + i] */
    private static void multiplyNext(float[] a, float[] b, float[] product, int at) {
        for (int i = at; i < at + CHECK_PAD; i++) product[i] = a[i + CHECK_PAD]*b[i + CHECK_PAD];
    }

    /** toCheck = the soft bits of each check. Returns how many checks fail. */
    private static int failedChecks(float[] z, float[] toCheck) {
        final int[] checkBit = Tables.CHECK_BIT;
        for (int e = 0; e < EDGES; e++) toCheck[e] = z[checkBit[e]];
        int failed = 0;
        for (int m = 0; m < LDPC_M; m++) {
            int parity = 0;                                   // the sign bit: is an odd number of bits above 0?
            for (int e = m; e < EDGES; e += CHECK_PAD) parity ^= Float.floatToRawIntBits(0 - toCheck[e]);
            failed += parity >>> Integer.SIZE - 1;
        }
        return failed;
    }

    /** Returns whether a valid codeword was found. Keeps the sums of the soft bits of the first rounds. */
    private boolean beliefPropagation(float[] soft, byte[] known, int keep, float[] learnt) {
        final int[] edge = Tables.BIT_EDGE;
        boolean anyKnown = false;
        for (byte k : known) anyKnown |= k != 0;
        Arrays.fill(sum, 0);
        Arrays.fill(toBit, 0);
        System.arraycopy(soft, 0, padded, 0, LDPC_N);
        int stalled = 0, before = 0;
        fewest = LDPC_M;
        for (int round = 0; ; round++) {
            if (Vectors.USED) Vectors.CODE.sumBits(padded, toBit, z);
            else for (int i = 0; i < LDPC_N; i++) z[i] = soft[i] + toBit[edge[i]] + toBit[edge[BIT_PAD + i]] + toBit[edge[2*BIT_PAD + i]];
            if (anyKnown) for (int i = 0; i < LDPC_N; i++) if (known[i] != 0) z[i] = soft[i];
            for (int i = 0; i < LDPC_N; i++) sum[i] += z[i];
            if (round > 0 && round <= keep) System.arraycopy(sum, 0, kept[round - 1], 0, LDPC_N);
            if (learnt != null && round == BP_LEARNT) System.arraycopy(z, 0, learnt, 0, LDPC_N);

            int unsatisfied = Vectors.USED ? Vectors.CODE.failedChecks(z, toCheck) : failedChecks(z, toCheck);
            fewest = Math.min(fewest, unsatisfied);
            if (unsatisfied == 0) {
                for (int i = 0; i < LDPC_N; i++) word[i] = z[i] > 0 ? (byte)1 : (byte)0;
                if (LdpcCode.isValid(word)) return true;
            }
            if (round > 0) {
                stalled = unsatisfied < before ? 0 : stalled + 1;
                if (stalled >= BP_STALL && round >= BP_MIN_ITER && unsatisfied > BP_MIN_CHECKS) return false;
            }
            before = unsatisfied;
            if (round == BP_MAX_ITER) return false;

            if (Vectors.USED) {
                Vectors.CODE.messages(toCheck, toBit, x, right);
                continue;
            }
            tanh(toCheck, toBit);
            for (int e : Tables.CHECK_MISSING) toCheck[e] = 1;
            Arrays.fill(right, EDGES - CHECK_PAD, EDGES, 1);
            for (int at = EDGES - 2*CHECK_PAD; at >= 0; at -= CHECK_PAD) multiplyNext(right, toCheck, right, at);
            Arrays.fill(left, 1);
            for (int at = 0; at < EDGES; at += CHECK_PAD) {   // the product over the other bits of the check
                for (int m = 0; m < CHECK_PAD; m++) {
                    toBit[at + m] = twiceAtanh(-(left[m]*right[at + m]));
                    left[m] *= toCheck[at + m];
                }
            }
        }
    }

    // ---- ordered-statistics decoding, order 3 ----------------------------------------------
    //
    // Re-encodes from the 91 most reliable independent bits and tries every pattern of 1 or 2 flipped bits that leaves few
    // errors in the next 40 bits, and every pattern of 3 whose first 14 parity errors number at most 1. Those triples are
    // found by hashing the 14-bit parity patterns of all pairs. The pairs are added as the outer bit advances, so each triple
    // turns up once. The result is the codeword with the smallest weighted distance.

    private static final int PARTS = (LDPC_K + Integer.SIZE - 1)/Integer.SIZE;
    private static final int PAIRS = LDPC_K*(LDPC_K - 1)/2, HASH = (1 << OSD_HASH_BITS) - 1;
    private static final long TEST = (1L << OSD_TEST_BITS) - 1, PARITY_OF_1 = -1L << LDPC_K - Long.SIZE;

    private final float[] size = new float[LDPC_N], w = new float[LDPC_N];    // reliability of the bits, and in order
    private final int[] ranks = new int[LDPC_N], order = new int[LDPC_N];
    // the generator matrix by rows: g[c][r] is word c of row r
    private final long[] g0 = new long[LDPC_K], g1 = new long[LDPC_K], g2 = new long[LDPC_K];
    private final long[][] g = {g0, g1, g2};
    private final long[] lowBits = new long[Long.SIZE], highBits = new long[Long.SIZE];
    private final long[] hard = new long[CODE_WORDS], best = new long[CODE_WORDS], test = new long[LDPC_K];
    private final float[] weight = new float[PARITY_BYTES*BYTE_VALUES];
    private final char[] head = new char[HASH + 1], next = new char[PAIRS + 1];
    private final byte[] pairB = new byte[PAIRS + 1], pairC = new byte[PAIRS + 1];
    private final int[] free = new int[LDPC_K], hash = new int[LDPC_K], hits = new int[OSD_HASH_BITS + 1];

    /** start plus the sum of the weights of the set bits of e, in ascending order. Gives up once it reaches the limit: the
     * terms are not negative, so it could only end higher. */
    private float weightOf(long e0, long e1, long e2, float start, float limit) {
        float s = 0;
        for (; e0 != 0; e0 &= e0 - 1) if (start + (s += w[Long.numberOfTrailingZeros(e0)]) >= limit) return limit;
        for (; e1 != 0; e1 &= e1 - 1) if (start + (s += w[Long.SIZE + Long.numberOfTrailingZeros(e1)]) >= limit) return limit;
        for (; e2 != 0; e2 &= e2 - 1) if (start + (s += w[2*Long.SIZE + Long.numberOfTrailingZeros(e2)]) >= limit) return limit;
        return start + s;
    }

    /** Swaps bit j of a[i] with bit i of a[j]. */
    private static void transpose(long[] a) {
        long m = LOW_HALF;
        for (int j = Long.SIZE/2; j != 0; j >>= 1, m ^= m << j) {
            for (int k = 0; k < Long.SIZE; k = k + j + 1 & ~j) {
                long t = (a[k] >>> j ^ a[k + j]) & m;
                a[k] ^= t << j;
                a[k + j] ^= t;
            }
        }
    }

    /** The matrix by columns: bits 32 k ... of column c are part[k*BIT_PAD + c]. */
    private final int[] part = new int[PARTS*BIT_PAD], has = new int[BIT_PAD], mask = new int[PARTS];

    /** Fills g with the generator matrix, its columns in the given order, and reduces it to systematic form. The pivot of a
     * row is searched up to 20 columns past the information bits. Returns whether every row has one.
     *
     * <p>Until the end the matrix is kept by columns. To add the pivot row to the others then means to add one mask to all columns that
     * have its bit. */
    private boolean reduce() {
        for (int c = 0; c < LDPC_N; c++) {
            long low = LdpcCode.LOW[order[c]];
            part[c] = (int)low;
            part[BIT_PAD + c] = (int)(low >>> Integer.SIZE);
            part[2*BIT_PAD + c] = (int)LdpcCode.HIGH[order[c]];
        }
        boolean regular = true;
        for (int id = 0; id < LDPC_K; id++) {
            int shift = id%Integer.SIZE, own = id/Integer.SIZE*BIT_PAD, pivot = id;
            while (pivot < LDPC_K + OSD_PIVOT_EXTRA && (part[own + pivot] >>> shift & 1) == 0) pivot++;
            if (pivot == LDPC_K + OSD_PIVOT_EXTRA) {
                regular = false;
                continue;
            }
            for (int k = 0; k < PARTS; k++) {
                int at = k*BIT_PAD, t = part[at + id];
                part[at + id] = part[at + pivot];
                part[at + pivot] = t;
                mask[k] = part[at + id];
            }
            int t = order[id]; order[id] = order[pivot]; order[pivot] = t;
            mask[id/Integer.SIZE] ^= 1 << shift;
            if ((mask[0] | mask[1] | mask[2]) == 0) continue; // an information bit: nothing to add
            int first = regular ? id/LANES*LANES : 0;         // the columns before have a single 1
            if (Vectors.USED) Vectors.CODE.addPivot(part, own, shift, mask[0], mask[1], mask[2], first);
            else {
                System.arraycopy(part, own, has, 0, BIT_PAD);
                for (int k = 0; k < PARTS; k++) if (mask[k] != 0) addPivot(part, k*BIT_PAD, has, shift, mask[k], first);
            }
        }
        for (int c = 0; c < CODE_WORDS; c++) {                // and now by rows
            for (int b = 0; b < Long.SIZE; b++) {
                int at = c*Long.SIZE + b;
                lowBits[b] = at < LDPC_N ? Integer.toUnsignedLong(part[at]) | (long)part[BIT_PAD + at] << Integer.SIZE : 0;
                highBits[b] = at < LDPC_N ? Integer.toUnsignedLong(part[2*BIT_PAD + at]) : 0;
            }
            transpose(lowBits);
            transpose(highBits);
            System.arraycopy(lowBits, 0, g[c], 0, Long.SIZE);
            System.arraycopy(highBits, 0, g[c], Long.SIZE, LDPC_K - Long.SIZE);
        }
        return regular;
    }

    private static void addPivot(int[] part, int at, int[] has, int shift, int mask, int first) {
        for (int c = first; c < BIT_PAD; c++) part[at + c] ^= -(has[c] >>> shift & 1) & mask;
    }

    /** The first 64 parity bits of a codeword, the first one lowest. */
    private static long parity(long e1, long e2) { return e1 >>> LDPC_K - Long.SIZE | e2 << 2*Long.SIZE - LDPC_K; }

    private void keep(long e0, long e1, long e2) {
        best[0] = e0;
        best[1] = e1;
        best[2] = e2;
    }

    /** Returns the number of errors, or minus that if the CRC is wrong, or -1. */
    private int orderedStatistics(float[] soft, byte[] known) {
        for (int i = 0; i < LDPC_N; i++) {
            size[i] = Math.abs(soft[i]);
            if (!(size[i] <= LLR_LIMIT)) return -1;
        }
        Ranking.sort(size, 0, LDPC_N, ranks);
        for (int i = 0; i < LDPC_N; i++) order[i] = ranks[LDPC_N - 1 - i];    // the most reliable first
        boolean regular = reduce();
        Arrays.fill(hard, 0);
        int count = 0;                                        // of the bits that may be flipped
        for (int i = 0; i < LDPC_N; i++) {
            w[i] = size[order[i]];
            if (soft[order[i]] >= 0) hard[i >> CODE_WORD_SHIFT] |= 1L << (i & CODE_WORD_MASK);
            if (i < LDPC_K && known[order[i]] == 0) free[count++] = i;
        }

        // order 0: e = difference between the word as encoded again and the hard decisions
        long e0 = hard[0], e1 = hard[1], e2 = hard[2];
        for (int r = 0; r < LDPC_K; r++) {
            if ((hard[r >> CODE_WORD_SHIFT] >>> (r & CODE_WORD_MASK) & 1) == 0) continue;
            e0 ^= g0[r];
            e1 ^= g1[r];
            e2 ^= g2[r];
        }
        keep(e0, e1, e2);
        float least = weightOf(e0, e1, e2, 0, Float.POSITIVE_INFINITY);
        for (int i = 0; i < count; i++) {
            test[i] = parity(g1[free[i]], g2[free[i]]) & TEST;
            hash[i] = (int)test[i] & HASH;
        }
        for (int i = count - 1; i >= 0; i--) least = tryPairs(i, e0, e1, e2, least, regular);

        // Three flipped bits a > b > c. weight[t << 8 ...]: of any 8 parity bits, to reject a triple with 11 look-ups. The exact
        // sum is only formed for those that come within its rounding of the best.
        for (int t = 0; t < PARITY_BYTES; t++) {
            int row = t*BYTE_VALUES;
            for (int b = 0; b < Byte.SIZE; b++) {
                int bit = LDPC_K + Byte.SIZE*t + b;
                float v = bit < LDPC_N ? w[bit] : 0;
                for (int k = 0; k < 1 << b; k++) weight[row + (1 << b) + k] = weight[row + k] + v;
            }
        }
        Arrays.fill(head, (char)0);
        int pairs = 0;
        for (int ia = 2; ia < count; ia++) {
            int before = hash[ia - 1];
            for (int ic = ia - 2; ic >= 0; ic--) {            // add the pairs whose larger bit is the previous one
                int p = before ^ hash[ic];
                pairs++;
                pairB[pairs] = (byte)free[ia - 1];
                pairC[pairs] = (byte)free[ic];
                next[pairs] = head[p];
                head[p] = (char)pairs;
            }
            least = tryTriples(free[ia], e0, e1, e2, least, regular);
        }

        int count1 = 0;
        for (long b : best) count1 += Long.bitCount(b);
        for (int i = 0; i < LDPC_N; i++) word[order[i]] = (byte)((best[i >> CODE_WORD_SHIFT] ^ hard[i >> CODE_WORD_SHIFT]) >>> (i & CODE_WORD_MASK) & 1);
        return LdpcCode.isValid(word) ? count1 : -count1;
    }

    /** Tries to flip the free bit number i, alone and with each one before it. regular: the information bits differ in the
     * flipped ones only, so their weight is known. */
    private float tryPairs(int i, long e0, long e1, long e2, float least, boolean regular) {
        int a = free[i];
        long a0 = e0 ^ g0[a], a1 = e1 ^ g1[a], a2 = e2 ^ g2[a], pattern = parity(a1, a2) & TEST;
        if (Long.bitCount(pattern) + 1 <= OSD_MAX_ERRORS) {
            float d = regular ? weightOf(0, a1 & PARITY_OF_1, a2, w[a], least) : weightOf(a0, a1, a2, 0, least);
            if (d < least) {
                least = d;
                keep(a0, a1, a2);
            }
        }
        for (int j = i - 1; j >= 0; j--) {
            if (Long.bitCount(pattern ^ test[j]) + 2 > OSD_MAX_ERRORS) continue;
            int b = free[j];
            long b0 = a0 ^ g0[b], b1 = a1 ^ g1[b], b2 = a2 ^ g2[b];
            boolean isSet = ((b < Long.SIZE ? b0 : b1) >>> (b & CODE_WORD_MASK) & 1) != 0;
            float d = regular ? weightOf(0, b1 & PARITY_OF_1, b2, w[a] + (isSet ? w[b] : 0), least) : weightOf(b0, b1, b2, 0, least);
            if (d < least) {
                least = d;
                keep(b0, b1, b2);
            }
        }
        return least;
    }

    /** Tries to flip bit a with the pairs found so far. */
    private float tryTriples(int a, long e0, long e1, long e2, float least, boolean regular) {
        long a0 = e0 ^ g0[a], a1 = e1 ^ g1[a], a2 = e2 ^ g2[a];
        int pattern = (int)parity(a1, a2) & HASH, found = 0;
        for (int i = 0; i <= OSD_HASH_BITS; i++) {            // without branches: most places are empty
            int q = head[pattern ^ 1 << i >> 1];
            hits[found] = q;
            found += -q >>> Integer.SIZE - 1;
        }
        for (int i = 0; i < found; i++) {
            for (int q = hits[i]; q != 0; q = next[q]) {
                int b = pairB[q], c = pairC[q];
                long c1 = a1 ^ g1[b] ^ g1[c], c2 = a2 ^ g2[b] ^ g2[c];
                if (regular && parityWeight(c1, c2) + (w[a] + w[b] + w[c]) > least*OSD_ROUNDING) continue;
                long c0 = a0 ^ g0[b] ^ g0[c];
                float d = weightOf(c0, c1, c2, 0, least);
                if (d < least) {
                    least = d;
                    keep(c0, c1, c2);
                }
            }
        }
        return least;
    }

    /** The weight of the parity bits in byte t, which is byte k of bits. */
    private float look(int t, int bits, int k) { return weight[t*BYTE_VALUES + (bits >>> k*Byte.SIZE & BYTE_MASK)]; }

    private float parityWeight(long e1, long e2) {
        long low = parity(e1, e2);
        int a = (int)low, b = (int)(low >>> Integer.SIZE), c = (int)(e2 >>> LDPC_K - Long.SIZE);
        return look(0, a, 0) + look(1, a, 1) + (look(2, a, 2) + look(3, a, 3))
            + (look(4, b, 0) + look(5, b, 1) + (look(6, b, 2) + look(7, b, 3)))
            + (look(8, c, 0) + look(9, c, 1) + look(10, c, 2));
    }
}
