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
import io.github.ulterior.express8java.MessageJson;
import io.github.ulterior.express8java.WavFile;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Decodes FT8 live from a KiwiSDR receiver on the internet and prints the messages. The receiver is served on the main thread, see
 * KiwiSource; a second thread decodes the slots, and a third one waits for Enter. */
final class KiwiSdrSkimmer {
    private static final DateTimeFormatter SAVE_NAME = utc(SAVE_FORM), TIME = utc(TIME_FORM), HEAD_TIME = utc(HEAD_TIME_FORM);

    private static DateTimeFormatter utc(String form) { return DateTimeFormatter.ofPattern(form, Locale.ROOT).withZone(ZoneOffset.UTC); }

    /** What the decoder found out about the delay of a receiver. */
    private record Delay(String receiver, double seconds) { }

    private final Options options;
    private final BlockingQueue<Slot> slots = new ArrayBlockingQueue<>(SLOTS_WAITING);
    private final Queue<Delay> delays = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean next = new AtomicBoolean();
    private volatile boolean interrupted, received, ending, finished;

    private KiwiSdrSkimmer(Options options) { this.options = options; }

    public static void main(String[] args) throws InterruptedException {
        if (args.length == 0 || List.of(args).contains(OPT_HELP_LONG) || List.of(args).contains(OPT_HELP_SHORT)) {
            System.out.println(Options.USAGE);
            System.exit(args.length == 0 ? EXIT_USAGE : EXIT_OK);
        }
        try {
            new KiwiSdrSkimmer(new Options(args)).run();
        } catch (IllegalArgumentException error) {
            System.err.println(error.getMessage() + "\n\n" + Options.USAGE);
            System.exit(EXIT_USAGE);
        } catch (IOException error) {
            System.err.println(error.getMessage());
            System.exit(EXIT_BAD_INPUT);
        }
    }

    private void run() throws InterruptedException {
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> onCtrlC(main)));
        System.err.println("Enter: another receiver, Ctrl+C: stop");
        KiwiSource source = new KiwiSource(options.settings(), options.receivers, slot -> {
            if (!slots.offer(slot)) System.err.println("decoding takes too long, a slot is left out; try a lower " + OPT_DEPTH);
        });
        Thread decoding = new Thread(this::decodeAll), keyboard = new Thread(this::waitForEnter);
        decoding.start();
        keyboard.setDaemon(true);
        keyboard.start();

        source.start();
        boolean working = true;
        while (!interrupted && (working = source.step())) {
            for (Delay late; (late = delays.poll()) != null;) source.setDelay(late.receiver, late.seconds);
            if (next.getAndSet(false)) source.next();
        }
        source.stop();
        received = true;
        decoding.join();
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
        DecodeOptions how = new DecodeOptions().depth(DecodeDepth.values()[options.depth - 1]).extraDeep(options.extraDeep);
        try {
            while (true) {
                boolean last = received;
                Slot slot = slots.poll(STEP_MS, TimeUnit.MILLISECONDS);
                if (slot != null) decode(slot, decoder, how, finder);
                else if (last) return;
            }
        } catch (InterruptedException error) { /* nobody does that */ }
    }

    private void decode(Slot slot, Ft8Decoder decoder, DecodeOptions how, DelayFinder finder) {
        if (options.folder != null) save(slot);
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
        OptionalDouble found = finder.add(slot.receiver(), slot.delay(), messages.stream().map(m -> (double)m.timeOffset()).toList());
        if (found.isEmpty()) return;
        double delay = found.getAsDouble();
        if (!messages.isEmpty() && Math.abs(delay - slot.delay()) > SLIP_S) {
            System.err.println("the audio arrives " + fixed(Math.abs(delay), 1) + " s " + (delay > 0 ? "late" : "early") + ", corrected from now on");
        }
        delays.add(new Delay(slot.receiver(), delay));
    }

    private String row(Slot slot, Ft8Message m) {
        Countries countries = options.countries;
        String country = countries == null ? null : Countries.senderOf(m.text()).flatMap(countries::find).map(Country::name).orElse(null);
        String text = country == null ? m.text() : String.format(ROW_COUNTRY_FORM, m.text(), country);
        return String.format(ROW_FORM, TIME.format(slot.start()), m.snr(), m.extraDeep() ? EXTRA_DEEP_MARK : " ", fixed(m.timeOffset(), 1),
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
            System.err.println("cannot write " + file);
        }
    }

    // ---- the command line ------------------------------------------------------------------

    private static final class Options {
        static final String USAGE = """
            usage: java -jar kiwi-sdr-skimmer.jar <frequency in kHz> [address] [options]

            Decodes FT8 live from a KiwiSDR receiver on the internet. Enter changes to another
            receiver of the list, Ctrl+C stops.
            Without an address it takes receivers from %s, in random order.
            It also goes on to those when the given receiver fails.

            example: java -jar kiwi-sdr-skimmer.jar %d

              %s N        1, 2 or 3 (%d)
              %s     search longer for weak signals; what only this finds has a %s after the SNR
              %s           print each message as a JSON object
              %s[=FILE] add the country of the caller; with %s also its zones and position
              %s FILE      another list of receivers, one address per line
              %s NAME      name in the receiver's list of users (%s)
              %s PW    password for the given address
              %s HZ, %s HZ  centre and width of the passband (%d, %d)
              %s FOLDER    also save every slot as a WAV file""".formatted(LIST_FILE, FREQ_EXAMPLE, OPT_DEPTH, DEPTH_DEEP, OPT_EXTRA_DEEP, EXTRA_DEEP_MARK,
                OPT_JSON, OPT_CTY, OPT_JSON, OPT_LIST, OPT_USER, USER_DEFAULT, OPT_PASSWORD, OPT_CENTRE, OPT_WIDTH, CENTRE_DEFAULT, WIDTH_DEFAULT, OPT_SAVE);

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
            String listFile = null, countryFile = null;
            for (int i = 0; i < args.length; i++) {
                String arg = args[i], value = i + 1 < args.length ? args[i + 1] : "";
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
                    else throw new IllegalArgumentException("cannot use \"" + arg + "\"");
                } else if (freq == 0) {
                    if (!arg.matches(FREQ_FORM)) throw new IllegalArgumentException("the frequency has to come first, not \"" + arg + "\"");
                    freq = Double.parseDouble(arg);
                } else if (address == null && !arg.isEmpty() && !arg.matches(FREQ_FORM)) address = arg;
                else throw new IllegalArgumentException("cannot use \"" + arg + "\"");
                if (used) i++;
            }
            check();
            Path list = listFile != null ? Path.of(listFile) : beside(LIST_FILE);
            if (listFile != null || Files.isRegularFile(list)) receivers = readList(list);
            if (countryFile != null) countries = readCountries(countryFile);
            if (given == null && receivers.isEmpty()) throw new IllegalArgumentException("no address, and no list of receivers (" + LIST_FILE + ")");
        }

        KiwiSettings settings() { return new KiwiSettings(given, freq, centre, width, user, password); }

        private void check() {
            String wrong = null;
            if (freq == 0) wrong = "the frequency is missing";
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
            if (skipped > 0) System.err.println(file + ": " + skipped + " line" + (skipped == 1 ? "" : "s") + " skipped, not an address");
            return found;
        }
    }
}
