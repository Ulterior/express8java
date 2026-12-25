// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** From the text of a message to its audio. */
public final class Ft8Encoder {
    private Ft8Encoder() { }

    /** The tones of a message.
     *
     * @param message its text
     * @return the 79 tones, 0 to 7
     * @throws Ft8MessageException if FT8 cannot send the message exactly */
    public static byte[] tones(String message) {
        Callsigns calls = new Callsigns();
        String text = MessageText.clean(message);
        byte[] bits = MessageText.pack(text, calls);
        String sent = MessageText.unpack(bits, calls, true, "", "");
        if (text.isEmpty() || text.length() > MSG_LEN || !text.equals(sent)) throw new Ft8MessageException(message, sent);
        return LdpcCode.tones(bits);
    }

    /** The audio of a message at 1500 Hz, 12000 samples per second.
     *
     * @param message its text
     * @return see {@link #encode(String, double, int)}
     * @throws Ft8MessageException if FT8 cannot send the message exactly */
    public static float[] encode(String message) { return encode(message, BASEBAND_FT8, SAMPLE_RATE); }

    /** The audio of a message.
     *
     * @param message its text
     * @param frequency frequency of the lowest tone in Hz
     * @param sampleRate samples per second
     * @return 12.64 s of samples from -1 to 1. Start them 0.5 s after the slot boundary.
     * @throws Ft8MessageException if FT8 cannot send the message exactly */
    public static float[] encode(String message, double frequency, int sampleRate) {
        if (sampleRate < 2*TONES*BAUD) throw new IllegalArgumentException("the sample rate is too low: " + sampleRate);
        byte[] tones = tones(message);
        int n = (int)(sampleRate/BAUD);                       // samples per symbol
        double[] pulse = new double[PULSE_SYMBOLS*n];
        for (int i = 0; i < pulse.length; i++) pulse[i] = TWO_PI/n*Gfsk.pulse((i + 1)/(double)n - PULSE_SYMBOLS/2.0);
        float[] audio = new float[SYMBOLS*n];
        double carrier = TWO_PI*frequency/sampleRate, phase = 0;
        for (int s = 0, i = 0; s < SYMBOLS; s++) {
            int left = tones[Math.max(s - 1, 0)], tone = tones[s], right = tones[Math.min(s + 1, SYMBOLS - 1)];
            for (int u = 0; u < n; u++, i++) {
                audio[i] = (float)Math.sin(phase);
                phase = (phase + carrier + right*pulse[u] + tone*pulse[n + u] + left*pulse[2*n + u])%TWO_PI;
            }
        }
        int ramp = (int)Math.round(n/(double)RAMP_FRACTION);
        for (int i = 0; i < ramp; i++) {
            double c = Math.cos(TWO_PI*i/(2*ramp));
            audio[i] *= (float)((1 - c)/2);
            audio[audio.length - ramp + i] *= (float)((1 + c)/2);
        }
        return audio;
    }
}
