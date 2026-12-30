// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MessageTest {
    private static final List<String> MESSAGES = List.of(
        "CQ K1ABC FN42", "K1ABC W9XYZ EN37", "W9XYZ K1ABC -11", "K1ABC W9XYZ R-09", "W9XYZ K1ABC RRR", "K1ABC W9XYZ 73",
        "K1ABC W9XYZ RR73", "K1ABC W9XYZ", "K1ABC W9XYZ -35", "K1ABC W9XYZ +49", "CQ DX K1ABC FN42", "CQ 145 K1ABC FN42",
        "CQ TEST K1ABC/R FN42", "W9XYZ K1ABC/R R FN42", "CQ G4ABC/P IO91", "PA9XYZ G4ABC/P RR73", "QRZ K1ABC FN42", "DE K1ABC FN42",
        "K1ABC RR73; W9XYZ <KH1/KH7Z> -08", "K1ABC W9XYZ 6A WI", "W9XYZ K1ABC R 2B EMA", "W9XYZ K1ABC 17B EMA", "W9XYZ K1ABC R 32F DX",
        "K1ABC W9XYZ 579 WI", "W9XYZ K1ABC R 589 MA", "KA1ABC G3AAA 529 0013", "TU; KA0DEF K1ABC R 569 MA",
        "TU; G3AAA K1ABC R 559 X27", "<PA9XYZ> <G4ABC/P> 590003 IO91NP", "<G4ABC/P> <PA9XYZ> R 570007 JO22DB", "CQ PJ4/K1ABC",
        "PJ4/K1ABC <W9XYZ>", "W9XYZ <PJ4/K1ABC> -11", "<W9XYZ> PJ4/K1ABC RRR", "PJ4/K1ABC <W9XYZ> 73", "<W9XYZ> YW18FIFA RR73",
        "<W9XYZ> KA1ABC/7", "K1ABC FN42 37", "PJ4/K1ABC 37", "K1ABC/VE3 37", "KA1ABC/VEX 37", "K1ABC/W12 30", "123456789ABCDEF012",
        "TNX BOB 73 GL", "A", "CQ FOO BAR");

    @Test
    void everyFormOfMessage() {
        for (String message : MESSAGES) assertEquals(79, Ft8Encoder.tones(message).length);
    }

    @ParameterizedTest
    @CsvSource({"CQ LY1H KO24, 600, 0", "W9XYZ K1ABC R 2B EMA, 1300, 0.1", "PJ4/K1ABC <W9XYZ> 73, 2000, 0.2", "123456789ABCDEF012, 2700, 0.3"})
    void throughTheAir(String message, double frequency, double delay) {
        float[] slot = new float[Ft8Decoder.SLOT_SAMPLES], signal = Ft8Encoder.encode(message, frequency, Ft8Decoder.SAMPLE_RATE);
        System.arraycopy(signal, 0, slot, 6000 + (int)(delay*Ft8Decoder.SAMPLE_RATE), signal.length);
        Ft8Message found = new Ft8Decoder().decode(slot, new DecodeOptions().depth(DecodeDepth.FAST)).get(0);
        assertEquals(message, found.text().replace("<...>", "<W9XYZ>"));
        assertEquals(frequency, found.frequency(), 0.5);
        assertEquals(delay, found.timeOffset(), 0.01);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "HELLO WORLD THIS IS LY1H", "K1ABC W9XYZ -05 73", "FFFFFFFFFFFFFFFFFF", "CQ \u0104\u010c\u0118", "K1ABC W9XYZ 2Z EMA",
        "<", "< < >", "K1ABC W9XYZ +99999999999999999999"})
    void cannotBeSent(String message) { assertThrows(Ft8MessageException.class, () -> Ft8Encoder.tones(message)); }

    @Test
    void spacesAndSmallLetters() { assertArrayEquals(Ft8Encoder.tones("CQ G0ABC IO91"), Ft8Encoder.tones(" cq  g0abc io91 ")); }

    /** Any 77 bits can arrive. They must not make the decoder fail. */
    @Test
    void anyBits() {
        Random random = new Random(1);
        Callsigns calls = new Callsigns();
        byte[] bits = new byte[77];
        for (int i = 0; i < 300000; i++) {
            for (int k = 0; k < bits.length; k++) bits[k] = (byte)(i%2 == 0 && k >= 74 ? 0 : random.nextInt(2)); // more of the rare types
            String text = MessageText.unpack(bits, calls, i%3 == 0, "LY1H", "K1ABC");
            assertTrue(text == null || text.length() <= 37, text);
        }
    }

    @Test
    void noCqWhereTheSenderShouldBe() {
        for (int token : new int[] {1003 + 14*27*27*27 + 18*27*27 + 9*27 + 22, 0, 2}) {     // CQ_NRIV, DE and CQ as the 28 bits of the sender
            byte[] bits = MessageText.pack("K1ABC W9XYZ EN37", new Callsigns());
            for (int i = 0; i < 28; i++) bits[29 + i] = (byte)(token >> 27 - i & 1);
            assertNull(MessageText.unpack(bits, new Callsigns(), false, "", ""));
        }
    }

    @Test
    void callsignTableSurvivesSaving() {
        Callsigns calls = new Callsigns(), copy = new Callsigns();
        for (String call : new String[] {"K1ABC", "<PJ4/W9XYZ>", "LY1H", "<...>", "K1ABC"}) calls.add(call);
        assertEquals(3, calls.size());
        assertEquals(9, copy.load(calls.toString()));
        assertEquals(calls.toString(), copy.toString());
        assertEquals(1, copy.load("nonsense\n22 5\n22 5 K1ABC\r\n10 99999 X1X\n"));
        assertEquals("<K1ABC>", copy.find(5, 22));
    }
}
