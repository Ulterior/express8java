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
        return at + WAV_TAG_LEN <= file.length && new String(file, (int)at, WAV_TAG_LEN, StandardCharsets.ISO_8859_1).equals(name);
    }

    /** Reads the bytes of a WAV file with one channel.
     *
     * @param file the bytes
     * @return its contents
     * @throws FormatException if it is something else */
    public static WavFile parse(byte[] file) throws FormatException {
        if (!isNamed(file, 0, WAV_RIFF) || !isNamed(file, WAV_CHUNK_LEN, WAV_WAVE)) throw new FormatException("not a WAV file");
        ByteBuffer data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int rate = 0, channels = 0, bits = 0;
        short[] samples = {};
        for (long at = WAV_RIFF_LEN; at + WAV_CHUNK_LEN <= file.length;) {
            int body = (int)at + WAV_CHUNK_LEN;
            long size = Integer.toUnsignedLong(data.getInt((int)at + WAV_TAG_LEN));
            if (isNamed(file, at, WAV_FMT) && file.length - body >= WAV_FMT_LEN) {
                channels = Short.toUnsignedInt(data.getShort(body + WAV_FMT_CHANNELS));
                rate = data.getInt(body + WAV_FMT_RATE);
                bits = Short.toUnsignedInt(data.getShort(body + WAV_FMT_BITS));
            } else if (isNamed(file, at, WAV_DATA)) {
                samples = new short[(int)Math.min(size, file.length - body)/SAMPLE_BYTES];
                data.position(body).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
                break;
            }
            at += WAV_CHUNK_LEN + size + size%2;
        }
        if (channels == 0) throw new FormatException("no fmt chunk");
        if (channels != WAV_MONO || bits != SAMPLE_BITS) throw new FormatException("need mono 16-bit PCM");
        return new WavFile(rate, samples);
    }

    /** Makes the bytes of the file.
     *
     * @return the bytes */
    public byte[] toBytes() {
        ByteBuffer file = start(sampleRate, WAV_MONO, samples.length);
        for (short sample : samples) file.putShort(sample);
        return file.array();
    }

    /** Makes the bytes of a WAV file.
     *
     * @param sampleRate samples per second
     * @param channels samples from -1 to 1; shorter channels are filled up with silence
     * @return the file */
    public static byte[] create(int sampleRate, float[]... channels) {
        int count = 0;
        for (float[] channel : channels) count = Math.max(count, channel.length);
        ByteBuffer file = start(sampleRate, channels.length, count);
        for (int i = 0; i < count; i++) {
            for (float[] channel : channels) {
                file.putShort(i < channel.length ? (short)(Math.min(Math.max(channel[i], -1), 1)*SAMPLE_MAX) : 0);
            }
        }
        return file.array();
    }

    /** A file with its header, and room for the samples. */
    private static ByteBuffer start(int sampleRate, int channels, int count) {
        int frame = channels*SAMPLE_BYTES, size = Math.addExact(Math.multiplyExact(count, frame), WAV_HEADER_LEN) - WAV_HEADER_LEN;
        ByteBuffer file = ByteBuffer.allocate(WAV_HEADER_LEN + size).order(ByteOrder.LITTLE_ENDIAN);
        file.put(WAV_RIFF.getBytes(StandardCharsets.ISO_8859_1)).putInt(WAV_HEADER_LEN - WAV_CHUNK_LEN + size);
        file.put((WAV_WAVE + WAV_FMT).getBytes(StandardCharsets.ISO_8859_1)).putInt(WAV_FMT_LEN).putShort(WAV_PCM).putShort((short)channels);
        file.putInt(sampleRate).putInt(sampleRate*frame).putShort((short)frame).putShort(SAMPLE_BITS);
        file.put(WAV_DATA.getBytes(StandardCharsets.ISO_8859_1)).putInt(size);
        return file;
    }
}
