// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Messages as JSON objects on one line, as the decoder program prints them with --json. */
public final class MessageJson {
    private final StringBuilder text = new StringBuilder("{");

    private MessageJson() { }

    /** Makes the JSON object of a message.
     *
     * @param message what was decoded
     * @return the object */
    public static String create(Ft8Message message) { return create(message, null, null, null); }

    /** Makes the JSON object of a message.
     *
     * @param message what was decoded
     * @param file name of the recording, or null to leave it out
     * @param index number of the message, or null to leave it out
     * @param countries to add who sends the message, or null
     * @return the object */
    public static String create(Ft8Message message, String file, Integer index, Countries countries) {
        MessageJson json = new MessageJson();
        if (file != null) json.add("file", quoted(file));
        if (index != null) json.add("index", index);
        json.add("message", quoted(message.text())).add("snr", message.snr()).add("dt", fixed(message.timeOffset(), 1))
            .add("freq", fixed(message.frequency(), 1)).add("sync", fixed(message.sync(), 1)).add("quality", fixed(message.quality(), 2))
            .add("extra_deep", message.extraDeep()).add("expected", message.expected());
        if (countries != null) Countries.senderOf(message.text()).ifPresent(sender -> json.add("caller", caller(sender, countries)));
        return json.toString();
    }

    private static MessageJson caller(String callsign, Countries countries) {
        MessageJson json = new MessageJson().add("callsign", quoted(callsign));
        countries.find(callsign).ifPresent(c -> json.add("country", quoted(c.name())).add("prefix", quoted(c.prefix())).add("continent", quoted(c.continent()))
            .add("cq_zone", c.cqZone()).add("itu_zone", c.ituZone()).add("latitude", fixed(c.latitude(), 2)).add("longitude", fixed(c.longitude(), 2))
            .add("utc_offset", BigDecimal.valueOf(c.utcOffset()).stripTrailingZeros().toPlainString()).add("wae_only", c.waeOnly()));
        return json;
    }

    private MessageJson add(String name, Object value) {
        if (text.length() > 1) text.append(", ");
        text.append('"').append(name).append("\": ").append(value);
        return this;
    }

    @Override
    public String toString() { return text + "}"; }

    private static String quoted(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') quoted.append('\\').append(c);
            else if (c < ' ') quoted.append(String.format("\\u%04x", (int)c));
            else quoted.append(c);
        }
        return quoted.append('"').toString();
    }

    /** Writes a number with a fixed number of decimals. An exact half goes to the even digit, as in the C version.
     *
     * @param x the number
     * @param decimals how many
     * @return its text */
    public static String fixed(double x, int decimals) {
        String text = new BigDecimal(x).setScale(decimals, RoundingMode.HALF_EVEN).toPlainString();
        return x < 0 && !text.startsWith("-") ? "-" + text : text;
    }
}
