// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** Every constant of the library and the programs, in one place. Changing a value in groups 1, 2, 4 or 5 breaks
 * compatibility with FT8; one in group 3 changes what is decoded. */
final class Constants {
    private Constants() { }

    // ==== 1  FT8 protocol ========================================================

    // LDPC (174,91) code
    static final int LDPC_N = 174;                          // bits of a codeword
    static final int LDPC_K = 91;                           // information bits: MSG_BITS + CRC_BITS
    static final int LDPC_M = 83;                           // parity bits
    static final int BIT_CHECKS = 3;                        // parity checks of each bit
    static final int CHECK_BITS = 7;                        // bits of each parity check (some have 6)
    static final int MSG_BITS = 77;
    static final int CRC_BITS = 14;
    static final int CRC_POLYNOMIAL = 0x2757;               // without its highest term
    static final int CRC_INPUT_BITS = 82;                   // the message and 5 zeros

    // the 79 symbols: Costas 7, data 29, Costas 7, data 29, Costas 7
    static final int SYMBOLS = 79;
    static final int DATA_SYMBOLS = 58;
    static final int[] COSTAS = {3, 1, 4, 0, 6, 5, 2};
    static final int COSTAS_LEN = 7;
    static final int COSTAS_ARRAYS = 3;
    static final int COSTAS_STEP = 36;                      // symbols from one Costas array to the next

    // 8-FSK with Gaussian shaping
    static final int TONES = 8;
    static final int SYMBOL_BITS = 3;                       // bits per data symbol
    static final int[] GRAY_MAP = {0, 1, 3, 2, 5, 6, 4, 7};
    static final float BAUD = 6.25f;                        // symbols per second, and Hz between tones
    static final double GFSK_BT = 2.0;                      // bandwidth-time product of the pulse
    static final int PULSE_SYMBOLS = 3;                     // symbols that a pulse extends over
    static final int RAMP_FRACTION = 8;                     // 1/8 symbol of fade-in and fade-out
    static final float NOMINAL_START = 0.5f;                // s: a signal starts this long after the slot

    // ==== 2  audio and transforms ================================================

    static final double TWO_PI = 2*Math.PI;
    static final double LN2 = Math.log(2);
    static final int SAMPLE_RATE = 12000;
    static final int SLOT_SAMPLES = 180000;                 // 15 s
    static final int SYMBOL_SAMPLES = 1920;                 // SAMPLE_RATE/BAUD
    static final int SIGNAL_SAMPLES = SYMBOLS*SYMBOL_SAMPLES;

    // candidates are demodulated at 200 samples per second
    static final int DOWN = 60;                             // SAMPLE_RATE/200
    static final int DOWN_RATE = SAMPLE_RATE/DOWN;
    static final int DOWN_SYMBOL = 32;                      // samples per symbol
    static final int DOWN_FFT = 3200;                       // 16 s
    static final int DOWN_SAMPLES = 2812;                   // samples used; later ones count as empty
    static final int TAPER_BINS = 100;                      // tapered bins at each edge of the band
    static final float BAND_BELOW = 1.5f;                   // the band cut out for a signal, in tones
    static final float BAND_ABOVE = 8.5f;                   //   below and above its lowest tone

    // spectra for the sync search and the noise baseline
    static final int SPEC_FFT = 3840;                       // 2*SYMBOL_SAMPLES
    static final int SPEC_BINS = 1920;
    static final float SPEC_DF = 3.125f;                    // Hz per bin
    static final int SYMBOL_STEPS = 4;                      // spectra per symbol
    static final int SPEC_STEP = SYMBOL_SAMPLES/SYMBOL_STEPS;
    static final int SYNC_SPECTRA = 372;                    // (SLOT_SAMPLES - SYMBOL_SAMPLES)/SPEC_STEP + 1
    static final int BASE_SPECTRA = 92;                     // for the baseline: half-overlapped
    static final float SPEC_SCALE = 1f/90000f;
    static final float WINDOW_SCALE = 300f;
    static final double[] NUTTALL = {0.3635819, -0.4891775, 0.1365995, -0.0106411};

    // spectrum of the whole recording: 16 s, 1/16 Hz per bin
    static final int BAND_FFT = 192000;
    static final int BAND_BLOCK = 16;                       // bins per block (1 Hz) of the change record
    static final int BAND_MAX_BIN = 80384;                  // bins kept (5024 Hz; the band ends below)
    static final int BAND_BLOCKS = BAND_MAX_BIN/BAND_BLOCK;
    static final int BAND_ALIGN = 256;                      // the kept band starts and ends at multiples

    // signal subtraction
    static final int FILTER_LEN = 4000;                     // length of the low-pass filter
    static final int SUB_BLOCK = 16;                        // its output is computed every 16th sample
    static final int SUB_BLOCKS = SIGNAL_SAMPLES/SUB_BLOCK;
    static final int FILTER_LEN_LONG = 9600;                // the same in the second stage of extraDeep
    static final float TOGETHER_NEAR = 50f;                 // Hz: stations closer than this overlap; their amplitudes are found together, ...
    static final int TOGETHER_STEP = 64;                    //   ... at every 64th sample, ...
    static final int TOGETHER_TASK = 64;                    //   ... this many points per task, ...
    static final int TOGETHER_ROUNDS = 15;                  //   ... in this many rounds, ...
    static final float TOGETHER_DAMP = 0.01f;               //   ... a little too small, in case two of them are hardly different
    static final float TOGETHER_LEAST = 1e-4f;              // less of the filter's window than this is none
    static final int NO_START = Integer.MIN_VALUE;          // the refined start of a signal is not known
    static final int PHASE_BLOCK = 32;                      // samples per phase block
    static final int TRIALS = 3;                            // start times compared by the refinement
    static final int TRIAL_STEP = 90;                       // samples between them
    static final int TRIAL_FFT = 45000;                     // half the real FFT that measures the rest
    // the corrected refinement measures only the band of the signal, which a filter cuts out
    static final int ZOOM = 15;                             // its output is needed at every 15th sample. It is a sum of as many ...
    static final int ZOOM_ORDER = 3;                        //   ... this many times over
    static final int ZOOM_ROW = 16;                         // a block of samples and one more, for whole vectors
    static final int ZOOM_FFT = SLOT_SAMPLES/ZOOM;          // of that output
    static final int ZOOM_GAINS = 480;                      // bins from the middle of the band to its ends, and some more

    // ==== 3  decoder settings ====================================================

    static final int DEPTH_FAST = 1;
    static final int DEPTH_NORMAL = 2;
    static final int DEPTH_DEEP = 3;

    // the middle stage uses the first 13.5 s of the audio
    static final int MIDDLE_SAMPLES = 47*3456;
    static final float EARLY_MAX_DT = 0.396f;               // s: later signals are not complete at the middle stage
    static final int PASSES_FAST = 2;                       // passes per stage at depth 1 ...
    static final int PASSES_FULL = 3;                       //   ... and at depths 2 and 3
    static final int TRIED_TRACKER = 8;                     // added to the depth for failed candidates that were tried with the tracker
    static final int MAX_PASSES = 18;                       // searches per recording

    // band searched, Hz
    static final int BAND_LOW = 200;
    static final int BAND_HIGH = 4000;
    static final int BAND_LOW_LIMIT = 100;                  // the decoder cannot go beyond these
    static final int BAND_HIGH_LIMIT = 4910;
    static final int BAND_MIN_WIDTH = 100;
    static final int BAND_MARGIN_LOW = 20;                  // spectrum kept beyond the band
    static final int BAND_MARGIN_HIGH = 70;
    static final int QSO_FREQ = 1500;                       // tried first ...
    static final int QSO_NEAR = 10;                         //   ... with everything this near to it

    // sync search: lags in spectra (1/4 symbol)
    static final float SYNCMIN_EARLY = 2.0f;                // threshold for candidates
    static final float SYNCMIN_NORMAL = 1.6f;
    static final float SYNCMIN_DEEP = 1.3f;
    static final float SYNCMIN_TRACK = 1.3f;                // with the channel tracker
    static final int SYNC_LAG_MAX = 62;
    static final int SYNC_LAGS = 2*SYNC_LAG_MAX + 1;
    static final int SYNC_LAG_NEAR = 10;
    static final int SYNC_LAG_START = 12;                   // lag 0 is a start 0.5 s into the slot
    static final float SYNC_PERCENTILE = 0.40f;             // the bin that stands for no signal
    static final int MAX_CANDIDATES = 600;                  // candidates of a pass, without duplicates
    static final float DUP_FREQ = 4.0f;                     // two candidates nearer than this in Hz ...
    static final float DUP_TIME = 0.04f;                    //   ... and s are one

    // one candidate
    static final int TIME_SEARCH = 10;                      // 5 ms steps, first search ...
    static final int TIME_REFINE = 4;                       //   ... and second
    static final int FREQ_OFFSETS = 11;                     // frequency offsets tried ...
    static final float FREQ_STEP = 0.5f;                    //   ... this far apart in Hz
    static final float FREQ_SEARCH = 2.5f;                  // the largest one
    static final int SYNC_REJECT = 6;                       // with at most this many good sync symbols a
                                                            // candidate is given up
    static final int SYNC_WEAK = 10;                        // with at most this many it needs SNR_MIN
    static final int LLR_SETS = 4;                          // sets of soft bits: 1, 2, 3 symbols, ratios
    static final float LLR_SCALE = 2.83f;
    // Second try of a signal that did not decode, a little beside the best time and frequency of its sync symbols: steps {time,
    // frequency} of 5 ms and of SECOND_TRY_HZ. The first SECOND_TRIES at depth 2, all at depth 3.
    static final int SYNC_SECOND_TRY = 10;                  // least number of good sync symbols
    static final int SECOND_TRIES = 4;
    static final float SECOND_TRY_HZ = 0.25f;
    static final int[][] SECOND_TRY_STEPS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {-2, 0}, {2, 0}, {0, -2}, {0, 2}};
    static final float LLR_LIMIT = 3.0e38f;                 // anything larger is no number
    static final int MAX_HARD_ERRORS = 36;
    static final float SNR_MIN = -24f;                      // dB
    static final float SNR_BANDWIDTH_DB = 27f;              // from a tone's bandwidth to 2500 Hz
    static final float SNR_NOISE_SCALE = 3.0e6f;
    static final float SNR_RATIO_MIN = 0.1f;                // below this ...
    static final float SNR_RATIO_FLOOR = 0.001f;            //   ... the ratio counts as this
    static final float QUAL_SCALE = 60f;                    // quality = 1 - (errors + distance)/60
    static final double REUSE_CHANGE = 1e-8;                // a failed candidate is tried again if its band
                                                            // changed by more than this share of its energy, ...
    static final double REUSE_CHANGE_DEEP = 1e-4;           //   ... beyond depth 2 ...
    static final double REUSE_CHANGE_LAST = 1e-2;           //   ... and in the last stage of extraDeep

    // noise baseline
    static final int BASE_SEGMENTS = 10;
    static final int BASE_PERCENTILE = 10;
    static final int BASE_TERMS = 5;                        // of the polynomial
    static final int BASE_POINTS = 1000;
    static final float BASE_RAISE_DB = 0.65f;
    static final float BASE_REF_DB = 40f;
    static final double FIT_MIN_POWER = 1e-20;              // a term is left out if its mean square over the
                                                            // points is no more than this

    // belief propagation
    static final int BP_MAX_ITER = 30;
    static final int BP_STALL = 5;                          // give up after this many rounds without gain
    static final int BP_MIN_ITER = 10;                      //   ... but not before this one
    static final int BP_MIN_CHECKS = 15;                    //   ... nor with so few checks unsatisfied

    static final int BP_LEARNT = 6;                         // the round that tells the channel tracker what it has
                                                            // learnt. If it does not converge, later ones are
                                                            // chaotic: rounding would change the messages

    // ordered-statistics decoding
    static final int OSD_NONE = -1;                         // sets of soft bits tried: no decoding of this kind, ...
    static final int OSD_ON_BITS = 0;                       //   ... only the ones that were received, ...
    static final int OSD_TRIES_DEEP = 2;                    //   ... at depth 3 this many from belief propagation ...
    static final int OSD_MAX_TRIES = 3;                     //   ... and with the channel tracker, too
    static final int OSD_PIVOT_EXTRA = 20;                  // columns past LDPC_K searched for a pivot
    static final int OSD_TEST_BITS = 40;                    // parity bits looked at first ...
    static final int OSD_MAX_ERRORS = 12;                   //   ... and the most errors allowed in them
    static final int OSD_HASH_BITS = 14;                    // parity bits hashed to find triples

    // channel tracker, see Tracker. The gain of the channel is one of TRACK_LEVELS amplitudes and TRACK_PHASES phases.
    static final int TRACK_LLR = LLR_SETS;                  // number of its set of soft bits
    static final int TRACK_PHASES = 16;
    static final int TRACK_LEVELS = 3;
    static final double TRACK_OFFSET = 0.2;                 // one frequency offset: radians per symbol, 0.2 Hz
    // Models of the channel: with fast fading, slow fading, a phase that says next to nothing, and no fading.
    static final float TRACK_FAST_STEP = 0.8f;              // how much the phase wanders per symbol: standard deviation ...
    static final float TRACK_SLOW_STEP = 0.4f;
    static final float TRACK_LOOSE_STEP = 3.0f;
    static final float TRACK_STEADY_STEP = 0.2f;
    static final float TRACK_FAST_STAY = 0.5f;              //   ... and the probability that the amplitude stays
    static final float TRACK_SLOW_STAY = 0.7f;
    static final float TRACK_LOOSE_STAY = 0.5f;
    static final int TRACK_SLOW_OFFSETS = 1;                // frequency offsets each way
    static final int TRACK_STEADY_OFFSETS = 5;
    static final double TRACK_TAP_MIN = 1e-4;               // less likely steps are left out
    static final int TRACK_ROUNDS = 2;                      // rounds with what the error correction has learnt ...
    static final float TRACK_FEEDBACK = 0.8f;               //   ... and the share of it that is used
    static final float TRACK_FEEDBACK_MAX = 8f;
    static final float TRACK_KNOWN = 20f;                   // log-likelihood ratio of a bit that is known a priori
    static final int TRACK_OSD_TRIES = 2;
    static final int TRACK_TRIES = 3;                       // second tries, as above: at depth 2; all of these at depth 3
    static final int[][] TRACK_TRY_STEPS = {{-1, 0}, {1, 0}, {-2, 0}, {2, 0}, {-3, 0}, {3, 0}, {0, -1}, {0, 1}, {0, -2}, {0, 2}};
    static final float TRACK_UNLIKELY = 5f;                 // models this much (e^5) less likely than the best are left out
    static final float TRACK_SNR_MIN = 0.5f;                // signal to noise in a tone is taken as at least this ...
    static final float TRACK_SNR_MAX = 40f;                 //   ... and at most this
    static final float TRACK_LOG_MIN = -80f;                // logarithm of the least likelihood of a symbol
    // The numbers of the tracker have to stay above the least normal one, 1e-38, below which processors are very slow. So the
    // likelihoods, which go down to e^-80, are multiplied by a power of 2, and gains less likely than this are left out.
    static final float TRACK_SCALE = 0x1p110f;
    static final float TRACK_GAIN_MIN = 1e-32f;
    static final float TRACK_PULSE = 2.2f;                  // a symbol with this many times the usual noise was hit by a pulse
    static final float TRACK_WEAK_TONES = 6.4f;             // mean noise of the tones but the strongest, in units of one tone
    static final float TRACK_TONE_NOISE_MIN = 0.8f;         // least noise of one tone, relative to the mean
    // A signal that does not decode is tried again as if other stations were in the way: with some tones that are hit by them,
    // then with other noise in each tone, then with both.
    static final float TRACK_HIT = 0.05f;                   // share of the tones that are hit ...
    static final float TRACK_HIT_NOISE = 5f;                //   ... and their noise, relative to the usual
    static final float TRACK_CALM = 0.7f;                   // the noise of a tone is the mean of this share of its powers, the weakest ...
    static final float TRACK_UNEVEN_MIN = 0.3f;             //   ... but at least this, relative to the mean of the tones
    // what a candidate has to reach: log of its probability against noise alone
    static final float TRACK_QUICK = 15f;                   // in the quick test
    static final float TRACK_FIRST = 12f;                   // with the first model
    static final float TRACK_ALL = 25f;                     // with all models
    // A message with many errors has to explain the recording better than chance, less a margin, as no model of the channel is
    // exact: this much, and this share of the evidence for a signal.
    static final int TRACK_CHECK_ERRORS = 24;
    static final float TRACK_CHECK_SLACK = 10f;
    static final float TRACK_CHECK_SHARE = 0.01f;
    // Some kinds of message are rare on the air, but random bits are often one: /R at a callsign, /P at both, R with a locator, the
    // contest messages, a callsign of 11 characters. Free text and telemetry can be any bits. These are checked from fewer
    // errors on, and have to be better than chance by this much.
    static final int TRACK_CHECK_ERRORS_RARE = 16;
    static final float TRACK_CHECK_LEAST_RARE = 5f;
    static final float TRACK_CHECK_LEAST_TEXT = 0f;
    // What the soft bits of the tracker have to promise, or the ordered-statistics decoding is left out: their information in
    // bits, of which a message needs 91, less the fewest failed checks of belief propagation. The least with which a message was
    // found in 861 busy slots is given behind.
    static final float TRACK_LEAST_FIRST = -15f;            // in the first round: -8
    static final float TRACK_LEAST_ROUNDS = 5f;             // in the first round, for more rounds: 11
    static final float TRACK_LEAST_LAST = 8f;               // in the last round: 15
    static final float TRACK_LEAST_OTHERS = 45f;            // in the first round, to try those of the decoder without the tracker, too
    static final float OSD_LEAST_MORE = 12f;                // for more than the first set of sums from belief propagation
    static final int INFORMATION_STEPS = 16;                // table of the information in a soft bit: steps for 1 ...
    static final int INFORMATION_SIZE = 256;                //   ... and all of them

    // a-priori decoding: the types of known message
    static final int AP_CQ = 1;                             // CQ ??? ???
    static final int AP_MYCALL = 2;                         // MyCall ??? ???
    static final int AP_BOTH_CALLS = 3;                     // MyCall DxCall ???
    static final int AP_RRR = 4;                            // MyCall DxCall RRR
    static final int AP_73 = 5;
    static final int AP_RR73 = 6;                           // sent as a locator, as most programs do
    static final int AP_RR73_REPORT = 7;                    // sent as a report, as WSJT-X does from version 3.3 on;
                                                            // counts as AP_RR73
    /** The types tried in each state of a contact. */
    static final int[][] AP_TYPES = {
        {AP_CQ, AP_MYCALL}, {AP_MYCALL, AP_BOTH_CALLS}, {AP_MYCALL, AP_BOTH_CALLS}, 
        {AP_BOTH_CALLS, AP_RRR, AP_73, AP_RR73, AP_RR73_REPORT}, {AP_BOTH_CALLS, AP_RRR, AP_73, AP_RR73, AP_RR73_REPORT},
        {AP_BOTH_CALLS, AP_CQ, AP_MYCALL}};
    static final int AP_WIDTH = 75;                         // Hz around the QSO frequency
    static final float AP_LLR_GAIN = 1.01f;
    static final int AP_CALL_BITS = 29;                     // a callsign and its /R or /P
    static final String AP_DUMMY_CALL = "KA1ABC";           // stands for an unknown second callsign

    // Expected messages, see Memory.java: what the stations of the last slots have sent, or would send next, is compared with what is
    // left of the audio
    static final int MEMORY_SLOTS = 8;                      // slots back
    static final int MEMORY_ANSWERS = 3;                    //   ... and for messages that ask for an answer
    static final int MEMORY_STATIONS = 600;                 // looked for in a slot
    static final int MEMORY_PARTNERS = 4;                   // whom a station has called, its last ones
    static final int MEMORY_TEXTS = 2048;                   // expected of a station
    static final float MEMORY_NEAR = 10f;                   // Hz: a station heard at two places further apart than this sends two signals
    static final int MEMORY_DF = 4;                         // it is looked for around its last place, this many steps each way in frequency ...
    static final int MEMORY_DT = 4;                         //   ... and in time ...
    static final float MEMORY_HZ = 0.5f;                    //   ... of 0.5 Hz and 5 ms, ...
    static final int MEMORY_COARSE = 2;                     //   ... first only at every second one
    static final int MEMORY_GROUPS = 4;                     // the amplitudes of 1, 2, 4 and 8 symbols are added before they are squared
    static final float MEMORY_CAP = 12f;                    // the most that one group can count, in units of the noise
    static final int MEMORY_CHANCE = 64;                    // random messages that show what chance reaches ...
    static final int MEMORY_CHANCE_COARSE = 16;             //   ... and in the first look
    static final int MEMORY_SEED = 12345;
    static final int RANDOM_FACTOR = 1103515245;
    static final int RANDOM_STEP = 12345;
    static final double MEMORY_SPREAD_MIN = 1e-3;
    static final int MEMORY_REPORT_MIN = -26;               // dB: reports that are expected
    static final int MEMORY_REPORT_MAX = 24;
    // What a message has to reach, in standard deviations of the random ones: all of it, and its second half alone, which has nothing
    // but parity and checksum, so that it is different for each text of a station. More for a report, as there are 51 of them
    static final double MEMORY_LEAST = 6;
    static final double MEMORY_LEAST_HALF = 4;
    static final double MEMORY_LEAST_REPORT = 7;
    static final double MEMORY_LEAST_REPORT_HALF = 5.5;
    static final double MEMORY_LEAST_COARSE = 2.5;          // in the first look

    static final int MAX_DECODES = 200;                     // messages kept per recording

    // ==== 4  text and callsigns ==================================================

    static final int MSG_LEN = 37;                          // characters of a message
    static final int WORDS_MAX = 13;                        // of a message
    static final int WORD_LEN = 13;                         // a callsign, with room for < and >
    static final int CALL_LEN = 11;                         // the longest callsign
    static final int BASE_CALL_LEN = 6;                     // a callsign without prefix or suffix
    static final int MIN_CALL_LEN = 3;
    static final int FREE_TEXT_LEN = 13;

    // callsign memory
    static final int HASH10 = 10;
    static final int HASH12 = 12;
    static final int HASH22 = 22;
    static final int MAX_CALLS = 1000;                      // callsigns with a 22-bit hash
    static final long HASH_MULTIPLIER = 47055833459L;
    static final int HASHED_MIN_LEN = 5;                    // a callsign of 3 characters in < >
    static final int HASH_FILE_FIELDS = 3;                  // hash size, hash, callsign
    static final String HASH_FILE_NUMBER = "[0-9]{1,9}";
    static final String HASH_CHARS = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ/";
    static final String HASH_FILE_HEADER = "# express8c hashtable v1"; // the same file as the C version's

    static final String CALL_CHARS_1 = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String CALL_CHARS_2 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String CALL_CHARS_3 = "0123456789";
    static final String CALL_CHARS_4 = " ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String FREE_TEXT_CHARS = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?";
    static final String[] CALL_ALPHABETS = {CALL_CHARS_1, CALL_CHARS_2, CALL_CHARS_3, CALL_CHARS_4, CALL_CHARS_4, CALL_CHARS_4};
    static final String NOT_IN_CALLS = ".+-?";
    static final int DIGIT_BASE = 10;
    static final int ALNUM_BASE = 36;                       // a digit or a letter
    static final int HEX_BASE = 16;
    static final int HEX_BITS = 4;

    // words with a meaning
    static final String WORD_CQ = "CQ";
    static final String WORD_CQ_SP = "CQ ";
    static final String WORD_CQ_MOD = "CQ_";                // CQ with a modifier: "CQ DX" becomes CQ_DX
    static final String WORD_DE = "DE";
    static final String WORD_QRZ = "QRZ";
    static final String WORD_RRR = "RRR";
    static final String WORD_RR73 = "RR73";
    static final String WORD_RR73_EXAMPLE = "K1ABC W9XYZ RR73"; // a message with it
    static final String WORD_73 = "73";
    static final String WORD_R = "R";
    static final String WORD_R_SP = "R ";
    static final String WORD_TU = "TU;";
    static final String WORD_TU_SP = "TU; ";
    static final String WORD_RR73_NEXT = "RR73;";           // DXpedition: one gets RR73, the next a report
    static final String UNKNOWN_CALL = "<...>";
    static final String PLACEHOLDER_CALL = "QU1RK";
    static final String BAD_CQ = "CQ <";
    static final String ANY_CQ = "CQ K1ABC FN42";           // any message that starts with CQ
    static final String SUFFIX_P = "/P";
    static final String SUFFIX_R = "/R";

    // ==== 5  message fields ======================================================

    // message types: i3, and n3 when i3 is 0
    static final int N3_BIT = 71;                           // their place in the message
    static final int I3_BIT = 74;
    static final int SUFFIX_1_BIT = 28;                     // in a standard message: /R or /P at the first callsign, ...
    static final int SUFFIX_2_BIT = 57;                     //   ... at the second, ...
    static final int ROGER_BIT = 58;                        //   ... R before what follows, ...
    static final int GRID4_BIT = 59;                        //   ... and the locator or report
    static final int TYPE_BITS = 3;
    static final int I3_N3 = 0;
    static final int I3_STANDARD = 1;                       // with /R
    static final int I3_STANDARD_P = 2;                     // with /P
    static final int I3_RTTY = 3;
    static final int I3_NONSTANDARD = 4;
    static final int I3_EU_VHF = 5;
    static final int N3_FREE_TEXT = 0;
    static final int N3_DXPEDITION = 1;
    static final int N3_FIELD_DAY = 3;                      // up to 16 transmitters
    static final int N3_FIELD_DAY_2 = 4;                    // 17 to 32
    static final int N3_TELEMETRY = 5;
    static final int N3_WSPR = 6;

    // callsigns
    static final int CALL_BITS = 28;
    static final int TOKENS = 2063592;                      // CQ, DE, QRZ and CQ with a modifier
    static final int HASHES = 4194304;                      // 2^HASH22
    static final int TOKEN_DE = 0;
    static final int TOKEN_QRZ = 1;
    static final int TOKEN_CQ = 2;
    static final int TOKEN_CQ_NUM = 3;                      // CQ 000 ...
    static final int TOKEN_CQ_NUM_LAST = 1002;
    static final int TOKEN_CQ_ABC = 1003;                   // CQ with 1 to 4 letters ...
    static final int TOKEN_CQ_ABC_LAST = 532443;
    static final int CALL58_BITS = 58;                      // a whole callsign
    static final long CALL58_LONG = 6278211847988224L;      // 38^10: from here on it does not start with a blank
    static final int CALL_AREA_MIN = 2;                     // place of the digit of a standard callsign: 2nd ...
    static final int CALL_AREA_MAX = 3;                     //   ... or 3rd character
    static final int CALL_SUFFIX_MAX = 3;                   // letters after it
    static final String CQ_NUM_FORM = "[0-9]{3}";           // what follows CQ_
    static final String CQ_ABC_FORM = "[A-Z]{1,4}";
    static final int CQ_ABC_LEN = 4;

    // grid locators
    static final int GRID4_LEN = 4;
    static final int GRID6_LEN = 6;
    static final int GRID_FIELDS = 18;                      // A to R
    static final char GRID_FIELD_LAST = 'R';
    static final char GRID_SUBSQUARE_LAST = 'X';
    static final int GRID4_BITS = 15;
    static final int GRID6_BITS = 25;
    static final int MAX_GRID4 = 32400;                     // 18*18*10*10; larger values are reports
    static final int MAX_GRID6 = 18662400;                  // 18*18*10*10*24*24
    static final int SUBSQUARES = 24;                       // A to X
    static final int SUBSQUARES_OPT = 25;                   //   ... or none

    // reports, after MAX_GRID4
    static final String REPORT_FORM = "R?[+-].*";
    static final int REPORT_BLANK = 1;
    static final int REPORT_RRR = 2;
    static final int REPORT_RR73 = 3;
    static final int REPORT_73 = 4;
    static final int REPORT_FIRST = 5;                      // a number from here on: dB + REPORT_OFFSET
    static final int REPORT_OFFSET = 35;
    static final int REPORT_MAX = 50;                       // -50 to -31 dB are sent as 51 to 70
    static final int REPORT_WRAP = 101;
    static final int REPORT_WRAP_MIN = -50;
    static final int REPORT_WRAP_MAX = -31;

    // words of each kind of message; those with one more for R have it as the last
    static final int DXP_WORDS = 5;
    static final int FD_WORDS_MIN = 4;
    static final int FD_WORDS_MAX = 5;
    static final int WSPR_WORDS = 2;
    static final int WSPR_WORDS_GRID = 3;
    static final int STD_WORDS_MIN = 2;
    static final int STD_WORDS_MAX = 4;
    static final int RTTY_WORDS = 4;                        // without TU; and R
    static final int RTTY_WORDS_MAX = 6;
    static final int NONSTD_WORDS_MIN = 2;
    static final int NONSTD_WORDS_MAX = 3;
    static final int VHF_WORDS_MIN = 4;
    static final int VHF_WORDS_MAX = 5;

    static final int DXP_REPORT_BITS = 5;                   // DXpedition: (dB + 30)/2
    static final int DXP_REPORT_OFFSET = 30;
    static final int DXP_REPORT_MAX = 31;
    static final int FD_TX_BITS = 4;                        // ARRL Field Day
    static final int FD_TX_PER_TYPE = 16;
    static final int FD_TX_MAX = 32;
    static final int FD_CLASS_BITS = 3;
    static final int FD_SECTION_BITS = 7;
    static final String FD_ENTRY_FORM = "[0-9]{1,2}[A-H]";
    /** The sections of ARRL Field Day. */
    static final String SECTIONS =
        "AB AK AL AR AZ BC CO CT DE EB EMA ENY EPA EWA GA GH IA ID IL IN KS KY LA LAX NS MB MDC ME MI MN MO "
        + "MS MT NC ND NE NFL NH NL NLI NM NNJ NNY TER NTX NV OH OK ONE ONN ONS OR ORG PAC PR QC RI SB SC SCV "
        + "SD SDG SF SFL SJV SK SNJ STX SV TN UT VA VI VT WCF WI WMA WNY WPA WTX WV WWA WY DX PE NB";
    /** The states and provinces of RTTY Roundup. X01 to X99 follow. */
    static final String STATES =
        "AL AK AZ AR CA CO CT DE FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ NM NY NC "
        + "ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY NB NS QC ON MB SK AB BC NWT NF LB NU YT PEI DC DR "
        + "FR GD GR OV ZH ZL";
    static final String RTTY_OTHER = "X%02d";
    static final int RTTY_OTHER_MAX = 99;
    static final int TELEMETRY_DIGITS = 18;                 // hexadecimal
    static final int TELEMETRY_GROUP = 6;
    static final int[] TELEMETRY_BITS = {23, 24, 24};
    static final String TELEMETRY_FORM = "[0-9A-F]{1,18}";
    static final int WSPR_DBM_BITS = 5;                     // WSPR-type messages
    static final int WSPR_DBM_MAX = 60;
    static final double WSPR_DBM_SCALE = 0.3;
    static final String WSPR_DBM_FORM = "[0-9]{1,2}";
    static final String WSPR_CALL_FORM = "[0-9A-Z]+/[0-9A-Z]+";
    static final int WSPR_CALL_MIN = 5;                     // length of a callsign with a prefix or suffix
    static final int WSPR_CALL_MAX = 10;
    static final int WSPR_AFFIX_LEN = 3;                    // characters of a prefix or suffix
    static final int WSPR_SUFFIX_2_LEN = 2;                 // a suffix of 3 characters ends with a digit, a shorter one need not
    static final int WSPR_PREFIX_BITS = 16;
    static final int WSPR_PREFIXES = 46656;                 // 36^3; larger values are suffixes
    static final int WSPR_KIND_BIT = 48;                    // two bits that tell the kinds apart
    static final int RTTY_STATE_BASE = 8000;                // RTTY Roundup; smaller values are serial numbers
    static final int RTTY_REPORT_BITS = 3;
    static final int RTTY_REPORT_MAX = 7;
    static final int RTTY_REPORT_BASE = 529;                // 529 to 599 are sent as 0 to 7
    static final int RTTY_REPORT_STEP = 10;
    static final String RTTY_REPORT_FORM = "5[2-9]9";
    static final int RTTY_EXCH_BITS = 13;
    static final String[] NONSTD_ENDS = {"", " RRR", " RR73", " 73"};     // nonstandard callsigns
    static final int NONSTD_REPORT_BITS = 2;
    static final int NONSTD_CQ_MIN = 5;                     // length of the shortest nonstandard callsign after CQ
    static final int VHF_EXCH_MIN = 520001;                 // EU VHF contest: a report of 52 to 59 and a serial number
    static final int VHF_EXCH_MAX = 594095;
    static final int VHF_EXCH_DIV = 10000;
    static final int VHF_REPORT_BASE = 52;
    static final int VHF_REPORT_BITS = 3;
    static final int VHF_SERIAL_BITS = 11;
    static final int VHF_SERIAL_MAX = 2047;

    // the countries of cty.dat
    static final String CTY_FIELD_END = ":";
    static final int CTY_FIELDS = 8;                        // before the prefixes of a country
    static final String CTY_COUNTRY_END = ";";
    static final String CTY_PREFIX_END = ",";
    static final String CTY_WAE = "*";                      // before the main prefix: only the Worked All Europe award counts the country
    static final String CTY_WHOLE = "=";                    // before a callsign that is listed by itself
    static final String CTY_MARKS_FORM = "(?=[(\\[<{~])";     // where the marks behind a prefix begin
    static final String CTY_NUMBER_FORM = "[-+.0-9]*";
    static final int CTY_CONTINENT_LEN = 2;
    static final int CTY_CALL_MAX = 15;                     // length of a callsign
    static final String CTY_CALL_FORM = "(?=.*[0-9])(?=.*[A-Z])[0-9A-Z/]{3,15}";
    static final String CTY_NOWHERE_FORM = ".*/[MA]M";      // on the sea or in the air
    static final String CTY_NO_PREFIX_FORM = "[0-9AMPQR]|QRPP*|FD|FF|AM|MM|LH|LT|LGT";     // after a slash: says nothing about the country
    static final String CTY_GUANTANAMO_FORM = "KG4(..)?";   // KG4 and two letters is Guantanamo Bay; other KG4 callsigns are in the USA
    static final String CTY_GUANTANAMO = "KG4";
    static final String CTY_GUANTANAMO_OTHERS = "K";

    // ==== 6  encoder =============================================================

    static final int RATE_LOW = SAMPLE_RATE;
    static final int RATE_HIGH = 48000;
    static final int BASEBAND_MIN = 51;                     // Hz
    static final int BASEBAND_FT8 = 1500;
    static final int BASEBAND_MULTIFT8 = 235;
    static final int SPACING_DEFAULT = 55;                  // Hz
    static final int MULTIFT8_MAX_MESSAGES = 254;

    // ==== 7  command line, files and exit codes ==================================

    static final String CMD_DECODE = "decode";
    static final String CMD_ENCODE = "encode";
    static final String STD_STREAM = "-";                   // standard input or output
    static final String OPT_SHORT = "-";                    // before the letter of an option
    static final String OPT_LONG = "--";                    // before the name of an option; alone it ends the options
    static final String VALUE_NUMBER = "N";                 // kinds of option value, as the help shows them
    static final String VALUE_REAL = "F";
    static final String VALUE_ON = "on";
    static final String VALUE_OFF = "off";
    static final String WHOLE_FORM = "[0-9]{1,9}";
    static final double NS_TO_S = 1e-9;

    // decoder
    static final String OPT_PNG = "--png";
    static final String OPT_PNG_FILE = "--png=";
    static final String OPT_EXTRA_DEEP = "--extra-deep";
    static final String OPT_JSON = "--json";
    static final String OPT_CTY = "--cty.dat";              // add the country of the caller, ...
    static final String OPT_CTY_FILE = "--cty.dat=";        //   ... from another file
    static final String CTY_FILE = "cty.dat";               // next to the jar, or in a folder above
    static final String OPT_REFINE_FIX = "--refine-fix";    // for command lines made for earlier versions
    static final String OPT_THREADS = "--threads";
    static final String OPT_THREADS_VALUE = "--threads=";
    static final String DEPTH_FORM = "[1-3]";
    static final String THREADS_FORM = "[0-9]{1,6}";
    static final String EXT_WAV_FORM = "(?i)(?<=.)\\.wav$";
    static final String EXT_PNG = ".png";
    static final String CSV_HEADER = "filename, index, message, sync, SNR, dr, freq, nap, qual";
    static final String CSV_COUNTRY = ", country";          // with --cty.dat, the last column
    static final String EXTRA_DEEP_MARK = "*";              // after the SNR of a message that only --extra-deep finds
    static final String CSV_SEPARATOR = ", ";
    static final String ENV_SPECTROGRAM = "FT8_SPECTROGRAM";
    static final String ENV_SPEC_FMIN = "FT8_SPEC_FMIN";
    static final String ENV_SPEC_FMAX = "FT8_SPEC_FMAX";
    static final String ENV_SPEC_MIN = "FT8_SPEC_MIN";
    static final String ENV_SPEC_MAX = "FT8_SPEC_MAX";
    static final String ENV_SPEC_ROWPX = "FT8_SPEC_ROWPX";
    static final String ENV_SPEC_FLATTIME = "FT8_SPEC_FLATTIME";
    static final String ENV_SPEC_MARKS = "FT8_SPEC_MARKS";
    static final String ENV_SPEC_BOX = "FT8_SPEC_BOX";
    static final String ENV_SPEC_LABELS = "FT8_SPEC_LABELS";
    static final String ENV_SPEC_RULER = "FT8_SPEC_RULER";
    static final String ENV_SPEC_SYNC = "FT8_SPEC_SYNC";
    static final String ENV_SPEC_SYNCMAX = "FT8_SPEC_SYNCMAX";
    static final String ENV_SPEC_SYNCH = "FT8_SPEC_SYNCH";
    static final String ENV_SPEC_DEBUG = "FT8_SPEC_DEBUG";

    // encoder
    static final String CMD_FT8 = "ft8";
    static final String CMD_MULTIFT8 = "multift8";
    static final String OPT_HELP = "help";
    static final String OPT_HELP_LONG = "--help";
    static final String OPT_HELP_SHORT = "-h";
    static final String OPT_VERBOSE = "verbose";
    static final String OPT_SAMPLE_RATE = "sample-rate";
    static final String OPT_BASEBAND = "baseband";
    static final String OPT_SPEEDUP = "speedup";
    static final String OPT_SINGLE_CHANNEL = "single-channel";
    static final String OPT_SPACING = "spacing";
    static final String ARG_OUTPUT = "output-file-name";
    static final String ARG_SOURCE = "source-file-name";
    static final String ARG_MESSAGE = "message";
    static final int SPEEDUP_DEFAULT = 1;
    static final int SPEEDUP_MAX = Integer.MAX_VALUE/RATE_HIGH;
    static final int WORDS_NEEDED = 2;                      // the output file, and the message or its file

    // WAV files
    static final String WAV_RIFF = "RIFF";
    static final String WAV_WAVE = "WAVE";
    static final String WAV_FMT = "fmt ";
    static final String WAV_DATA = "data";
    static final int WAV_TAG_LEN = 4;
    static final int WAV_RIFF_LEN = 12;                     // RIFF, size, WAVE
    static final int WAV_CHUNK_LEN = 8;                     // tag, size
    static final int WAV_FMT_LEN = 16;
    static final int WAV_FMT_CHANNELS = 2;                  // byte offsets in the fmt chunk
    static final int WAV_FMT_RATE = 4;
    static final int WAV_FMT_BITS = 14;
    static final int WAV_HEADER_LEN = 44;
    static final short WAV_PCM = 1;
    static final int WAV_MONO = 1;
    static final short SAMPLE_BITS = 16;
    static final int SAMPLE_BYTES = 2;
    static final int SAMPLE_MAX = 32767;

    // exit codes
    static final int EXIT_OK = 0;
    static final int EXIT_BAD_INPUT = 1;                    // decoder: the WAV; encoder: an option
    static final int EXIT_USAGE = 2;
    static final int EXIT_NOT_POSSIBLE = 51;                // the message cannot be sent as FT8
    static final int EXIT_OUTPUT = 60;
    static final int EXIT_INPUT = 70;
    static final int EXIT_MESSAGE_COUNT = 255;
    static final int MAX_RESULTS = 200;                     // messages printed by the decoder

    // ==== 8  spectrogram =========================================================

    // default settings
    static final double LOW_FREQUENCY = 0;                  // Hz
    static final double HIGH_FREQUENCY = 4000;
    static final double DARKEST_DB = -8;                    // relative to the noise
    static final double BRIGHTEST_DB = 24;
    static final int ROW_PIXELS = 2;
    static final double SYNC_MAXIMUM = 6;
    static final int SYNC_HEIGHT = 90;

    // noise reference
    static final double P10_TO_MEAN = 1/0.105361;           // 10th percentile of noise power to its mean
    static final double MEDIAN_DB = 1.6;                    // median of noise, dB below the mean
    static final double SILENT_ROW = 1e-6;                  // a row is silent below this share of the median
    static final int MIN_ROWS = 8;
    static final int MIN_FFTS = 4;                          // recordings shorter than this are drawn whole
    static final int NOISE_QUANTILE = 10;                   // 1/10
    static final double TINY_POWER = 1e-20;

    // picture
    static final int RULER_HEIGHT = 20;                     // pixels
    static final int RULER_END = 6000;                      // Hz
    static final int TICK = 100;
    static final int TICK_LABEL = 500;
    static final int TICK_LEN = 2;
    static final int TICK_LEN_LABEL = 5;
    static final int RULER_TEXT_Y = 8;
    static final int LABEL_STEP = 20;
    static final int LABEL_GAP = 4;
    static final int LABEL_CHARS = 39;
    static final int LABEL_EDGE = 3;                        // a label is this much narrower than the picture
    static final int SYNC_DIM = 3;                          // the background of the sync curve is 1/3 as bright
    static final int SYNC_DASH = 3;
    static final int SYNC_MIN_HEIGHT = 8;
    static final double SYNC_MIN_SCALE = 0.1;
    static final int ROW_PIXELS_MAX = 8;
    static final int GLYPH_HEIGHT = 9;
    static final int GLYPH_ADVANCE = 7;                     // from one character to the next

    // palette: a gradient, then fixed colours
    static final int PALETTE_SIZE = 256;
    static final int GRADIENT_SIZE = 248;
    static final int COL_RULER = 248;                       // background of the frequency scale
    static final int COL_TICK = 249;
    static final int COL_TEXT = 250;
    static final int COL_TEXT_BACK = 252;
    static final int COL_BOX = 253;
    static final int COL_SYNC = 254;
    static final int COL_THRESHOLD = 255;
    static final int RGB = 3;
    /** From navy over blue, grey and yellow to red: position, red, green, blue. */
    static final double[][] GRADIENT = {{0, 0, 0, 36}, {0.18, 8, 16, 150}, {0.38, 22, 36, 210}, {0.55, 70, 110, 205},
        {0.66, 170, 185, 190}, {0.76, 236, 232, 120}, {0.86, 255, 224, 40}, {0.94, 255, 150, 10}, {1, 214, 26, 20}};
    static final int[] RGB_TICK = {190, 190, 190};
    static final int[] RGB_TEXT = {255, 255, 255};
    static final int[] RGB_TEXT_BACK = {12, 12, 28};
    static final int[] RGB_BOX = {255, 0, 255};
    static final int[] RGB_SYNC = {255, 255, 255};
    static final int[] RGB_THRESHOLD = {140, 140, 150};

    // PNG files
    static final byte[] PNG_SIGNATURE = {(byte)137, 80, 78, 71, 13, 10, 26, 10};
    static final String PNG_IHDR = "IHDR";
    static final String PNG_PLTE = "PLTE";
    static final String PNG_IDAT = "IDAT";
    static final String PNG_IEND = "IEND";
    static final byte PNG_BIT_DEPTH = 8;
    static final byte PNG_COLOR_PALETTE = 3;

    // ==== 9  implementation ======================================================

    static final int DEFAULT_THREADS = 4;
    static final String ENV_THREADS = "FT8_NTHREADS";
    static final int LANES = 8;                             // partial sums, see Sums
    static final int CHECK_PAD = 88;                        // LDPC_M rounded up to whole vectors
    static final int BIT_PAD = 176;                         // the same for LDPC_N
    static final int EDGES = CHECK_BITS*CHECK_PAD;          // places in the tables of parity checks
    static final int LEAD_IN = 27000;                       // zeros before the recording: a signal can start earlier
    static final int AUDIO_LENGTH = LEAD_IN + BAND_FFT;     //   ... or run past its end
    static final int REST_LENGTH = SLOT_SAMPLES + 2;        // samples of the rest that the refinement measures
    static final int SPEC_TASK = 12;                        // work per parallel task: spectra ...
    static final int BASE_TASK = 8;                         //   ... baseline spectra ...
    static final int MATCH_TASK = 256;                      //   ... bins of the sync search ...
    static final int SYMBOL_TASK = 8;                       //   ... and symbols
    static final int CODE_WORDS = 3;                        // 64-bit words of a codeword
    static final int CODE_WORD_SHIFT = 6;                   // bit i is in word i >> CODE_WORD_SHIFT ...
    static final int CODE_WORD_MASK = Long.SIZE - 1;        //   ... at i & CODE_WORD_MASK
    static final long LOW_HALF = 0xffffffffL;               // start of a 64x64 bit transposition
    static final int PARITY_BYTES = 11;                     // bytes of its parity bits
    static final int BYTE_VALUES = 1 << Byte.SIZE;
    static final int BYTE_MASK = BYTE_VALUES - 1;
    static final float OSD_ROUNDING = 1.0001f;              // sums within this factor are compared exactly
    static final int INDEX_BITS = 11;                       // sorting, see Ranking
    static final int FLOAT_SIGN_BIT = 0x80000000;

    // ==== 10  mathematics ========================================================

    static final float HALF_SQRT2 = 0.70710678f;            // cos 45
    static final float DB_PER_BEL = 10f;                    // dB = 10 log10(ratio) ...
    static final float BEL_PER_DB = 0.1f;                   //   ... and ratio = 10^(dB/10)
    static final float TINY = 1e-37f;                       // a probability that is as good as 0, but has a logarithm
    static final double TINY_PRODUCT = 1e-200;              // products of probabilities go into a logarithm below this

    // e^x = (1 + x' + EXP_X2 x'^2 + ... + EXP_X6 x'^6)^EXP_PARTS with x' = x/EXP_PARTS, for x from -80 to 0
    static final float EXP_PARTS = 256f;                    // a power of 2: squared 8 times
    static final float EXP_X2 = 1/2f;
    static final float EXP_X3 = 1/6f;
    static final float EXP_X4 = 1/24f;
    static final float EXP_X5 = 1/120f;
    static final float EXP_X6 = 1/720f;
    // with vector instructions: e^x = 2^n e^f with f = x - n ln 2, where e^f = 1 + f + f^2/2 + EXP2_X3 f^3 + EXP2_X4 f^4
    static final float EXP2_X3 = 1.66666667e-1f;
    static final float EXP2_X4 = 4.31e-2f;                  // a little more than 1/24, for the terms left out
    static final float ONE_OVER_LN2 = 1.44269504f;
    static final float LN2_A = 0.693359375f;                // ln 2 in two parts, so that n LN2_A is exact
    static final float LN2_B = -2.12194440e-4f;
    static final float ROUNDER = 12582912f;                 // 1.5*2^23: adding it rounds to a whole number, and leaves that in the lowest bits
    static final int FLOAT_EXP_SHIFT = 23;                  // the exponent in the bits of a float

    // vector instructions, see Vectors
    static final String VECTOR_MODULE = "jdk.incubator.vector";
    static final String VECTOR_CLASS = "VectorMath";
    static final int VECTOR_FFT_JAVA = 24;                  // the FFT with vector instructions is slower than the other one before this version of Java
    static final String PROPERTY_VECTORS = "express8java.vectors";          // "false" switches them off
    static final String PROPERTY_VM_INFO = "java.vm.info";
    static final String VM_QUICK = "emulated-client";       // in it, if there is only the quick compiler
    static final String VM_INTERPRETED = "interpreted";     //   ... or none
    static final float PERCENT = 0.01f;

    // tanh x = x (P1 + P3 x^2 + ... + P13 x^12)/(Q0 + Q2 x^2 + Q4 x^4 + Q6 x^6) for |x| <= TANH_LIMIT; beyond it tanh is 1 to
    // float accuracy
    static final float TANH_LIMIT = 7.90531110763549805f;
    static final float TANH_P1 = 4.89352455891786e-03f;
    static final float TANH_P3 = 6.37261928875436e-04f;
    static final float TANH_P5 = 1.48572235717979e-05f;
    static final float TANH_P7 = 5.12229709037114e-08f;
    static final float TANH_P9 = -8.60467152213735e-11f;
    static final float TANH_P11 = 2.00018790482477e-13f;
    static final float TANH_P13 = -2.76076847742355e-16f;
    static final float TANH_Q0 = 4.89352518554385e-03f;
    static final float TANH_Q2 = 2.26843463243900e-03f;
    static final float TANH_Q4 = 1.18534705686654e-04f;
    static final float TANH_Q6 = 1.19825839466702e-06f;

    // atanh in straight pieces, as in WSJT-X: (x - offset)/slope between the limits, and ATANH_MAX above the last one
    static final float ATANH_LIMIT_1 = 0.664f;
    static final float ATANH_LIMIT_2 = 0.9217f;
    static final float ATANH_LIMIT_3 = 0.9951f;
    static final float ATANH_LIMIT_4 = 0.9998f;
    static final float ATANH_OFFSET_2 = 0.4064f;            // the first piece starts at 0
    static final float ATANH_OFFSET_3 = 0.8378f;
    static final float ATANH_OFFSET_4 = 0.9914f;
    static final float ATANH_SLOPE_1 = 0.83f;
    static final float ATANH_SLOPE_2 = 0.322f;
    static final float ATANH_SLOPE_3 = 0.0524f;
    static final float ATANH_SLOPE_4 = 0.0012f;
    static final float ATANH_MAX = 7f;

    // sine and cosine: x less the nearest multiple of pi/2, which is subtracted in three parts, then a polynomial
    static final float TWO_OVER_PI = 0.636619772367581f;
    static final float HALF_PI_A = 1.5703125f;
    static final float HALF_PI_B = 4.837512969970703e-4f;
    static final float HALF_PI_C = 7.549789948768648e-8f;
    static final float SIN_X3 = -1.6666654611e-1f;
    static final float SIN_X5 = 8.3321608736e-3f;
    static final float SIN_X7 = -1.9515295891e-4f;
    static final float COS_X2 = -0.5f;
    static final float COS_X4 = 4.166664568298827e-2f;
    static final float COS_X6 = -1.388731625493765e-3f;
    static final float COS_X8 = 2.443315711809948e-5f;
    static final int SIGN_SHIFT = 30;                       // from bit 1 to the sign bit of a float

    // the error function: a power series below ERF_SERIES_END, a continued fraction above it
    static final double ERF_SERIES_END = 2.5;
    static final double ERF_PRECISION = 1e-17;              // of the last term
    static final int ERF_FRACTIONS = 60;
}
