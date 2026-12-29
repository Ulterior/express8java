// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import org.jtransforms.fft.FloatFFT_1D;

/** The FFTs of the decoder: complex, in single precision, in place, by JTransforms. A plan can be shared by threads. */
final class Fft {
    private Fft() { }

    static final FloatFFT_1D SPECTRUM = new FloatFFT_1D(SPEC_FFT/2), RECORDING = new FloatFFT_1D(BAND_FFT/2),
        CANDIDATE = new FloatFFT_1D(DOWN_FFT);

    private static final class Trial { static final FloatFFT_1D PLAN = new FloatFFT_1D(TRIAL_FFT); }
    private static final class Zoom { static final FloatFFT_1D PLAN = new FloatFFT_1D(ZOOM_FFT); }

    /** For the refinement of the start time, and for the corrected one. */
    static FloatFFT_1D trial() { return Trial.PLAN; }
    static FloatFFT_1D zoom() { return Zoom.PLAN; }

    // A real sequence of length 2M packed as z(n) = x(2n) + i x(2n+1) has the spectrum
    //   X(k) = 1/2 [ Z(k) + Z*(M-k) ] - i/2 e^(-2 pi i k/2M) [ Z(k) - Z*(M-k) ],
    // so a complex FFT of half the length and this step replace a real FFT.

    /** |X(k)|^2 for k = 1 ... count of the 3840 real samples in x, times scale, to power[at ...]. x is overwritten and
     * needs room for 3842 numbers. */
    static void powerSpectrum(float[] x, float[] power, int at, int count, float scale) {
        SPECTRUM.complexForward(x);
        x[2*SPEC_BINS] = x[0];
        x[2*SPEC_BINS + 1] = x[1];
        float[] wr = Tables.SPEC_TWIDDLE_R, wi = Tables.SPEC_TWIDDLE_I;
        float factor = 0.25f*scale;
        int done = Vectors.USED ? Vectors.CODE.powerSpectrum(x, wr, wi, power, at, count, factor) : 0;
        for (int k = done + 1; k <= count; k++) {
            int a = 2*k, b = 2*(SPEC_BINS - k);
            float ar = x[a], ai = x[a + 1], br = x[b], bi = x[b + 1], dr = ai + bi, di = br - ar;
            float re = ar + br + (wr[k]*dr - wi[k]*di), im = ai - bi + (wr[k]*di + wi[k]*dr);
            power[at + k - 1] = (re*re + im*im)*factor;
        }
    }

    /** Bins low ... high - 1 of the 192000-point real FFT, from the complex one of half the length. */
    static void realBand(float[] z, float[] re, float[] im, int low, int high) {
        float[] wr = Tables.BAND_TWIDDLE_R, wi = Tables.BAND_TWIDDLE_I;
        if (Vectors.USED) {
            Vectors.CODE.realBand(z, wr, wi, re, im, low, high);
            return;
        }
        for (int k = low; k < high; k++) {
            int a = 2*k, b = BAND_FFT - a;
            float ar = z[a], ai = z[a + 1], br = z[b], bi = z[b + 1], dr = ai + bi, di = br - ar;
            re[k] = (ar + br + (wr[k]*dr - wi[k]*di))*0.5f;
            im[k] = (ai - bi + (wr[k]*di + wi[k]*dr))*0.5f;
        }
    }
}
