// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.kiwisdrskimmer.KiwiConstants.*;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A KiwiSDR receiver on the internet. portGiven: its address had a port. */
record Receiver(String host, int port, boolean secure, boolean portGiven) {
    private static final Pattern FORM = Pattern.compile(ADDRESS_FORM);

    /** An address as in the browser. With http:// and no port it means port 80; a bare host the KiwiSDR's own port. What follows
     * the port, as in links copied from a receiver's page, is ignored. Empty if it is no address. */
    static Optional<Receiver> parse(String text) {
        Matcher match = FORM.matcher(text.strip());
        if (!match.matches()) return Optional.empty();
        String scheme = match.group(1), number = match.group(3);
        boolean secure = scheme != null && scheme.endsWith("s");
        int port = number != null ? Integer.parseInt(number) : secure ? HTTPS_PORT : scheme != null ? HTTP_PORT : KIWI_PORT;
        return port > 0 && port <= MAX_PORT ? Optional.of(new Receiver(match.group(2), port, secure, number != null)) : Optional.empty();
    }

    String label() { return host + ":" + port; }
    boolean isSame(Receiver other) { return other != null && label().equals(other.label()) && secure == other.secure; }
}
