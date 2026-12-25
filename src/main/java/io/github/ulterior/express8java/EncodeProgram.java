// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** Command-line encoder: one message, or many from a file, as a WAV file. An existing file is never overwritten. */
final class EncodeProgram {
    private EncodeProgram() { }

    /** Standard input or output. */
    private static final String STREAM = "-";

    private static final String USAGE = """
        usage: encode ft8       [options] <out.wav> <message>
               encode multift8  [options] <out.wav> <messages.txt>

          ft8        one message, given on the command line
          multift8   many messages, one per line in a file (- for stdin),
                     spread across the band

          --help on either sub-command for the full option list
          (an existing output file is never overwritten -- remove it first)

        examples:
          encode ft8 -r 12000 -b 1500 out.wav "CQ G0ABC IO91"
          encode multift8 -r 12000 -c out.wav msgs.txt""";

    public static void main(String[] args) { System.exit(run(args, System.in, System.out, System.err)); }

    /** Returns the exit code. */
    static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        try {
            encode(args, in, out, err);
            return EXIT_OK;
        } catch (Stop stop) {
            err.println(stop.getMessage());
            return stop.code;
        } catch (Ft8MessageException error) {
            err.println(error.getMessage());
            return EXIT_NOT_POSSIBLE;
        }
    }

    private static void encode(String[] args, InputStream in, PrintStream out, PrintStream err) {
        String command = args.length > 0 ? args[0] : "";
        if (command.equals("-h") || command.equals("--help")) {
            out.println(USAGE);
            return;
        }
        if (!command.equals("ft8") && !command.equals("multift8")) {
            throw new Stop(EXIT_USAGE, (command.isEmpty() ? "" : "unknown sub-command '" + command + "'\n\n") + USAGE);
        }
        Options options = new Options(command, Arrays.asList(args).subList(1, args.length));
        if (options.isOn("help")) {
            out.println(options.help());
            return;
        }
        List<String> messages = options.isMany ? readMessages(options.words.get(0), in) : List.of(String.join(" ", options.words));
        List<float[]> signals = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            double frequency = options.baseband + i*(double)options.spacing;
            if (options.isOn("verbose")) err.println(String.format(Locale.ROOT, "encoding message #%d at %.1f Hz: %s", i + 1, frequency, messages.get(i)));
            signals.add(Ft8Encoder.encode(messages.get(i), frequency, options.rate));
        }
        if (options.isOn("single-channel")) signals = List.of(mix(signals));
        write(options.output, WavFile.create(options.rate*options.speedup, signals.toArray(float[][]::new)), out);
        if (options.isOn("verbose") && !options.output.equals(STREAM)) err.println("file " + options.output + " written successfully");
    }

    private static List<String> readMessages(String file, InputStream in) {
        String text;
        try {
            text = new String(file.equals(STREAM) ? in.readAllBytes() : Files.readAllBytes(Path.of(file)), StandardCharsets.ISO_8859_1);
        } catch (IOException | InvalidPathException error) {
            throw new Stop(EXIT_INPUT, "cannot read " + file);
        }
        List<String> messages = text.lines().filter(line -> !line.isEmpty()).toList();
        for (String message : messages) {
            if (message.length() > MSG_LEN) throw new Stop(EXIT_NOT_POSSIBLE, "a line is too long, a message has at most " + MSG_LEN + " characters: " + message);
        }
        if (messages.isEmpty()) throw new Stop(EXIT_MESSAGE_COUNT, file + " has no messages");
        if (messages.size() > MULTIFT8_MAX_MESSAGES) throw new Stop(EXIT_MESSAGE_COUNT, file + " has more than " + MULTIFT8_MAX_MESSAGES + " messages");
        return messages;
    }

    /** Adds up signals of the same length, so that the sum stays within -1 ... 1. */
    private static float[] mix(List<float[]> signals) {
        float[] sum = new float[signals.get(0).length];
        for (float[] signal : signals) for (int i = 0; i < sum.length; i++) sum[i] += signal[i]/signals.size();
        return sum;
    }

    private static void write(String file, byte[] data, PrintStream out) {
        if (file.equals(STREAM)) {
            out.write(data, 0, data.length);
            out.flush();
            return;
        }
        try (OutputStream output = Files.newOutputStream(Path.of(file), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            output.write(data);
        } catch (IOException | InvalidPathException error) {
            throw new Stop(EXIT_OUTPUT, "cannot write " + file);
        }
    }

    /** An option. Letter: 0 if there is none. Argument: N, F or null. Default: for each sub-command, null if it does not have the
     * option. */
    private record Option(String name, char letter, String argument, String text, String ft8, String multift8) { }

    private static final List<Option> ALL = List.of(
        new Option("help", '\0', null, "show help and exit immediately", "off", "off"),
        new Option("verbose", 'v', null, "enable verbose output", "off", "off"),
        new Option("sample-rate", 'r', "N", "the sample rate of the output file", "" + RATE_HIGH, "" + RATE_HIGH),
        new Option("baseband", 'b', "F", "the baseband freq of the signal in hertz", "" + BASEBAND_FT8, "" + BASEBAND_MULTIFT8),
        new Option("speedup", '\0', "N", "speedup signal by factor", "1", null),
        new Option("single-channel", 'c', null, "create a single channel output file", null, "off"),
        new Option("spacing", '\0', "N", "spacing between transmitted signals in Hz", null, "" + SPACING_DEFAULT));

    /** The command line of a sub-command. */
    private static final class Options {
        private final String command;
        private final Map<String, String> values = new HashMap<>();
        final boolean isMany;
        final List<String> words = new ArrayList<>();
        String output;
        int rate, speedup, spacing;
        double baseband;

        Options(String command, List<String> args) {
            this.command = command;
            isMany = command.equals("multift8");
            for (Option option : ALL) if (defaultOf(option) != null) values.put(option.name, defaultOf(option));
            parse(args);
            if (isOn("help")) return;
            rate = whole("sample-rate", 0);
            speedup = whole("speedup", 1);
            spacing = whole("spacing", 0);
            try {
                baseband = Double.parseDouble(values.get("baseband"));
            } catch (NumberFormatException error) {
                baseband = Double.NaN;
            }
            if (!Double.isFinite(baseband)) throw bad("--baseband needs a number, not " + values.get("baseband"));
            if (rate != RATE_LOW && rate != RATE_HIGH) throw bad("sample rate must be " + RATE_LOW + " or " + RATE_HIGH + ", not " + rate);
            if (baseband < BASEBAND_MIN) throw bad("baseband freq must be at least " + BASEBAND_MIN + " Hz, not " + values.get("baseband") + " Hz");
            int most = Integer.MAX_VALUE/RATE_HIGH;
            if (speedup < 1 || speedup > most) throw bad("--speedup must be from 1 to " + most);
            if (words.size() < 2 || (isMany && words.size() > 2)) throw bad((words.size() > 2 ? "too many" : "not enough") + " arguments\n" + help());
            output = words.remove(0);
            if (!output.equals(STREAM) && exists(output)) throw bad("file " + output + " already exists, not overwriting");
        }

        private static boolean exists(String file) {
            try {
                return Files.exists(Path.of(file));
            } catch (InvalidPathException error) {
                throw bad("cannot write " + file);
            }
        }

        private static Stop bad(String message) { return new Stop(EXIT_BAD_INPUT, message); }
        private String defaultOf(Option option) { return isMany ? option.multift8 : option.ft8; }

        boolean isOn(String name) { return "on".equals(values.get(name)); }

        private int whole(String name, int without) {
            String text = values.get(name);
            if (text == null) return without;
            if (!text.matches("[0-9]{1,9}")) throw bad("--" + name + " needs a whole number, not " + text);
            return Integer.parseInt(text);
        }

        String help() {
            String name = isMany ? "source-file-name" : "message", what = isMany ? "the path to the source file, - for stdin" : "the message to transmit";
            StringBuilder text = new StringBuilder("usage: encode " + command + " [OPTION]... <output-file-name> <" + name + ">\n\nwith parameters\n"
                + " <output-file-name> the path to the output file, - for stdout\n <" + name + "> " + what + "\nwhere OPTION is zero or more of");
            for (Option option : ALL) {
                if (defaultOf(option) == null) continue;
                text.append("\n ").append(option.letter == 0 ? "" : "-" + option.letter + ", ").append("--").append(option.name)
                    .append(option.argument == null ? "" : " " + option.argument).append(' ').append(option.text)
                    .append(" [default: ").append(defaultOf(option)).append(']');
            }
            return text.toString();
        }

        private Option find(Predicate<Option> wanted, String given) {
            return ALL.stream().filter(option -> defaultOf(option) != null && wanted.test(option)).findFirst().orElseThrow(() -> bad("unknown option " + given));
        }

        /** Takes the options out: --name value, --name=value, -n value, -nvalue, and -cv for several without a value. */
        private void parse(List<String> args) {
            for (int i = 0; i < args.size(); i++) {
                String arg = args.get(i);
                if (arg.equals("--")) {
                    words.addAll(args.subList(i + 1, args.size()));
                    return;
                }
                if (!arg.startsWith("-") || arg.length() < 2) {
                    words.add(arg);
                    continue;
                }
                Option option;
                String value = null;
                if (arg.startsWith("--")) {
                    String[] parts = arg.substring(2).split("=", 2);
                    option = find(o -> o.name.equals(parts[0]), arg);
                    if (parts.length > 1) value = parts[1];
                    if (option.argument == null && value != null) throw bad("--" + option.name + " takes no value");
                } else {
                    int k = 1;
                    for (; ; k++) {
                        char letter = arg.charAt(k);
                        option = find(o -> o.letter == letter, "-" + letter);
                        if (option.argument != null || k + 1 == arg.length()) break;
                        values.put(option.name, "on");
                    }
                    if (k + 1 < arg.length()) value = arg.substring(k + 1);
                }
                if (option.argument != null && value == null) {
                    if (++i == args.size()) throw bad(arg + " needs a value");
                    value = args.get(i);
                }
                values.put(option.name, option.argument == null ? "on" : value);
            }
        }
    }
}
