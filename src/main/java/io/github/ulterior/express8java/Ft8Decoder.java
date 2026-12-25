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
 * <p>At depth NORMAL and DEEP there are three stages, like in WSJT-X while the audio is coming in: decode; subtract those
 * signals from fresh audio; decode what is left. Each decoding stage makes up to 3 passes of search, decode every candidate,
 * subtract the signals found. With refineFix the last two stages are repeated. The second round starts again from the decodes
 * of the first stage, subtracts them with the corrected time refinement, and reports only messages that the first round did
 * not. The first round is not affected by it, so nothing it decodes can be lost. With extraDeep the first round has the
 * corrected refinement and the second round, at depth DEEP, the other one.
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

    private final Workers workers;
    private final CandidateDecoder[] decoders;                // one for each thread
    private final Band band = new Band();
    private final Search search;
    private final Subtractor subtractor;
    private final Callsigns callsigns;
    // The audio as received, as it is in this stage, and as it was after the middle stage.
    private final float[] received = new float[AUDIO_LENGTH], audio = new float[AUDIO_LENGTH], middle = new float[AUDIO_LENGTH];
    private final List<Signal> signals = new ArrayList<>();   // what was found so far
    private final List<Ft8Message> messages = new ArrayList<>();
    private final Set<Integer> mine = new HashSet<>();        // which of them this round knows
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
        band.reset();
        sync = null;
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        if (depth == DecodeDepth.FAST) passes(PASSES_FAST, SYNCMIN_NORMAL, apriori, 0, false);
        else {
            passes(PASSES_FULL, extraDeep ? SYNCMIN_TRACK : SYNCMIN_EARLY, List.of(), 0, false);
            int early = signals.size();
            lastStages(early, apriori, false);
            // The second round would do nothing new if no signal of the first stage is refined.
            boolean refined = extraDeep || depth == DecodeDepth.DEEP || signals.subList(0, early).stream().anyMatch(s -> !isEarly(s));
            if ((options.refineFix() || extraDeep && depth == DecodeDepth.DEEP) && refined) lastStages(early, apriori, true);
        }
        return List.copyOf(messages);
    }

    /** Has the end of a signal arrived by the middle stage? */
    private static boolean isEarly(Signal signal) { return signal.time() - NOMINAL_START < EARLY_MAX_DT; }

    /** The middle and the full stage.
     *
     * @param early how many signals the first stage found
     * @param secondRound is this the second round? */
    private void lastStages(int early, List<CandidateDecoder.Apriori> apriori, boolean secondRound) {
        boolean deep = depth == DecodeDepth.DEEP, refine = extraDeep || deep, fix = extraDeep != secondRound;
        if (refine || !secondRound) {                                   // else this stage refines nothing, so it is the same in both rounds
            System.arraycopy(received, 0, middle, 0, AUDIO_LENGTH);
            for (Signal s : signals.subList(0, early)) if (isEarly(s)) subtractor.remove(middle, LEAD_IN, s, refine, fix);
        }
        // continue from there, with the end as received
        System.arraycopy(received, 0, audio, 0, AUDIO_LENGTH);
        System.arraycopy(middle, 0, audio, 0, LEAD_IN + MIDDLE_SAMPLES);
        for (Signal s : signals.subList(0, early)) if (!isEarly(s)) subtractor.remove(audio, LEAD_IN, s, true, fix);
        passes(PASSES_FULL, extraDeep ? SYNCMIN_TRACK : deep ? SYNCMIN_DEEP : SYNCMIN_NORMAL, apriori, early, secondRound);
    }

    /** Decodes and subtracts the signals in the audio.
     *
     * @param count most passes to make
     * @param threshold least strength of a candidate
     * @param apriori what is known about messages
     * @param known how many of the signals were already known at the start of this round
     * @param secondRound is this the second round? */
    private void passes(int count, float threshold, List<CandidateDecoder.Apriori> apriori, int known, boolean secondRound) {
        mine.clear();
        for (int i = 0; i < known; i++) mine.add(i);
        int foundBefore = 0;
        for (int pass = 1; pass <= count; pass++) {
            if (pass > 1 && mine.size() == foundBefore) break; // nothing new was subtracted
            if (pass > 1) foundBefore = mine.size();
            int level = pass == 1 && depth == DecodeDepth.DEEP ? DEPTH_NORMAL : depth.level;
            List<Candidate> candidates = search.run(audio, LEAD_IN, band, low, high, threshold, qsoFrequency);
            if (candidates == null) return;
            if (sync == null) sync = search.curve(threshold);

            candidates.removeIf(candidate -> band.wouldFail(candidate, level, !apriori.isEmpty()));
            var context = new CandidateDecoder.Context(band, level, extraDeep, callsigns, apriori, qsoFrequency);
            Result[] results = new Result[candidates.size()];
            workers.run(results.length, (i, worker) -> {
                Candidate candidate = candidates.get(i);
                float noise = search.noise[(int)Math.floor(candidate.freq()/SPEC_DF + 0.5f) - 1];
                Signal signal = decoders[worker].decode(candidate, (float)Math.pow(DB_PER_BEL, BEL_PER_DB*(noise - BASE_REF_DB)), context);
                results[i] = new Result(signal, decoders[worker].failure);
            });
            for (int i = 0; i < results.length; i++) {
                Signal signal = results[i].signal;
                if (signal != null) {
                    add(signal, secondRound);
                    subtractor.remove(audio, LEAD_IN, signal, false, false);
                } else if (results[i].failure != Band.Failure.TRY_AGAIN) band.recordFailure(candidates.get(i), level, results[i].failure);
            }
        }
    }

    /** Keeps a decoded signal if its message is new. */
    private void add(Signal signal, boolean secondRound) {
        String text = Objects.requireNonNullElse(MessageText.unpack(signal.bits(), callsigns, true, myCall, hisCall), "");
        int known = 0;
        while (known < messages.size() && !messages.get(known).text().equals(text)) known++;
        if (known == messages.size() && secondRound) {        // a <...> may read differently, so compare the message bits too
            known = 0;
            while (known < signals.size() && !Arrays.equals(signals.get(known).bits(), signal.bits())) known++;
        }
        if (known < messages.size()) {
            mine.add(known);
            return;
        }
        if (messages.size() >= MAX_DECODES) return;
        mine.add(messages.size());
        signals.add(signal);
        messages.add(new Ft8Message(text, Sums.round(signal.snr()), signal.time() - NOMINAL_START, signal.freq(), signal.sync(),
            1 - (signal.errors() + signal.distance())/QUAL_SCALE, signal.ap()));
    }
}
