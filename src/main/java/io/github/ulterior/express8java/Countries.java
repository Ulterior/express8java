// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The countries of the file cty.dat, https://www.country-files.com
 *
 * <p>The search is that of WSJT-X and of https://github.com/Ulterior/Callsign-lookup: a callsign that the file lists by itself, or
 * else the longest prefix that fits. */
public final class Countries {
    private static final Pattern MARKS = Pattern.compile(CTY_MARKS_FORM), NUMBER = Pattern.compile(CTY_NUMBER_FORM);
    private static final Pattern CALLSIGN = Pattern.compile(CTY_CALL_FORM), NOWHERE = Pattern.compile(CTY_NOWHERE_FORM);
    private static final Pattern NO_PREFIX = Pattern.compile(CTY_NO_PREFIX_FORM), GUANTANAMO = Pattern.compile(CTY_GUANTANAMO_FORM);

    /** marks: behind the prefix, for values that differ from its country:
     * (CQ zone) [ITU zone] &lt;latitude/longitude&gt; {continent} ~hours behind UTC~ */
    private record Entry(Country country, String marks) { }

    private final Map<String, Entry> entries = new HashMap<>();   // prefix, or = and a callsign

    /** Reads the content of a cty.dat.
     *
     * @param text the content of the file
     * @throws IllegalArgumentException if it is something else */
    public Countries(String text) {
        for (String part : text.split(CTY_COUNTRY_END)) {
            String[] fields = part.split(CTY_FIELD_END);
            if (fields.length <= CTY_FIELDS) continue;
            for (int i = 0; i < fields.length; i++) fields[i] = fields[i].strip();
            boolean waeOnly = fields[7].startsWith(CTY_WAE);
            String prefix = waeOnly ? fields[7].substring(CTY_WAE.length()) : fields[7];
            Country country = new Country(fields[0], prefix, fields[3], (int)number(fields[1]), (int)number(fields[2]), number(fields[4]),
                0 - number(fields[5]), 0 - number(fields[6]), waeOnly);
            for (String entry : fields[CTY_FIELDS].split(CTY_PREFIX_END)) {
                String[] both = MARKS.split(entry.strip(), 2);
                if (!both[0].isEmpty()) entries.put(both[0], new Entry(country, both.length > 1 ? both[1] : ""));
            }
        }
        if (entries.isEmpty()) throw new IllegalArgumentException("not a cty.dat");
    }

    /** Reads a cty.dat.
     *
     * @param file the file
     * @return its countries
     * @throws IllegalArgumentException if it is something else
     * @throws IOException if it cannot be read */
    public static Countries read(Path file) throws IOException { return new Countries(Files.readString(file, StandardCharsets.ISO_8859_1)); }

    /** The number at the start of a text. */
    private static double number(String text) {
        Matcher number = NUMBER.matcher(text);
        if (!number.lookingAt()) return 0;
        try {
            return Double.parseDouble(number.group());
        } catch (NumberFormatException error) {
            return 0;
        }
    }

    /** Finds the country of a callsign.
     *
     * @param callsign in capital letters
     * @return its country, or nothing if it is in none, or unknown */
    public Optional<Country> find(String callsign) {
        if (callsign.length() > CTY_CALL_MAX || NOWHERE.matcher(callsign).matches()) return Optional.empty();
        Entry entry = entries.get(CTY_WHOLE + callsign);
        for (String part : countryParts(callsign)) if (entry == null) entry = byPrefix(part);
        return Optional.ofNullable(entry).map(Countries::withMarks);
    }

    private Entry byPrefix(String part) {
        String call = part.startsWith(CTY_GUANTANAMO) && !GUANTANAMO.matcher(part).matches() ? CTY_GUANTANAMO_OTHERS : part;
        Entry entry = null;
        for (int length = call.length(); entry == null && length > 0; length--) entry = entries.get(call.substring(0, length));
        return entry;
    }

    private static double marked(String marks, char mark, double usual) {
        int at = marks.indexOf(mark);
        return at < 0 ? usual : number(marks.substring(at + 1));
    }

    private static Country withMarks(Entry entry) {
        Country c = entry.country;
        String marks = entry.marks;
        if (marks.isEmpty()) return c;
        int brace = marks.indexOf('{') + 1;
        return new Country(c.name(), c.prefix(), brace == 0 ? c.continent() : marks.substring(brace, Math.min(brace + CTY_CONTINENT_LEN, marks.length())),
            (int)marked(marks, '(', c.cqZone()), (int)marked(marks, '[', c.ituZone()), marked(marks, '<', c.latitude()),
            0 - marked(marks, '/', 0 - c.longitude()), 0 - marked(marks, '~', 0 - c.utcOffset()), c.waeOnly());
    }

    /** The parts of a callsign that can tell the country, the likely one first: LY1H/P -&gt; LY1H, KH6/LY1H -&gt; KH6 LY1H. The second one is
     * for the case that the first is no prefix after all, as in W1MA/1MA. */
    private static List<String> countryParts(String callsign) {
        int slash = callsign.indexOf('/');
        if (slash < 0) return List.of(callsign);
        String left = callsign.substring(0, slash), right = callsign.substring(slash + 1);
        if (NO_PREFIX.matcher(right).matches()) return List.of(left);
        return right.length() >= left.length() ? List.of(left, right) : List.of(right, left);
    }

    private static boolean isCallsign(String word) { return CALLSIGN.matcher(word).matches(); }

    /** Finds the callsign of the station that sends a message: the second one, or the first after CQ.
     *
     * @param message decoded text
     * @return the callsign without &lt; and &gt;, or nothing if it is unknown */
    public static Optional<String> senderOf(String message) {
        String unknown = UNKNOWN_CALL.replaceAll("[<>]", "");
        String[] words = Arrays.copyOf(message.replaceAll("[<>]", "").strip().split(" +"), WORDS_MAX);
        for (int i = 0; i < words.length; i++) if (words[i] == null) words[i] = "";
        int first = words[0].equals(WORD_TU) ? 1 : 0;
        String one = words[first], two = words[first + 1], sender = "";
        if (words[1].equals(WORD_RR73_NEXT)) sender = words[3];      // K1ABC RR73; W9XYZ <KH1/KH7Z> -08: one station answers two
        else if (one.equals(WORD_CQ)) sender = two.equals(unknown) || isCallsign(two) ? two : words[first + 2];
        else if (one.equals(WORD_DE) || one.equals(WORD_QRZ) || one.equals(unknown) || isCallsign(one)) sender = two;
        return isCallsign(sender) ? Optional.of(sender) : Optional.empty();
    }
}
