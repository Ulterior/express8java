// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

/** The error-correcting code: 77 message bits, a CRC of 14 bits and 83 parity bits. */
final class LdpcCode {
    private LdpcCode() { }

    private static final int HEX_BITS = 4;

    /** The generator matrix by columns: bit i of the 128 bits HIGH[j], LOW[j] is set if codeword bit j adds up information
     * bit i. */
    static final long[] LOW = new long[LDPC_N], HIGH = new long[LDPC_N];

    /** The CRC is linear: the check of a word is the XOR of these for its set bits. A valid word has the check 0. */
    private static final int[] CRC_OF = new int[LDPC_K];

    static {
        for (int j = 0; j < LDPC_K; j++) set(j, j);
        for (int m = 0; m < LDPC_M; m++) {
            for (int i = 0; i < LDPC_K; i++) {
                int digit = Character.digit(LdpcTables.GENERATOR[m].charAt(i/HEX_BITS), 1 << HEX_BITS);
                if ((digit >> HEX_BITS - 1 - i%HEX_BITS & 1) != 0) set(LDPC_K + m, i);
            }
        }
        for (int i = 0; i < LDPC_K; i++) {
            byte[] one = new byte[MSG_BITS];
            if (i < MSG_BITS) one[i] = 1;
            CRC_OF[i] = i < MSG_BITS ? crc14(one) : 1 << LDPC_K - 1 - i;
        }
    }

    private static void set(int column, int bit) {
        if (bit < Long.SIZE) LOW[column] |= 1L << bit;
        else HIGH[column] |= 1L << bit - Long.SIZE;
    }

    /** CRC-14 of the message followed by 5 zeros. */
    private static int crc14(byte[] message) {
        int crc = 0;
        for (int i = 0; i < CRC_INPUT_BITS; i++) {
            int top = crc >> CRC_BITS - 1 & 1, bit = i < MSG_BITS ? message[i] : 0;
            crc = crc << 1 & (1 << CRC_BITS) - 1;
            if (top != bit) crc ^= CRC_POLYNOMIAL;
        }
        return crc;
    }

    /** Is the CRC of a codeword right? */
    static boolean isValid(byte[] word) {
        int crc = 0;
        for (int i = 0; i < LDPC_K; i++) if (word[i] != 0) crc ^= CRC_OF[i];
        return crc == 0;
    }

    /** The 79 tones of 77 message bits. */
    static byte[] tones(byte[] message) {
        int crc = crc14(message);
        long low = 0, high = 0;
        for (int i = 0; i < LDPC_K; i++) {
            long bit = i < MSG_BITS ? message[i] : crc >> LDPC_K - 1 - i & 1;
            if (i < Long.SIZE) low |= bit << i;
            else high |= bit << i - Long.SIZE;
        }
        byte[] tones = new byte[SYMBOLS];
        for (int a = 0; a < COSTAS_ARRAYS; a++) for (int i = 0; i < COSTAS_LEN; i++) tones[a*COSTAS_STEP + i] = (byte)COSTAS[i];
        for (int k = 0; k < DATA_SYMBOLS; k++) {
            int value = 0;
            for (int i = SYMBOL_BITS*k; i < SYMBOL_BITS*(k + 1); i++) value = 2*value + (Long.bitCount(low & LOW[i]) + Long.bitCount(high & HIGH[i]) & 1);
            tones[k + COSTAS_LEN*(k < DATA_SYMBOLS/2 ? 1 : 2)] = (byte)GRAY_MAP[value];
        }
        return tones;
    }
}
