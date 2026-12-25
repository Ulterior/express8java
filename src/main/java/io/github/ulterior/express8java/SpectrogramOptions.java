// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** Settings of a spectrogram: {@code new SpectrogramOptions().highFrequency(3000).rowPixels(3)}. */
public final class SpectrogramOptions {
    private double lowFrequency = LOW_FREQUENCY;
    private double highFrequency = HIGH_FREQUENCY;
    private double darkest = DARKEST_DB;
    private double brightest = BRIGHTEST_DB;
    private int rowPixels = ROW_PIXELS;
    private boolean evenOut;
    private boolean boxes = true;
    private boolean labels = true;
    private boolean ruler = true;
    private boolean syncCurve = true;
    private double syncMaximum = SYNC_MAXIMUM;
    private int syncHeight = SYNC_HEIGHT;

    /** The standard settings. */
    public SpectrogramOptions() { }

    /** Lower end of the picture in Hz: 0. One pixel is 3.125 Hz.
     *
     * @return the setting */
    public double lowFrequency() { return lowFrequency; }
    /** Lower end of the picture in Hz: 0. One pixel is 3.125 Hz.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions lowFrequency(double value) {
        lowFrequency = value;
        return this;
    }

    /** Upper end of the picture in Hz: 4000, at most 6000.
     *
     * @return the setting */
    public double highFrequency() { return highFrequency; }
    /** Upper end of the picture in Hz: 4000, at most 6000.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions highFrequency(double value) {
        highFrequency = value;
        return this;
    }

    /** Level of the darkest colour, in dB relative to the noise: -8.
     *
     * @return the setting */
    public double darkest() { return darkest; }
    /** Level of the darkest colour, in dB relative to the noise: -8.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions darkest(double value) {
        darkest = value;
        return this;
    }

    /** Level of the brightest colour, in dB relative to the noise: 24.
     *
     * @return the setting */
    public double brightest() { return brightest; }
    /** Level of the brightest colour, in dB relative to the noise: 24.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions brightest(double value) {
        brightest = value;
        return this;
    }

    /** Height in pixels of each 0.04 s, 1 to 8: 2.
     *
     * @return the setting */
    public int rowPixels() { return rowPixels; }
    /** Height in pixels of each 0.04 s, 1 to 8: 2.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions rowPixels(int value) {
        rowPixels = value;
        return this;
    }

    /** Even out level changes over time, such as noise bursts.
     *
     * @return the setting */
    public boolean evenOut() { return evenOut; }
    /** Even out level changes over time, such as noise bursts.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions evenOut(boolean value) {
        evenOut = value;
        return this;
    }

    /** Draw a box around each signal.
     *
     * @return the setting */
    public boolean boxes() { return boxes; }
    /** Draw a box around each signal.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions boxes(boolean value) {
        boxes = value;
        return this;
    }

    /** Draw a label with the index and the text of each message.
     *
     * @return the setting */
    public boolean labels() { return labels; }
    /** Draw a label with the index and the text of each message.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions labels(boolean value) {
        labels = value;
        return this;
    }

    /** Draw the frequency scale.
     *
     * @return the setting */
    public boolean ruler() { return ruler; }
    /** Draw the frequency scale.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions ruler(boolean value) {
        ruler = value;
        return this;
    }

    /** Draw the match with the sync tones at the bottom.
     *
     * @return the setting */
    public boolean syncCurve() { return syncCurve; }
    /** Draw the match with the sync tones at the bottom.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions syncCurve(boolean value) {
        syncCurve = value;
        return this;
    }

    /** Value at the top of that curve: 6.
     *
     * @return the setting */
    public double syncMaximum() { return syncMaximum; }
    /** Value at the top of that curve: 6.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions syncMaximum(double value) {
        syncMaximum = value;
        return this;
    }

    /** Height of that curve in pixels: 90.
     *
     * @return the setting */
    public int syncHeight() { return syncHeight; }
    /** Height of that curve in pixels: 90.
     *
     * @param value the setting
     * @return this object */
    public SpectrogramOptions syncHeight(int value) {
        syncHeight = value;
        return this;
    }
}
