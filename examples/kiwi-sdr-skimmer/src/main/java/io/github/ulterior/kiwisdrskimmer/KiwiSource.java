// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.express8java.Ft8Decoder.SAMPLE_RATE;
import static io.github.ulterior.express8java.Ft8Decoder.SLOT_SAMPLES;
import static io.github.ulterior.express8java.MessageJson.fixed;
import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A KiwiSDR receiver as the source of 15 s slots.
 *
 * <pre>
 * Protocol, as in the KiwiSDR project's own client (github.com/jks-prv/kiwiclient):
 *   ws://HOST:PORT/time/SND
 *   -&gt; SET auth t=kiwi p=            (t=prot p=PASSWORD with a password)
 *   from there: "MSG" and a byte, then name=value name=value ...
 *        audio_rate=N    -&gt; SET AR OK in=N out=44100
 *        sample_rate=R   -&gt; the settings of the receiver
 *        too_busy, badp, down, redirect: refused
 *   and "SND", flags (1 byte), sequence number (4), S-meter (2, big-endian), then the samples:
 *        16 bits, big-endian, or IMA ADPCM with 4 bits
 *   -&gt; SET keepalive, once a second
 * </pre>
 *
 * <p>Timing: the audio has no time stamps, so a sample's time is an anchor plus the number of samples before it. Audio can arrive
 * late but never early. So the anchor follows the earliest arrivals: audio earlier than expected moves it back at once; it moves
 * forward only if everything in a window of WINDOW_MS came late, by more than DRIFT_S (the receiver's clock is slower than it says)
 * or GAP_S (audio is missing). Samples go into the slot at their own time, so a gap stays silent and what follows is not shifted.
 * Small corrections wait for the next slot, because a jump in the middle of a signal makes it weaker.
 *
 * <p>What delays all the audio, the receiver's buffer and the network, cannot be seen from this. The program finds it from the time
 * offsets of the messages, and setDelay corrects it.
 *
 * <p>With a list, any failure moves on to the next receiver, in random order; the address given is tried first. A slot never holds
 * audio of two receivers.
 *
 * <p>All methods are for one thread, and onSlot is called on it too: it should not decode there, that would hold up the audio. */
final class KiwiSource {
    private enum State { STOPPED, WAIT_RETRY, CONNECTING, WAIT_AUDIO, STREAMING }

    private final KiwiSettings settings;
    private final List<Receiver> list;
    private final Consumer<Slot> onSlot;

    private Receiver now;
    private boolean otherPortTried, picked, anyAudio, greeted;
    private int redirects, next, tried;
    private State state = State.STOPPED;
    private Connection connection;
    private CompletableFuture<?> closing = CompletableFuture.completedFuture(null);
    private long retryAt, connectAt, audioAt, keepaliveAt, backoff = BACKOFF_MIN_MS;    // ms
    private double offsetKhz, rangeKhz;                     // a converter in front of the receiver; its highest frequency
    private double sampleRate;
    private int step, lastSample;                           // ADPCM

    // timing
    private boolean anchored;
    private double anchor, leastLate, delay;
    private long received, windowAt;

    // the slot being filled: number, next position and samples placed
    private short[] slot = new short[SLOT_SAMPLES];
    private long slotNo = -1, closedNo = -1;
    private int pos, placed, levels;
    private double levelSum;

    KiwiSource(KiwiSettings settings, List<Receiver> list, Consumer<Slot> onSlot) {
        this.settings = settings;
        this.list = new ArrayList<>(list);
        this.onSlot = onSlot;
        now = settings.address() != null ? settings.address() : list.get(0);
    }

    private static long nowMs() { return System.nanoTime()/NS_PER_MS; }
    private static double utcNow() {
        Instant time = Instant.now();
        return time.getEpochSecond() + time.getNano()*NS_TO_S;
    }
    private static void say(String text) { Log.say(text); }

    // ---- slots -----------------------------------------------------------------------------

    private void closeSlot() {
        if (slotNo < 0) return;
        closedNo = slotNo;
        slotNo = -1;
        double coverage = Math.min((double)placed/SLOT_SAMPLES, 1), level = levels > 0 ? levelSum/levels : 0;
        Instant start = Instant.ofEpochSecond(closedNo*SLOT_SECONDS);
        if (placed < COVER_MIN) {
            Log.write(start, List.of(new Log.Line(Log.Kind.SKIP, "receiver=" + now.label() + " received=" + fixed(coverage, 2) + ", too little")));
            return;
        }
        onSlot.accept(new Slot(start, coverage, level, delay, now.label(), slot));
        slot = new short[SLOT_SAMPLES];
    }

    private void addSamples(short[] samples, double level) {
        double rate = sampleRate > 0 ? sampleRate : SAMPLE_RATE, utc = utcNow();
        int n = samples.length;
        if (!anchored) {
            anchor = utc - n/rate;
            received = 0;
            anchored = true;
            leastLate = Double.POSITIVE_INFINITY;
            windowAt = nowMs();
        }
        double late = utc - (anchor + (received + n)/rate);
        if (late < 0) {
            anchor += late;
            late = 0;
        }
        leastLate = Math.min(leastLate, late);
        if (nowMs() - windowAt >= WINDOW_MS) {
            if (leastLate > GAP_S) say(now.label() + ": " + fixed(leastLate, 1) + " s of audio are missing");
            if (leastLate > DRIFT_S) anchor += leastLate;
            leastLate = Double.POSITIVE_INFINITY;
            windowAt = nowMs();
        }
        double time = anchor + received/rate - delay;
        received += n;
        long no = (long)Math.floor(time/SLOT_SECONDS);
        int at = (int)Math.round((time - (double)no*SLOT_SECONDS)*SAMPLE_RATE);
        double slip = (double)(no - slotNo)*SLOT_SAMPLES + at - pos;         // against the end of the last samples
        if (slotNo >= 0 && pos < SLOT_SAMPLES && Math.abs(slip) < SLIP_S*SAMPLE_RATE) {
            no = slotNo;
            at = pos;
        }
        for (int i = 0; i < n; i++, at++) {
            if (at >= SLOT_SAMPLES) {                       // the next slot starts at its exact time
                at = (int)Math.round((time + i/rate - (double)(no + 1)*SLOT_SECONDS)*SAMPLE_RATE);
                if (at < 0) {
                    at = SLOT_SAMPLES;
                    continue;
                }
                no++;
            }
            if (no != slotNo) {
                if (no < slotNo || no <= closedNo) continue;          // the anchor went back over the end of a slot
                closeSlot();
                slotNo = no;
                placed = 0;
                levelSum = 0;
                levels = 0;
                Arrays.fill(slot, (short)0);
            }
            slot[at] = samples[i];
            placed++;
            pos = at + 1;
        }
        levelSum += level;
        levels++;
    }

    /** The audio of this receiver arrives so late, in s. Corrects the slot being received, too. */
    void setDelay(String receiver, double seconds) {
        if (state == State.STOPPED || !receiver.equals(now.label()) || Math.abs(seconds) > DELAY_MAX) return;
        int later = (int)Math.round((seconds - delay)*SAMPLE_RATE);
        delay = seconds;
        if (slotNo < 0 || later == 0) return;
        // what is already in the slot belongs that much earlier
        int size = Math.abs(later), kept = SLOT_SAMPLES - size, silent = later > 0 ? kept : 0;
        System.arraycopy(slot, Math.max(later, 0), slot, Math.max(-later, 0), kept);
        Arrays.fill(slot, silent, silent + size, (short)0);
        pos = Math.min(Math.max(pos - later, 0), SLOT_SAMPLES);
        placed = Math.min(placed, pos);
    }

    // ---- which receiver, and when ----------------------------------------------------------

    private void closeConnection() {
        if (connection != null) closing = CompletableFuture.allOf(closing, connection.close()).exceptionally(error -> null);
        connection = null;
    }

    private void retryAfter(long ms) {
        closeConnection();
        state = State.WAIT_RETRY;
        retryAt = nowMs() + ms;
    }

    private void use(Receiver receiver) {
        if (!receiver.isSame(now)) delay = 0;
        now = receiver;
        otherPortTried = false;
    }

    private boolean pickNext() {
        while (next < list.size()) {
            Receiver receiver = list.get(next++);
            if (receiver.isSame(settings.address())) continue;
            use(receiver);
            tried++;
            picked = true;
            return true;
        }
        return false;
    }

    private void firstOfList() {
        Collections.shuffle(list);
        next = 0;
        tried = 0;
        anyAudio = false;
        if (settings.address() == null) pickNext();
        else {
            use(settings.address());
            tried = 1;
        }
    }

    /** This receiver does not work: the next one of the list, or without a list the same one again after ms; ms = 0 takes a pause
     * that gets longer each time, ms &lt; 0 gives up. */
    private void failed(long ms, String why) {
        String error = "error: " + now.label() + ": " + why;
        boolean unknownHost = connection != null && connection.isUnknownHost();
        closeConnection();
        // an address without a port can mean the KiwiSDR's own port as well
        if (ms == 0 && !unknownHost && state == State.CONNECTING && !now.portGiven() && !now.secure() && !otherPortTried && now.port() != KIWI_PORT) {
            say(error);
            otherPortTried = true;
            now = new Receiver(now.host(), KIWI_PORT, false, false);
            retryAfter(MOVE_ON_MS);
            return;
        }
        redirects = 0;
        if (!list.isEmpty()) {
            closeSlot();
            long wait = MOVE_ON_MS;
            say(error);
            if (!pickNext()) {
                if (!anyAudio) {
                    wait = PASS_MS;
                    say("none of the " + tried + " receivers gave audio, starting again in " + PASS_MS/MS_PER_S + " s");
                }
                firstOfList();
            }
            retryAfter(wait);
        } else if (ms < 0) {
            say(error);
            state = State.STOPPED;
        } else {
            long wait = ms;
            if (ms == 0) {
                wait = backoff;
                backoff = Math.min(2*backoff, BACKOFF_MAX_MS);
            }
            say(error + "; trying again in " + wait/MS_PER_S + " s");
            use(settings.address());
            retryAfter(wait);
        }
    }

    /** A receiver that is full can name another one, and a web server can name the receiver's real address. */
    private void redirected(String to) {
        Receiver receiver = Receiver.parse(to).orElse(null);
        if (receiver == null) failed(BUSY_MS, "it sends us to \"" + to + "\", which is not an address");
        else if (++redirects > MAX_REDIRECTS) failed(BUSY_MS, MAX_REDIRECTS + " redirects, and no receiver");
        else {
            String from = now.label();
            closeSlot();
            use(receiver);
            say(from + " sends us to " + now.label());
            retryAfter(REDIRECT_MS);
        }
    }

    private void connect() {
        offsetKhz = 0;
        rangeKhz = RANGE_DEFAULT;
        sampleRate = 0;
        step = 0;
        lastSample = 0;
        anchored = false;
        greeted = false;
        state = State.CONNECTING;
        connectAt = nowMs();
        say("connecting to " + now.label() + (picked ? ", chosen at random" : ""));
        picked = false;
        // the time only has to be new for each connection
        String address = (now.secure() ? "wss" : "ws") + "://" + now.label() + "/" + Instant.now().getEpochSecond() + "/SND";
        try {
            connection = new Connection(URI.create(address));
        } catch (IllegalArgumentException error) {
            failed(BUSY_MS, "that is not an address");
        }
    }

    // ---- messages of the receiver ----------------------------------------------------------

    private void set(String command) { if (connection != null) connection.send("SET " + command); }

    private void refused(int code) {
        switch (code) {
            case 0 -> { }                                   // accepted
            case 1 -> failed(-1, settings.password().isEmpty() ? "it wants a password, or all places without one are taken" : "the password is wrong");
            case 2 -> failed(ADDRESS_MS, "it is still looking up its own address");
            case 5 -> failed(BUSY_MS, "it allows one connection from each address and has one from yours");
            case 6 -> failed(UPDATE_MS, "it is updating its database");
            default -> failed(BUSY_MS, "it refused the connection (badp=" + code + ")");
        }
    }

    private void tune() {
        double khz = settings.freqKhz() - offsetKhz;
        int half = settings.widthHz()/2;
        if (khz < 0 || khz > rangeKhz) failed(-1, "it does not receive " + fixed(settings.freqKhz(), 3) + " kHz");
        else set("mod=usb low_cut=" + (settings.centreHz() - half) + " high_cut=" + (settings.centreHz() + half) + " freq=" + fixed(khz, 3));
    }

    private static double number(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException error) {
            return 0;
        }
    }

    private void onSetting(String name, String value) {
        double number = number(value);
        switch (name) {
            case "audio_rate" -> set("AR OK in=" + (int)number + " out=44100");
            case "sample_rate" -> onSampleRate(number);
            case "bandwidth" -> {
                if (number > 0) rangeKhz = number/HZ_PER_KHZ;
            }
            case "freq_offset" -> {
                boolean changed = offsetKhz != number;
                offsetKhz = number;
                if (changed && state != State.CONNECTING) tune();
            }
            case "too_busy" -> failed(BUSY_MS, "all " + value + " places are taken");
            case "monitor" -> failed(BUSY_MS, "all places are taken");
            case "ip_limit" -> failed(-1, "your address has used up its " + (int)number(value.split(",")[0]) + " minutes for today");
            case "badp" -> refused((int)number);
            case "down" -> failed(BUSY_MS, "it is switched off");
            case "redirect" -> redirected(unescaped(value));
            default -> { }
        }
    }

    private static String unescaped(String text) {
        try {
            return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            return text;
        }
    }

    private void onSampleRate(double rate) {
        sampleRate = rate;
        if (Math.abs(rate - SAMPLE_RATE) > RATE_SPREAD) {
            failed(-1, "its audio has " + fixed(rate, 0) + " samples/s, only " + SAMPLE_RATE + " are supported");
            return;
        }
        set("squelch=0 max=0");
        set("genattn=0");
        set("gen=0 mix=-1");
        set("ident_user=" + settings.user());
        tune();
        set("agc=1 hang=0 thresh=-100 slope=6 decay=1000 manGain=50");
        set("compression=0");                               // compressing would add noise
        set("keepalive");
        keepaliveAt = nowMs();
        if (state != State.CONNECTING) return;
        state = State.WAIT_AUDIO;
        audioAt = keepaliveAt;
    }

    private short adpcm(int code) {
        int size = ADPCM_STEPS[step];
        int change = (size >> 3) + ((code & 1) != 0 ? size >> 2 : 0) + ((code & 2) != 0 ? size >> 1 : 0) + ((code & 4) != 0 ? size : 0);
        step = Math.min(Math.max(step + ADPCM_MOVES[code], 0), ADPCM_STEPS.length - 1);
        lastSample = Math.min(Math.max(lastSample + ((code & 8) != 0 ? -change : change), Short.MIN_VALUE), Short.MAX_VALUE);
        return (short)lastSample;
    }

    private void onAudio(byte[] data) {
        if (data.length <= SND_HEADER || (data[TAG_LEN] & FLAG_STEREO) != 0) return;
        int flags = data[TAG_LEN], size = data.length - SND_HEADER;
        boolean compressed = (flags & FLAG_ADPCM) != 0, little = (flags & FLAG_LITTLE) != 0;
        double level = METER_SCALE*((data[SND_METER] & 0xff) << 8 | data[SND_METER + 1] & 0xff) + METER_ZERO;
        if (state != State.STREAMING) {
            state = State.STREAMING;
            backoff = BACKOFF_MIN_MS;
            redirects = 0;
            anyAudio = true;
            say("receiving " + now.label() + ", " + fixed(settings.freqKhz(), 3) + " kHz USB, " + fixed(level, 0) + " dBm" + (compressed ? ", compressed" : ""));
        }
        audioAt = nowMs();
        short[] samples = new short[compressed ? 2*size : size/2];
        for (int i = 0; i < samples.length; i++) {
            int at = SND_HEADER + (compressed ? i/2 : 2*i);
            if (compressed) samples[i] = adpcm(i%2 == 0 ? data[at] & 0x0f : data[at] >> 4 & 0x0f);
            else samples[i] = (short)(little ? data[at] & 0xff | data[at + 1] << 8 : data[at] << 8 | data[at + 1] & 0xff);
        }
        if (samples.length > 0) addSamples(samples, level);
    }

    private void onMessage(byte[] message) {
        if (message.length <= TAG_LEN) return;
        String tag = new String(message, 0, TAG_LEN, StandardCharsets.ISO_8859_1);
        if (tag.equals(TAG_AUDIO)) onAudio(message);
        if (!tag.equals(TAG_MESSAGE)) return;
        Connection from = connection;
        for (String part : new String(message, TAG_LEN + 1, message.length - TAG_LEN - 1, StandardCharsets.ISO_8859_1).split("[ \0]+")) {
            if (connection != from) return;                 // it has refused us
            String[] both = part.split("=", 2);
            onSetting(both[0], both.length > 1 ? both[1] : "");
        }
    }

    // ---- from the program ------------------------------------------------------------------

    void start() {
        if (!list.isEmpty()) firstOfList();
        connect();
    }

    /** Does the work of the next STEP_MS; to be called all the time. False if there is nothing left to try. */
    boolean step() throws InterruptedException {
        if (state == State.STOPPED) return false;
        if (connection == null) Thread.sleep(STEP_MS);
        // waits only for the first message; those that are here already are read as well
        for (int wait = STEP_MS; connection != null; wait = 0) {
            byte[] message = connection.receive(wait);
            if (message == null) break;
            onMessage(message);
        }
        long ms = nowMs();
        if (slotNo >= 0 && utcNow() > (double)(slotNo + 1)*SLOT_SECONDS + delay + FLUSH_S) closeSlot();
        if (state == State.WAIT_RETRY && ms >= retryAt) connect();
        else if (connection != null) check(ms);
        return state != State.STOPPED;
    }

    private void check(long ms) {
        boolean connecting = state == State.CONNECTING;
        if (connection.isClosed()) {
            if (connection.location() != null) redirected(connection.location());
            else failed(0, connection.reason());
        } else if (connecting && ms - connectAt > (list.isEmpty() ? CONNECT_MS : CONNECT_LIST_MS)) failed(0, "no answer");
        else if (!connecting && ms - audioAt > STALL_MS) failed(0, "no audio for " + STALL_MS/MS_PER_S + " s");
        else if (connection.isOpen()) {
            if (!greeted) {
                boolean secret = !settings.password().isEmpty() && now.isSame(settings.address());
                set(secret ? "auth t=prot p=" + settings.password() : "auth t=kiwi p=");
                greeted = true;
            }
            if (!connecting && ms - keepaliveAt >= KEEPALIVE_MS) {
                set("keepalive");
                keepaliveAt = ms;
            }
        }
    }

    /** Goes on to another receiver of the list now. */
    void next() {
        if (list.isEmpty()) {
            say("there is no list of receivers to choose from");
            return;
        }
        closeConnection();
        closeSlot();
        redirects = 0;
        Receiver before = now;
        for (int i = 0; i < 2; i++) {
            if (!pickNext()) firstOfList();
            if (!now.isSame(before)) break;
        }
        retryAfter(0);
    }

    /** This receiver brought no message for a while: goes on to another one, if it is still the one in use and there is a list. */
    void leave(String receiver) {
        if (list.isEmpty() || !receiver.equals(now.label())) return;
        say(receiver + ": no message in " + QUIET_SLOTS + " slots, going on to another receiver");
        next();
    }

    void stop() {
        closeConnection();
        state = State.STOPPED;
        closing.completeOnTimeout(null, 2L*CLOSE_MS, TimeUnit.MILLISECONDS).join();
    }
}
