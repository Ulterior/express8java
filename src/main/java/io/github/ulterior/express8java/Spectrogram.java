// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.DoubleToIntFunction;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

/** A picture of a recording like the waterfall of WSJT-X: frequency from left to right, time from top to bottom, with a box and
 * a label for each message. */
public final class Spectrogram {
    /** Levels of one column of a spectrogram, as power.
     *
     * @param frequency in Hz
     * @param noise noise level
     * @param mean mean over time
     * @param maximum maximum over time */
    public record Level(double frequency, double noise, double mean, double maximum) { }

    private final int width, height;
    private final byte[] pixels;
    private final List<Level> levels;

    private Spectrogram(int width, int height, Level[] levels) {
        this.width = width;
        this.height = height;
        this.levels = List.of(levels);
        pixels = new byte[width*height];
    }

    /** Returns the width.
     *
     * @return the width in pixels */
    public int width() { return width; }
    /** Returns the height.
     *
     * @return the height in pixels */
    public int height() { return height; }
    /** The numbers of the colours, row by row.
     *
     * @return a copy of the pixels */
    public byte[] pixels() { return pixels.clone(); }
    /** The levels of each column.
     *
     * @return the levels */
    public List<Level> levels() { return levels; }
    /** Red, green and blue of each of the 256 colours.
     *
     * @return a copy of the palette */
    public static byte[] palette() { return PALETTE.clone(); }

    // ---- palette ---------------------------------------------------------------------------

    // a gradient from navy over blue, grey and yellow to red: position, red, green, blue
    private static final double[][] GRADIENT = {{0, 0, 0, 36}, {0.18, 8, 16, 150}, {0.38, 22, 36, 210}, {0.55, 70, 110, 205},
        {0.66, 170, 185, 190}, {0.76, 236, 232, 120}, {0.86, 255, 224, 40}, {0.94, 255, 150, 10}, {1, 214, 26, 20}};
    private static final byte[] PALETTE = new byte[3*PALETTE_SIZE];

    static {
        for (int i = 0; i < GRADIENT_SIZE; i++) {
            double t = i/(GRADIENT_SIZE - 1.0);
            int k = 1;
            while (k < GRADIENT.length - 1 && t > GRADIENT[k][0]) k++;
            double[] a = GRADIENT[k - 1], b = GRADIENT[k];
            for (int j = 0; j < 3; j++) PALETTE[3*i + j] = (byte)(a[j + 1] + (t - a[0])/(b[0] - a[0])*(b[j + 1] - a[j + 1]) + 0.5);
        }
        setColour(COL_TICK, 190, 190, 190);
        setColour(COL_TEXT, 255, 255, 255);
        setColour(COL_TEXT_BACK, 12, 12, 28);
        setColour(COL_BOX, 255, 0, 255);
        setColour(COL_SYNC, 255, 255, 255);
        setColour(COL_THRESHOLD, 140, 140, 150);
    }

    private static void setColour(int colour, int red, int green, int blue) {
        PALETTE[3*colour] = (byte)red;
        PALETTE[3*colour + 1] = (byte)green;
        PALETTE[3*colour + 2] = (byte)blue;
    }

    // ---- drawing ---------------------------------------------------------------------------

    /** Fills a rectangle, both corners included, as far as it is in the picture. */
    private void fill(int x0, int y0, int x1, int y1, int colour) {
        int from = Math.max(x0, 0), to = Math.min(x1, width - 1);
        if (from > to) return;
        for (int y = Math.max(y0, 0); y <= Math.min(y1, height - 1); y++) Arrays.fill(pixels, y*width + from, y*width + to + 1, (byte)colour);
    }

    private void write(int x, int y, String text, int colour) {
        for (int n = 0; n < text.length(); n++) {
            int[] glyph = Font.glyph(text.charAt(n));
            for (int i = 0; i < glyph.length; i++) {
                int at = x + n*GLYPH_ADVANCE + i;
                for (int j = 0; j < GLYPH_HEIGHT; j++) if ((glyph[i] >> j & 1) != 0) fill(at, y + j, at, y + j, colour);
            }
        }
    }

    // ---- levels ----------------------------------------------------------------------------

    private static float nth(float[] values, int n) {
        float[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[n];
    }

    /** Noise level of each bin. A signal lasts 12.6 of the 15 s, so the lowest tenth of the values of a bin are from the gap
     * between transmissions. The power of noise is distributed exponentially, so that its mean follows from the 10th
     * percentile. */
    private static double[] noiseLevels(float[][] power, int width) {
        int rows = power.length;
        float[] total = new float[rows];
        for (int r = 0; r < rows; r++) for (float v : power[r]) total[r] += v;
        // recordings can have parts of digital silence, which are no measure of the noise
        double least = nth(total, rows - 1 - (rows >> 1))*SILENT_ROW;
        int[] used = IntStream.range(0, rows).filter(r -> total[r] > least).toArray();
        if (used.length < MIN_ROWS) used = IntStream.range(0, rows).toArray();
        int rank = Math.max(used.length/NOISE_QUANTILE, 1);
        float[] column = new float[used.length];
        double[] levels = new double[width];
        for (int x = 0; x < width; x++) {
            for (int i = 0; i < used.length; i++) column[i] = power[used[i]][x];
            levels[x] = Math.max(nth(column, rank), TINY_POWER)*P10_TO_MEAN;
        }
        return levels;
    }

    private static int round(double x) { return (int)Math.floor(x + 0.5); }
    private static double clamp(double x, double low, double high) { return Math.min(Math.max(x, low), high); }

    /** Draws a recording with the standard settings.
     *
     * @param samples 12000 samples per second
     * @param messages messages to mark, as from {@link Ft8Decoder}
     * @param sync the curve at the bottom, from {@link Ft8Decoder#sync}, or null
     * @return the picture, or nothing if there is nothing to draw */
    public static Optional<Spectrogram> draw(short[] samples, List<Ft8Message> messages, SyncCurve sync) {
        return draw(samples, messages, sync, new SpectrogramOptions());
    }

    /** Draws a recording.
     *
     * @param samples 12000 samples per second
     * @param messages messages to mark, as from {@link Ft8Decoder}. The label is their index and text.
     * @param sync the curve at the bottom, from {@link Ft8Decoder#sync}, or null
     * @param options settings
     * @return the picture, or nothing if there is nothing to draw */
    public static Optional<Spectrogram> draw(short[] samples, List<Ft8Message> messages, SyncCurve sync, SpectrogramOptions options) {
        float[] audio = new float[samples.length];
        for (int i = 0; i < audio.length; i++) audio[i] = samples[i];
        return drawAudio(audio, messages, sync, options);
    }

    /** Draws a recording with samples from -1 to 1.
     *
     * @param samples 12000 samples per second
     * @param messages messages to mark, as from {@link Ft8Decoder}. The label is their index and text.
     * @param sync the curve at the bottom, from {@link Ft8Decoder#sync}, or null
     * @param options settings
     * @return the picture, or nothing if there is nothing to draw */
    public static Optional<Spectrogram> draw(float[] samples, List<Ft8Message> messages, SyncCurve sync, SpectrogramOptions options) {
        float[] audio = new float[samples.length];
        for (int i = 0; i < audio.length; i++) audio[i] = samples[i]*SAMPLE_MAX;
        return drawAudio(audio, messages, sync, options);
    }

    private static Optional<Spectrogram> drawAudio(float[] audio, List<Ft8Message> messages, SyncCurve sync, SpectrogramOptions options) {
        int rowPixels = Math.min(Math.max(options.rowPixels(), 1), ROW_PIXELS_MAX);
        int low = Math.max(round(options.lowFrequency()/SPEC_DF), 0), width = Math.min(round(options.highFrequency()/SPEC_DF), SPEC_BINS) - low;
        // Without the digital silence at both ends and half a window more, because a hard cut spreads over all frequencies.
        int first = 0, last = audio.length - 1;
        while (first < last && audio[first] == 0) first++;
        while (last > first && audio[last] == 0) last--;
        if (last - first + 1 < 4*SPEC_FFT) {
            first = 0;
            last = audio.length - 1;
        } else {
            first += SPEC_BINS;
            last -= SPEC_BINS;
        }
        int rows = last - first + 1 < SPEC_FFT ? 0 : (last - first + 1 - SPEC_FFT)/SPEC_STEP + 1;
        if (width <= 0 || rows < 2) return Optional.empty();

        float[][] power = new float[rows][width];
        double[] window = Tables.nuttallWindow(SPEC_FFT);
        float[] x = new float[SPEC_FFT + 2], line = new float[SPEC_BINS];
        for (int r = 0; r < rows; r++) {
            float sum = 0;
            for (int i = 0; i < SPEC_FFT; i++) sum += x[i] = (float)(audio[first + r*SPEC_STEP + i]*window[i]);
            Fft.powerSpectrum(x, line, 0, SPEC_BINS, 1);
            for (int i = 0; i < width; i++) power[r][i] = low + i == 0 ? sum*sum : line[low + i - 1];
        }
        double[] noise = noiseLevels(power, width);
        Level[] levels = new Level[width];
        for (int i = 0; i < width; i++) {
            double sum = 0, most = 0;
            for (float[] row : power) {
                sum += row[i];
                most = Math.max(most, row[i]);
            }
            levels[i] = new Level((low + i)*(double)SPEC_DF, noise[i], sum/rows, most);
        }

        int bottom = rows*rowPixels;
        Spectrogram picture = new Spectrogram(width, bottom + (options.ruler() ? RULER_HEIGHT : 0), levels);
        double span = options.brightest() - options.darkest() > 0 ? options.brightest() - options.darkest() : 1;
        float[] db = new float[width];
        for (int r = 0; r < rows; r++) {
            for (int i = 0; i < width; i++) db[i] = (float)(10*Math.log10(Math.max(power[r][i], TINY_POWER)/noise[i]));
            double offset = options.evenOut() ? nth(db, width >> 1) + MEDIAN_DB : 0;
            int at = r*rowPixels*width;
            for (int i = 0; i < width; i++) picture.pixels[at + i] = (byte)(clamp((db[i] - offset - options.darkest())/span, 0, 1)*(GRADIENT_SIZE - 1) + 0.5);
            for (int k = 1; k < rowPixels; k++) System.arraycopy(picture.pixels, at, picture.pixels, at + k*width, width);
        }
        if (options.ruler()) picture.drawRuler(bottom, low);
        int start = first;
        picture.drawMessages(bottom, low, messages, options, rowPixels, time -> (int)((time*SAMPLE_RATE - start)/SPEC_STEP + 0.5)*rowPixels);
        if (options.syncCurve() && sync != null) picture.drawSync(bottom, low, sync, options);
        return Optional.of(picture);
    }

    private void drawRuler(int bottom, int low) {
        fill(0, bottom, width - 1, height - 1, COL_RULER);
        for (int hz = 0; hz <= RULER_END; hz += TICK) {
            int x = round(hz/SPEC_DF) - low;
            boolean labelled = hz%TICK_LABEL == 0;
            if (x < 0 || x >= width) continue;
            fill(x, bottom, x, bottom + (labelled ? TICK_LEN_LABEL : TICK_LEN) - 1, COL_TICK);
            if (!labelled) continue;
            String text = Integer.toString(hz);
            int size = text.length()*GLYPH_ADVANCE;
            write(Math.min(Math.max(x - (size - 1 >> 1), 0), width - size), bottom + RULER_TEXT_Y, text, COL_TICK);
        }
    }

    private record Place(String text, int x, int y) { }

    private void drawMessages(int bottom, int low, List<Ft8Message> messages, SpectrogramOptions options, int rowPixels, DoubleToIntFunction rowAt) {
        int signalWidth = round(TONES*BAUD/SPEC_DF), signalHeight = (int)(SIGNAL_SAMPLES/(double)SPEC_STEP + 0.5)*rowPixels;
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            Ft8Message message = messages.get(i);
            String text = i + " " + message.text();
            int x = round(message.frequency()/SPEC_DF) - low;
            if (x < 0 || x >= width) continue;
            int y = Math.min(Math.max(rowAt.applyAsInt(message.timeOffset() + NOMINAL_START), 0), bottom - 1);
            places.add(new Place(text.length() > LABEL_CHARS ? text.substring(0, LABEL_CHARS).stripTrailing() : text, x, y));
        }
        for (Place place : options.boxes() ? places : List.<Place>of()) {
            int x0 = Math.max(place.x - 1, 0), x1 = Math.min(place.x + signalWidth, width - 1);
            int y0 = Math.max(place.y - 1, 0), y1 = Math.min(place.y + signalHeight, bottom - 1);
            fill(x0, y0, x1, y0, COL_BOX);
            fill(x0, y1, x1, y1, COL_BOX);
            fill(x0, y0, x0, y1, COL_BOX);
            fill(x1, y0, x1, y1, COL_BOX);
        }
        int next = 0;                                         // labels are staggered so that they do not cover each other
        for (Place place : options.labels() ? places : List.<Place>of()) {
            String text = place.text;
            int top = Math.max(place.y, next), size = text.length()*GLYPH_ADVANCE;
            next = top + LABEL_STEP;
            if (top < 1 || top + GLYPH_HEIGHT >= bottom) continue;
            int left = place.x + signalWidth + LABEL_GAP;
            if (left + size + 1 >= width) left = width - size - 2;
            if (left < 1) {
                left = 1;
                if (size > width - 3) text = text.substring(0, Math.min(Math.max((width - 3)/GLYPH_ADVANCE, 0), text.length()));
            }
            fill(left - 1, top - 1, left + text.length()*GLYPH_ADVANCE, Math.min(top + GLYPH_HEIGHT, bottom - 1), COL_TEXT_BACK);
            write(left, top, text, COL_TEXT);
        }
    }

    /** The match with the sync tones at each frequency, and the threshold for candidates. */
    private void drawSync(int bottom, int low, SyncCurve sync, SpectrogramOptions options) {
        if (options.syncHeight() <= SYNC_MIN_HEIGHT) return;
        int size = Math.min(options.syncHeight(), bottom >> 1), floor = bottom - 1, top = floor - size;
        double full = options.syncMaximum() > SYNC_MIN_SCALE ? options.syncMaximum() : new SpectrogramOptions().syncMaximum();
        for (int i = top*width; i < bottom*width; i++) pixels[i] = (byte)(Byte.toUnsignedInt(pixels[i])/SYNC_DIM);
        float[] match = sync.match();
        int line = floor - (int)(sync.threshold()/full*size + 0.5), before = -1;
        for (int x = 0; x < width && line >= top; x += SYNC_DASH) {
            int i = x + low - sync.firstBin();
            if (i >= 0 && i < match.length) fill(x, line, x, line, COL_THRESHOLD);       // only where it was searched
        }
        for (int x = 0; x < width; x++) {
            int i = x + low - sync.firstBin();
            if (i < 0 || i >= match.length || Float.isNaN(match[i])) {
                before = -1;
                continue;
            }
            int y = Math.max(floor - (int)(clamp(match[i], 0, full)/full*size + 0.5), top);
            if (before < 0) before = y;
            fill(x, Math.min(y, before), x, Math.max(y, before), COL_SYNC);
            before = y;
        }
    }

    // ---- PNG -------------------------------------------------------------------------------

    private static final byte[] PNG_START = {(byte)137, 80, 78, 71, 13, 10, 26, 10};
    private static final int BIT_DEPTH = 8, COLOR_PALETTE = 3;

    /** The picture as a PNG file.
     *
     * @return the bytes of the file */
    public byte[] toPng() {
        try {
            ByteArrayOutputStream file = new ByteArrayOutputStream(), header = new ByteArrayOutputStream(), data = new ByteArrayOutputStream();
            DataOutputStream fields = new DataOutputStream(header);
            fields.writeInt(width);
            fields.writeInt(height);
            fields.write(new byte[] {BIT_DEPTH, COLOR_PALETTE, 0, 0, 0});
            try (DeflaterOutputStream zip = new DeflaterOutputStream(data)) {
                for (int y = 0; y < height; y++) {
                    zip.write(0);                             // no filter
                    zip.write(pixels, y*width, width);
                }
            }
            DataOutputStream out = new DataOutputStream(file);
            out.write(PNG_START);
            writeChunk(out, "IHDR", header.toByteArray());
            writeChunk(out, "PLTE", PALETTE);
            writeChunk(out, "IDAT", data.toByteArray());
            writeChunk(out, "IEND", new byte[0]);
            return file.toByteArray();
        } catch (IOException error) {                         // not in memory
            throw new UncheckedIOException(error);
        }
    }

    private static void writeChunk(DataOutputStream out, String name, byte[] data) throws IOException {
        byte[] letters = name.getBytes(StandardCharsets.ISO_8859_1);
        CRC32 crc = new CRC32();
        crc.update(letters);
        crc.update(data);
        out.writeInt(data.length);
        out.write(letters);
        out.write(data);
        out.writeInt((int)crc.getValue());
    }
}
