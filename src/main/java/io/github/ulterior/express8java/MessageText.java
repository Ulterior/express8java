// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** From the text of a message to its 77 bits and back, after packjt77 of WSJT-X. Bits are arrays of 0 and 1. */
final class MessageText {
    private MessageText() { }

    private static final List<String> SECTION_NAMES = List.of(SECTIONS.split(" "));
    private static final List<String> STATE_NAMES = Stream.concat(Arrays.stream(STATES.split(" ")),
        IntStream.rangeClosed(1, RTTY_OTHER_MAX).mapToObj(i -> format(RTTY_OTHER, i))).toList();
    private static final BigInteger FREE_TEXT_BASE = BigInteger.valueOf(FREE_TEXT_CHARS.length());

    // ---- words -----------------------------------------------------------------------------

    private static boolean isDigit(int c) { return c >= '0' && c <= '9'; }
    private static boolean isLetter(int c) { return c >= 'A' && c <= 'Z'; }
    private static boolean all(String text, IntPredicate kind) { return text.chars().allMatch(kind); }
    private static boolean isNumber(String text) { return all(text, MessageText::isDigit); }
    private static boolean isHashed(String word) { return word.startsWith("<"); }
    private static boolean isGrid4(String word) { return word.length() == GRID4_LEN && startsWithGrid(word); }
    private static boolean isGrid6(String word) {
        return word.length() == GRID6_LEN && startsWithGrid(word) && all(word.substring(GRID4_LEN), c -> c >= 'A' && c <= GRID_SUBSQUARE_LAST);
    }
    private static boolean startsWithGrid(String word) {
        return word.length() >= GRID4_LEN && all(word.substring(0, 2), c -> c >= 'A' && c <= GRID_FIELD_LAST) && isNumber(word.substring(2, GRID4_LEN));
    }

    /** Is it a whole number, with or without a sign? */
    private static boolean isInteger(String word) { return word.matches("[+-]?[0-9]{1," + WORD_LEN + "}"); }

    private static String format(String pattern, Object... values) { return String.format(Locale.ROOT, pattern, values); }
    private static char end(String word) { return word.charAt(word.length() - 1); }
    private static String inBrackets(String word) { return word.substring(1, Math.max(word.indexOf('>'), 1)); }
    private static String report(int db) { return format("%c%02d", db < 0 ? '-' : '+', Math.abs(db)); }
    private static char letter(int n) { return (char)('A' + n); }
    private static String cut(String text, int length) { return text.length() > length ? text.substring(0, length) : text; }

    // ---- bits ------------------------------------------------------------------------------

    private static final class BitWriter {
        private final byte[] bits = new byte[MSG_BITS];
        private int at;

        BitWriter put(int width, long value) {
            for (int i = width - 1; i >= 0; i--, value >>= 1) bits[at + i] = (byte)(value & 1);
            at += width;
            return this;
        }
        BitWriter put(boolean value) { return put(1, value ? 1 : 0); }

        byte[] type(int i3, int n3) {
            at = N3_BIT;
            put(TYPE_BITS, n3).put(TYPE_BITS, i3);
            return bits;
        }
        /** Types without n3 use its place for other data. */
        byte[] type(int i3) {
            at = I3_BIT;
            put(TYPE_BITS, i3);
            return bits;
        }
    }

    private static final class BitReader {
        private final byte[] bits;
        private int at;

        BitReader(byte[] bits, int at) {
            this.bits = bits;
            this.at = at;
        }
        long getLong(int width) {
            long value = 0;
            for (int i = 0; i < width; i++) value = value << 1 | bits[at++];
            return value;
        }
        int get(int width) { return (int)getLong(width); }
        boolean getFlag() { return get(1) != 0; }
    }

    /** Is it a free text or telemetry? Any random bits are one. */
    static boolean isFreeText(byte[] bits) {
        int n3 = new BitReader(bits, N3_BIT).get(TYPE_BITS);
        return i3(bits) == I3_N3 && (n3 == N3_FREE_TEXT || n3 == N3_TELEMETRY);
    }
    /** The number in these bits. */
    static long number(byte[] bits, int from, int count) {
        long n = 0;
        for (int i = from; i < from + count; i++) n = 2*n + bits[i];
        return n;
    }

    /** Is it of a kind that stations hardly send, but random bits often are? In a standard message /R at a callsign, /P at both, or R
     * with a locator; the contest messages; and a callsign of the greatest length. */
    static boolean isRare(byte[] bits) {
        boolean first = bits[SUFFIX_1_BIT] != 0, second = bits[SUFFIX_2_BIT] != 0;
        boolean rogerGrid = bits[ROGER_BIT] != 0 && number(bits, GRID4_BIT, GRID4_BITS) <= MAX_GRID4;
        int n3 = n3(bits);
        switch (i3(bits)) {
            case I3_N3: return n3 == N3_FIELD_DAY || n3 == N3_FIELD_DAY_2 || n3 == N3_WSPR;
            case I3_RTTY, I3_EU_VHF: return true;
            case I3_NONSTANDARD:                              // the callsign follows a hash; blanks can be on either side of it
                long call = number(bits, HASH12, CALL58_BITS);
                return call >= CALL58_LONG && call%HASH_CHARS.length() != 0;
            case I3_STANDARD: return first || second || rogerGrid;
            default: return first && second || rogerGrid;
        }
    }

    private static int i3(byte[] bits) { return new BitReader(bits, I3_BIT).get(TYPE_BITS); }
    private static int n3(byte[] bits) { return new BitReader(bits, N3_BIT).get(TYPE_BITS); }

    // ---- callsigns -------------------------------------------------------------------------

    /** The base callsign of a possibly compound one, or null if it is not a valid callsign. */
    static String baseCall(String word) {
        if (word.isEmpty() || word.length() > CALL_LEN || !all(word, c -> NOT_IN_CALLS.indexOf(c) < 0)) return null;
        int slash = word.indexOf('/');
        String call = word;
        if (slash < 0) {
            if (word.length() > BASE_CALL_LEN) return null;
        } else {
            String before = word.substring(0, slash), after = word.substring(slash + 1);
            if (Math.max(before.length(), after.length()) > BASE_CALL_LEN) return null;
            if (!before.isEmpty() && !after.isEmpty()) call = before.length() <= after.length() ? after : before;
        }
        // a letter among the first two, a digit second or third, then 1 to 3 letters
        if (call.length() < MIN_CALL_LEN || !(isLetter(call.charAt(0)) || isLetter(call.charAt(1)))) return null;
        if (call.charAt(0) == 'Q' && !call.equals(PLACEHOLDER_CALL)) return null;
        int area = isDigit(call.charAt(CALL_AREA_MAX - 1)) ? CALL_AREA_MAX : isDigit(call.charAt(CALL_AREA_MIN - 1)) ? CALL_AREA_MIN : 0;
        int letters = call.length() - area;
        return area > 0 && letters >= 1 && letters <= CALL_SUFFIX_MAX && all(call.substring(area), MessageText::isLetter) ? call : null;
    }

    private static boolean isCall(String word) { return baseCall(word) != null; }

    /** Where the area digit is, if the callsign fits the 28-bit form, else 0 (counted from 1). */
    private static int standardArea(String call) {
        int area = call.length();
        while (area >= CALL_AREA_MIN && !isDigit(call.charAt(area - 1))) area--;
        if (area < CALL_AREA_MIN || area > CALL_AREA_MAX) return 0;
        String prefix = call.substring(0, area - 1), suffix = call.substring(area);
        return prefix.chars().noneMatch(MessageText::isLetter) || prefix.chars().filter(MessageText::isDigit).count() >= area - 1
            || suffix.chars().filter(MessageText::isLetter).count() > CALL_SUFFIX_MAX ? 0 : area;
    }

    /** Can the callsign be sent in full in a standard message? */
    static boolean isStandardCall(String call) { return standardArea(call) > 0; }

    /** The number whose digits are the places of the characters in the alphabets. */
    private static int pack(String text, String... alphabets) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) {
            String a = alphabets[Math.min(i, alphabets.length - 1)];
            n = n*a.length() + a.indexOf(text.charAt(i));
        }
        return n;
    }
    private static String unpack(int n, int length, String... alphabets) {
        char[] text = new char[length];
        for (int i = length - 1; i >= 0; i--) {
            String a = alphabets[Math.min(i, alphabets.length - 1)];
            text[i] = a.charAt(i > 0 ? n%a.length() : n);
            n /= a.length();
        }
        return new String(text).strip();
    }

    /** A callsign, &lt;callsign>, CQ, DE, QRZ or CQ_ with a modifier as a 28-bit number. */
    private static int packCall(String word, Callsigns calls) {
        switch (word) {
            case WORD_DE: return TOKEN_DE;
            case WORD_QRZ: return TOKEN_QRZ;
            case WORD_CQ: return TOKEN_CQ;
            default: break;
        }
        if (word.startsWith(WORD_CQ_MOD)) {
            String what = word.substring(WORD_CQ_MOD.length());
            if (what.matches(CQ_NUM_FORM)) return TOKEN_CQ_NUM + Integer.parseInt(what);
            if (what.matches(CQ_ABC_FORM)) return TOKEN_CQ_ABC + pack(" ".repeat(CQ_ABC_LEN - what.length()) + what, CALL_CHARS_4);
        }
        calls.add(word);
        if (isHashed(word)) return TOKENS + Callsigns.hash(inBrackets(word), HASH22);
        int area = standardArea(word);
        if (area == 0) return TOKENS + Callsigns.hash(word, HASH22);
        String six = cut(format("%-6s", area == CALL_AREA_MIN ? " " + word : word), BASE_CALL_LEN);
        return TOKENS + HASHES + pack(six, CALL_ALPHABETS);
    }

    /** The reverse; null if the number stands for no callsign. */
    private static String unpackCall(int n, Callsigns calls) {
        if (n == TOKEN_DE) return WORD_DE;
        if (n == TOKEN_QRZ) return WORD_QRZ;
        if (n == TOKEN_CQ) return WORD_CQ;
        if (n <= TOKEN_CQ_NUM_LAST) return WORD_CQ_MOD + format("%03d", n - TOKEN_CQ_NUM);
        String call;
        if (n <= TOKEN_CQ_ABC_LAST) {
            call = unpack(n - TOKEN_CQ_ABC, CQ_ABC_LEN, CALL_CHARS_4);
            return call.contains(" ") ? null : WORD_CQ_MOD + call;
        }
        if (n < TOKENS + HASHES) return calls.find(n - TOKENS, HASH22);
        call = unpack(n - TOKENS - HASHES, BASE_CALL_LEN, CALL_ALPHABETS);
        return call.contains(" ") ? null : call;
    }

    // ---- locators --------------------------------------------------------------------------

    private static int packGrid4(String g) {
        return (((g.charAt(0) - 'A')*GRID_FIELDS + g.charAt(1) - 'A')*DIGIT_BASE + g.charAt(2) - '0')*DIGIT_BASE + g.charAt(3) - '0';
    }
    private static int packGrid6(String g) { return (packGrid4(g)*SUBSQUARES + g.charAt(4) - 'A')*SUBSQUARES + g.charAt(5) - 'A'; }

    /** A locator, or null if the number is too large. */
    private static String unpackGrid4(int n) {
        int square = n%(DIGIT_BASE*DIGIT_BASE), fields = n/(DIGIT_BASE*DIGIT_BASE);
        return fields < GRID_FIELDS*GRID_FIELDS ? format("%c%c%02d", letter(fields/GRID_FIELDS), letter(fields%GRID_FIELDS), square) : null;
    }
    /** size: SUBSQUARES, or SUBSQUARES_OPT if the last two letters can be missing */
    private static String unpackGrid6(int n, int size) {
        String grid = unpackGrid4(n/(size*size));
        int a = n/size%size, b = n%size;
        return grid == null || (a == SUBSQUARES && b == SUBSQUARES) ? grid : grid + letter(a) + letter(b);
    }

    // ---- free text -------------------------------------------------------------------------

    private static byte[] packText(String text) {
        BigInteger n = BigInteger.ZERO;
        for (char c : cut(text, FREE_TEXT_LEN).stripTrailing().toCharArray()) {
            n = n.multiply(FREE_TEXT_BASE).add(BigInteger.valueOf(Math.max(FREE_TEXT_CHARS.indexOf(c), 0)));
        }
        int high = N3_BIT - Integer.SIZE;                     // the number has 71 bits
        return new BitWriter().put(high, n.shiftRight(Integer.SIZE).longValue()).put(Integer.SIZE, n.longValue()).type(I3_N3, N3_FREE_TEXT);
    }
    private static String unpackText(byte[] bits) {
        BigInteger n = BigInteger.ZERO;
        for (int i = 0; i < N3_BIT; i++) if (bits[i] != 0) n = n.setBit(N3_BIT - 1 - i);
        char[] text = new char[FREE_TEXT_LEN];
        for (int i = FREE_TEXT_LEN - 1; i >= 0; i--) {
            BigInteger[] parts = n.divideAndRemainder(FREE_TEXT_BASE);
            text[i] = FREE_TEXT_CHARS.charAt(parts[1].intValue());
            n = parts[0];
        }
        return new String(text).strip();
    }

    // ---- packing, one method per type of message -------------------------------------------
    // Each returns the bits, or null if the words do not have its form.

    /** K1ABC RR73; W9XYZ &lt;KH1/KH7Z> -08 */
    private static byte[] packDxpedition(String[] w, Callsigns calls) {
        if (w.length != DXP_WORDS || !w[1].equals(WORD_RR73_NEXT) || !isHashed(w[3]) || !w[3].contains(">") || !isInteger(w[4])) return null;
        if (!isCall(w[0]) || !isCall(w[2])) return null;
        long n = Math.min(Math.max((Long.parseLong(w[4]) + DXP_REPORT_OFFSET)/2, 0), DXP_REPORT_MAX);
        int a = packCall(w[0], calls), b = packCall(w[2], calls);
        calls.add(w[3]);
        return new BitWriter().put(CALL_BITS, a).put(CALL_BITS, b).put(HASH10, Callsigns.hash(inBrackets(w[3]), HASH10))
            .put(DXP_REPORT_BITS, n).type(I3_N3, N3_DXPEDITION);
    }

    /** W9XYZ K1ABC R 17B EMA */
    private static byte[] packFieldDay(String[] w, Callsigns calls) {
        if (w.length < FD_WORDS_MIN || w.length > FD_WORDS_MAX || !isCall(w[0]) || !isCall(w[1])) return null;
        boolean roger = w[2].equals(WORD_R);
        int section = SECTION_NAMES.indexOf(w[w.length - 1]) + 1;
        String entry = w[w.length - 2];
        if (section == 0 || roger != (w.length == FD_WORDS_MAX) || !entry.matches(FD_ENTRY_FORM)) return null;
        int tx = Integer.parseInt(entry.substring(0, entry.length() - 1));
        if (tx < 1 || tx > FD_TX_MAX) return null;
        boolean many = tx > FD_TX_PER_TYPE;
        return new BitWriter().put(CALL_BITS, packCall(w[0], calls)).put(CALL_BITS, packCall(w[1], calls)).put(roger)
            .put(FD_TX_BITS, tx - 1 - (many ? FD_TX_PER_TYPE : 0)).put(FD_CLASS_BITS, end(entry) - 'A').put(FD_SECTION_BITS, section)
            .type(I3_N3, many ? N3_FIELD_DAY_2 : N3_FIELD_DAY);
    }

    /** 123456789ABCDEF012 */
    private static byte[] packTelemetry(String text) {
        if (!text.matches(TELEMETRY_FORM)) return null;
        String digits = "0".repeat(TELEMETRY_DIGITS - text.length()) + text;
        BitWriter bits = new BitWriter();
        for (int i = 0; i < TELEMETRY_BITS.length; i++) {
            int group = Integer.parseInt(digits.substring(i*TELEMETRY_GROUP, (i + 1)*TELEMETRY_GROUP), HEX_BASE);
            if (group >= 1 << TELEMETRY_BITS[i]) return null;
            bits.put(TELEMETRY_BITS[i], group);
        }
        return bits.type(I3_N3, N3_TELEMETRY);
    }

    /** K1ABC FN42 37, PJ4/K1ABC 37 or K1ABC/VE3 37 */
    private static byte[] packWspr(String[] w, Callsigns calls) {
        if (w.length < WSPR_WORDS || w.length > WSPR_WORDS_GRID || !w[w.length - 1].matches(WSPR_DBM_FORM)) return null;
        int dbm = (int)(WSPR_DBM_SCALE*Math.min(Integer.parseInt(w[w.length - 1]), WSPR_DBM_MAX) + 0.5);
        if (w.length == WSPR_WORDS_GRID) {
            if (w[0].length() < MIN_CALL_LEN || w[0].length() > BASE_CALL_LEN || !isGrid4(w[1])) return null;
            return new BitWriter().put(CALL_BITS, packCall(w[0], calls)).put(GRID4_BITS, packGrid4(w[1])).put(WSPR_DBM_BITS, dbm).type(I3_N3, N3_WSPR);
        }
        if (w[0].length() < WSPR_CALL_MIN || w[0].length() > WSPR_CALL_MAX || !w[0].matches(WSPR_CALL_FORM)) return null;
        String call = baseCall(w[0]), before = w[0].substring(0, w[0].indexOf('/')), after = w[0].substring(before.length() + 1);
        if (call == null) return null;
        int affix;
        if (after.length() == WSPR_AFFIX_LEN && !isDigit(end(after))) return null;
        if (before.length() <= WSPR_AFFIX_LEN) affix = pack(before, CALL_CHARS_2);
        else if (after.length() <= WSPR_SUFFIX_2_LEN) affix = WSPR_PREFIXES + pack(after, CALL_CHARS_2);
        else if (after.length() == WSPR_AFFIX_LEN) affix = WSPR_PREFIXES + pack(after, CALL_CHARS_2, CALL_CHARS_2, CALL_CHARS_3);
        else return null;
        return new BitWriter().put(CALL_BITS, packCall(call, calls)).put(WSPR_PREFIX_BITS, affix).put(WSPR_DBM_BITS, dbm).put(true).type(I3_N3, N3_WSPR);
    }

    private static boolean hasAffix(String word, String affix) { return word.length() >= MIN_CALL_LEN + affix.length() && word.endsWith(affix); }

    /** CQ K1ABC FN42, K1ABC W9XYZ R-09, K1ABC/P &lt;PJ4/W9XYZ> RR73 and so on */
    private static byte[] packStandard(String[] w, Callsigns calls) {
        if (w.length < STD_WORDS_MIN || w.length > STD_WORDS_MAX) return null;
        String last = w[w.length - 1];
        boolean token = isToken(w[0]) || w[0].startsWith(WORD_CQ_MOD), roger = false;
        for (int i = 0; i < 2; i++) if (!(i == 0 && token) && !(isHashed(w[i]) && w[i].indexOf('>') >= HASHED_MIN_LEN - 1) && !isCall(w[i])) return null;
        if ((isHashed(w[0]) && w[1].contains("/")) || (isHashed(w[1]) && w[0].contains("/"))) return null;
        if (w.length == STD_WORDS_MAX && !w[2].equals(WORD_R)) return null;
        long end;
        if (w.length == STD_WORDS_MIN) {
            if (w[1].contains("/")) return null;
            end = MAX_GRID4 + REPORT_BLANK;
        } else if (startsWithGrid(last)) {
            roger = w[2].equals(WORD_R);                         // RR73 is sent as a locator, too
            end = packGrid4(last);
        } else if (last.matches(REPORT_FORM)) {
            roger = last.startsWith(WORD_R);
            String number = roger ? last.substring(1) : last;
            if (!isInteger(number)) return null;
            long db = Long.parseLong(number);
            if (db >= REPORT_WRAP_MIN && db <= REPORT_WRAP_MAX) db += REPORT_WRAP;
            end = MAX_GRID4 + REPORT_OFFSET + db;
        } else if (last.equals(WORD_RRR)) end = MAX_GRID4 + REPORT_RRR;
        else if (last.equals(WORD_73)) end = MAX_GRID4 + REPORT_73;
        else return null;
        boolean portable = hasAffix(w[0], SUFFIX_P) || hasAffix(w[1], SUFFIX_P);
        BitWriter bits = new BitWriter();
        for (int i = 0; i < 2; i++) {
            bits.put(CALL_BITS, packCall((token && i == 0) || isHashed(w[i]) ? w[i] : baseCall(w[i]), calls))
                .put(hasAffix(w[i], SUFFIX_P) || hasAffix(w[i], SUFFIX_R));
        }
        return bits.put(roger).put(GRID4_BITS, end).type(portable ? I3_STANDARD_P : I3_STANDARD);
    }

    /** TU; W9XYZ K1ABC R 579 MA or W9XYZ G8ABC 559 0013 */
    private static byte[] packRtty(String[] words, Callsigns calls) {
        if (words.length < RTTY_WORDS || words.length > RTTY_WORDS_MAX) return null;
        boolean thanks = words[0].equals(WORD_TU);
        String[] w = thanks ? Arrays.copyOfRange(words, 1, words.length) : words;
        boolean roger = w[2].equals(WORD_R);
        if (w.length != RTTY_WORDS + (roger ? 1 : 0) || !isCall(w[0]) || !isCall(w[1]) || !w[w.length - 2].matches(RTTY_REPORT_FORM)) return null;
        String exchange = w[w.length - 1];
        int state = STATE_NAMES.indexOf(exchange) + 1;
        long serial = isInteger(exchange) ? Long.parseLong(exchange) : 0;
        if (state == 0 && serial <= 0) return null;
        int report = Math.min(Math.max((Integer.parseInt(w[w.length - 2]) - RTTY_REPORT_BASE)/RTTY_REPORT_STEP, 0), RTTY_REPORT_MAX);
        return new BitWriter().put(thanks).put(CALL_BITS, packCall(w[0], calls)).put(CALL_BITS, packCall(w[1], calls)).put(roger)
            .put(RTTY_REPORT_BITS, report).put(RTTY_EXCH_BITS, state > 0 ? RTTY_STATE_BASE + state : serial).type(I3_RTTY);
    }

    private static String bare(String word) { return isHashed(word) && word.length() > 1 ? word.substring(1, word.length() - 1) : word; }

    /** CQ PJ4/K1ABC, &lt;W9XYZ> PJ4/K1ABC RRR or PJ4/K1ABC &lt;W9XYZ> 73 */
    private static byte[] packNonstandard(String[] w, Callsigns calls) {
        if (w.length < NONSTD_WORDS_MIN || w.length > NONSTD_WORDS_MAX) return null;
        boolean cq = w[0].equals(WORD_CQ);
        if (cq ? w.length > NONSTD_WORDS_MIN || w[1].length() < NONSTD_CQ_MIN : !isHashed(w[0]) && !isHashed(w[1])) return null;
        int end = cq ? 0 : Arrays.asList(NONSTD_ENDS).indexOf(w.length > NONSTD_WORDS_MIN ? " " + w[2] : "");
        String first = bare(w[0]), second = bare(w[1]);
        if (end < 0 || (first.equals(baseCall(first)) && second.equals(baseCall(second)))) return null;
        boolean flip = !cq && !isHashed(w[0]);
        String full = flip ? first : second, other = w[flip ? 1 : 0];
        if (full.isEmpty() || full.length() > CALL_LEN || !all(full, c -> c != ' ' && HASH_CHARS.indexOf(c) >= 0)) return null;
        long n = 0;
        for (char c : full.toCharArray()) n = n*HASH_CHARS.length() + HASH_CHARS.indexOf(c);
        calls.add(cq ? w[1] : other);
        return new BitWriter().put(HASH12, cq ? 0 : Callsigns.hash(inBrackets(other), HASH12)).put(CALL58_BITS, n).put(flip)
            .put(NONSTD_REPORT_BITS, end).put(cq).type(I3_NONSTANDARD);
    }

    /** &lt;PA3XYZ> &lt;G4ABC/P> R 590003 IO91NP */
    private static byte[] packEuVhf(String[] w, Callsigns calls) {
        if (w.length < VHF_WORDS_MIN || w.length > VHF_WORDS_MAX) return null;
        boolean roger = w[2].equals(WORD_R);
        String number = w[w.length - 2], grid = w[w.length - 1];
        if (w.length != (roger ? VHF_WORDS_MAX : VHF_WORDS_MIN) || !isHashed(w[0]) || !isHashed(w[1]) || !isInteger(number) || !isGrid6(grid)) return null;
        long exchange = Long.parseLong(number);
        if (exchange < VHF_EXCH_MIN || exchange > VHF_EXCH_MAX) return null;
        calls.add(w[1]);
        calls.add(w[0]);                                      // last: it is the one with the short hash
        return new BitWriter().put(HASH12, Callsigns.hash(inBrackets(w[0]), HASH12)).put(HASH22, Callsigns.hash(inBrackets(w[1]), HASH22))
            .put(roger).put(VHF_REPORT_BITS, exchange/VHF_EXCH_DIV - VHF_REPORT_BASE).put(VHF_SERIAL_BITS, Math.min(exchange%VHF_EXCH_DIV, VHF_SERIAL_MAX))
            .put(GRID6_BITS, packGrid6(grid)).type(I3_EU_VHF);
    }

    private static String[] words(String text) { return Arrays.stream(text.split(" ")).filter(word -> !word.isEmpty()).toArray(String[]::new); }

    /** The text as it is sent: in capitals, with single spaces. */
    static String clean(String message) { return String.join(" ", words(message)).toUpperCase(Locale.ROOT); }

    /** The 77 bits of a message. Text that has no other form becomes free text of 13 characters. Callsigns in it are added to
     * calls. */
    static byte[] pack(String message, Callsigns calls) {
        String text = cut(clean(message), MSG_LEN).stripTrailing();
        String[] w = words(text);
        for (int i = 0; i < w.length; i++) w[i] = cut(w[i], WORD_LEN);
        boolean special = w.length > 0 && isToken(w[0]);
        if (w.length >= 3 && w[0].equals(WORD_CQ) && isCall(w[2])) {
            w = Arrays.copyOfRange(w, 1, w.length);
            w[0] = cut(WORD_CQ_MOD + w[0], WORD_LEN);
        }
        byte[] bits = null;
        if (!special) {
            bits = packDxpedition(w, calls);
            if (bits == null) bits = packFieldDay(w, calls);
            if (bits == null) bits = packTelemetry(text);
        }
        if (bits == null) bits = packWspr(w, calls);
        if (bits == null) bits = packStandard(w, calls);
        if (bits == null) bits = packRtty(w, calls);
        if (bits == null) bits = packNonstandard(w, calls);
        if (bits == null) bits = packEuVhf(w, calls);
        return bits == null ? packText(text) : bits;
    }

    // ---- unpacking -------------------------------------------------------------------------

    /** The text of 77 received bits, or null if they are no valid message. Callsigns are looked up in calls.
     *
     * @param learn also add the callsigns to them
     * @param myCall your callsign, or ""
     * @param hisCall that of the other station, or "" */
    static String unpack(byte[] bits, Callsigns calls, boolean learn, String myCall, String hisCall) {
        BitReader r = new BitReader(bits, 0);
        String text = switch (i3(bits)) {
            case I3_N3 -> switch (n3(bits)) {
                case N3_FREE_TEXT -> unpackText(bits);
                case N3_DXPEDITION -> unpackDxpedition(r, calls, hisCall);
                case N3_FIELD_DAY -> unpackFieldDay(r, calls, 1);
                case N3_FIELD_DAY_2 -> unpackFieldDay(r, calls, 1 + FD_TX_PER_TYPE);
                case N3_TELEMETRY -> unpackTelemetry(r);
                case N3_WSPR -> unpackWspr(bits, r, calls, learn);
                default -> null;
            };
            case I3_STANDARD -> unpackStandard(r, calls, learn, myCall, SUFFIX_R);
            case I3_STANDARD_P -> unpackStandard(r, calls, learn, myCall, SUFFIX_P);
            case I3_RTTY -> unpackRtty(r, calls);
            case I3_NONSTANDARD -> unpackNonstandard(r, calls, learn, myCall, hisCall);
            case I3_EU_VHF -> unpackEuVhf(r, calls, myCall);
            default -> null;
        };
        if (text == null || text.startsWith(BAD_CQ)) return null;
        if (n3(bits) == N3_FREE_TEXT && i3(bits) == I3_N3 && text.isEmpty()) return null;
        return cut(text, MSG_LEN).stripTrailing();
    }

    private static boolean isToken(String call) { return call.equals(WORD_DE) || call.equals(WORD_QRZ) || call.equals(WORD_CQ); }
    private static boolean isHashOf(String call, int hash, int size) { return call.length() >= MIN_CALL_LEN && hash == Callsigns.hash(call, size); }

    private static String unpackDxpedition(BitReader r, Callsigns calls, String hisCall) {
        String a = unpackCall(r.get(CALL_BITS), calls), b = unpackCall(r.get(CALL_BITS), calls);
        int hash = r.get(HASH10), db = 2*r.get(DXP_REPORT_BITS) - DXP_REPORT_OFFSET;
        if (a == null || b == null || isToken(a) || isToken(b)) return null;
        return a + " " + WORD_RR73_NEXT + " " + b + " " + (isHashOf(hisCall, hash, HASH10) ? "<" + hisCall + ">" : calls.find(hash, HASH10)) + " " + report(db);
    }

    private static String unpackFieldDay(BitReader r, Callsigns calls, int leastTx) {
        String a = unpackCall(r.get(CALL_BITS), calls), b = unpackCall(r.get(CALL_BITS), calls);
        boolean roger = r.getFlag();
        int tx = r.get(FD_TX_BITS) + leastTx, kind = r.get(FD_CLASS_BITS), section = r.get(FD_SECTION_BITS);
        if (a == null || b == null || isToken(a) || isToken(b) || section < 1 || section > SECTION_NAMES.size()) return null;
        return a + " " + b + " " + (roger ? WORD_R_SP : "") + tx + letter(kind) + " " + SECTION_NAMES.get(section - 1);
    }

    private static String unpackTelemetry(BitReader r) {
        StringBuilder text = new StringBuilder();
        for (int width : TELEMETRY_BITS) text.append(format("%06X", r.get(width)));
        return text.toString().replaceFirst("^0+", "");
    }

    private static String unpackWspr(byte[] bits, BitReader r, Callsigns calls, boolean learn) {
        boolean first = bits[WSPR_KIND_BIT] != 0, second = bits[WSPR_KIND_BIT + 1] != 0;
        if (first && !second) {                               // <PJ4/K1ABC> FK52UD
            String hashed = calls.find(r.get(HASH22), HASH22), square = unpackGrid6(r.get(GRID6_BITS), SUBSQUARES_OPT);
            return square == null ? null : hashed + " " + square;
        }
        String call = unpackCall(r.get(CALL_BITS), calls);
        if (call == null) return null;
        if (!first && !second) {                              // K1ABC FN42 37
            String grid = unpackGrid4(r.get(GRID4_BITS));
            if (grid == null) return null;
            if (learn) calls.add(call);
            return call + " " + grid + " " + unpackPower(r);
        }
        int affix = r.get(WSPR_PREFIX_BITS);                  // PJ4/K1ABC 37 or K1ABC/VE3 37
        String full;
        if (affix < WSPR_PREFIXES) full = unpackAffix(affix, 1) + "/" + call;
        else {
            affix -= WSPR_PREFIXES;
            if (affix >= ALNUM_BASE*ALNUM_BASE*DIGIT_BASE) return null;
            full = call + "/" + (affix < ALNUM_BASE*ALNUM_BASE ? unpackAffix(affix, 1) : unpackAffix(affix/DIGIT_BASE, WSPR_SUFFIX_2_LEN) + affix%DIGIT_BASE);
        }
        if (learn) calls.add(full);
        return full + " " + unpackPower(r);
    }

    private static int unpackPower(BitReader r) { return (int)(r.get(WSPR_DBM_BITS)/WSPR_DBM_SCALE + 0.5); }

    private static String unpackAffix(int n, int least) {
        StringBuilder text = new StringBuilder();
        for (; n > 0 || text.length() < least; n /= ALNUM_BASE) text.insert(0, CALL_CHARS_2.charAt(n%ALNUM_BASE));
        return text.toString();
    }

    private static String unpackStandard(BitReader r, Callsigns calls, boolean learn, String myCall, String affix) {
        List<String> words = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            int n = r.get(CALL_BITS);
            boolean hasAffix = r.getFlag();
            String call = i == 0 && isHashOf(myCall, n - TOKENS, HASH22) ? "<" + myCall + ">" : unpackCall(n, calls);
            if (call == null || i > 0 && n < TOKENS) return null; // CQ, DE or QRZ where the sender should be
            if (i == 0 && call.startsWith(WORD_CQ_MOD)) call = WORD_CQ_SP + call.substring(WORD_CQ_MOD.length());
            if (!isHashed(call) && !call.equals(WORD_DE) && !call.equals(WORD_CQ) && !call.startsWith(WORD_CQ_SP)) {
                if (hasAffix) call += affix;
                if (learn) calls.add(call);
            }
            words.add(call);
        }
        boolean roger = r.getFlag(), cq = words.get(0).equals(WORD_CQ) || words.get(0).startsWith(WORD_CQ_SP);
        int end = r.get(GRID4_BITS);
        if (end <= MAX_GRID4) {
            String grid = unpackGrid4(end);
            if (grid == null || (cq && roger)) return null;
            words.add(roger ? WORD_R_SP + grid : grid);
        } else {
            end -= MAX_GRID4;
            if (cq && end >= REPORT_RRR) return null;
            if (end >= REPORT_FIRST) {
                end -= REPORT_OFFSET;
                if (end > REPORT_MAX) end -= REPORT_WRAP;
                words.add((roger ? WORD_R : "") + report(end));
            } else if (end != REPORT_BLANK) words.add(end == REPORT_RRR ? WORD_RRR : end == REPORT_RR73 ? WORD_RR73 : WORD_73);
        }
        return String.join(" ", words);
    }

    private static String unpackRtty(BitReader r, Callsigns calls) {
        boolean thanks = r.getFlag();
        String a = unpackCall(r.get(CALL_BITS), calls);
        int sender = r.get(CALL_BITS);
        String b = sender < TOKENS ? null : unpackCall(sender, calls);
        boolean roger = r.getFlag();
        int report = RTTY_REPORT_BASE + RTTY_REPORT_STEP*r.get(RTTY_REPORT_BITS), n = r.get(RTTY_EXCH_BITS), state = n - RTTY_STATE_BASE - 1;
        if (a == null || b == null) return null;
        String text = (thanks ? WORD_TU_SP : "") + a + " " + b + (roger ? " " + WORD_R : "");
        if (state >= 0 && state < STATE_NAMES.size()) return text + " " + report + " " + STATE_NAMES.get(state);
        return n >= 1 && n < RTTY_STATE_BASE ? format("%s %d %04d", text, report, n) : text;
    }

    private static String unpackNonstandard(BitReader r, Callsigns calls, boolean learn, String myCall, String hisCall) {
        int hash = r.get(HASH12);
        long n = r.getLong(CALL58_BITS);
        char[] letters = new char[CALL_LEN];
        for (int i = CALL_LEN - 1; i >= 0; i--, n /= HASH_CHARS.length()) letters[i] = HASH_CHARS.charAt((int)(n%HASH_CHARS.length()));
        String full = new String(letters).strip(), other = calls.find(hash, HASH12);
        boolean flip = r.getFlag();
        String end = NONSTD_ENDS[r.get(NONSTD_REPORT_BITS)];
        boolean cq = r.getFlag();
        if (learn) calls.add(full);
        if (!flip && isHashOf(myCall, hash, HASH12) && (other.equals(UNKNOWN_CALL) || full.equals(hisCall))) other = "<" + myCall + ">";
        if (cq) return WORD_CQ_SP + (flip ? other : full);
        return (flip ? full + " " + other : other + " " + full) + end;
    }

    private static String unpackEuVhf(BitReader r, Callsigns calls, String myCall) {
        int hash12 = r.get(HASH12), hash22 = r.get(HASH22);
        boolean roger = r.getFlag();
        int report = VHF_REPORT_BASE + r.get(VHF_REPORT_BITS), serial = r.get(VHF_SERIAL_BITS), grid = r.get(GRID6_BITS);
        if (grid >= MAX_GRID6) return null;
        String a = isHashOf(myCall, hash12, HASH12) ? "<" + myCall + ">" : calls.find(hash12, HASH12);
        return format("%s %s %s%d%04d %s", a, calls.find(hash22, HASH22), roger ? WORD_R_SP : "", report, serial, unpackGrid6(grid, SUBSQUARES));
    }

    // ---- a-priori information --------------------------------------------------------------

    /** What is known about messages from the state of the contact. */
    static List<CandidateDecoder.Apriori> known(String myCall, String hisCall, int qsoState) {
        Callsigns calls = new Callsigns();
        List<CandidateDecoder.Apriori> list = new ArrayList<>();
        // as they are sent: a callsign that does not fit the standard form is hashed
        String start = (isStandardCall(myCall) ? myCall : "<" + myCall + ">") + " " + (hisCall.isEmpty() ? AP_DUMMY_CALL : hisCall) + " ";
        for (int type : AP_TYPES[qsoState]) {
            boolean needsHim = type != AP_CQ && type != AP_MYCALL;
            String message = type == AP_CQ ? ANY_CQ : start + (type == AP_73 ? WORD_73 : type == AP_RR73 ? WORD_RR73 : WORD_RRR);
            if (type != AP_CQ && (myCall.isEmpty() || i3(pack(start + WORD_RRR, calls)) != I3_STANDARD)) continue;
            if (needsHim && !isCall(hisCall)) continue;
            int first = type == AP_CQ || type == AP_MYCALL ? AP_CALL_BITS : type == AP_BOTH_CALLS ? 2*AP_CALL_BITS : MSG_BITS;
            byte[] known = new byte[LDPC_N];
            for (int i = 0; i < MSG_BITS; i++) if (i < first || i >= I3_BIT) known[i] = 1;
            byte[] bits = pack(message, calls);
            if (type == AP_RR73_REPORT) bits[I3_BIT - 1] = 1; // the number after that of RRR
            list.add(new CandidateDecoder.Apriori(type == AP_RR73_REPORT ? AP_RR73 : type, bits, known));
        }
        return list;
    }
}
