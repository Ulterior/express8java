// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** What the program tells on standard error, and the log file of --output, which gets that and more. Every line of the file is: date
 * and time (UTC), kind, text. All methods can be called from any thread; without an open file only say does something. */
final class Log {
    private Log() { }

    /** What a line of the file is about. The time of the last three is the start of the slot. */
    enum Kind {
        /** Version and settings. */
        START,
        /** What standard error tells: connections, errors. */
        NOTE,
        /** A decoded slot. */
        SLOT,
        /** A message of it. */
        MSG,
        /** A slot that was not decoded. */
        SKIP
    }

    record Line(Kind kind, String text) { }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(LOG_TIME_FORM, Locale.ROOT).withZone(ZoneOffset.UTC);
    private static FileChannel file;
    private static boolean failed;

    /** Appends to the file. */
    static synchronized void open(Path path) throws IOException {
        file = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        failed = false;
        file.write(ByteBuffer.wrap(new byte[] {'\n'}));       // a power cut can have left half a line
    }

    static synchronized void close() {
        try {
            if (file != null) file.close();
        } catch (IOException error) { /* everything was written before */ }
        file = null;
    }

    /** Writes lines to the file. After a note or a slot it makes sure that they survive a power cut. */
    static synchronized void write(Instant time, List<Line> lines) {
        if (file == null) return;
        StringBuilder text = new StringBuilder();
        boolean keep = false;
        for (Line line : lines) {
            text.append(String.format(LOG_FORM, TIME.format(time), line.kind.name().toLowerCase(Locale.ROOT), line.text)).append('\n');
            keep |= line.kind == Kind.NOTE || line.kind == Kind.SLOT;
        }
        try {
            for (ByteBuffer bytes = ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.UTF_8)); bytes.hasRemaining();) file.write(bytes);
            if (keep) file.force(false);
        } catch (IOException error) {
            if (!failed) System.err.println("cannot write the log file, is the disk full?");
            failed = true;
        }
    }

    /** A line only for the file, with the time of now. */
    static void note(Kind kind, String text) { write(Instant.now(), List.of(new Line(kind, text))); }

    /** Tells the user something. The messages go to the other output. */
    static void say(String text) {
        System.err.println(text);
        note(Kind.NOTE, text);
    }
}
