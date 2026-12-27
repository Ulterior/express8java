// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;
import static io.github.ulterior.express8java.MessageJson.fixed;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Command-line decoder: a WAV file of 15 s in, one line per message out. */
final class DecodeProgram {
    private DecodeProgram() { }

    private static final String USAGE = "usage: decode <wav> [depth] [hashtable_file] [--png[=FILE]] [--extra-deep] [--json] [--cty.dat[=FILE]] [--threads N]";

    public static void main(String[] args) { System.exit(run(args, System.out, System.err)); }

    /** Returns the exit code. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            decode(args, out, err);
            return EXIT_OK;
        } catch (Stop stop) {
            err.println(stop.getMessage());
            return stop.code;
        }
    }

    private static Stop badUsage(String message) { return new Stop(EXIT_USAGE, message.isEmpty() ? USAGE : message + "\n" + USAGE); }

    private static void decode(String[] args, PrintStream out, PrintStream err) {
        long begin = System.nanoTime();
        String picture = null, threadsText = null, countryFile = null;
        boolean json = false, extraDeep = false, refineFix = false;
        List<String> words = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals(OPT_EXTRA_DEEP)) extraDeep = true;
            else if (arg.equals(OPT_JSON)) json = true;
            else if (arg.equals(OPT_CTY)) countryFile = "";
            else if (arg.startsWith(OPT_CTY_FILE)) countryFile = arg.substring(OPT_CTY_FILE.length());
            else if (arg.equals(OPT_REFINE_FIX)) refineFix = true;
            else if (arg.equals(OPT_PNG)) picture = "";
            else if (arg.startsWith(OPT_PNG_FILE)) picture = arg.substring(OPT_PNG_FILE.length());
            else if (arg.equals(OPT_THREADS)) threadsText = ++i < args.length ? args[i] : "";
            else if (arg.startsWith(OPT_THREADS_VALUE)) threadsText = arg.substring(OPT_THREADS_VALUE.length());
            else if (arg.startsWith(OPT_SHORT) && !arg.equals(STD_STREAM)) throw badUsage("unknown option " + arg);
            else words.add(arg);
        }
        if (System.getenv(ENV_SPECTROGRAM) != null) picture = System.getenv(ENV_SPECTROGRAM);
        if (words.isEmpty()) throw badUsage("");
        String file = words.get(0), depth = words.size() > 1 ? words.get(1) : "" + (extraDeep ? DEPTH_NORMAL : DEPTH_FAST);
        if (!depth.matches(DEPTH_FORM)) throw badUsage("depth must be 1, 2 or 3, not " + depth);
        if (extraDeep && depth.equals("" + DEPTH_FAST)) throw badUsage(OPT_EXTRA_DEEP + " needs depth 2 or 3");
        if (threadsText != null && threads(threadsText) < 1) throw badUsage(OPT_THREADS + " needs a whole number from 1 on");
        int threads = threads(threadsText != null ? threadsText : System.getenv(ENV_THREADS));

        Countries countries = countryFile == null ? null : countries(countryFile);
        short[] samples = read(file);
        Ft8Decoder decoder = threads < 1 ? new Ft8Decoder() : new Ft8Decoder(threads);
        Path callFile = words.size() > 2 ? path(words.get(2)) : null;
        if (callFile != null && Files.isRegularFile(callFile)) {
            try {
                decoder.callsigns().load(Files.readString(callFile, StandardCharsets.ISO_8859_1));
            } catch (IOException error) {
                err.println("cannot read " + callFile);
            }
        }
        DecodeOptions options = new DecodeOptions().depth(DecodeDepth.values()[Integer.parseInt(depth) - 1]).extraDeep(extraDeep).refineFix(refineFix);
        List<Ft8Message> messages = decoder.decode(samples, options);
        messages = messages.subList(0, Math.min(messages.size(), MAX_RESULTS));

        StringBuilder text = new StringBuilder(json ? "" : CSV_HEADER + (countries == null ? "" : CSV_COUNTRY) + "\n");
        for (int i = 0; i < messages.size(); i++) {
            Ft8Message m = messages.get(i);
            if (json) text.append(MessageJson.create(m, file, i, countries));
            else {
                text.append(String.join(CSV_SEPARATOR, file, Integer.toString(i), m.text(), fixed(m.sync(), 1), m.snr() + (m.extraDeep() ? EXTRA_DEEP_MARK : ""),
                    fixed(m.timeOffset(), 1), fixed(m.frequency(), 1), Integer.toString(m.aprioriType()), fixed(m.quality(), 2)));
                if (countries != null) text.append(CSV_SEPARATOR).append(Countries.senderOf(m.text()).flatMap(countries::find).map(Country::name).orElse(""));
            }
            text.append('\n');
        }
        out.print(text);
        out.flush();
        if (callFile != null) {
            try {
                Files.writeString(callFile, decoder.callsigns().toString(), StandardCharsets.ISO_8859_1);
            } catch (IOException error) {
                err.println("cannot write " + callFile + ", callsigns not saved");
            }
        }
        if (picture != null) {
            String name = picture.isEmpty() ? file.replaceFirst(EXT_WAV_FORM, "") + EXT_PNG : picture;
            try {
                writePicture(name, samples, messages, decoder.sync(), err);
            } catch (IOException error) {
                err.println("spectrogram: cannot write " + name);
            }
        }
        err.println(String.format(Locale.ROOT, "elapsed %.3f s", (System.nanoTime() - begin)*NS_TO_S));
    }

    private static int threads(String text) { return text != null && text.matches(THREADS_FORM) ? Integer.parseInt(text) : 0; }

    private static Path path(String name) {
        try {
            return Path.of(name);
        } catch (InvalidPathException error) {
            throw new Stop(EXIT_BAD_INPUT, "cannot open " + name);
        }
    }

    /** The country list is next to the jar of the program, or in a folder above. */
    private static Path standardCountryFile() throws URISyntaxException {
        Path folder = Path.of(DecodeProgram.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent(), up = folder;
        while (up != null && !Files.isRegularFile(up.resolve(CTY_FILE))) up = up.getParent();
        return (up == null ? folder : up).resolve(CTY_FILE);
    }

    private static Countries countries(String name) {
        String file = name;
        try {
            if (file.isEmpty()) file = standardCountryFile().toString();
            return Countries.read(Path.of(file));
        } catch (IOException | URISyntaxException | IllegalArgumentException error) {
            throw new Stop(EXIT_BAD_INPUT, "cannot read " + file);
        }
    }

    private static short[] read(String file) {
        try {
            WavFile wav = WavFile.read(path(file));
            if (wav.sampleRate() != SAMPLE_RATE) throw new Stop(EXIT_BAD_INPUT, "expected " + SAMPLE_RATE + " Hz, got " + wav.sampleRate());
            return wav.samples().length > SLOT_SAMPLES ? Arrays.copyOf(wav.samples(), SLOT_SAMPLES) : wav.samples();
        } catch (WavFile.FormatException error) {
            throw new Stop(EXIT_BAD_INPUT, error.getMessage());
        } catch (IOException error) {
            throw new Stop(EXIT_BAD_INPUT, "cannot open " + file);
        }
    }

    private static void writePicture(String name, short[] samples, List<Ft8Message> messages, SyncCurve sync, PrintStream err) throws IOException {
        Spectrogram picture = Spectrogram.draw(samples, messages, sync, pictureOptions()).orElse(null);
        if (picture == null) return;
        String table = System.getenv(ENV_SPEC_DEBUG);
        if (table != null && !table.isEmpty()) {
            List<String> lines = new ArrayList<>();
            for (Spectrogram.Level level : picture.levels()) {
                lines.add(String.format(Locale.ROOT, "%d %.2f %.4g %.4g %.4g", lines.size(), level.frequency(), level.noise(), level.mean(), level.maximum()));
            }
            Files.write(path(table), lines);
        }
        Files.write(path(name), picture.toPng());
        err.println("spectrogram: wrote " + name + " (" + messages.size() + " decode" + (messages.size() == 1 ? "" : "s") + " marked)");
    }

    // ---- settings of the spectrogram from the environment ----------------------------------

    private static double number(String name, double standard) {
        String text = System.getenv(name);
        if (text == null) return standard;
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException error) {
            return 0;
        }
    }
    private static boolean isOn(String name, boolean standard) { return (int)number(name, standard ? 1 : 0) != 0; }

    private static SpectrogramOptions pictureOptions() {
        SpectrogramOptions options = new SpectrogramOptions();
        boolean marks = isOn(ENV_SPEC_MARKS, true);
        return options
            .lowFrequency(number(ENV_SPEC_FMIN, options.lowFrequency())).highFrequency(number(ENV_SPEC_FMAX, options.highFrequency()))
            .darkest(number(ENV_SPEC_MIN, options.darkest())).brightest(number(ENV_SPEC_MAX, options.brightest()))
            .rowPixels((int)number(ENV_SPEC_ROWPX, options.rowPixels())).evenOut(isOn(ENV_SPEC_FLATTIME, options.evenOut()))
            .boxes(marks && isOn(ENV_SPEC_BOX, options.boxes())).labels(marks && isOn(ENV_SPEC_LABELS, options.labels()))
            .ruler(isOn(ENV_SPEC_RULER, options.ruler())).syncCurve(isOn(ENV_SPEC_SYNC, options.syncCurve()))
            .syncMaximum(number(ENV_SPEC_SYNCMAX, options.syncMaximum())).syncHeight((int)number(ENV_SPEC_SYNCH, options.syncHeight()));
    }
}
