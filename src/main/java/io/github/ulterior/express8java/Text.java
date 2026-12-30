// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** A message that was heard or is expected, see Memory. Standard ones have two callsigns, each with its /R or /P, and what follows. The other kinds
 * are only expected again as they were. */
final class Text {
    private static final int RR73 = number(MessageText.pack(WORD_RR73_EXAMPLE, new Callsigns()), GRID4_BIT, GRID4_BITS);  // it is sent as a locator
    static final int CQ = 2*TOKEN_CQ;                         // a callsign with its /R or /P, as in the message

    final byte[] bits, tones;
    /** Of the message, in a standard one the callsigns, and the locator or report. */
    final int type, to, from, end;
    final boolean standard, roger;

    Text(byte[] bits, byte[] tones) {
        this.bits = bits;
        this.tones = tones;
        type = number(bits, I3_BIT, TYPE_BITS);
        standard = type == I3_STANDARD || type == I3_STANDARD_P;
        to = number(bits, 0, AP_CALL_BITS);
        from = number(bits, AP_CALL_BITS, AP_CALL_BITS);
        roger = bits[ROGER_BIT] != 0;
        end = number(bits, GRID4_BIT, GRID4_BITS);
    }

    /** A standard message. */
    static Text of(int type, int to, int from, boolean roger, int end) {
        byte[] bits = new byte[MSG_BITS];
        put(bits, 0, AP_CALL_BITS, to);
        put(bits, AP_CALL_BITS, AP_CALL_BITS, from);
        bits[ROGER_BIT] = (byte)(roger ? 1 : 0);
        put(bits, GRID4_BIT, GRID4_BITS, end);
        put(bits, I3_BIT, TYPE_BITS, type);
        return new Text(bits, LdpcCode.tones(bits));
    }

    /** The three ways to end a contact. */
    static int[] ends() { return new int[] {RR73, MAX_GRID4 + REPORT_73, MAX_GRID4 + REPORT_RRR}; }

    private static int number(byte[] bits, int from, int count) { return (int)MessageText.number(bits, from, count); }
    private static void put(byte[] bits, int from, int count, int value) { for (int i = 0; i < count; i++) bits[from + i] = (byte)(value >> count - 1 - i & 1); }

    boolean hasLocator() { return end < MAX_GRID4 && end != RR73 && !roger; }
    boolean hasReport() { return end >= MAX_GRID4 + REPORT_FIRST; }
    /** Is it to a station, and not CQ, DE or QRZ? */
    boolean isCall() { return to >= 2*TOKENS; }
    /** Is it from the same station? */
    boolean hasSenderOf(Text other) { return standard ? other.standard && other.from == from : equals(other); }

    @Override
    public boolean equals(Object other) { return other instanceof Text text && Arrays.equals(bits, text.bits); }
    @Override
    public int hashCode() { return Arrays.hashCode(bits); }
}
