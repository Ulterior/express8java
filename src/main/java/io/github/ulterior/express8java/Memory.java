// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What was heard in the last slots, to find messages that are expected from it. For a program that decodes slots that follow each other: make one, and give it to
 * every decoding, see {@link DecodeOptions#memory(Memory, long)}.
 *
 * <p>To read a message that can be anything, a signal has to be strong enough to tell its 91 bits. To tell whether a message that is
 * known already is there takes much less. So when the decoder is done with a slot and has subtracted all it has found, each station that was
 * heard at this time of the minute in the last 8 slots, and not now, is looked for in what is left, near its last frequency and
 * time, and on the frequency of its partner, where some go to call or to answer. These are the texts it may send:
 *
 * <ul><li>what it has sent already;
 * <li>to the stations it has called: RR73, 73, RRR, and R with a report if it has sent a locator, or another report if it has sent
 *     one, because it may have changed;
 * <li>CQ with its locator;
 * <li>to those that have just called it: RR73, 73, RRR, and a report.</ul>
 *
 * <p>What was found goes into the memory as well. A station that is not there any more is not found again, whatever the memory says. */
public final class Memory {
    /** Time: start in s from the beginning of the recording. */
    record Heard(Text text, float freq, float time) { }

    /** Where to look for a station. Moved: not where it was heard last, but on the frequency of a partner. */
    record Place(Heard last, float freq, boolean moved) {
        private boolean isOf(Text text) { return last.text.standard && last.text.from == text.from; }
    }

    /** A message that was found. Clear: how far above chance it is, in standard deviations. Match: share of the symbols that fit. Power: of the signal. */
    record Find(Text text, float freq, float time, float clear, float match, float power) { }

    /** What a station has sent to another one: does it get an R with a report next, or a report? */
    private static final class Partner { boolean asked, told; }

    private final Map<Long, List<Heard>> slots = new HashMap<>();

    /** Makes an empty memory. */
    public Memory() { }

    /** Forgets everything, for another receiver or band. */
    public void clear() { slots.clear(); }

    private List<Heard> heard(long slot) { return slots.getOrDefault(slot, List.of()); }

    /** Where to look for whom in this slot, when these signals were found. */
    List<Place> placesFor(long slot, List<Signal> signals) {
        List<Text> now = signals.stream().map(signal -> new Text(signal.bits(), signal.tones())).toList();
        List<Place> places = new ArrayList<>();
        for (int back = 2; back <= MEMORY_SLOTS; back += 2) { // each station as it was heard last
            for (Heard last : heard(slot - back)) {
                if (places.size() == MEMORY_STATIONS) break;
                if (places.stream().noneMatch(p -> last.text.hasSenderOf(p.last.text) && Math.abs(p.freq - last.freq) < MEMORY_NEAR)) places.add(new Place(last, last.freq, false));
            }
        }
        places.removeIf(place -> now.stream().anyMatch(place.last.text::hasSenderOf));
        for (Place place : List.copyOf(places)) addPartners(slot, place.last, places);
        return places;
    }

    /** Adds the frequencies where its partners were heard sending in the last slots: those it has called, and those that have called it. */
    private void addPartners(long slot, Heard last, List<Place> places) {
        Text text = last.text;
        if (!text.standard) return;
        for (int back = 1; back <= MEMORY_ANSWERS; back += 2) {
            for (Heard other : heard(slot - back)) {
                if (places.size() == MEMORY_STATIONS) return;
                if (!other.text.standard || other.text.from != text.to && other.text.to != text.from) continue;
                if (places.stream().noneMatch(p -> p.isOf(text) && Math.abs(p.freq - other.freq) <= MEMORY_DF*MEMORY_HZ)) places.add(new Place(last, other.freq, true));
            }
        }
    }

    /** What a station may send, and whether it is a report that it has not sent yet. In the order in which they were added. */
    private static final class Expected {
        final Map<Text, Boolean> texts = new LinkedHashMap<>();
        private final int type, me;

        Expected(int type, int me) {
            this.type = type;
            this.me = me;
        }
        void add(Text text, boolean report) { if (texts.size() < MEMORY_TEXTS) texts.putIfAbsent(text, report); }
        void add(int to, boolean roger, int end, boolean report) { add(Text.of(type, to, me, roger, end), report); }
        void addEnds(int to) { for (int end : Text.ends()) add(to, false, end, false); }
        void addReports(int to, boolean roger) { for (int db = MEMORY_REPORT_MIN; db <= MEMORY_REPORT_MAX; db++) add(to, roger, MAX_GRID4 + REPORT_OFFSET + db, true); }
    }

    /** What the station that was heard with this text may send, and whether that is a report that it has not sent yet. */
    Map<Text, Boolean> expect(long slot, Text last) {
        int me = last.from, locator = -1, cq = -1;
        Expected list = new Expected(last.type, me);
        if (!last.standard) {
            list.add(last, false);
            return list.texts;
        }
        Map<Integer, Partner> partners = new LinkedHashMap<>();
        for (int back = 2; back <= MEMORY_SLOTS; back += 2) { // what it has sent
            for (Heard heard : heard(slot - back)) {
                Text text = heard.text;
                if (!text.standard || text.from != me) continue;
                list.add(text, false);
                if (text.hasLocator()) locator = text.end;
                if (!text.isCall()) {
                    if (cq < 0) cq = text.to;
                    continue;
                }
                if (partners.size() == MEMORY_PARTNERS && !partners.containsKey(text.to)) continue;
                Partner partner = partners.computeIfAbsent(text.to, to -> new Partner());
                if (text.hasLocator() && back <= MEMORY_SLOTS/2 || text.hasReport() && text.roger) partner.asked = true;
                if (text.hasReport() && !text.roger) partner.told = true;
            }
        }
        partners.keySet().forEach(list::addEnds);
        if (locator >= 0) list.add(cq < 0 ? Text.CQ : cq, false, locator, false);
        for (int back = 1; back <= MEMORY_ANSWERS; back += 2) {              // who has called it
            for (Heard heard : heard(slot - back)) {
                Text text = heard.text;
                if (!text.standard || text.to != me) continue;
                list.addEnds(text.from);
                if (text.hasLocator()) list.addReports(text.from, false);
                else if (text.hasReport() && !text.roger) list.addReports(text.from, true);
            }
        }
        partners.forEach((to, partner) -> {
            if (partner.asked) list.addReports(to, true);
            if (partner.told) list.addReports(to, false);
        });
        return list.texts;
    }

    /** Keeps the signals of this slot and what was found at the places, null where nothing was. Returns the finds that count. */
    List<Find> keep(long slot, List<Signal> signals, List<Place> places, Find[] finds) {
        List<Heard> now = new ArrayList<>();
        for (Signal s : signals) now.add(new Heard(new Text(s.bits(), s.tones()), s.freq(), s.time()));
        List<Find> kept = new ArrayList<>();
        Set<Integer> found = new HashSet<>();                 // the callsigns
        for (int i = 0; i < finds.length; i++) {
            Find find = finds[i];
            Place place = places.get(i);
            Text last = place.last.text;
            if (find == null || place.moved && found.contains(last.from)) continue;                  // a station that was found near its last frequency has not moved
            if (last.standard) found.add(last.from);
            if (now.stream().anyMatch(heard -> heard.text.equals(find.text))) continue;                // a station at two places
            now.add(new Heard(find.text, find.freq, find.time));
            kept.add(find);
        }
        slots.put(slot, now);
        slots.keySet().removeIf(old -> old <= slot - MEMORY_SLOTS || old > slot);
        return kept;
    }
}
