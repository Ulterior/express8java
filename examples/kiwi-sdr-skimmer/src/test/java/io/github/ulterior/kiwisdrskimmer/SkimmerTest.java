// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What kiwi-sdr-skimmer does without a receiver. */
class SkimmerTest {
    @ParameterizedTest
    @CsvSource({"sa4bna.hopto.org:8073,sa4bna.hopto.org,8073,false", "sa4bna.hopto.org,sa4bna.hopto.org,8073,false",
        "http://sa4bna.hopto.org,sa4bna.hopto.org,80,false", "' http://10.0.0.1:8074/?f=14074usb ',10.0.0.1,8074,false",
        "https://dm0ess.de,dm0ess.de,443,true", "wss://dm0ess.de:8073/x,dm0ess.de,8073,true"})
    void address(String text, String host, int port, boolean secure) {
        Receiver receiver = Receiver.parse(text).orElseThrow();
        assertEquals(List.of(host, port, secure), List.of(receiver.host(), receiver.port(), receiver.secure()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "two words", "host:0", "host:70000", "host:80x", "http://"})
    void noAddress(String text) { assertTrue(Receiver.parse(text).isEmpty()); }

    @Test
    void theListHasOnlyAddresses() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("kiwi_receivers.txt")).stream().filter(line -> !line.startsWith("#")).toList();
        assertTrue(lines.size() > 800);
        List<String> labels = lines.stream().map(line -> Receiver.parse(line).orElseThrow().label()).distinct().toList();
        assertEquals(lines.size(), labels.size());
        for (String label : labels) assertNotNull(URI.create("ws://" + label + "/1/SND").getHost(), label);
    }

    @Test
    void bands() {
        assertTrue(KiwiConstants.BANDS.contains(new KiwiConstants.Band("20m", 14074)));
        assertTrue(KiwiConstants.BANDS.contains(new KiwiConstants.Band("17m", 18100)));
        for (KiwiConstants.Band band : KiwiConstants.BANDS) assertTrue(band.khz() >= KiwiConstants.FREQ_MIN && band.khz() <= KiwiConstants.FREQ_MAX);
    }

    @Test
    void quietReceivers() {
        QuietFinder finder = new QuietFinder();
        for (int messages : new int[] {0, 0, 0, 0, 1, 0, 0}) assertFalse(finder.add("a", messages));
        // counted for each receiver by itself, and again from the start
        for (boolean quiet : new boolean[] {false, false, false, false, true, false}) assertEquals(quiet, finder.add("b", 0));
    }

    @Test
    void logFile(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("log.txt");
        Log.open(file);
        Log.write(Instant.parse("2026-12-28T06:33:00Z"), List.of(new Log.Line(Log.Kind.SLOT, "receiver=a"), new Log.Line(Log.Kind.MSG, "CQ LY1H KO24")));
        Log.close();
        Log.note(Log.Kind.NOTE, "after it was closed");
        assertEquals("\n2026-12-28 06:33:00  slot   receiver=a\n2026-12-28 06:33:00  msg    CQ LY1H KO24\n", Files.readString(file));
    }

    @Test
    void delay() {
        DelayFinder finder = new DelayFinder();
        OptionalDouble keep = OptionalDouble.empty();
        assertEquals(keep, finder.add("a", 0, List.of(0.9, 1.0), 0));                            // too few
        assertEquals(1.0, finder.add("a", 0, List.of(1.1, 1.0, 3.0), 0).orElseThrow(), 0.001);   // the median: one station is wrong
        assertEquals(keep, finder.add("a", 1, List.of(0.02, -0.03, 0.0), 0));                    // corrected
        assertEquals(keep, finder.add("b", 0, List.of(), 0));                                    // another receiver, without messages
        assertEquals(2.5, finder.add("b", 0, List.of(), 0).orElseThrow());                       // so it may be very late
        assertEquals(keep, finder.add("b", 2.5, List.of(), 0));
        assertEquals(0, finder.add("b", 2.5, List.of(), 0).orElseThrow());                       // it was not
        assertEquals(keep, finder.add("c", 0, List.of(), 0));
        assertEquals(keep, finder.add("c", 0, List.of(), 1));                                 // an expected message: the delay cannot be wrong
        assertEquals(keep, finder.add("c", 0, List.of(), 0));
    }
}
