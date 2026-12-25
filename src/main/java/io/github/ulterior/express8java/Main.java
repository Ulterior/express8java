// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import java.util.Arrays;

/** The programs of the jar: {@code java -jar express8java.jar decode ...} and {@code encode ...}. */
final class Main {
    private Main() { }

    public static void main(String[] args) {
        String program = args.length > 0 ? args[0] : "";
        String[] rest = args.length > 0 ? Arrays.copyOfRange(args, 1, args.length) : args;
        switch (program) {
            case CMD_DECODE -> DecodeProgram.main(rest);
            case CMD_ENCODE -> EncodeProgram.main(rest);
            default -> {
                System.err.println("usage: decode ... or encode ...; without anything more they show their usage");
                System.exit(Constants.EXIT_USAGE);
            }
        }
    }
}
