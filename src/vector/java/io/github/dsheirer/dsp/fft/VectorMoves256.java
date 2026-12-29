/*
 * *****************************************************************************
 * Copyright (C) 2014-2026 Dennis Sheirer
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>
 * ****************************************************************************
 *
 * Changed for express8java by Leo, LY1H, 2026-12-29: rearrange() instead of selectFrom() with two vectors, so that it can be compiled
 * with Java 17, too.
 */
package io.github.dsheirer.dsp.fft;

import static jdk.incubator.vector.VectorOperators.ADD;
import static jdk.incubator.vector.VectorOperators.MUL;
import static jdk.incubator.vector.VectorOperators.NEG;
import static jdk.incubator.vector.VectorOperators.SUB;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

/**
 * Vector (SIMD) data movement for the vector FFT: splitting interleaved complex samples into inphase and quadrature
 * arrays and back, and matrix transposes.  Every method gives the same result as the obvious scalar loop, bit for bit.
 *
 * The lane moves are two-vector selects (rearrange): zip (interleave the lower or upper halves of two vectors) and
 * unzip (the even or odd lanes of two vectors).  They are written as rearrange calls rather than small helper
 * methods: the JIT can leave a helper out of a large method (NodeCountInliningCutoff), which boxes its vectors.  A
 * transpose of an 8 x 8 block (256-bit vectors, see VectorComplexFFT256) is 3 rounds of zips, written out.
 *
 * The arithmetic is lanewise() rather than add(), sub(), mul() and neg(), for the reason given in ColumnFFT256.
 */
final class VectorMoves256
{
    private static final VectorSpecies<Float> SPECIES = FloatVector.SPECIES_256;
    private static final int LANES = SPECIES.length();
    private static final VectorShuffle<Float> ZIP_LO;
    private static final VectorShuffle<Float> ZIP_HI;
    private static final VectorShuffle<Float> UNZIP_EVEN;
    private static final VectorShuffle<Float> UNZIP_ODD;
    private static final FloatVector REVERSE;

    static
    {
        //Zip lo / hi: a0, b0, a1, b1 ... from the lower / upper halves.  Unzip: the even / odd lanes of a then b.
        int[] zipLo = new int[LANES];
        int[] zipHi = new int[LANES];
        int[] even = new int[LANES];
        int[] odd = new int[LANES];

        for(int x = 0; x < LANES; x++)
        {
            zipLo[x] = (x % 2 == 0 ? 0 : LANES) + x / 2;
            zipHi[x] = (x % 2 == 0 ? 0 : LANES) + LANES / 2 + x / 2;
            even[x] = 2 * x;
            odd[x] = 2 * x + 1;
        }

        ZIP_LO = indexes(zipLo);
        ZIP_HI = indexes(zipHi);
        UNZIP_EVEN = indexes(even);
        UNZIP_ODD = indexes(odd);
        int[] reverse = new int[LANES];

        for(int x = 0; x < LANES; x++)
        {
            reverse[x] = LANES - 1 - x;
        }

        float[] r = new float[LANES];
        for(int x = 0; x < LANES; x++) r[x] = reverse[x];
        REVERSE = FloatVector.fromArray(SPECIES, r, 0);
    }

    private VectorMoves256()
    {
    }

    /**
     * Index vector for a two-vector rearrange: index s selects lane s of the first vector for s < LANES, and lane
     * s - LANES of the second.
     */
    private static VectorShuffle<Float> indexes(int[] indexes)
    {
        return VectorShuffle.fromValues(SPECIES, indexes);
    }

    /**
     * Splits interleaved complex samples: i[base + x] = samples[offset + 2x], q[base + x] = samples[offset + 2x + 1].
     */
    static void deinterleave(float[] samples, int offset, float[] i, float[] q, int base, int count)
    {
        int x = 0;

        for(; x <= count - LANES; x += LANES)
        {
            int s = offset + 2 * x;
            FloatVector a = FloatVector.fromArray(SPECIES, samples, s);
            FloatVector b = FloatVector.fromArray(SPECIES, samples, s + LANES);
            a.rearrange(UNZIP_EVEN, b).intoArray(i, base + x);
            a.rearrange(UNZIP_ODD, b).intoArray(q, base + x);
        }

        for(; x < count; x++)
        {
            i[base + x] = samples[offset + 2 * x];
            q[base + x] = samples[offset + 2 * x + 1];
        }
    }

    /**
     * Interleaves complex samples with a gain: samples[offset + 2x] = i[base + x] * gain, samples[offset + 2x + 1] =
     * q[base + x] * gain.
     */
    static void interleave(float[] i, float[] q, int base, float gain, float[] samples, int offset, int count)
    {
        int x = 0;
        FloatVector gainVector = FloatVector.broadcast(SPECIES, gain);

        for(; x <= count - LANES; x += LANES)
        {
            int s = offset + 2 * x;
            FloatVector a = FloatVector.fromArray(SPECIES, i, base + x).lanewise(MUL, gainVector);
            FloatVector b = FloatVector.fromArray(SPECIES, q, base + x).lanewise(MUL, gainVector);
            a.rearrange(ZIP_LO, b).intoArray(samples, s);
            a.rearrange(ZIP_HI, b).intoArray(samples, s + LANES);
        }

        for(; x < count; x++)
        {
            samples[offset + 2 * x] = i[base + x] * gain;
            samples[offset + 2 * x + 1] = q[base + x] * gain;
        }
    }

    /**
     * Transpose: d[dBase + c * dStride + r] = s[sBase + r * sStride + c] for r < rows and c < columns.
     */
    static void transpose(float[] s, int sBase, int sStride, float[] d, int dBase, int dStride, int rows,
                          int columns)
    {
        int fullRows = rows - rows % LANES;
        int fullColumns = columns - columns % LANES;

        for(int r = 0; r < fullRows; r += LANES)
        {
            for(int c = 0; c < fullColumns; c += LANES)
            {
                transpose8(s, sBase + r * sStride + c, sStride, d, dBase + c * dStride + r, dStride);
            }

            //Columns that are not a whole block
            for(int c = fullColumns; c < columns; c++)
            {
                for(int x = r; x < r + LANES; x++)
                {
                    d[dBase + c * dStride + x] = s[sBase + x * sStride + c];
                }
            }
        }

        //Rows that are not a whole block
        for(int c = 0; c < columns; c++)
        {
            for(int r = fullRows; r < rows; r++)
            {
                d[dBase + c * dStride + r] = s[sBase + r * sStride + c];
            }
        }
    }

    /**
     * Transposes an 8 x 8 block: d[d0 + c * ds + r] = s[s0 + r * ss + c].
     */
    private static void transpose8(float[] s, int s0, int ss, float[] d, int d0, int ds)
    {
        FloatVector a0 = FloatVector.fromArray(SPECIES, s, s0);
        FloatVector a1 = FloatVector.fromArray(SPECIES, s, s0 + ss);
        FloatVector a2 = FloatVector.fromArray(SPECIES, s, s0 + 2 * ss);
        FloatVector a3 = FloatVector.fromArray(SPECIES, s, s0 + 3 * ss);
        FloatVector a4 = FloatVector.fromArray(SPECIES, s, s0 + 4 * ss);
        FloatVector a5 = FloatVector.fromArray(SPECIES, s, s0 + 5 * ss);
        FloatVector a6 = FloatVector.fromArray(SPECIES, s, s0 + 6 * ss);
        FloatVector a7 = FloatVector.fromArray(SPECIES, s, s0 + 7 * ss);
        FloatVector b0 = a0.rearrange(ZIP_LO, a4);
        FloatVector b1 = a0.rearrange(ZIP_HI, a4);
        FloatVector b2 = a1.rearrange(ZIP_LO, a5);
        FloatVector b3 = a1.rearrange(ZIP_HI, a5);
        FloatVector b4 = a2.rearrange(ZIP_LO, a6);
        FloatVector b5 = a2.rearrange(ZIP_HI, a6);
        FloatVector b6 = a3.rearrange(ZIP_LO, a7);
        FloatVector b7 = a3.rearrange(ZIP_HI, a7);
        FloatVector c0 = b0.rearrange(ZIP_LO, b4);
        FloatVector c1 = b0.rearrange(ZIP_HI, b4);
        FloatVector c2 = b1.rearrange(ZIP_LO, b5);
        FloatVector c3 = b1.rearrange(ZIP_HI, b5);
        FloatVector c4 = b2.rearrange(ZIP_LO, b6);
        FloatVector c5 = b2.rearrange(ZIP_HI, b6);
        FloatVector c6 = b3.rearrange(ZIP_LO, b7);
        FloatVector c7 = b3.rearrange(ZIP_HI, b7);
        c0.rearrange(ZIP_LO, c4).intoArray(d, d0);
        c0.rearrange(ZIP_HI, c4).intoArray(d, d0 + ds);
        c1.rearrange(ZIP_LO, c5).intoArray(d, d0 + 2 * ds);
        c1.rearrange(ZIP_HI, c5).intoArray(d, d0 + 3 * ds);
        c2.rearrange(ZIP_LO, c6).intoArray(d, d0 + 4 * ds);
        c2.rearrange(ZIP_HI, c6).intoArray(d, d0 + 5 * ds);
        c3.rearrange(ZIP_LO, c7).intoArray(d, d0 + 6 * ds);
        c3.rearrange(ZIP_HI, c7).intoArray(d, d0 + 7 * ds);
    }

    /**
     * The vector part of the RealFFT split step (see RealFFT.forward(float[], float[])), for k = 1, 1 + LANES ...
     * while the vector of bins k and the mirrored vector of bins half - k don't overlap.  Each bin is calculated with
     * the same operations, in the same order, as the scalar loop.
     * @return the first k that is left for the scalar loop
     */
    static int realSplit(float[] even, float[] odd, float[] cos, float[] sin, int half)
    {
        int k = 1;

        FloatVector plusHalf = FloatVector.broadcast(SPECIES, 0.5f);
        FloatVector minusHalf = FloatVector.broadcast(SPECIES, -0.5f);

        //Bins k to k + LANES - 1 and the mirrored bins m = half - k - LANES + 1 to half - k
        for(; half - k - LANES + 1 > k + LANES - 1; k += LANES)
        {
            int m = half - k - LANES + 1;
            FloatVector zki = FloatVector.fromArray(SPECIES, even, k);
            FloatVector zkq = FloatVector.fromArray(SPECIES, odd, k);
            FloatVector zmi = REVERSE.selectFrom(FloatVector.fromArray(SPECIES, even, m));
            FloatVector zmq = REVERSE.selectFrom(FloatVector.fromArray(SPECIES, odd, m));
            FloatVector ei = zki.lanewise(ADD, zmi).lanewise(MUL, plusHalf);
            FloatVector eq = zkq.lanewise(SUB, zmq).lanewise(MUL, plusHalf);
            FloatVector oi = zkq.lanewise(ADD, zmq).lanewise(MUL, plusHalf);
            FloatVector oq = zki.lanewise(SUB, zmi).lanewise(MUL, minusHalf);
            FloatVector wi = FloatVector.fromArray(SPECIES, cos, k);
            FloatVector wq = FloatVector.fromArray(SPECIES, sin, k).lanewise(NEG);
            FloatVector woi = oi.lanewise(MUL, wi).lanewise(SUB, oq.lanewise(MUL, wq));
            FloatVector woq = oi.lanewise(MUL, wq).lanewise(ADD, oq.lanewise(MUL, wi));
            ei.lanewise(ADD, woi).intoArray(even, k);
            eq.lanewise(ADD, woq).intoArray(odd, k);
            REVERSE.selectFrom(ei.lanewise(SUB, woi)).intoArray(even, m);
            REVERSE.selectFrom(woq.lanewise(SUB, eq)).intoArray(odd, m);
        }

        return k;
    }
}
