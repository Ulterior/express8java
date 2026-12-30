// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WAV files, pictures and the two programs: output, files and exit codes. */
class ProgramTest {
    @TempDir
    Path folder;

    private String at(String name) { return folder.resolve(name).toString(); }

    private record Result(int code, byte[] output) {
        String text() { return new String(output, StandardCharsets.ISO_8859_1); }
    }

    private static Result decode(String... args) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int code = DecodeProgram.run(args, new PrintStream(output), new PrintStream(new ByteArrayOutputStream()));
        return new Result(code, output.toByteArray());
    }
    private static Result encode(String input, String... args) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int code = EncodeProgram.run(args, new ByteArrayInputStream(input.getBytes(StandardCharsets.ISO_8859_1)), new PrintStream(output),
            new PrintStream(new ByteArrayOutputStream()));
        return new Result(code, output.toByteArray());
    }

    @Test
    void wavFiles() throws IOException {
        byte[] file = WavFile.create(12000, new float[] {0, 0.5f, -0.5f, 1, -1, 3, -3});
        WavFile wav = WavFile.parse(file);
        assertEquals(12000, wav.sampleRate());
        assertArrayEquals(file, wav.toBytes());
        assertArrayEquals(new short[] {0, 16383, -16383, 32767, -32767, 32767, -32767}, wav.samples());
        assertThrows(WavFile.FormatException.class, () -> WavFile.parse(WavFile.create(12000, new float[] {1}, new float[] {1})));
        assertThrows(WavFile.FormatException.class, () -> WavFile.parse(new byte[50]));
        for (int length = 0; length < file.length; length++) {
            byte[] cut = Arrays.copyOf(file, length);
            if (length < 36) assertThrows(WavFile.FormatException.class, () -> WavFile.parse(cut));
            else WavFile.parse(cut);
        }
    }

    @Test
    void picture() {
        float[] slot = new float[Ft8Decoder.SLOT_SAMPLES], signal = Ft8Encoder.encode("CQ LY1H KO24", 1000, Ft8Decoder.SAMPLE_RATE);
        System.arraycopy(signal, 0, slot, 6000, signal.length);
        Ft8Decoder decoder = new Ft8Decoder();
        List<Ft8Message> messages = decoder.decode(slot, new DecodeOptions());
        Spectrogram picture = Spectrogram.draw(slot, messages, decoder.sync(), new SpectrogramOptions()).orElseThrow();
        assertEquals(1280, picture.width());
        assertEquals(1000, picture.levels().stream().max(Comparator.comparingDouble(Spectrogram.Level::mean)).orElseThrow().frequency(), 25);
        assertTrue(Spectrogram.draw(new short[100], List.of(), null).isEmpty());
        SpectrogramOptions narrow = new SpectrogramOptions().lowFrequency(990).highFrequency(1010).rowPixels(1).evenOut(true);
        assertTrue(Spectrogram.draw(slot, messages, decoder.sync(), narrow).isPresent());
    }

    @Test
    void encodeThenDecode() throws IOException {
        assertEquals(0, encode("", "ft8", "-r", "12000", "-b", "1000", at("one.wav"), "CQ", "LY1H", "KO24").code);
        Result result = decode(at("one.wav"), "--threads", "2", "2", at("calls.txt"), "--png");
        assertEquals(result.text(), decode("--threads=1", at("one.wav"), "2").text());
        assertEquals(0, result.code);
        String[] lines = result.text().split("\n");
        assertEquals("filename, index, message, sync, SNR, dr, freq, nap, qual", lines[0]);
        assertTrue(lines[1].matches(".*one\\.wav, 0, CQ LY1H KO24, [\\d.]+, \\d+, -0\\.5, 1000\\.0, 0, 1\\.00"), lines[1]);
        assertEquals(2, lines.length);
        assertTrue(Files.readString(folder.resolve("calls.txt")).matches("(?s).*\n22 \\d+ LY1H\n.*"));
        byte[] png = Files.readAllBytes(folder.resolve("one.png"));
        ByteBuffer fields = ByteBuffer.wrap(png);
        int width = fields.getInt(16), height = fields.getInt(20), data = new String(png, StandardCharsets.ISO_8859_1).indexOf("IDAT");
        byte[] pixels = new InflaterInputStream(new ByteArrayInputStream(png, data + 4, fields.getInt(data - 4))).readAllBytes();
        assertEquals((width + 1)*height, pixels.length);
    }

    @Test
    void jsonAndCountries() throws IOException {
        String recording = "src/test/resources/recordings/240822_182015.wav";
        List<List<String>> all = Stream.of("--threads=2", "--cty.dat", "--json", "--json --cty.dat")
            .map(options -> (recording + " 2 --extra-deep " + options).split(" ")).map(args -> decode(args).text().lines().toList()).toList();
        List<String> plain = all.get(0), countries = all.get(1), json = all.get(2), full = all.get(3);
        assertTrue(plain.get(plain.size() - 1).matches(".*, 8, <\\.\\.\\.> OM8GT KN08, [\\d.]+, -8\\*, 1\\.0, 481\\.2, 0, [\\d.]+"));
        assertEquals(List.of("country", "European Russia", "England", "European Russia", "Denmark", "European Russia", "European Russia", "Austria",
            "European Russia", "Slovak Republic"), countries.stream().map(line -> line.substring(line.lastIndexOf(", ") + 2)).toList());
        assertEquals(plain, countries.stream().map(line -> line.substring(0, line.lastIndexOf(", "))).toList());
        assertEquals(9, json.size());
        assertEquals(9, full.size());
        for (int i = 0; i < json.size(); i++) {
            String[] row = plain.get(i + 1).split(", ");
            String start = "{\"file\": \"%s\", \"index\": %s, \"message\": \"%s\", \"snr\": %s, \"dt\": %s, \"freq\": %s, \"sync\": %s, \"quality\": %s, "
                .formatted(row[0], row[1], row[2], row[4].replace("*", ""), row[5], row[6], row[3], row[8]);
            assertEquals(start + "\"extra_deep\": " + row[4].endsWith("*") + ", \"expected\": false}", json.get(i));
        }
        assertTrue(full.get(1).endsWith("\"extra_deep\": false, \"expected\": false, \"caller\": {\"callsign\": \"G0FHM\", \"country\": \"England\", \"prefix\": \"G\", "
            + "\"continent\": \"EU\", \"cq_zone\": 14, \"itu_zone\": 27, \"latitude\": 52.77, \"longitude\": -1.47, \"utc_offset\": 0, \"wae_only\": false}}"));
        assertEquals(1, decode(recording, "--cty.dat=" + at("missing.dat")).code);
        Files.write(folder.resolve("silent.wav"), new WavFile(12000, new short[180000]).toBytes());
        assertEquals("", decode(at("silent.wav"), "2", "--json").text());
        assertEquals("{\"message\": \"a\\\"b\\\\c\\u0001\", \"snr\": -3, \"dt\": -0.0, \"freq\": 0.5, \"sync\": 0.0, \"quality\": 0.12, \"extra_deep\": true, \"expected\": false}",
            MessageJson.create(new Ft8Message("a\"b\\c\1", -3, -0.01f, 0.5f, 0, 0.125f, 0, true, false)));
    }

    @Test
    void manyMessages() {
        final String input = "CQ G0ABC IO91\r\n\nK1ABC W9XYZ -05\n";
        assertEquals(0, encode(input, "multift8", "-cr12000", "--baseband=1000", "--spacing", "100", at("many.wav"), "-").code);
        List<String> found = decode(at("many.wav"), "2").text().lines().skip(1).map(line -> line.split(", ")).map(row -> row[2] + " " + row[6]).sorted().toList();
        assertEquals(List.of("CQ G0ABC IO91 1000.0", "K1ABC W9XYZ -05 1100.0"), found);
        ByteBuffer wav = ByteBuffer.wrap(encode(input, "multift8", "-", "-").output).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, wav.getShort(22));
        assertEquals(48000, wav.getInt(24));
    }

    @Test
    void exitCodes() throws IOException {
        Files.writeString(folder.resolve("text.wav"), "no WAV file, but some text");
        Files.writeString(folder.resolve("empty.txt"), "\n\n");
        Files.writeString(folder.resolve("long.txt"), "CQ G0ABC IO91\n" + "X".repeat(38));
        final String cq = "CQ G0ABC IO91", text = at("text.wav"), x = at("x.wav");
        assertEquals(2, decode().code);
        assertEquals(2, decode("--nonsense", "x.wav").code);
        assertEquals(2, decode(text, "4").code);
        assertEquals(1, decode(text).code);
        assertEquals(1, decode(at("missing.wav")).code);
        assertEquals(2, decode(text, "--threads", "0").code);
        assertEquals(2, decode(text, "--threads=x").code);
        assertEquals(2, decode(text, "--threads").code);
        assertEquals(2, encode("").code);
        assertEquals(2, encode("", "nonsense").code);
        assertEquals(0, encode("", "--help").code);
        assertEquals(0, encode("", "ft8", "--help").code);
        assertEquals(1, encode("", "ft8", x).code);
        assertEquals(1, encode("", "ft8", "-r", "8000", x, cq).code);
        assertEquals(1, encode("", "ft8", "-b", "high", x, cq).code);
        assertEquals(1, encode("", "ft8", text, cq).code);
        assertEquals(1, encode("", "ft8", "--spacing", "5", x, cq).code);
        assertEquals(1, encode("", "ft8", x, cq, "-b").code);
        assertEquals(51, encode("", "ft8", x, "THIS TEXT IS TOO LONG").code);
        assertEquals(51, encode("", "multift8", x, at("long.txt")).code);
        assertEquals(60, encode("", "ft8", folder.resolve("missing").resolve("x.wav").toString(), cq).code);
        assertEquals(70, encode("", "multift8", x, at("missing.txt")).code);
        assertEquals(255, encode("", "multift8", x, at("empty.txt")).code);
        assertFalse(Files.exists(folder.resolve("x.wav")));
    }
}
