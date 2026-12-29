// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** The noise level at each frequency. */
final class Baseline {
    private Baseline() { }

    /** Fits a smooth curve to the lowest tenth of the values in each of 10 parts of a spectrum: count values from
     * power[at] on, which are changed to dB. level[at ...] gets the curve in dB. It cannot follow the edges of a receiver's filter,
     * where it is much too high or too low, so parts[at ...] gets another one: the mean of these values in the middle of each part,
     * and straight lines between. */
    static void fit(float[] power, float[] level, float[] parts, int at, int count) {
        for (int i = at; i < at + count; i++) power[i] = DB_PER_BEL*(float)Math.log10(power[i]);
        int length = count/BASE_SEGMENTS, middle = count/2, points = 0;
        int[] order = new int[count];
        double[] x = new double[BASE_POINTS], y = new double[BASE_POINTS], means = new double[BASE_SEGMENTS];
        for (int n = 0; n < BASE_SEGMENTS; n++) {
            int part = at + n*length;
            float limit = 0;
            if (length > 0) {
                Ranking.sort(power, part, length, order);
                int rank = Sums.round(length*PERCENT*BASE_PERCENTILE);
                limit = power[part + order[Math.min(Math.max(rank, 1), length) - 1]];
            }
            double sum = 0;
            int quiet = 0;
            for (int i = 0; i < length; i++) {
                if (!(power[part + i] <= limit)) continue;
                sum += power[part + i];
                quiet++;
                if (points == BASE_POINTS) continue;
                x[points] = n*length + i - middle;
                y[points++] = power[part + i];
            }
            means[n] = quiet > 0 ? sum/quiet : limit;
        }
        double[] curve = fitCurve(Arrays.copyOf(x, points), Arrays.copyOf(y, points), -middle, count);
        for (int i = 0; i < count; i++) level[at + i] = (float)(curve[i] + BASE_RAISE_DB);
        for (int i = 0; i < count; i++) {
            double place = length > 0 ? Math.min(Math.max((double)i/length - 0.5, 0), BASE_SEGMENTS - 1) : 0;
            int n = Math.min((int)place, BASE_SEGMENTS - 2);
            parts[at + i] = (float)(means[n] + (place - n)*(means[n + 1] - means[n]) + BASE_RAISE_DB);
        }
    }

    /** The smooth curve of 5 terms that lies closest to the points (least squares), at first, first + 1, ...
     *
     * <p>The curve is a sum of polynomials p0, p1, ... that are orthogonal over the points: the sum of pj pk is 0 for
     * j != k. So the share of each one is found by itself, and no system of equations has to be solved. Each polynomial
     * follows from the two before it:
     * <pre>
     * p0 = 1      p(j+1) = (x - centre) pj - ratio p(j-1)
     * centre = sum(x pj pj)/sum(pj pj)      ratio = sum(pj pj)/sum(p(j-1) p(j-1))
     * </pre>
     * The same steps give the polynomials at the points and along the curve. x is scaled to about -1 ... 1. If the points
     * allow fewer terms, the curve has fewer. */
    private static double[] fitCurve(double[] x, double[] y, double first, int count) {
        int n = x.length;
        double[] curve = new double[count], rest = y.clone(); // what the terms so far leave of y
        double[] p = new double[n], pBefore = new double[n], c = new double[count], cBefore = new double[count];
        double scale = 2.0/Math.max(count, 2), powerBefore = 1;
        Arrays.fill(p, 1);
        Arrays.fill(c, 1);
        for (int term = 0; term < BASE_TERMS && term < n; term++) {
            double power = 0, moment = 0, match = 0;
            for (int i = 0; i < n; i++) {
                double square = p[i]*p[i];
                power += square;
                moment += square*(x[i]*scale);
                match += p[i]*rest[i];
            }
            if (power <= n*FIT_MIN_POWER) break;              // pj is 0 at every point
            double share = match/power, centre = moment/power, ratio = term > 0 ? power/powerBefore : 0;
            for (int i = 0; i < n; i++) {
                rest[i] -= share*p[i];
                pBefore[i] = (x[i]*scale - centre)*p[i] - ratio*pBefore[i];
            }
            for (int i = 0; i < count; i++) {
                curve[i] += share*c[i];
                cBefore[i] = ((first + i)*scale - centre)*c[i] - ratio*cBefore[i];
            }
            double[] t = p; p = pBefore; pBefore = t;
            t = c; c = cBefore; cBefore = t;
            powerBefore = power;
        }
        return curve;
    }
}
