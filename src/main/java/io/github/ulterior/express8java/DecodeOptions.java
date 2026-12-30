// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** Settings of a decoding: {@code new DecodeOptions().depth(DecodeDepth.DEEP).extraDeep(true)}. */
public final class DecodeOptions {
    private DecodeDepth depth = DecodeDepth.NORMAL;
    private int lowFrequency = BAND_LOW;
    private int highFrequency = BAND_HIGH;
    private int qsoFrequency = QSO_FREQ;
    private boolean extraDeep;
    private boolean refineFix;
    private boolean apriori;
    private String myCall = "";
    private String hisCall = "";
    private QsoState qsoState = QsoState.CALLING;
    private Memory memory;
    private long slot;

    /** The standard settings. */
    public DecodeOptions() { }

    /** How hard to search. Normal is the standard.
     *
     * @return the setting */
    public DecodeDepth depth() { return depth; }
    /** How hard to search. Normal is the standard.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions depth(DecodeDepth value) {
        depth = value;
        return this;
    }

    /** Lower end of the band to search in Hz, for the lowest tone of a signal: 200, not below 100.
     *
     * @return the setting */
    public int lowFrequency() { return lowFrequency; }
    /** Lower end of the band to search in Hz, for the lowest tone of a signal: 200, not below 100.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions lowFrequency(int value) {
        lowFrequency = value;
        return this;
    }

    /** Upper end of the band to search in Hz: 4000, not above 4910.
     *
     * @return the setting */
    public int highFrequency() { return highFrequency; }
    /** Upper end of the band to search in Hz: 4000, not above 4910.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions highFrequency(int value) {
        highFrequency = value;
        return this;
    }

    /** Signals within 10 Hz of this frequency are tried first.
     *
     * @return the setting */
    public int qsoFrequency() { return qsoFrequency; }
    /** Signals within 10 Hz of this frequency are tried first.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions qsoFrequency(int value) {
        qsoFrequency = value;
        return this;
    }

    /** Decode weaker signals. This takes longer, and needs depth NORMAL or DEEP.
     *
     * @return the setting */
    public boolean extraDeep() { return extraDeep; }
    /** Decode weaker signals. This takes longer, and needs depth NORMAL or DEEP.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions extraDeep(boolean value) {
        extraDeep = value;
        return this;
    }

    /** At depth NORMAL, one more stage with a corrected time refinement, which only adds messages.
     *
     * @return the setting */
    public boolean refineFix() { return refineFix; }
    /** At depth NORMAL, one more stage with a corrected time refinement, which only adds messages.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions refineFix(boolean value) {
        refineFix = value;
        return this;
    }

    /** Use what is known about the contact to decode weaker signals.
     *
     * @return the setting */
    public boolean apriori() { return apriori; }
    /** Use what is known about the contact to decode weaker signals.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions apriori(boolean value) {
        apriori = value;
        return this;
    }

    /** Your callsign: for apriori, and to recognise it when it is sent as a hash.
     *
     * @return the setting */
    public String myCall() { return myCall; }
    /** Your callsign: for apriori, and to recognise it when it is sent as a hash.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions myCall(String value) {
        myCall = value;
        return this;
    }

    /** Callsign of the other station.
     *
     * @return the setting */
    public String hisCall() { return hisCall; }
    /** Callsign of the other station.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions hisCall(String value) {
        hisCall = value;
        return this;
    }

    /** How far the contact has got, for apriori.
     *
     * @return the setting */
    public QsoState qsoState() { return qsoState; }
    /** How far the contact has got, for apriori.
     *
     * @param value the setting
     * @return this object */
    public DecodeOptions qsoState(QsoState value) {
        qsoState = value;
        return this;
    }

    /** For slots that follow each other: also look for messages that are expected from what was heard in the slots before.
     *
     * @return the setting, or null for not doing that */
    public Memory memory() { return memory; }
    /** The number of the slot, for the memory.
     *
     * @return the setting */
    public long slot() { return slot; }
    /** For slots that follow each other: also look for messages that are expected from what was heard in the slots before. The slots have to be
     * decoded one after the other.
     *
     * @param value the memory, the same for all slots, or null for not doing that
     * @param slotNumber the number of this slot, for example its UTC time in seconds divided by 15. The next one has the next number.
     * @return this object */
    public DecodeOptions memory(Memory value, long slotNumber) {
        memory = value;
        slot = slotNumber;
        return this;
    }
}
