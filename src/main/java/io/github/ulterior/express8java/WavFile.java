// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes 16-bit WAV files.
 *
 * @param sampleRate samples per second
 * @param samples the samples of the only channel */
public record WavFile(int sampleRate, short[] samples) {
    private static final int RIFF_LENGTH = 12, CHUNK_LENGTH = 8, FORMAT_LENGTH = 16, HEADER_LENGTH = 44, NAME = 4;
    private static final short PCM = 1, BITS = 16, BYTES = 2;

    /** The bytes are no WAV file that this class can read. */
    public static final class FormatException extends IOException {
        private static final long serialVersionUID = 1;

        FormatException(String message) { super(message); }
    }

    /** Reads a WAV file with one channel.
     *
     * @param path the file
     * @return its contents
     * @throws FormatException if it is something else
     * @throws IOException if it cannot be read */
    public static WavFile read(Path path) throws IOException { return parse(Files.readAllBytes(path)); }

    private static boolean isNamed(byte[] file, long at, String name) {
        return at + NAME <= file.length && new String(file, (int)at, NAME, StandardCharsets.ISO_8859_1).equals(name);
    }

    /** Reads the bytes of a WAV file with one channel.
     *
     * @param file the bytes
     * @return its contents
     * @throws FormatException if it is something else */
    public static WavFile parse(byte[] file) throws FormatException {
        if (!isNamed(file, 0, "RIFF") || !isNamed(file, CHUNK_LENGTH, "WAVE")) throw new FormatException("not a WAV file");
        ByteBuffer data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int rate = 0, channels = 0, bits = 0;
        short[] samples = {};
        for (long at = RIFF_LENGTH; at + CHUNK_LENGTH <= file.length;) {
            int body = (int)at + CHUNK_LENGTH;
            long size = Integer.toUnsignedLong(data.getInt((int)at + NAME));
            if (isNamed(file, at, "fmt ") && file.length - body >= FORMAT_LENGTH) {
                channels = Short.toUnsignedInt(data.getShort(body + 2));
                rate = data.getInt(body + 4);
                bits = Short.toUnsignedInt(data.getShort(body + 14));
            } else if (isNamed(file, at, "data")) {
                samples = new short[(int)Math.min(size, file.length - body)/BYTES];
                data.position(body).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
                break;
            }
            at += CHUNK_LENGTH + size + size%2;
        }
        if (channels == 0) throw new FormatException("no fmt chunk");
        if (channels != 1 || bits != BITS) throw new FormatException("need mono 16-bit PCM");
        return new WavFile(rate, samples);
    }

    /** Makes the bytes of a WAV file.
     *
     * @param sampleRate samples per second
     * @param channels samples from -1 to 1; shorter channels are filled up with silence
     * @return the file */
    public static byte[] create(int sampleRate, float[]... channels) {
        int count = 0;
        for (float[] channel : channels) count = Math.max(count, channel.length);
        int frame = channels.length*BYTES, size = Math.addExact(Math.multiplyExact(count, frame), HEADER_LENGTH) - HEADER_LENGTH;
        ByteBuffer file = ByteBuffer.allocate(HEADER_LENGTH + size).order(ByteOrder.LITTLE_ENDIAN);
        file.put("RIFF".getBytes(StandardCharsets.ISO_8859_1)).putInt(HEADER_LENGTH - CHUNK_LENGTH + size);
        file.put("WAVEfmt ".getBytes(StandardCharsets.ISO_8859_1)).putInt(FORMAT_LENGTH).putShort(PCM).putShort((short)channels.length);
        file.putInt(sampleRate).putInt(sampleRate*frame).putShort((short)frame).putShort(BITS);
        file.put("data".getBytes(StandardCharsets.ISO_8859_1)).putInt(size);
        for (int i = 0; i < count; i++) {
            for (float[] channel : channels) {
                file.putShort(i < channel.length ? (short)(Math.min(Math.max(channel[i], -1), 1)*SAMPLE_MAX) : 0);
            }
        }
        return file.array();
    }
}
