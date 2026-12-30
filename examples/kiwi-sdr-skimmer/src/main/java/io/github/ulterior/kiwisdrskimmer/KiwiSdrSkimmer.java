// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.express8java.MessageJson.fixed;
import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import io.github.ulterior.express8java.Countries;
import io.github.ulterior.express8java.Country;
import io.github.ulterior.express8java.DecodeDepth;
import io.github.ulterior.express8java.DecodeOptions;
import io.github.ulterior.express8java.Ft8Decoder;
import io.github.ulterior.express8java.Ft8Message;
import io.github.ulterior.express8java.Memory;
import io.github.ulterior.express8java.MessageJson;
import io.github.ulterior.express8java.WavFile;
import io.github.ulterior.kiwisdrskimmer.Log.Kind;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/** Decodes FT8 live from a KiwiSDR receiver on the internet and prints the messages. The receiver is served on the main thread, see
 * KiwiSource; a second thread decodes the slots, and a third one waits for Enter. With --extra-deep the decoding also uses a memory of the last
 * slots, for messages that are expected. */
final class KiwiSdrSkimmer {
    private static final DateTimeFormatter SAVE_NAME = utc(SAVE_FORM), TIME = utc(TIME_FORM), HEAD_TIME = utc(HEAD_TIME_FORM);

    /** From the jar, null if it is not in one. */
    private static final String VERSION = KiwiSdrSkimmer.class.getPackage().getImplementationVersion();

    private static DateTimeFormatter utc(String form) { return DateTimeFormatter.ofPattern(form, Locale.ROOT).withZone(ZoneOffset.UTC); }

    /** What the decoder found out about the delay of a receiver. */
    private record Delay(String receiver, double seconds) { }

    private final Options options;
    private final BlockingQueue<Slot> slots = new ArrayBlockingQueue<>(SLOTS_WAITING);
    private final Queue<Delay> delays = new ConcurrentLinkedQueue<>();
    private final Queue<String> quiet = new ConcurrentLinkedQueue<>();       // receivers that brought no message for a while
    private final AtomicBoolean next = new AtomicBoolean();
    private volatile boolean interrupted, received, ending, finished;
    private final Memory memory = new Memory();             // what this receiver has heard, with the delay that is corrected now
    private Slot before;                                    // the last one that was decoded

    private KiwiSdrSkimmer(Options options) { this.options = options; }

    public static void main(String[] args) throws InterruptedException {
        if (args.length == 0 || List.of(args).contains(OPT_HELP_LONG) || List.of(args).contains(OPT_HELP_SHORT)) {
            System.out.println(Options.USAGE);
            System.exit(args.length == 0 ? EXIT_USAGE : EXIT_OK);
        }
        try {
            new KiwiSdrSkimmer(new Options(args)).run();
        } catch (IllegalArgumentException error) {
            Log.say(error.getMessage() + "\n\n" + Options.USAGE);
            System.exit(EXIT_USAGE);
        } catch (IOException error) {
            Log.say(error.getMessage());
            System.exit(EXIT_BAD_INPUT);
        }
    }

    private void run() throws InterruptedException {
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> onCtrlC(main)));
        Log.say("Enter: another receiver, Ctrl+C: stop");
        KiwiSource source = new KiwiSource(options.settings(), options.receivers, slot -> {
            if (slots.offer(slot)) return;
            Log.say("decoding takes too long, a slot is left out; try a lower " + OPT_DEPTH);
            Log.write(slot.start(), List.of(new Log.Line(Kind.SKIP, "receiver=" + slot.receiver() + " received=" + fixed(slot.coverage(), 2) + ", no time to decode it")));
        });
        Thread decoding = new Thread(this::decodeAll), keyboard = new Thread(this::waitForEnter);
        decoding.start();
        keyboard.setDaemon(true);
        keyboard.start();

        source.start();
        boolean working = true;
        while (!interrupted && (working = source.step())) {
            for (Delay late; (late = delays.poll()) != null;) source.setDelay(late.receiver, late.seconds);
            for (String receiver; (receiver = quiet.poll()) != null;) source.leave(receiver);
            if (!next.getAndSet(false)) continue;
            Log.note(Kind.NOTE, "Enter was pressed");
            source.next();
        }
        source.stop();
        received = true;
        decoding.join();
        Log.note(Kind.NOTE, working ? "stopped" : "no receiver left, stopped");
        Log.close();
        finished = true;
        if (!ending) System.exit(working ? EXIT_OK : EXIT_BAD_INPUT);
    }

    /** Java ends when this returns, so it waits until the main thread has decoded what is left. */
    private void onCtrlC(Thread main) {
        ending = true;
        if (finished) return;                               // it is no Ctrl+C, but the exit above
        interrupted = true;
        try {
            main.join(END_MS);
        } catch (InterruptedException error) { /* then it ends now */ }
        Runtime.getRuntime().halt(EXIT_OK);
    }

    private void waitForEnter() {
        try {
            for (int c; (c = System.in.read()) >= 0;) if (c == '\n') next.set(true);
        } catch (IOException error) { /* there is no keyboard */ }
    }

    // ---- decode and print ------------------------------------------------------------------

    private void decodeAll() {
        Ft8Decoder decoder = new Ft8Decoder();
        DelayFinder finder = new DelayFinder();
        QuietFinder quietFinder = new QuietFinder();
        DecodeOptions how = new DecodeOptions().depth(DecodeDepth.values()[options.depth - 1]).extraDeep(options.extraDeep);
        try {
            while (true) {
                boolean last = received;
                Slot slot = slots.poll(STEP_MS, TimeUnit.MILLISECONDS);
                if (slot != null) decode(slot, decoder, how, finder, quietFinder);
                else if (last) return;
            }
        } catch (InterruptedException error) { /* nobody does that */ }
    }

    private void decode(Slot slot, Ft8Decoder decoder, DecodeOptions how, DelayFinder finder, QuietFinder quietFinder) {
        if (options.folder != null) save(slot);
        if (options.extraDeep) {                            // the memory is for one receiver, and for times that stay the same
            if (before == null || !before.receiver().equals(slot.receiver()) || Math.abs(before.delay() - slot.delay()) > DELAY_STEP/2) memory.clear();
            how.memory(memory, slot.start().getEpochSecond()/SLOT_SECONDS);
            before = slot;
        }
        long begin = System.nanoTime();
        List<Ft8Message> messages = decoder.decode(slot.samples(), how);
        double seconds = (System.nanoTime() - begin)*NS_TO_S;
        String part = slot.coverage() < COVER_FULL ? "  (" + fixed(100*slot.coverage(), 0) + "% of the slot received)" : "";
        System.err.println("---- " + HEAD_TIME.format(slot.start()) + " UTC  " + slot.receiver() + "  " + fixed(slot.level(), 0) + " dBm" + part);
        StringBuilder text = new StringBuilder();
        for (Ft8Message m : messages) text.append(options.json ? json(slot, m) : row(slot, m)).append('\n');
        System.out.print(text);
        if (System.out.checkError()) interrupted = true;    // nobody reads it any more
        System.err.println(messages.size() + " message" + (messages.size() == 1 ? "" : "s") + ", decoded in " + fixed(seconds, 2) + " s");
        Log.write(slot.start(), logLines(slot, messages, seconds));
        if (quietFinder.add(slot.receiver(), messages.size())) quiet.add(slot.receiver());
        OptionalDouble found = finder.add(slot.receiver(), slot.delay(),
            messages.stream().filter(m -> !m.expected()).map(m -> (double)m.timeOffset()).toList(), (int)messages.stream().filter(Ft8Message::expected).count());
        if (found.isEmpty()) return;
        double delay = found.getAsDouble();
        if (!messages.isEmpty() && Math.abs(delay - slot.delay()) > SLIP_S) {
            Log.say("the audio arrives " + fixed(Math.abs(delay), 1) + " s " + (delay > 0 ? "late" : "early") + ", corrected from now on");
        }
        delays.add(new Delay(slot.receiver(), delay));
    }

    private Optional<String> countryOf(Ft8Message m) {
        Countries countries = options.countries;
        return countries == null ? Optional.empty() : Countries.senderOf(m.text()).flatMap(countries::find).map(Country::name);
    }

    /** After the SNR: how was this message found? */
    private static String markOf(Ft8Message m) { return m.expected() ? EXPECTED_MARK : m.extraDeep() ? EXTRA_DEEP_MARK : " "; }

    /** The slot and its messages, for the file of --output. */
    private List<Log.Line> logLines(Slot slot, List<Ft8Message> messages, double seconds) {
        double energy = 0, ready = Duration.between(slot.start(), Instant.now()).toMillis()/(double)MS_PER_S - SLOT_SECONDS;
        int peak = 0;
        for (short v : slot.samples()) {
            energy += (double)v*v;
            peak = Math.max(peak, Math.abs((int)v));
        }
        List<Log.Line> lines = new ArrayList<>();
        lines.add(new Log.Line(Kind.SLOT, "receiver=" + slot.receiver() + " level=" + fixed(slot.level(), 0) + " received=" + fixed(slot.coverage(), 2) + " delay=" + fixed(slot.delay(), 2)
            + " rms=" + fixed(Math.sqrt(energy/(slot.coverage()*slot.samples().length)), 0) + " peak=" + peak + " messages=" + messages.size() + " decode_s=" + fixed(seconds, 2)
            + " ready_s=" + fixed(ready, 1)));
        for (Ft8Message m : messages) {
            lines.add(new Log.Line(Kind.MSG, String.format(LOG_ROW_FORM, m.snr(), markOf(m), fixed(m.timeOffset(), 1), fixed(m.frequency(), 1),
                fixed(m.sync(), 1), fixed(m.quality(), 2), m.text(), countryOf(m).map(name -> LOG_COUNTRY + name).orElse(""))));
        }
        return lines;
    }

    private String row(Slot slot, Ft8Message m) {
        String text = countryOf(m).map(country -> String.format(ROW_COUNTRY_FORM, m.text(), country)).orElse(m.text());
        return String.format(ROW_FORM, TIME.format(slot.start()), m.snr(), markOf(m), fixed(m.timeOffset(), 1),
            fixed(m.frequency(), 0), text);
    }

    private String json(Slot slot, Ft8Message m) {
        return String.format(JSON_FORM, slot.start(), slot.receiver(), fixed(slot.level(), 0), fixed(slot.coverage(), 2), fixed(options.freq, 3),
            fixed(options.freq + m.frequency()/HZ_PER_KHZ, 3), MessageJson.create(m, null, null, options.countries).substring(1));
    }

    private void save(Slot slot) {
        Path file = options.folder.resolve(SAVE_NAME.format(slot.start()));
        try {
            Files.write(file, new WavFile(Ft8Decoder.SAMPLE_RATE, slot.samples()).toBytes());
        } catch (IOException error) {
            Log.say("cannot write " + file);
        }
    }

    // ---- the command line ------------------------------------------------------------------

    private static final class Options {
        static final String USAGE = """
            usage: kiwi-sdr-skimmer <band or frequency in kHz> [address] [options]

            Decodes FT8 live from a KiwiSDR receiver on the internet. Enter changes to another
            receiver of the list, Ctrl+C stops.
            Without an address it takes receivers from %s, in random order.
            It also goes on to those when the given receiver fails, or when a receiver brings no
            message in %d slots.

            example: kiwi-sdr-skimmer %s

              bands: %s,
                     %s

              %s N        1, 2 or 3 (%d)
              %s     search longer for weak signals; what only this finds has a %s after the SNR.
                                 Also look for messages that are expected from the last slots; those have a %s
              %s           print each message as a JSON object
              %s[=FILE] add the country of the caller; with %s also its zones and position
              %s FILE      another list of receivers, one address per line
              %s NAME      name in the receiver's list of users (%s)
              %s PW    password for the given address
              %s HZ, %s HZ  centre and width of the passband (%d, %d)
              %s FOLDER    also save every slot as a WAV file
              %s FILE    also write everything to this file: messages with details, receivers, errors""".formatted(LIST_FILE, QUIET_SLOTS, BAND_EXAMPLE,
                bandList(BANDS.subList(0, BANDS.size()/2)), bandList(BANDS.subList(BANDS.size()/2, BANDS.size())), OPT_DEPTH, DEPTH_DEEP, OPT_EXTRA_DEEP, EXTRA_DEEP_MARK, EXPECTED_MARK,
                OPT_JSON, OPT_CTY, OPT_JSON, OPT_LIST, OPT_USER, USER_DEFAULT, OPT_PASSWORD, OPT_CENTRE, OPT_WIDTH, CENTRE_DEFAULT, WIDTH_DEFAULT, OPT_SAVE, OPT_OUTPUT);

        private static String bandList(List<Band> bands) { return bands.stream().map(band -> band.name() + " " + band.khz()).collect(Collectors.joining(", ")); }

        double freq;
        int depth = DEPTH_DEEP;
        boolean extraDeep, json;
        Path folder;
        Countries countries;
        List<Receiver> receivers = List.of();
        private int centre = CENTRE_DEFAULT, width = WIDTH_DEFAULT;
        private String address, user = USER_DEFAULT, password = "";
        private Receiver given;

        /** An IllegalArgumentException says what is wrong with the command line, an IOException which file cannot be read. */
        Options(String[] args) throws IOException {
            String listFile = null, countryFile = null, logFile = null;
            for (int i = 0; i < args.length; i++) {
                String arg = args[i], value = i + 1 < args.length ? args[i + 1] : "";
                Optional<Band> band = BANDS.stream().filter(b -> b.name().equalsIgnoreCase(arg)).findFirst();
                boolean isWhole = value.matches(WHOLE_FORM), isText = !value.isEmpty(), used = false;
                if (arg.equals(OPT_EXTRA_DEEP)) extraDeep = true;
                else if (arg.equals(OPT_JSON)) json = true;
                else if (arg.equals(OPT_CTY)) countryFile = beside(CTY_FILE).toString();
                else if (arg.startsWith(OPT_CTY_FILE)) countryFile = arg.substring(OPT_CTY_FILE.length());
                else if (arg.startsWith(OPT_SHORT)) {
                    used = true;
                    if (arg.equals(OPT_DEPTH) && isWhole) depth = Integer.parseInt(value);
                    else if (arg.equals(OPT_CENTRE) && isWhole) centre = Integer.parseInt(value);
                    else if (arg.equals(OPT_WIDTH) && isWhole) width = Integer.parseInt(value);
                    else if (arg.equals(OPT_LIST) && isText) listFile = value;
                    else if (arg.equals(OPT_USER) && isText) user = value;
                    else if (arg.equals(OPT_PASSWORD) && isText) password = value;
                    else if (arg.equals(OPT_SAVE) && isText) folder = Path.of(value);
                    else if (arg.equals(OPT_OUTPUT) && isText) logFile = value;
                    else throw new IllegalArgumentException("cannot use \"" + arg + "\"");
                } else if (freq == 0) {
                    if (band.isEmpty() && !arg.matches(FREQ_FORM)) throw new IllegalArgumentException("the band or frequency has to come first, not \"" + arg + "\"");
                    freq = band.isPresent() ? band.get().khz() : Double.parseDouble(arg);
                } else if (address == null && !arg.isEmpty() && !arg.matches(FREQ_FORM) && band.isEmpty()) address = arg;
                else throw new IllegalArgumentException("cannot use \"" + arg + "\"");
                if (used) i++;
            }
            check();
            if (logFile != null) openLog(logFile);
            Path list = listFile != null ? Path.of(listFile) : beside(LIST_FILE);
            if (listFile != null || Files.isRegularFile(list)) receivers = readList(list);
            if (countryFile != null) countries = readCountries(countryFile);
            if (given == null && receivers.isEmpty()) throw new IllegalArgumentException("no address, and no list of receivers (" + LIST_FILE + ")");
            Log.note(Kind.START, "kiwi-sdr-skimmer " + VERSION + " for " + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", Java " + Runtime.version()
                + (Ft8Decoder.usesVectors() ? "" : " without vector instructions") + ", " + fixed(freq, 3) + " kHz, passband " + (centre - width/2) + " to " + (centre + width/2) + " Hz, depth " + depth
                + (extraDeep ? " " + OPT_EXTRA_DEEP : "") + ", " + Runtime.getRuntime().availableProcessors() + " processors, " + (given == null ? "no address" : "address " + given.label())
                + ", " + receivers.size() + " receivers in the list" + (folder == null ? "" : ", slots saved in " + folder));
            Log.note(Kind.START, "msg: SNR in dB (" + EXTRA_DEEP_MARK + " only extra deep found it, " + EXPECTED_MARK + " only because it was expected), time offset in s, Hz, sync, quality, message | country");
        }

        private static void openLog(String file) throws IOException {
            try {
                Log.open(Path.of(file));
            } catch (IOException error) {
                throw new IOException("cannot write " + file, error);
            }
        }

        KiwiSettings settings() { return new KiwiSettings(given, freq, centre, width, user, password); }

        private void check() {
            String wrong = null;
            if (freq == 0) wrong = "the band or frequency is missing";
            else if (depth < DEPTH_FAST || depth > DEPTH_DEEP) wrong = "the depth is 1, 2 or 3";
            else if (extraDeep && depth == DEPTH_FAST) wrong = OPT_EXTRA_DEEP + " needs depth 2 or 3";
            else if (freq < FREQ_MIN || freq > FREQ_MAX) wrong = "the frequency is in kHz, " + FREQ_MIN + " to " + FREQ_MAX + ", for example " + FREQ_EXAMPLE;
            else if (width < WIDTH_MIN || centre - width/2 < 0 || centre + width/2 > PASSBAND_MAX) {
                wrong = "the passband must be at least " + WIDTH_MIN + " Hz wide and within 0 to " + PASSBAND_MAX + " Hz";
            } else if (address != null) {
                given = Receiver.parse(address).orElse(null);
                if (given == null) wrong = "\"" + address + "\" is not an address";
            }
            if (wrong != null) throw new IllegalArgumentException(wrong);
        }

        /** A file next to the jar of this program, or in a folder above. */
        private static Path beside(String name) {
            try {
                Path folder = Path.of(KiwiSdrSkimmer.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent(), up = folder;
                while (up != null && !Files.isRegularFile(up.resolve(name))) up = up.getParent();
                return (up == null ? folder : up).resolve(name);
            } catch (URISyntaxException error) {
                return Path.of(name);
            }
        }

        private static Countries readCountries(String file) throws IOException {
            try {
                return Countries.read(Path.of(file));
            } catch (IOException | IllegalArgumentException error) {
                throw new IOException("cannot read " + file, error);
            }
        }

        private static List<Receiver> readList(Path file) throws IOException {
            List<String> lines;
            try {
                lines = Files.readAllLines(file).stream().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith(COMMENT)).toList();
            } catch (IOException error) {
                throw new IOException("cannot read " + file, error);
            }
            List<Receiver> found = lines.stream().flatMap(line -> Receiver.parse(line).stream()).toList();
            int skipped = lines.size() - found.size();
            if (skipped > 0) Log.say(file + ": " + skipped + " line" + (skipped == 1 ? "" : "s") + " skipped, not an address");
            return found;
        }
    }
}
