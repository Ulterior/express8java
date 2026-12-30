// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Decodes FT8 recordings of 15 s. Keep a decoder from slot to slot: it remembers callsigns. A decoder can only decode one
 * recording at a time; for several at once use several decoders. There is nothing to close.
 *
 * <p>Depth NORMAL has three stages, like WSJT-X while the audio is coming in: decode; subtract those signals from fresh audio;
 * decode what is left. Each decoding stage makes up to 3 passes of search, decode every candidate, subtract the signals found.
 * For everything beyond depth NORMAL more stages follow: all signals found so far are taken out of fresh audio, with the
 * corrected time refinement, and then what is left is decoded. ExtraDeep has one with the channel tracker, and then one more with
 * a longer filter for the subtraction, which leaves more of the stations that are almost on top of another one. Depth DEEP has one
 * with its own methods, after those. Before the last stage of extraDeep the amplitudes of all stations that overlap are found
 * together, and the tracker looks once more. These stages only add messages, so nothing that depth NORMAL decodes can be lost.
 * With a memory it looks at last for messages that are expected from the slots before.
 *
 * <p>The methods that came last (single tones that are hit and different noise in each tone at once; and the noise level that also
 * follows the edges of a receiver's filter) find more, but if their signals were subtracted at once, the older stages would see
 * other audio, and miss some of what they find now. So these signals wait until the last stage, and nothing is lost.
 *
 * <p>All candidates of a pass see the same audio, so they are decoded in parallel. Their results are then used in the order of
 * the candidates, so the messages do not depend on the number of threads. */
public final class Ft8Decoder {
    /** Samples per second of the recordings. */
    public static final int SAMPLE_RATE = Constants.SAMPLE_RATE;
    /** Samples of a slot of 15 s. */
    public static final int SLOT_SAMPLES = Constants.SLOT_SAMPLES;

    /** What became of a candidate: a signal, or why there is none. */
    private record Result(Signal signal, Band.Failure failure) { }
    private record Extra(Signal signal, String text) { }

    private enum Stage {
        /** One of depth 1 or 2. */
        NORMAL,
        /** One more with the methods of depth 3, or with the corrected time refinement. */
        BEYOND,
        /** One more with the channel tracker, and after that with the longer filter for the subtraction, too. */
        TRACKER, TRACKER_LONG,
        /** The tracker once more, after a cleaner subtraction of the stations that overlap. */
        LAST;

        boolean tracks() { return this == TRACKER || this == TRACKER_LONG || this == LAST; }
    }

    private final Workers workers;
    private final CandidateDecoder[] decoders;                // one for each thread
    private final ExpectedFinder[] finders;
    private final Band band = new Band();
    private final Search search;
    private final Subtractor subtractor;
    private final Callsigns callsigns;
    // The audio as received, as it is in this stage, and as it was after the middle stage.
    private final float[] received = new float[AUDIO_LENGTH], audio = new float[AUDIO_LENGTH], middle = new float[AUDIO_LENGTH];
    private final List<Signal> signals = new ArrayList<>();   // what was found so far
    private final int[] starts = new int[MAX_DECODES];        // their refined starts, see Subtractor.remove
    private final List<Ft8Message> messages = new ArrayList<>();
    private int refined;                                      // for how many of the signals a start has been looked for
    private final List<Extra> extras = new ArrayList<>();     // signals that only the methods that came last have found, see above
    private final Set<Integer> mine = new HashSet<>();        // which of them this stage knows
    private DecodeDepth depth;
    private boolean extraDeep;
    private String myCall, hisCall;
    private int low, high, qsoFrequency;
    private SyncCurve sync;

    /** Makes a decoder that uses 4 threads, or as many as there are processors if that is less. */
    public Ft8Decoder() { this(Math.min(DEFAULT_THREADS, Runtime.getRuntime().availableProcessors())); }

    /** Makes a decoder.
     *
     * @param threads number of threads to use, 1 or more: the one that calls decode, and others from the common pool of the
     *     JVM, which has one less than there are processors */
    public Ft8Decoder(int threads) { this(threads, new Callsigns()); }

    /** Makes a decoder with a table of callsigns.
     *
     * @param threads number of threads to use
     * @param callsigns the table */
    public Ft8Decoder(int threads, Callsigns callsigns) {
        if (threads < 1) throw new IllegalArgumentException("a decoder needs at least 1 thread, not " + threads);
        workers = new Workers(threads);
        decoders = new CandidateDecoder[threads];
        Arrays.setAll(decoders, w -> new CandidateDecoder());
        finders = new ExpectedFinder[threads];
        Arrays.setAll(finders, w -> new ExpectedFinder(decoders[w]));
        search = new Search(workers);
        subtractor = new Subtractor(workers);
        this.callsigns = Objects.requireNonNull(callsigns);
    }

    /** The callsigns heard so far. They stay from one recording to the next.
     *
     * @return the table */
    public Callsigns callsigns() { return callsigns; }

    /** The match with the sync tones in the last recording.
     *
     * @return the curve, or null if there is none */
    public SyncCurve sync() { return sync; }

    /** Does it use vector instructions, which make it faster? They have to be switched on when Java is started, with
     * <code>--add-modules jdk.incubator.vector</code>, and need a processor with AVX2.
     *
     * @return true if they are used */
    public static boolean usesVectors() { return Vectors.USED; }

    /** Decodes one slot of 15 s with the standard settings.
     *
     * @param samples see {@link #decode(short[], DecodeOptions)}
     * @return the messages */
    public List<Ft8Message> decode(short[] samples) { return decode(samples, new DecodeOptions()); }

    /** Decodes one slot of 15 s, from the slot boundary on (seconds 0, 15, 30 or 45).
     *
     * @param samples mono, 12000 samples per second. A shorter recording is filled up with silence, a longer one is cut.
     * @param options settings
     * @return at most 200 messages, in the order they were decoded */
    public List<Ft8Message> decode(short[] samples, DecodeOptions options) {
        int length = silenceAfter(samples.length);
        for (int i = 0; i < length; i++) received[LEAD_IN + i] = samples[i];
        return decode(options);
    }

    /** Decodes one slot of 15 s, with samples from -1 to 1.
     *
     * @param samples see {@link #decode(short[], DecodeOptions)}
     * @param options settings
     * @return the messages */
    public List<Ft8Message> decode(float[] samples, DecodeOptions options) {
        int length = silenceAfter(samples.length);
        for (int i = 0; i < length; i++) received[LEAD_IN + i] = samples[i]*SAMPLE_MAX;
        return decode(options);
    }

    /** Fills up the slot with silence behind the samples; before and after the slot there is always silence. */
    private int silenceAfter(int samples) {
        int length = Math.min(samples, SLOT_SAMPLES);
        Arrays.fill(received, LEAD_IN + length, LEAD_IN + SLOT_SAMPLES, 0);
        return length;
    }

    private static String clean(String call) { return call.strip().toUpperCase(Locale.ROOT); }

    private void setBand(int from, int to) {
        if (from > to) throw new IllegalArgumentException("the band from " + from + " to " + to + " Hz is empty");
        int width = Math.min(to - from, BAND_MIN_WIDTH);      // keep clear of the edges of the filter
        low = from;
        high = to;
        if (low < BAND_LOW_LIMIT) {
            low = BAND_LOW_LIMIT;
            high = Math.max(high, BAND_LOW_LIMIT + width);
        }
        if (high > BAND_HIGH_LIMIT) {
            low = Math.min(low, BAND_HIGH_LIMIT - width);
            high = BAND_HIGH_LIMIT;
        }
    }

    private List<Ft8Message> decode(DecodeOptions options) {
        setBand(options.lowFrequency(), options.highFrequency());
        depth = Objects.requireNonNull(options.depth());
        extraDeep = options.extraDeep();
        if (extraDeep && depth == DecodeDepth.FAST) throw new IllegalArgumentException("extraDeep needs depth NORMAL or DEEP");
        qsoFrequency = options.qsoFrequency();
        myCall = clean(options.myCall());
        hisCall = clean(options.hisCall());
        if (!myCall.isEmpty()) callsigns.add(myCall);
        if (!hisCall.isEmpty()) callsigns.add(hisCall);
        List<CandidateDecoder.Apriori> apriori = options.apriori() ? MessageText.known(myCall, hisCall, options.qsoState().ordinal()) : List.of();
        signals.clear();
        messages.clear();
        extras.clear();
        refined = 0;
        band.reuse = REUSE_CHANGE;
        band.reset();
        sync = null;
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        if (depth == DecodeDepth.FAST) passes(PASSES_FAST, SYNCMIN_NORMAL, apriori, 0, Stage.NORMAL);
        else {
            passes(PASSES_FULL, SYNCMIN_EARLY, List.of(), 0, Stage.NORMAL);
            fullStage(apriori);
            if (extraDeep) {
                oneMoreStage(apriori, Stage.TRACKER);
                oneMoreStage(apriori, Stage.TRACKER_LONG);
            }
            // the tracker misses a few messages that the methods of depth 3 find
            if (depth == DecodeDepth.DEEP || options.refineFix() && !extraDeep) oneMoreStage(apriori, Stage.BEYOND);
            if (extraDeep) lastStage(apriori);
        }
        List<Ft8Message> all = merged();
        if (options.memory() != null) all.addAll(expected(options.memory(), options.slot()));
        return List.copyOf(all);
    }

    /** The messages that are expected from the slots before and are in what is left of the recording. */
    private List<Ft8Message> expected(Memory memory, long slot) {
        List<Memory.Place> places = memory.placesFor(slot, signals);
        // for the spectrum and the noise
        if (!places.isEmpty() && search.run(audio, LEAD_IN, band, low, high, SYNCMIN_NORMAL, qsoFrequency) == null) places = List.of();
        List<Memory.Place> all = places;
        Memory.Find[] finds = new Memory.Find[all.size()];
        workers.run(finds.length, (i, worker) -> finds[i] = finders[worker].find(band, all.get(i), memory.expect(slot, all.get(i).last().text())));
        List<Ft8Message> found = new ArrayList<>();
        for (Memory.Find find : memory.keep(slot, signals, all, finds)) {
            String text = Objects.requireNonNullElse(MessageText.unpack(find.text().bits, callsigns, true, myCall, hisCall), "");
            float snr = CandidateDecoder.snrOfPower(find.power(), powerOf(search.noise, find.freq()));
            found.add(new Ft8Message(text, Sums.round(Math.max(snr, SNR_MIN)), find.time() - NOMINAL_START, find.freq(), find.clear(), find.match(), 0, false, true));
        }
        return found;
    }

    /** A callsign that was &lt;...&gt; at first can be known later in the slot, so a message can be there twice, with the same bits but
     * another text. Both are subtracted, because taking out what is left of the signal uncovers others. Here the first one stays,
     * with the newer text. */
    private List<Ft8Message> merged() {
        List<Ft8Message> merged = new ArrayList<>();
        List<byte[]> bits = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            byte[] mine = signals.get(i).bits();
            int first = 0;
            while (first < bits.size() && !Arrays.equals(bits.get(first), mine)) first++;
            if (first < bits.size()) merged.set(first, withText(merged.get(first), messages.get(i).text()));
            else {
                bits.add(mine);
                merged.add(messages.get(i));
            }
        }
        return merged;
    }

    private static Ft8Message withText(Ft8Message m, String text) {
        return new Ft8Message(text, m.snr(), m.timeOffset(), m.frequency(), m.sync(), m.quality(), m.aprioriType(), m.extraDeep(), false);
    }

    /** Has the end of a signal arrived by the middle stage? */
    private static boolean isEarly(Signal signal) { return signal.time() - NOMINAL_START < EARLY_MAX_DT; }

    /** The middle and the full stage of depth 2, after the first one. */
    private void fullStage(List<CandidateDecoder.Apriori> apriori) {
        List<Signal> early = List.copyOf(signals);
        System.arraycopy(received, 0, middle, 0, AUDIO_LENGTH);
        for (Signal s : early) if (isEarly(s)) subtractor.remove(middle, LEAD_IN, s, false, false, NO_START, false);
        // continue from there, with the end as received
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        System.arraycopy(middle, 0, audio, 0, LEAD_IN + MIDDLE_SAMPLES);
        for (Signal s : early) if (!isEarly(s)) subtractor.remove(audio, LEAD_IN, s, true, false, NO_START, false);
        passes(PASSES_FULL, SYNCMIN_NORMAL, apriori, early.size(), Stage.NORMAL);
    }

    /** What goes beyond depth 2, on what is left of the recording. */
    private void oneMoreStage(List<CandidateDecoder.Apriori> apriori, Stage stage) {
        band.reuse = REUSE_CHANGE_DEEP;
        removeAll(stage == Stage.TRACKER_LONG);
        passes(PASSES_FULL, stage.tracks() ? SYNCMIN_TRACK : depth == DecodeDepth.DEEP ? SYNCMIN_DEEP : SYNCMIN_NORMAL, apriori, 0, stage);
    }

    /** Takes all signals out of fresh audio, and finds the starts that are not known yet. */
    private void removeAll(boolean longer) {
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        for (int i = 0; i < signals.size(); i++) starts[i] = subtractor.remove(audio, LEAD_IN, signals.get(i), true, true, starts[i], longer);
        refined = signals.size();
    }

    /** The last stage of extraDeep. */
    private void lastStage(List<CandidateDecoder.Apriori> apriori) {
        for (Extra extra : extras) {                          // now they take part, too
            if (find(extra.signal, extra.text, true) < 0 && signals.size() < MAX_DECODES) keep(extra.signal, extra.text, true);
        }
        if (refined < signals.size()) removeAll(false);
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        band.reuse = REUSE_CHANGE_LAST;
        subtractor.removeTogether(audio, LEAD_IN, signals, starts);
        passes(PASSES_FULL, SYNCMIN_TRACK, apriori, 0, Stage.LAST);
    }

    /** Decodes and subtracts the signals in the audio.
     *
     * @param count most passes to make
     * @param threshold least strength of a candidate
     * @param apriori what is known about messages
     * @param known how many of the signals were already known at the start */
    private void passes(int count, float threshold, List<CandidateDecoder.Apriori> apriori, int known, Stage stage) {
        final boolean track = stage.tracks(), lower = extraDeep && stage != Stage.NORMAL;
        final int full = stage != Stage.NORMAL ? depth.level : Math.min(depth.level, DEPTH_NORMAL);
        mine.clear();
        for (int i = 0; i < known; i++) mine.add(i);
        int foundBefore = 0;
        for (int pass = 1; pass <= count; pass++) {
            if (pass > 1 && mine.size() == foundBefore) break; // nothing new was subtracted
            if (pass > 1) foundBefore = mine.size();
            int level = pass == 1 && track ? DEPTH_NORMAL : full, method = track ? TRIED_TRACKER + level : level;
            List<Candidate> candidates = search.run(audio, LEAD_IN, band, low, high, threshold, qsoFrequency);
            if (candidates == null) return;
            if (sync == null) sync = search.curve(threshold);

            candidates.removeIf(candidate -> band.wouldFail(candidate, method, !apriori.isEmpty()));
            var context = new CandidateDecoder.Context(band, level, track, callsigns, apriori, qsoFrequency);
            Result[] results = new Result[candidates.size()];
            workers.run(results.length, (i, worker) -> {
                Candidate candidate = candidates.get(i);
                float printed = powerOf(search.noise, candidate.freq()), least = lower ? Math.min(printed, powerOf(search.noiseInParts, candidate.freq())) : printed;
                boolean again = track && level == DEPTH_DEEP && band.wouldFail(candidate, TRIED_TRACKER + DEPTH_NORMAL, !apriori.isEmpty());
                Signal signal = decoders[worker].decode(candidate, new CandidateDecoder.Noise(printed, least), again, context);
                results[i] = new Result(signal, decoders[worker].failure);
            });
            for (int i = 0; i < results.length; i++) {
                Signal signal = results[i].signal;
                Band.Failure failure = signal == null ? results[i].failure : signal.extra();
                if (failure != null && failure != Band.Failure.TRY_AGAIN) band.recordFailure(candidates.get(i), method, failure);
                if (signal == null) continue;
                if (signal.extra() == null || stage == Stage.LAST) subtractor.remove(audio, LEAD_IN, signal, false, false, NO_START, stage == Stage.TRACKER_LONG);
                add(signal, stage);
            }
        }
    }

    private static float powerOf(float[] noise, float freq) {
        return (float)Math.pow(DB_PER_BEL, BEL_PER_DB*(noise[(int)Math.floor(freq/SPEC_DF + 0.5f) - 1] - BASE_REF_DB));
    }

    /** The number of a message that is known already, or -1. compareBits: beyond depth 2 a &lt;...&gt; may read differently, so compare
     * the message bits too. */
    private int find(Signal signal, String text, boolean compareBits) {
        for (int i = 0; i < signals.size(); i++) if (messages.get(i).text().equals(text) || compareBits && isSame(signals.get(i), signal)) return i;
        return -1;
    }

    private static boolean isSame(Signal one, Signal other) { return Arrays.equals(one.bits(), other.bits()); }

    /** Keeps a decoded signal if its message is new. */
    private void add(Signal signal, Stage stage) {
        String text = Objects.requireNonNullElse(MessageText.unpack(signal.bits(), callsigns, true, myCall, hisCall), "");
        boolean beyond = stage != Stage.NORMAL;
        int known = find(signal, text, beyond);
        if (known >= 0 && beyond && isSame(signals.get(known), signal)) messages.set(known, withText(messages.get(known), text));  // it may know the callsign
        if (signal.extra() != null && stage != Stage.LAST) {
            if (known < 0 && extras.stream().noneMatch(extra -> isSame(extra.signal, signal))) extras.add(new Extra(signal, text));
            return;
        }
        if (known < 0 && signals.size() >= MAX_DECODES) return;
        mine.add(known < 0 ? signals.size() : known);
        if (known < 0) keep(signal, text, stage.tracks());
    }

    /** A new signal, and what is reported about it. */
    private void keep(Signal signal, String text, boolean byExtraDeep) {
        starts[signals.size()] = NO_START;
        signals.add(signal);
        messages.add(new Ft8Message(text, Sums.round(signal.snr()), signal.time() - NOMINAL_START, signal.freq(), signal.sync(),
            1 - (signal.errors() + signal.distance())/QUAL_SCALE, signal.ap(), byExtraDeep, false));
    }
}
