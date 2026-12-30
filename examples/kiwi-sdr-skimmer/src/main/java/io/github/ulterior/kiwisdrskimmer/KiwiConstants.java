// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

import static io.github.ulterior.express8java.Ft8Decoder.SLOT_SAMPLES;

import java.util.List;

/** All constants of this program. */
final class KiwiConstants {
    private KiwiConstants() { }

    /** A band, and a frequency in kHz. */
    record Band(String name, int khz) { }

    // ==== command line ===========================================================

    static final String OPT_SHORT = "-";                    // before the letter of an option
    static final String OPT_HELP_LONG = "--help";
    static final String OPT_HELP_SHORT = "-h";
    static final String OPT_DEPTH = "--depth";
    static final String OPT_EXTRA_DEEP = "--extra-deep";
    static final String OPT_JSON = "--json";
    static final String OPT_CTY = "--cty.dat";              // add the country of the caller, ...
    static final String OPT_CTY_FILE = "--cty.dat=";        //   ... from another file
    static final String OPT_LIST = "--list";
    static final String OPT_USER = "--user";
    static final String OPT_PASSWORD = "--password";
    static final String OPT_CENTRE = "--cf";
    static final String OPT_WIDTH = "--bw";
    static final String OPT_SAVE = "--save";
    static final String OPT_OUTPUT = "--output";
    /** The usual FT8 frequencies of the bands a KiwiSDR receives, in kHz. */
    static final List<Band> BANDS = List.of(new Band("160m", 1840), new Band("80m", 3573), new Band("60m", 5357), new Band("40m", 7074), new Band("30m", 10136),
        new Band("20m", 14074), new Band("17m", 18100), new Band("15m", 21074), new Band("12m", 24915), new Band("10m", 28074));
    static final String BAND_EXAMPLE = "20m";
    static final String FREQ_FORM = "[0-9]+\\.?[0-9]*|\\.[0-9]+";
    static final String WHOLE_FORM = "[-+]?[0-9]{1,9}";
    static final int FREQ_EXAMPLE = 14074;
    static final int FREQ_MIN = 100;
    static final int FREQ_MAX = 32000;
    static final int DEPTH_FAST = 1;
    static final int DEPTH_DEEP = 3;
    static final int CENTRE_DEFAULT = 1500;                 // Hz above the dial frequency
    static final int WIDTH_DEFAULT = 2400;
    static final int WIDTH_MIN = 100;
    static final int PASSBAND_MAX = 6000;                   // half the sample rate
    static final String USER_DEFAULT = "express8java";      // shown in the receiver's list of users

    static final int EXIT_OK = 0;
    static final int EXIT_BAD_INPUT = 1;
    static final int EXIT_USAGE = 2;

    // ==== files and output =======================================================

    static final String LIST_FILE = "kiwi_receivers.txt";   // these two are next to the jar, or in a folder above
    static final String CTY_FILE = "cty.dat";
    static final String COMMENT = "#";                      // starts a comment in the list
    static final String SAVE_FORM = "yyMMdd_HHmmss'.wav'";  // start of the slot, UTC
    static final String TIME_FORM = "HHmmss";
    static final String HEAD_TIME_FORM = "HH:mm:ss";
    static final String ROW_FORM = "%s %4d%s%5s %5s ~  %s"; // as in WSJT-X: time, SNR, time offset, frequency and message
    static final String ROW_COUNTRY_FORM = "%-22s  %s";     // the message with the country
    static final String LOG_TIME_FORM = "yyyy-MM-dd HH:mm:ss";               // in the file of --output
    static final String LOG_FORM = "%s  %-5s  %s";          // a line of it: time, kind, text
    static final String LOG_ROW_FORM = "%4d%s %5s %6s %5s %5s  %s%s";        // a message in it: SNR, time offset, frequency, sync, quality, text, country
    static final String LOG_COUNTRY = " | ";                // before the country
    static final String EXTRA_DEEP_MARK = "*";              // after the SNR of a message that only --extra-deep finds
    static final String EXPECTED_MARK = "+";                // after the SNR of a message that was only found because it was expected
    static final String JSON_FORM = "{\"time\": \"%s\", \"receiver\": \"%s\", \"level_dbm\": %s, \"received\": %s, \"dial_khz\": %s, \"rf_khz\": %s, %s";

    // ==== times ==================================================================

    static final int STEP_MS = 100;                         // wait at most this long for the network
    static final int KEEPALIVE_MS = 1000;
    static final int CONNECT_MS = 30000;                    // lookup, connection and login
    static final int CONNECT_LIST_MS = 10000;               //   ... with others left to try
    static final int STALL_MS = 10000;                      // no audio for this long: reconnect
    static final int CLOSE_MS = 1000;                       // for saying goodbye
    static final int END_MS = 10000;                        // for decoding what is left after Ctrl+C
    static final int BACKOFF_MIN_MS = 2000;                 // pauses between attempts, doubled each time
    static final int BACKOFF_MAX_MS = 60000;
    static final int ADDRESS_MS = 5000;                     // the receiver looks up its own address
    static final int BUSY_MS = 30000;                       // the receiver is full or down
    static final int UPDATE_MS = 60000;                     // the receiver updates its database
    static final int REDIRECT_MS = 2000;
    static final int MOVE_ON_MS = 1000;                     // before the next receiver of the list
    static final int PASS_MS = 60000;                       // before the list is tried again
    static final int MS_PER_S = 1000;
    static final int NS_PER_MS = 1000000;
    static final double NS_TO_S = 1e-9;
    static final double HZ_PER_KHZ = 1000;
    static final int MAX_REDIRECTS = 6;

    static final int QUIET_SLOTS = 5;                       // after so many slots without a message it goes on to another receiver

    // timing of the audio, see KiwiSource
    static final int RATE_SPREAD = 100;                     // samples/s; other rates than 12000 are not supported
    static final double GAP_S = 1;                          // all of a window later than this: audio is missing ...
    static final double DRIFT_S = 0.01;                     //   ... or than this: the receiver's clock is slow
    static final int WINDOW_MS = 3000;
    static final double SLIP_S = 0.2;                       // within a slot, corrections up to this wait for the next one
    static final double FLUSH_S = 3;                        // a slot is closed this long after its end
    static final int SLOT_SECONDS = 15;
    static final int COVER_MIN = SLOT_SAMPLES/4*3;          // samples of a slot that have to be there
    static final double COVER_FULL = 0.995;                 // part from which on it counts as complete
    static final int SLOTS_WAITING = 2;                     // slots that wait to be decoded

    // the delay of a receiver, from the time offsets of the messages
    static final int DELAY_MESSAGES = 5;                    // needs this many ...
    static final int DELAY_KEEP = 50;                       //   ... and uses the last ones
    static final double DELAY_STEP = 0.1;                   // s; smaller changes are not made
    static final double DELAY_MAX = 5;
    static final int DELAY_EMPTY = 2;                       // after so many slots without a message ...
    static final double DELAY_GUESS = 2.5;                  //   ... it tries this, as the decoder finds nothing that is later

    // ==== protocol ===============================================================

    static final String ADDRESS_FORM = "(?:(https?|wss?)://)?([^:/?#\\s]+)(?::([0-9]{1,5}))?(?:[/?#].*)?";
    static final int KIWI_PORT = 8073;
    static final int HTTP_PORT = 80;
    static final int HTTPS_PORT = 443;
    static final int MAX_PORT = 65535;
    static final int HTTP_REDIRECT = 300;                   // status of an HTTP answer: from here on it names another address ...
    static final int HTTP_ERROR = 400;                      //   ... and from here on there is nothing
    static final double RANGE_DEFAULT = 30000;              // kHz, highest frequency of a receiver
    static final int MESSAGE_MAX = 1 << 20;                 // bytes; no receiver sends more at a time
    static final String TAG_AUDIO = "SND";
    static final String TAG_MESSAGE = "MSG";
    static final int TAG_LEN = 3;
    static final int SND_HEADER = TAG_LEN + 7;              // flags, sequence number, S-meter
    static final int SND_METER = TAG_LEN + 5;               // byte offset of the S-meter
    static final int FLAG_STEREO = 0x08;
    static final int FLAG_ADPCM = 0x10;
    static final int FLAG_LITTLE = 0x80;                    // little-endian samples
    static final double METER_SCALE = 0.1;                  // S-meter in dBm
    static final double METER_ZERO = -127;

    // IMA ADPCM
    static final int[] ADPCM_STEPS = {
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
        107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428,
        4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350,
        22385, 24623, 27086, 29794, 32767};
    static final int[] ADPCM_MOVES = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};
}
