// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** The pulse that shapes the frequency of a signal. */
final class Gfsk {
    private Gfsk() { }

    /** The error function. */
    private static double erf(double x) {
        double z = Math.abs(x), result;
        if (z < ERF_SERIES_END) {                                 // power series
            double term = z, sum = z;
            for (int n = 1; Math.abs(term) > ERF_PRECISION*sum; n++) {
                term *= -z*z/n;
                sum += term/(2*n + 1);
            }
            result = 2/Math.sqrt(Math.PI)*sum;
        } else {                                              // continued fraction
            double f = 0;
            for (int n = ERF_FRACTIONS; n > 0; n--) f = n/2.0/(z + f);
            result = 1 - Math.exp(-z*z)/((z + f)*Math.sqrt(Math.PI));
        }
        return x < 0 ? -result : result;
    }

    /** The pulse at t, in symbols from its middle. */
    static double pulse(double t) {
        double c = Math.PI*Math.sqrt(2/Math.log(2))*GFSK_BT;
        return 0.5*(erf(c*(t + 0.5)) - erf(c*(t - 0.5)));
    }
}
