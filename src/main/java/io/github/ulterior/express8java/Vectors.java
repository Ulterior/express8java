// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** The loops of the decoder that take long, for vector instructions. Each does the same as the one of the class that calls it.
 *
 * <p>Java has them in a module that must be switched on, with --add-modules jdk.incubator.vector. The class that uses it is therefore
 * only looked for at run time. It is not used if the processor has no vectors of 256 bits, or if the JVM only has its quick compiler,
 * which would make it very slow. */
abstract class Vectors {
    /** The loops, or null. */
    static final Vectors CODE = find();
    static final boolean USED = CODE != null;

    private static Vectors find() {
        String mode = System.getProperty(PROPERTY_VM_INFO, "");
        if ("false".equals(System.getProperty(PROPERTY_VECTORS)) || mode.contains(VM_QUICK) || mode.contains(VM_INTERPRETED)) return null;
        if (ModuleLayer.boot().findModule(VECTOR_MODULE).isEmpty()) return null;
        try {
            return (Vectors)Class.forName(Vectors.class.getPackageName() + "." + VECTOR_CLASS).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError error) {         // none here, or another version of the module
            return null;
        }
    }

    abstract Tracker tracker();

    /** See Fft.of. */
    abstract Fft fft(int length);

    /** z = soft + the messages from the three checks of each bit */
    abstract void sumBits(float[] soft, float[] toBit, float[] z);

    /** toCheck = the soft bits of each check. Returns how many checks fail. */
    abstract int failedChecks(float[] z, float[] toCheck);

    /** The new messages to the bits. has: 1 where a check has a bit, x: working memory */
    abstract void messages(float[] toCheck, float[] toBit, float[] x, float[] right);

    /** cos and sin of the phase of a symbol. startAt: at the start of each block of PHASE_BLOCK samples; from there on speed for each sample,
     * and the pulses of three symbols. */
    abstract void phasor(float[] startAt, float speed, float left, float tone, float right, float[] before, float[] now, float[] after, float[] count, float[] outR, float[] outI, int at);

    /** For each block of 16 samples of y = x c*: the sums of y, y cos and y sin, real and imaginary parts. my: 6*LANES numbers of working memory */
    abstract void sumSymbol(float[] x, int at, float[] re, float[] im, int from, float[] cos, float[] sin, float[] sums, int out, float[] my);

    /** output = x - 2 Re(a c) for whole blocks of 16 samples. a: straight lines between the amplitudes at the edges of the blocks */
    abstract void subtract(float[] x, int at, float[] ampR, float[] ampI, int edge, float[] line, float[] re, float[] im, int from, float[] output, int out, int blocks);

    /** Power in the 21 sync tones, if the signal starts at this sample. my: 2*LANES numbers of working memory */
    abstract float syncPower(float[] re, float[] im, int start, float[] cr, float[] ci, float[] my);

    /** For groups of three symbols: the largest power for each tone of the last one, to m[at ...], and for each pattern of the first two. */
    abstract void strongest(float[] pairR, float[] pairI, float[] ampR, float[] ampI, int last, float[] most, float[] m, int at);

    /** Fft.powerSpectrum after the complex FFT, for as many whole vectors as fit. Returns the number of bins done. */
    abstract int powerSpectrum(float[] x, float[] wr, float[] wi, float[] power, int at, int count, float factor);

    /** Fft.realBand after the complex FFT. */
    abstract void realBand(float[] z, float[] wr, float[] wi, float[] re, float[] im, int low, int high);

    /** re = the real parts of z, times scale; im = the imaginary ones */
    abstract void split(float[] z, float scale, float[] re, float[] im, int count);

    /** The sums of the 7 tones from each bin on. */
    abstract void toneSums(float[] s, float[] sums, int from, int to);

    /** See Search.match: the best match of each bin near the nominal start and anywhere, and its lag. tones, symbols: the places of the
     * sync tones and of the sums of all 7 tones for the first bin, for each lag, Costas array and tone */
    abstract void match(float[] power, int[] tones, float[] sums, int[] symbols, float[] near, int[] nearLag, float[] far, int[] farLag, int first, int count);

    /** See Subtractor.product: six sums of 16 products, of x and each row of taps, to out. my: 6*LANES numbers of working memory */
    abstract void products(float[] x, int at, float[] taps, float[] out);

    /** See LdpcDecoder.reduce: adds the pivot row to the others, in the columns from first on that have its bit in own[at ...]. */
    abstract void addPivot(int[] part, int own, int shift, int m0, int m1, int m2, int first);
}
