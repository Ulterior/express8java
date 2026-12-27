// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DecoderTest {
    private static final Path RESOURCES = Path.of("src/test/resources");

    private static short[] recording(String name) throws IOException { return WavFile.read(RESOURCES.resolve("recordings/" + name + ".wav")).samples(); }
    private static DecodeOptions at(DecodeDepth depth) { return new DecodeOptions().depth(depth); }

    private static float[] slot(float[] signal) {
        float[] slot = new float[Ft8Decoder.SLOT_SAMPLES];
        System.arraycopy(signal, 0, slot, 6000, signal.length);
        return slot;
    }

    /** The 54 recordings against the output of express8c. */
    @ParameterizedTest
    @CsvSource({"depth1,FAST,false,false", "depth2,NORMAL,false,false", "depth3,DEEP,false,false", "depth2fix,NORMAL,false,true", "depth3fix,DEEP,false,true",
        "depth2extra,NORMAL,true,false", "depth3extra,DEEP,true,false"})
    void sameAsTheCVersion(String file, DecodeDepth depth, boolean extra, boolean fix) throws IOException {
        List<String[]> expected = Files.readAllLines(RESOURCES.resolve("expected/" + file + ".txt")).stream().map(line -> line.split(", ")).toList();
        List<String> names;
        try (Stream<Path> files = Files.list(RESOURCES.resolve("recordings"))) {
            names = files.map(path -> path.getFileName().toString().replace(".wav", "")).toList();
        }
        assertEquals(54, names.size());
        for (String name : names) {
            List<Ft8Message> found = new Ft8Decoder().decode(recording(name), at(depth).extraDeep(extra).refineFix(fix));
            List<String[]> rows = expected.stream().filter(row -> row[0].equals(name)).toList();
            assertEquals(rows.stream().map(row -> row[2]).toList(), found.stream().map(Ft8Message::text).toList(), name);
            for (int i = 0; i < rows.size(); i++) {
                String[] row = rows.get(i);
                Ft8Message m = found.get(i);
                assertEquals(row[4], m.snr() + (m.extraDeep() ? "*" : ""));
                double[] values = Arrays.stream(row).skip(3).mapToDouble(value -> Double.parseDouble(value.replace("*", ""))).toArray();
                assertEquals(values[0], m.sync(), 0.0551);    // printed with one or two decimals, and rounded differently on the way
                assertEquals(values[2], m.timeOffset(), 0.0501);
                assertEquals(values[3], m.frequency(), 0.0501);
                assertEquals(values[4], m.aprioriType());
                assertEquals(values[5], m.quality(), 0.00501);
            }
        }
    }

    @Test
    void threadsDoNotChangeTheResult() throws IOException {
        short[] samples = recording("241002_075830");
        for (boolean extra : new boolean[] {false, true}) {
            DecodeOptions options = at(DecodeDepth.DEEP).extraDeep(extra);
            List<Ft8Message> one = new Ft8Decoder(1).decode(samples, options);
            for (int threads : new int[] {2, 3, 8}) assertEquals(one, new Ft8Decoder(threads).decode(samples, options));
        }
    }

    @Test
    void severalDecodersAtOnce() throws IOException {
        short[] samples = recording("240822_182015");
        List<Ft8Message> expected = new Ft8Decoder().decode(samples);
        IntStream.range(0, 12).parallel().forEach(i -> assertEquals(expected, new Ft8Decoder().decode(samples)));
    }

    @Test
    void samplesFromMinusOneToOne() throws IOException {
        short[] samples = recording("240822_182015");
        float[] scaled = new float[samples.length];
        for (int i = 0; i < scaled.length; i++) scaled[i] = samples[i]/32767f;
        List<String> expected = new Ft8Decoder().decode(samples).stream().map(m -> m.text() + m.snr()).toList();
        assertEquals(expected, new Ft8Decoder().decode(scaled, new DecodeOptions()).stream().map(m -> m.text() + m.snr()).toList());
    }

    @Test
    void remembersCallsignsFromSlotToSlot() {
        Ft8Decoder decoder = new Ft8Decoder();
        String[][] slots = {{"W9XYZ <PJ4/K1ABC> -11", "W9XYZ <...> -11"}, {"CQ PJ4/K1ABC", "CQ PJ4/K1ABC"}, {"W9XYZ <PJ4/K1ABC> -11", "W9XYZ <PJ4/K1ABC> -11"}};
        for (String[] texts : slots) {
            assertEquals(texts[1], decoder.decode(slot(Ft8Encoder.encode(texts[0], 1000, Ft8Decoder.SAMPLE_RATE)), new DecodeOptions()).get(0).text());
        }
    }

    @Test
    void aprioriInformationFindsWeakerSignals() {
        Random random = new Random(7);
        DecodeOptions options = new DecodeOptions().apriori(true).myCall("LY1H").hisCall("K1ABC").qsoState(QsoState.ROGER_REPORT);
        final double level = 0.05, snr = -22.5, amplitude = level*Math.sqrt(2*Math.pow(10, snr/10)*2500/6000);
        long[] without = new long[2], with = new long[2];
        for (int i = 0; i < 24; i++) {
            float[] samples = slot(Ft8Encoder.encode("LY1H K1ABC RR73", 1490 + i, Ft8Decoder.SAMPLE_RATE));
            for (int k = 0; k < samples.length; k++) samples[k] = (float)(amplitude*samples[k] + level*random.nextGaussian());
            for (int extra = 0; extra < 2; extra++) {
                without[extra] += new Ft8Decoder().decode(samples, new DecodeOptions().extraDeep(extra > 0)).size();
                with[extra] += new Ft8Decoder().decode(samples, options.extraDeep(extra > 0)).stream().filter(m -> m.text().equals("LY1H K1ABC RR73")).count();
            }
        }
        // The first stage fails without it. If the last one then skipped these signals, only half of them would be found.
        String counts = Arrays.toString(with) + " with, " + Arrays.toString(without) + " without";
        assertTrue(with[0] > without[0] + 2 && with[0] >= 14, counts);
        assertTrue(with[1] > without[1] + 2 && with[1] >= 18, counts);
    }

    @Test
    void bothWaysToSendRR73() {
        List<CandidateDecoder.Apriori> known = MessageText.known("LY1H", "K1ABC", QsoState.ROGER_REPORT.ordinal());
        List<byte[]> bits = known.stream().filter(a -> a.type() == Constants.AP_RR73).map(CandidateDecoder.Apriori::bits).toList();
        assertEquals(2, bits.size());
        assertFalse(Arrays.equals(bits.get(0), bits.get(1)));
        for (byte[] b : bits) assertEquals("LY1H K1ABC RR73", MessageText.unpack(b, new Callsigns(), false, "", ""));
    }

    @Test
    void noSignal() {
        short[] few = new short[500], loud = new short[200000], clicks = new short[180000];
        Arrays.fill(few, (short)9);
        Arrays.fill(loud, Short.MAX_VALUE);
        for (int i = 0; i < clicks.length; i += 7919) clicks[i] = Short.MAX_VALUE;
        for (short[] samples : List.of(new short[180000], new short[0], few, loud, clicks)) {
            for (DecodeDepth depth : DecodeDepth.values()) {
                assertEquals(List.of(), new Ft8Decoder().decode(samples, at(depth).refineFix(true)));
                if (depth != DecodeDepth.FAST) assertEquals(List.of(), new Ft8Decoder().decode(samples, at(depth).extraDeep(true)));
            }
        }
    }

    @Test
    void bandLimits() throws IOException {
        short[] samples = recording("240822_182015");
        List<Ft8Message> part = new Ft8Decoder().decode(samples, new DecodeOptions().lowFrequency(800).highFrequency(1100));
        assertTrue(part.stream().anyMatch(m -> m.text().equals("UA3LID RW3DW KO84")));
        assertTrue(part.stream().allMatch(m -> m.frequency() >= 797 && m.frequency() <= 1103));
        for (int[] band : new int[][] {{0, 100000}, {100, 100}, {4910, 4910}, {-500, -400}, {9000, 9050}}) {
            new Ft8Decoder().decode(samples, new DecodeOptions().lowFrequency(band[0]).highFrequency(band[1]));
        }
    }

    @Test
    void wrongOptions() {
        DecodeOptions empty = new DecodeOptions().lowFrequency(2000).highFrequency(1000);
        assertThrows(IllegalArgumentException.class, () -> new Ft8Decoder().decode(new short[10], empty));
        assertThrows(IllegalArgumentException.class, () -> new Ft8Decoder().decode(new short[10], at(DecodeDepth.FAST).extraDeep(true)));
        assertThrows(IllegalArgumentException.class, () -> new Ft8Decoder(0));
        assertThrows(NullPointerException.class, () -> new Ft8Decoder().decode(new short[10], at(null)));
    }

    /** A task that fails must end the work, not hang it. */
    @Test
    void failuresArePassedOn() {
        Workers workers = new Workers(3);
        for (int bad : new int[] {0, 5, 99}) {
            assertThrows(IllegalStateException.class, () -> workers.run(100, (t, worker) -> {
                if (t == bad) throw new IllegalStateException();
            }));
        }
        List<Integer> done = new ArrayList<>();
        new Workers(1).run(4, (t, worker) -> done.add(t));
        assertEquals(List.of(0, 1, 2, 3), done);
    }
}
