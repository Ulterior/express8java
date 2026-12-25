// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The callsigns heard so far. FT8 sends some callsigns only as a hash of 10, 12 or 22 bits, which is resolved with this
 * table. */
public final class Callsigns {
    private record Entry(int hash, String call) { }

    private final Map<Integer, String> hash10 = new TreeMap<>(), hash12 = new TreeMap<>();
    private final List<Entry> hash22 = new ArrayList<>();     // the newest first

    /** Makes an empty table. */
    public Callsigns() { }

    /** Hash of a callsign. */
    static int hash(String call, int bits) {
        long n = 0;
        for (int i = 0; i < CALL_LEN; i++) n = HASH_CHARS.length()*n + (i < call.length() ? HASH_CHARS.indexOf(call.charAt(i)) : 0);
        return (int)(HASH_MULTIPLIER*n >>> Long.SIZE - bits);
    }

    private Map<Integer, String> table(int bits) { return bits == HASH10 ? hash10 : bits == HASH12 ? hash12 : null; }

    /** Returns the number of callsigns in the table.
     *
     * @return the number of callsigns */
    public int size() { return hash22.size(); }

    /** Remembers a callsign.
     *
     * @param call the callsign, which may stand in &lt; &gt; */
    public void add(String call) {
        if (call.startsWith(UNKNOWN_CALL)) return;
        if (call.startsWith("<")) call = call.substring(1);
        int end = call.indexOf('>');
        if (end >= 0) call = call.substring(0, end);
        call = call.stripTrailing();
        if (call.length() < MIN_CALL_LEN || call.charAt(0) == ' ') return;
        hash10.put(hash(call, HASH10), call);
        hash12.put(hash(call, HASH12), call);
        Entry entry = new Entry(hash(call, HASH22), call);
        int known = indexOf(entry.hash);
        if (known >= 0) {
            hash22.set(known, entry);
            return;
        }
        hash22.add(0, entry);
        if (hash22.size() > MAX_CALLS) hash22.remove(MAX_CALLS);
    }

    private int indexOf(int hash) {
        for (int i = 0; i < hash22.size(); i++) if (hash22.get(i).hash == hash) return i;
        return -1;
    }

    /** Looks a callsign up.
     *
     * @param hash the hash
     * @param bits its size: 10, 12 or 22
     * @return the callsign as &lt;CALL&gt;, or &lt;...&gt; if it is not known */
    public String find(int hash, int bits) {
        String call = null;
        if (bits == HASH22) {
            int known = indexOf(hash);
            if (known >= 0) call = hash22.get(known).call;
        } else if (table(bits) != null) call = table(bits).get(hash);
        return call == null ? UNKNOWN_CALL : "<" + call + ">";
    }

    /** The table as text, one entry per line: size of the hash, hash, callsign. It is the same format as that of express8c,
     * express8js and express8net. */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder(HASH_FILE_HEADER).append('\n');
        for (Entry entry : hash22) line(text, HASH22, entry.hash, entry.call);
        for (int bits : new int[] {HASH10, HASH12}) table(bits).forEach((hash, call) -> line(text, bits, hash, call));
        return text.toString();
    }

    private static void line(StringBuilder text, int bits, int hash, String call) {
        text.append(bits).append(' ').append(hash).append(' ').append(call).append('\n');
    }

    /** Reads a table made by toString. Replaces the 22-bit entries and adds to the others.
     *
     * @param text the table
     * @return how many entries were read */
    public int load(String text) {
        int count = 0;
        hash22.clear();
        for (String line : text.split("\n")) {
            String[] entry = line.strip().split("\\s+");
            if (entry.length < HASH_FILE_FIELDS || !entry[0].matches(HASH_FILE_NUMBER) || !entry[1].matches(HASH_FILE_NUMBER)) continue;    // also skips the header
            int bits = Integer.parseInt(entry[0]), hash = Integer.parseInt(entry[1]);
            String call = entry[2].substring(0, Math.min(entry[2].length(), WORD_LEN));
            if (bits == HASH22 && hash22.size() < MAX_CALLS) hash22.add(new Entry(hash, call));
            else if (table(bits) != null && hash < 1 << bits) table(bits).put(hash, call);
            else continue;
            count++;
        }
        return count;
    }
}
