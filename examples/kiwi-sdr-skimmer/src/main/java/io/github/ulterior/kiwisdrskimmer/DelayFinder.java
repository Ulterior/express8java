// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import java.util.ArrayDeque;
import java.util.List;
import java.util.OptionalDouble;

/** Finds out how late the audio of a receiver arrives. The stations send at the right time, most of them, so it is the median of
 * their time offsets. */
final class DelayFinder {
    private final ArrayDeque<Double> late = new ArrayDeque<>();
    private String receiver = "";
    private int empty;

    /** Takes the time offsets of the messages of a slot, in s. Returns the new delay, or nothing to keep it.
     *
     * @param label of the receiver
     * @param delay what was already corrected in this slot
     * @param offsets of the messages, without the expected ones: those are looked for where the station was before, so they tell nothing new
     * @param expected number of these */
    OptionalDouble add(String label, double delay, List<Double> offsets, int expected) {
        if (!label.equals(receiver)) {
            receiver = label;
            empty = 0;
            late.clear();
        }
        for (double offset : offsets) late.add(delay + offset);
        while (late.size() > DELAY_KEEP) late.remove();
        empty = offsets.isEmpty() && expected == 0 ? empty + 1 : 0;
        if (late.size() < DELAY_MESSAGES) {
            if (empty < DELAY_EMPTY) return OptionalDouble.empty();
            empty = 0;
            return OptionalDouble.of(delay > 0 ? 0 : DELAY_GUESS);
        }
        double[] sorted = late.stream().mapToDouble(x -> x).sorted().toArray();
        double median = 0.5*(sorted[sorted.length/2] + sorted[(sorted.length - 1)/2]);
        return Math.abs(median - delay) < DELAY_STEP ? OptionalDouble.empty() : OptionalDouble.of(median);
    }
}
