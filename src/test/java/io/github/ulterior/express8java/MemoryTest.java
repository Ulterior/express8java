// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Messages that are expected from the slots before are found, and only if they are there. */
class MemoryTest {
    private static final double LEVEL = 0.05;                 // of the noise
    private static final double STRONG = -5, WEAK = -25.5;    // dB; weak: far too weak for the decoder
    private final Random random = new Random(11);

    private record Sent(String text, double frequency, double snr) { }
    private static Sent strong(String text, double frequency) { return new Sent(text, frequency, STRONG); }
    private static Sent weak(String text, double frequency) { return new Sent(text, frequency, WEAK); }

    /** A slot of noise with these signals. */
    private float[] slot(Sent... signals) {
        float[] slot = new float[Ft8Decoder.SLOT_SAMPLES];
        for (int i = 0; i < slot.length; i++) slot[i] = (float)(LEVEL*random.nextGaussian());
        for (Sent sent : signals) {
            double amplitude = LEVEL*Math.sqrt(2*Math.pow(10, sent.snr/10)*2500/6000);
            float[] signal = Ft8Encoder.encode(sent.text, sent.frequency, Ft8Decoder.SAMPLE_RATE);
            for (int i = 0; i < signal.length; i++) slot[6000 + i] += (float)(amplitude*signal[i]);
        }
        return slot;
    }

    /** Decodes slots that follow each other. Returns the texts of each, those that were expected with a +. */
    private static List<List<String>> decode(List<float[]> slots) {
        Ft8Decoder decoder = new Ft8Decoder();
        Memory memory = new Memory();
        List<List<String>> found = new ArrayList<>();
        for (float[] samples : slots) {
            found.add(decoder.decode(samples, new DecodeOptions().memory(memory, 100 + found.size())).stream().map(m -> m.text() + (m.expected() ? " +" : "")).toList());
        }
        return found;
    }

    @Test
    void aStationThatHasFadedIsFoundUntilItIsGone() {
        List<float[]> slots = List.of(slot(strong("CQ LY1H KO24", 1000)), slot(), slot(weak("CQ LY1H KO24", 1001)), slot(), slot());
        assertEquals(List.of(List.of("CQ LY1H KO24"), List.of(), List.of("CQ LY1H KO24 +"), List.of(), List.of()), decode(slots));
    }

    @Test
    void theNextStepsOfAContact() {                           // also with another report, and on the frequency of the partner
        List<float[]> slots = List.of(slot(strong("CQ LY1H KO24", 1000)), slot(strong("LY1H K1ABC FN42", 1500)), slot(weak("K1ABC LY1H -13", 1000)),
            slot(weak("LY1H K1ABC R-07", 1500)), slot(weak("K1ABC LY1H RR73", 1500)), slot(weak("LY1H K1ABC R-09", 1500)));
        assertEquals(List.of(List.of("CQ LY1H KO24"), List.of("LY1H K1ABC FN42"), List.of("K1ABC LY1H -13 +"), List.of("LY1H K1ABC R-07 +"),
            List.of("K1ABC LY1H RR73 +"), List.of("LY1H K1ABC R-09 +")), decode(slots));
    }

    @Test
    void anotherTextOfTheSameStationIsNotTakenForTheExpectedOne() {
        List<float[]> slots = List.of(slot(strong("CQ LY1H KO24", 1000)), slot(), slot(weak("K9XYZ LY1H -03", 1000)));
        assertEquals(List.of(List.of("CQ LY1H KO24"), List.of(), List.of()), decode(slots));
    }

    @Test
    void itCanBeCleared() {
        Ft8Decoder decoder = new Ft8Decoder();
        Memory memory = new Memory();
        float[] strong = slot(strong("CQ LY1H KO24", 1000)), weak = slot(weak("CQ LY1H KO24", 1000));
        assertFalse(decoder.decode(strong, new DecodeOptions().memory(memory, 7)).get(0).expected());
        assertEquals(List.of(), decoder.decode(weak, new DecodeOptions()));                    // it does not know the memory
        memory.clear();
        assertEquals(List.of(), decoder.decode(weak, new DecodeOptions().memory(memory, 9)));
    }

    @Test
    void threadsDoNotChangeTheResult() {
        List<float[]> slots = List.of(slot(strong("CQ LY1H KO24", 1000), strong("CQ K1ABC FN42", 1500), strong("CQ G4ABC IO91", 2000)), slot(),
            slot(weak("CQ LY1H KO24", 1000), weak("CQ K1ABC FN42", 1500)));
        Ft8Decoder one = new Ft8Decoder(1), many = new Ft8Decoder(4);
        Memory a = new Memory(), b = new Memory();
        for (int i = 0; i < slots.size(); i++) {
            assertEquals(one.decode(slots.get(i), new DecodeOptions().memory(a, i)), many.decode(slots.get(i), new DecodeOptions().memory(b, i)));
        }
    }

    @Test
    void anySlotNumberAndNoSignal() {
        for (float[] samples : List.of(new float[0], new float[180000])) {
            Memory memory = new Memory();
            Ft8Decoder decoder = new Ft8Decoder();
            decoder.decode(slot(strong("CQ LY1H KO24", 1000)), new DecodeOptions().memory(memory, -2));
            assertEquals(List.of(), decoder.decode(samples, new DecodeOptions().memory(memory, 0)));
        }
    }
}
