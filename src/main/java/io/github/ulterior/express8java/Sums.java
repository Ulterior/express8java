// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** Sums of single precision numbers. They are kept in 8 lanes, where number i goes to lane i mod 8, and folded in a fixed
 * order, because the C version adds with vectors of 8 numbers and the results should be the same. */
final class Sums {
    private Sums() { }

    static float fold(float a, float b, float c, float d, float e, float f, float g, float h) {
        return a + e + (c + g) + (b + f + (d + h));
    }

    /** The sum of 16 numbers. */
    static float of16(float[] v, int at) {
        return fold(v[at] + v[at + 8], v[at + 1] + v[at + 9], v[at + 2] + v[at + 10], v[at + 3] + v[at + 11],
            v[at + 4] + v[at + 12], v[at + 5] + v[at + 13], v[at + 6] + v[at + 14], v[at + 7] + v[at + 15]);
    }

    /** The sum of 32 numbers. */
    static float of32(float[] v, int at) {
        return fold(lane(v, at), lane(v, at + 1), lane(v, at + 2), lane(v, at + 3),
            lane(v, at + 4), lane(v, at + 5), lane(v, at + 6), lane(v, at + 7));
    }

    private static float lane(float[] v, int at) { return v[at] + v[at + 8] + v[at + 16] + v[at + 24]; }

    /** x to the nearest whole number, halves away from zero. */
    static int round(float x) { return (int)(x < 0 ? -Math.floor(0.5 - x) : Math.floor(0.5 + x)); }
}
