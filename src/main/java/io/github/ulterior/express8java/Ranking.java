// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** Sorts numbers by index. The bits of a float, with the sign bit turned over and those of a negative number inverted, sort
 * like the numbers themselves. Equal values stay in their original order, and NaNs come last. */
final class Ranking {
    private Ranking() { }

    private static final int SIGN = 0x80000000;

    /** Fills order with the positions, relative to from, of at most 2048 values, from the smallest to the largest. */
    static void sort(float[] values, int from, int count, int[] order) {
        long[] keys = new long[count];
        for (int i = 0; i < count; i++) {
            float value = values[from + i];
            int bits = Float.floatToRawIntBits(value), key = Float.isNaN(value) ? -1 : bits < 0 ? ~bits : bits | SIGN;
            keys[i] = Integer.toUnsignedLong(key) << INDEX_BITS | i;
        }
        Arrays.sort(keys);
        for (int i = 0; i < count; i++) order[i] = (int)keys[i] & (1 << INDEX_BITS) - 1;
    }
}
