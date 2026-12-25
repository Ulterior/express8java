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
    static final int FILTER_BLOCKS = FILTER_LEN/SUB_BLOCK;
    static final int PHASE_BLOCK = 32;                      // samples per phase block
    static final int TRIALS = 3;                            // start times compared by the refinement
    static final int TRIAL_STEP = 90;                       // samples between them
    static final int TRIAL_FFT = 45000;                     // half the real FFT that measures the rest ...
    static final int TRIAL_FFT_FIX = 90000;                 //   ... and with the corrected refinement

    // ==== 3  decoder settings ====================================================

    static final int DEPTH_FAST = 1;
    static final int DEPTH_NORMAL = 2;
    static final int DEPTH_DEEP = 3;

    // the middle stage uses the first 13.5 s of the audio
    static final int MIDDLE_SAMPLES = 47*3456;
    static final float EARLY_MAX_DT = 0.396f;               // s: later signals are not complete at the middle stage
    static final int PASSES_FAST = 2;                       // passes per stage at depth 1 ...
    static final int PASSES_FULL = 3;                       //   ... and at depths 2 and 3
    static final int MAX_PASSES = 10;                       // searches per recording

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
    static final int SYNC_LAG_MAX = 62;
    static final int SYNC_LAG_NEAR = 10;
    static final int SYNC_LAG_START = 12;                   // lag 0 is a start 0.5 s into the slot
    static final float SYNC_PERCENTILE = 0.40f;             // the bin that stands for no signal
    static final int MAX_PRE_CANDIDATES = 1000;             // candidates before duplicates are removed
    static final int MAX_CANDIDATES = 600;                  //   ... and after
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
    static final float LLR_LIMIT = 3.0e38f;                 // anything larger is no number
    static final int MAX_HARD_ERRORS = 36;
    static final float SNR_MIN = -24f;                      // dB
    static final float SNR_BANDWIDTH_DB = 27f;              // from a tone's bandwidth to 2500 Hz
    static final float SNR_NOISE_SCALE = 3.0e6f;
    static final float SNR_RATIO_MIN = 0.1f;                // below this ...
    static final float SNR_RATIO_FLOOR = 0.001f;            //   ... the ratio counts as this
    static final float QUAL_SCALE = 60f;                    // quality = 1 - (errors + distance)/60
    static final double REUSE_CHANGE = 1e-8;                // a failed candidate is tried again if its band
                                                            // changed by more than this share of its energy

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

    // ordered-statistics decoding
    static final int OSD_TRIES_DEEP = 2;                    // sets of soft bits tried at depth 3
    static final int OSD_PIVOT_EXTRA = 20;                  // columns past LDPC_K searched for a pivot
    static final int OSD_TEST_BITS = 40;                    // parity bits looked at first ...
    static final int OSD_MAX_ERRORS = 12;                   //   ... and the most errors allowed in them
    static final int OSD_HASH_BITS = 14;                    // parity bits hashed to find triples

    // a-priori decoding: the types of known message
    static final int AP_CQ = 1;                             // CQ ??? ???
    static final int AP_MYCALL = 2;                         // MyCall ??? ???
    static final int AP_BOTH_CALLS = 3;                     // MyCall DxCall ???
    static final int AP_RRR = 4;                            // MyCall DxCall RRR
    static final int AP_73 = 5;
    static final int AP_RR73 = 6;
    /** The types tried in each state of a contact. */
    static final int[][] AP_TYPES = {
        {AP_CQ, AP_MYCALL}, {AP_MYCALL, AP_BOTH_CALLS}, {AP_MYCALL, AP_BOTH_CALLS}, {AP_BOTH_CALLS, AP_RRR, AP_73, AP_RR73},
        {AP_BOTH_CALLS, AP_RRR, AP_73, AP_RR73}, {AP_BOTH_CALLS, AP_CQ, AP_MYCALL}};
    static final int AP_WIDTH = 75;                         // Hz around the QSO frequency
    static final float AP_LLR_GAIN = 1.01f;
    static final int AP_CALL_BITS = 29;                     // a callsign and its /R or /P
    static final String AP_DUMMY_CALL = "KA1ABC";           // stands for an unknown second callsign

    static final int MAX_DECODES = 200;                     // messages kept per recording

    // ==== 4  text and callsigns ==================================================

    static final int MSG_LEN = 37;                          // characters of a message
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
    static final String HASH_CHARS = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ/";
    static final String HASH_FILE_HEADER = "# express8c hashtable v1"; // the same file as the C version's

    static final String CALL_CHARS_1 = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String CALL_CHARS_2 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String CALL_CHARS_3 = "0123456789";
    static final String CALL_CHARS_4 = " ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String FREE_TEXT_CHARS = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?";
    static final String UNKNOWN_CALL = "<...>";
    static final String PLACEHOLDER_CALL = "QU1RK";

    // ==== 5  message fields ======================================================

    // message types: i3, and n3 when i3 is 0
    static final int N3_BIT = 71;                           // their place in the message
    static final int I3_BIT = 74;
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

    // grid locators
    static final int GRID4_BITS = 15;
    static final int GRID6_BITS = 25;
    static final int MAX_GRID4 = 32400;                     // 18*18*10*10; larger values are reports
    static final int MAX_GRID6 = 18662400;                  // 18*18*10*10*24*24
    static final int SUBSQUARES = 24;                       // A to X
    static final int SUBSQUARES_OPT = 25;                   //   ... or none

    // reports, after MAX_GRID4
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

    static final int DXP_REPORT_BITS = 5;                   // DXpedition: (dB + 30)/2
    static final int DXP_REPORT_OFFSET = 30;
    static final int DXP_REPORT_MAX = 31;
    static final int FD_TX_BITS = 4;                        // ARRL Field Day
    static final int FD_TX_PER_TYPE = 16;
    static final int FD_TX_MAX = 32;
    static final int FD_CLASS_BITS = 3;
    static final int FD_SECTION_BITS = 7;
    static final int TELEMETRY_DIGITS = 18;                 // hexadecimal
    static final int TELEMETRY_GROUP = 6;
    static final int[] TELEMETRY_BITS = {23, 24, 24};
    static final int WSPR_DBM_BITS = 5;                     // WSPR-type messages
    static final int WSPR_DBM_MAX = 60;
    static final double WSPR_DBM_SCALE = 0.3;
    static final int WSPR_PREFIX_BITS = 16;
    static final int WSPR_PREFIXES = 46656;                 // 36^3; larger values are suffixes
    static final int WSPR_KIND_BIT = 48;                    // two bits that tell the kinds apart
    static final int RTTY_STATE_BASE = 8000;                // RTTY Roundup; smaller values are serial numbers
    static final int RTTY_REPORT_BITS = 3;
    static final int RTTY_REPORT_MAX = 7;
    static final int RTTY_REPORT_BASE = 529;                // 529 to 599 are sent as 0 to 7
    static final int RTTY_EXCH_BITS = 13;
    static final String[] NONSTD_ENDS = {"", " RRR", " RR73", " 73"};     // nonstandard callsigns
    static final int NONSTD_REPORT_BITS = 2;
    static final int VHF_EXCH_MIN = 520001;                 // EU VHF contest: a report of 52 to 59 and a serial number
    static final int VHF_EXCH_MAX = 594095;
    static final int VHF_EXCH_DIV = 10000;
    static final int VHF_REPORT_BASE = 52;
    static final int VHF_REPORT_BITS = 3;
    static final int VHF_SERIAL_BITS = 11;
    static final int VHF_SERIAL_MAX = 2047;

    // ==== 6  encoder =============================================================

    static final int RATE_LOW = SAMPLE_RATE;
    static final int RATE_HIGH = 48000;
    static final int BASEBAND_MIN = 51;                     // Hz
    static final int BASEBAND_FT8 = 1500;
    static final int BASEBAND_MULTIFT8 = 235;
    static final int SPACING_DEFAULT = 55;                  // Hz
    static final int MULTIFT8_MAX_MESSAGES = 254;
    static final int SAMPLE_MAX = 32767;

    // ==== 7  exit codes of the programs ==========================================

    static final int EXIT_OK = 0;
    static final int EXIT_BAD_INPUT = 1;                    // decoder: the WAV; encoder: an option
    static final int EXIT_USAGE = 2;
    static final int EXIT_NOT_POSSIBLE = 51;                // the message cannot be sent as FT8
    static final int EXIT_OUTPUT = 60;
    static final int EXIT_INPUT = 70;
    static final int EXIT_MESSAGE_COUNT = 255;
    static final int MAX_RESULTS = 128;                     // messages printed by the decoder

    // ==== 8  spectrogram =========================================================

    // noise reference
    static final double P10_TO_MEAN = 1/0.105361;           // 10th percentile of noise power to its mean
    static final double MEDIAN_DB = 1.6;                    // median of noise, dB below the mean
    static final double SILENT_ROW = 1e-6;                  // a row is silent below this share of the median
    static final int MIN_ROWS = 8;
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

    // ==== 9  implementation ======================================================

    static final int DEFAULT_THREADS = 4;
    static final String THREADS_VARIABLE = "FT8_NTHREADS";
    static final int LANES = 8;                             // partial sums, see Sums
    static final int EDGES = CHECK_BITS*LDPC_M;             // places in the tables of parity checks
    static final int LEAD_IN = 27000;                       // zeros before the recording: a signal can start earlier
    static final int AUDIO_LENGTH = LEAD_IN + BAND_FFT;     //   ... or run past its end
    static final int REST_LENGTH = SLOT_SAMPLES + 2;        // samples of the rest that the refinement measures
    static final int SPEC_TASK = 12;                        // work per parallel task: spectra ...
    static final int BASE_TASK = 8;                         //   ... baseline spectra ...
    static final int MATCH_TASK = 256;                      //   ... bins of the sync search ...
    static final int SYMBOL_TASK = 8;                       //   ... and symbols
    static final int CODE_WORDS = 3;                        // 64-bit words of a codeword
    static final int PARITY_BYTES = 11;                     // bytes of its parity bits
    static final float OSD_ROUNDING = 1.0001f;              // sums within this factor are compared exactly
    static final int INDEX_BITS = 11;                       // sorting, see Ranking
}
