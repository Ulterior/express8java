// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static io.github.ulterior.express8java.Constants.*;

import io.github.dsheirer.dsp.fft.VectorComplexFFT256;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

/** The loops of the decoder that take long, with vector instructions; the tracker has its own class. */
final class VectorMath extends Vectors {
    VectorMath() {
        if (FloatVector.SPECIES_PREFERRED.length() < LANES || IntVector.SPECIES_PREFERRED.length() < LANES) throw new UnsupportedOperationException();
    }

    @Override Tracker tracker() { return new VectorTracker(); }

    @Override Fft fft(int length) {
        VectorComplexFFT256 fft = new VectorComplexFFT256(length);
        return new Fft() {
            @Override void forward(float[] z) { fft.forward(z, 0); }
            @Override void inverse(float[] z) { fft.inverse(z, 0, false); }
        };
    }

    private static final VectorSpecies<Float> V8 = FloatVector.SPECIES_256;
    private static final VectorSpecies<Integer> I8 = IntVector.SPECIES_256;

    private static FloatVector load(float[] v, int at) { return FloatVector.fromArray(V8, v, at); }
    private static FloatVector zero() { return FloatVector.zero(V8); }

    /** The sum of 8 numbers from at on, added like Sums does. */
    private static float fold(float[] s, int at) {
        return Sums.fold(s[at], s[at + 1], s[at + 2], s[at + 3], s[at + 4], s[at + 5], s[at + 6], s[at + 7]);
    }

    // ---- belief propagation ----------------------------------------------------------------

    @Override void sumBits(float[] soft, float[] toBit, float[] z) {
        final int[] edge = Tables.BIT_EDGE;
        for (int i = 0; i < BIT_PAD; i += LANES) {
            load(soft, i).add(FloatVector.fromArray(V8, toBit, 0, edge, i)).add(FloatVector.fromArray(V8, toBit, 0, edge, BIT_PAD + i))
                .add(FloatVector.fromArray(V8, toBit, 0, edge, 2*BIT_PAD + i)).intoArray(z, i);
        }
    }

    @Override int failedChecks(float[] z, float[] toCheck) {
        final int[] checkBit = Tables.CHECK_BIT;
        IntVector failed = IntVector.zero(I8);
        for (int m = 0; m < CHECK_PAD; m += LANES) {
            IntVector parity = IntVector.zero(I8);            // the sign bit: is an odd number of bits above 0?
            for (int at = m; at < EDGES; at += CHECK_PAD) {
                FloatVector v = FloatVector.fromArray(V8, z, 0, checkBit, at);
                v.intoArray(toCheck, at);
                parity = parity.lanewise(VectorOperators.XOR, zero().sub(v).viewAsIntegralLanes());
            }
            failed = failed.add(parity.lanewise(VectorOperators.LSHR, Integer.SIZE - 1));
        }
        return failed.reduceLanes(VectorOperators.ADD);
    }

    @Override void messages(float[] toCheck, float[] toBit, float[] x, float[] right) {
        final VectorMask<Float> none = V8.maskAll(false);
        for (int e = 0; e < EDGES; e += LANES) {
            FloatVector v = load(toCheck, e).sub(load(toBit, e)).mul(-0.5f).min(TANH_LIMIT).max(-TANH_LIMIT), y = v.mul(v);
            FloatVector p = y.mul(TANH_P13).add(TANH_P11).mul(y).add(TANH_P9).mul(y).add(TANH_P7).mul(y).add(TANH_P5).mul(y).add(TANH_P3).mul(y).add(TANH_P1).mul(v);
            FloatVector q = y.mul(TANH_Q6).add(TANH_Q4).mul(y).add(TANH_Q2).mul(y).add(TANH_Q0);
            p.div(q).intoArray(x, e);
        }
        for (int e : Tables.CHECK_MISSING) x[e] = 1;
        for (int m = 0; m < CHECK_PAD; m += LANES) {
            FloatVector after = FloatVector.broadcast(V8, 1);
            after.intoArray(right, EDGES - CHECK_PAD + m);
            for (int at = EDGES - 2*CHECK_PAD + m; at >= 0; at -= CHECK_PAD) {
                after = after.mul(load(x, at + CHECK_PAD));
                after.intoArray(right, at);
            }
            FloatVector before = FloatVector.broadcast(V8, 1);
            for (int at = m; at < EDGES; at += CHECK_PAD) {   // the product over the other bits of the check
                twiceAtanh(before.mul(load(right, at)).neg()).intoArray(toBit, at);
                before = before.mul(load(x, at));
            }
        }
    }

    /** 2 atanh(x), made of straight lines as in WSJT-X */
    private static FloatVector twiceAtanh(FloatVector x) {
        FloatVector z = x.abs();
        VectorMask<Float> a = z.compare(VectorOperators.GT, ATANH_LIMIT_1), b = z.compare(VectorOperators.GT, ATANH_LIMIT_2);
        VectorMask<Float> c = z.compare(VectorOperators.GT, ATANH_LIMIT_3), d = z.compare(VectorOperators.GT, ATANH_LIMIT_4);
        FloatVector offset = zero().blend(ATANH_OFFSET_2, a).blend(ATANH_OFFSET_3, b).blend(ATANH_OFFSET_4, c);
        FloatVector slope = FloatVector.broadcast(V8, ATANH_SLOPE_1).blend(ATANH_SLOPE_2, a).blend(ATANH_SLOPE_3, b).blend(ATANH_SLOPE_4, c);
        FloatVector y = z.sub(offset).div(slope).blend(ATANH_MAX, d);
        return y.add(y).viewAsIntegralLanes().or(x.viewAsIntegralLanes().and(Integer.MIN_VALUE)).viewAsFloatingLanes();
    }

    // ---- the signal to subtract ------------------------------------------------------------

    @Override void phasor(float[] startAt, float speed, float left, float tone, float right, float[] before, float[] now, float[] after, float[] count,
            float[] outR, float[] outI, int at) {
        for (int b = 0; b < SYMBOL_SAMPLES/PHASE_BLOCK; b++) {
            for (int u = b*PHASE_BLOCK, end = u + PHASE_BLOCK; u < end; u += LANES) {
                FloatVector x = load(count, u).mul(speed).add(load(before, u).mul(left).add(load(now, u).mul(tone)).add(load(after, u).mul(right))).add(startAt[b]);
                FloatVector t = x.mul(TWO_OVER_PI).add(ROUNDER), k = t.sub(ROUNDER);
                IntVector n = t.viewAsIntegralLanes();
                x = x.sub(k.mul(HALF_PI_A)).sub(k.mul(HALF_PI_B)).sub(k.mul(HALF_PI_C));
                FloatVector y = x.mul(x);
                IntVector s = x.add(x.mul(y).mul(y.mul(y.mul(SIN_X7).add(SIN_X5)).add(SIN_X3))).viewAsIntegralLanes();
                IntVector c = y.mul(COS_X2).add(1).add(y.mul(y).mul(y.mul(y.mul(COS_X8).add(COS_X6)).add(COS_X4))).viewAsIntegralLanes();
                IntVector swap = s.lanewise(VectorOperators.XOR, c).and(n.and(1).neg());        // exchanged in odd quarters, with their signs
                c.lanewise(VectorOperators.XOR, swap).lanewise(VectorOperators.XOR, n.add(1).and(2).lanewise(VectorOperators.LSHL, SIGN_SHIFT)).viewAsFloatingLanes().intoArray(outR, at + u);
                s.lanewise(VectorOperators.XOR, swap).lanewise(VectorOperators.XOR, n.and(2).lanewise(VectorOperators.LSHL, SIGN_SHIFT)).viewAsFloatingLanes().intoArray(outI, at + u);
            }
        }
    }

    @Override void sumSymbol(float[] x, int at, float[] re, float[] im, int from, float[] cos, float[] sin, float[] sums, int out, float[] my) {
        for (int i = 0; i < SYMBOL_SAMPLES; i += SUB_BLOCK, out += 6) {
            FloatVector x0 = load(x, at + i), x1 = load(x, at + i + LANES), c0 = load(cos, 0), c1 = load(cos, LANES), s0 = load(sin, 0), s1 = load(sin, LANES);
            FloatVector r0 = x0.mul(load(re, from + i)), r1 = x1.mul(load(re, from + i + LANES)), q0 = x0.mul(load(im, from + i)), q1 = x1.mul(load(im, from + i + LANES));
            r0.add(r1).intoArray(my, 0);
            q0.add(q1).intoArray(my, LANES);
            r0.mul(c0).add(r1.mul(c1)).intoArray(my, 2*LANES);
            q0.mul(c0).add(q1.mul(c1)).intoArray(my, 3*LANES);
            r0.mul(s0).add(r1.mul(s1)).intoArray(my, 4*LANES);
            q0.mul(s0).add(q1.mul(s1)).intoArray(my, 5*LANES);
            sums[out] = fold(my, 0);
            sums[out + 1] = -fold(my, LANES);
            sums[out + 2] = fold(my, 2*LANES);
            sums[out + 3] = -fold(my, 3*LANES);
            sums[out + 4] = fold(my, 4*LANES);
            sums[out + 5] = -fold(my, 5*LANES);
        }
    }

    @Override void subtract(float[] x, int at, float[] ampR, float[] ampI, int edge, float[] line, float[] re, float[] im, int from, float[] output, int out, int blocks) {
        for (int b = 0; b < blocks; b++) {
            float r0 = ampR[edge + b], q0 = ampI[edge + b], dr = ampR[edge + b + 1] - r0, dq = ampI[edge + b + 1] - q0;
            for (int t = 0; t < SUB_BLOCK; t += LANES) {
                int i = b*SUB_BLOCK + t;
                FloatVector f = load(line, t), r = f.mul(dr).add(r0), q = f.mul(dq).add(q0);
                load(x, at + i).sub(r.mul(load(re, from + i)).sub(q.mul(load(im, from + i))).mul(2)).intoArray(output, out + i);
            }
        }
    }

    // ---- one candidate ---------------------------------------------------------------------

    @Override float syncPower(float[] re, float[] im, int start, float[] cr, float[] ci, float[] my) {
        float sum = 0;
        for (int i = 0; i < COSTAS_LEN; i++) {
            for (int a = 0; a < COSTAS_ARRAYS; a++) {
                int at = start + (i + a*COSTAS_STEP)*DOWN_SYMBOL, tone = i*DOWN_SYMBOL;
                if (at < 0 || at + DOWN_SYMBOL > DOWN_SAMPLES) continue;
                FloatVector zr = zero(), zi = zero();
                for (int k = 0; k < DOWN_SYMBOL; k += LANES) {
                    FloatVector ar = load(re, at + k), ai = load(im, at + k), br = load(cr, tone + k), bi = load(ci, tone + k);
                    zr = zr.add(ar.mul(br).add(ai.mul(bi)));
                    zi = zi.add(ai.mul(br).sub(ar.mul(bi)));
                }
                zr.intoArray(my, 0);
                zi.intoArray(my, LANES);
                float r = fold(my, 0), q = fold(my, LANES);
                sum += r*r + q*q;
            }
        }
        return sum;
    }

    @Override void strongest(float[] pairR, float[] pairI, float[] ampR, float[] ampI, int last, float[] most, float[] m, int at) {
        FloatVector r = load(ampR, last), i = load(ampI, last), largest = FloatVector.broadcast(V8, -1);
        for (int q = 0; q < TONES*TONES; q++) {
            FloatVector a = r.add(pairR[q]), b = i.add(pairI[q]), p = a.mul(a).add(b.mul(b));
            largest = largest.max(p);
            most[q] = p.reduceLanes(VectorOperators.MAX);
        }
        largest.intoArray(m, at);
    }

    // ---- spectra ---------------------------------------------------------------------------

    private static final VectorShuffle<Float> EVEN = VectorShuffle.fromValues(V8, 0, 2, 4, 6, 8, 10, 12, 14), ODD = VectorShuffle.fromValues(V8, 1, 3, 5, 7, 9, 11, 13, 15);
    private static final VectorShuffle<Float> EVEN_BACK = VectorShuffle.fromValues(V8, 14, 12, 10, 8, 6, 4, 2, 0), ODD_BACK = VectorShuffle.fromValues(V8, 15, 13, 11, 9, 7, 5, 3, 1);

    @Override int powerSpectrum(float[] x, float[] wr, float[] wi, float[] power, int at, int count, float factor) {
        int k = 1;
        for (; k + LANES - 1 <= count; k += LANES) {
            FloatVector a0 = load(x, 2*k), a1 = load(x, 2*k + LANES);
            int b = 2*(SPEC_BINS - k - LANES + 1);
            FloatVector b0 = load(x, b), b1 = load(x, b + LANES);
            FloatVector ar = a0.rearrange(EVEN, a1), ai = a0.rearrange(ODD, a1), br = b0.rearrange(EVEN_BACK, b1), bi = b0.rearrange(ODD_BACK, b1);
            FloatVector dr = ai.add(bi), di = br.sub(ar), cr = load(wr, k), ci = load(wi, k);
            FloatVector re = ar.add(br).add(cr.mul(dr).sub(ci.mul(di))), im = ai.sub(bi).add(cr.mul(di).add(ci.mul(dr)));
            re.mul(re).add(im.mul(im)).mul(factor).intoArray(power, at + k - 1);
        }
        return k - 1;
    }

    @Override void realBand(float[] z, float[] wr, float[] wi, float[] re, float[] im, int low, int high) {
        for (int k = low; k < high; k += LANES) {
            FloatVector a0 = load(z, 2*k), a1 = load(z, 2*k + LANES);
            int b = BAND_FFT - 2*(k + LANES - 1);
            FloatVector b0 = load(z, b), b1 = load(z, b + LANES);
            FloatVector ar = a0.rearrange(EVEN, a1), ai = a0.rearrange(ODD, a1), br = b0.rearrange(EVEN_BACK, b1), bi = b0.rearrange(ODD_BACK, b1);
            FloatVector dr = ai.add(bi), di = br.sub(ar), cr = load(wr, k), ci = load(wi, k);
            ar.add(br).add(cr.mul(dr).sub(ci.mul(di))).mul(0.5f).intoArray(re, k);
            ai.sub(bi).add(cr.mul(di).add(ci.mul(dr))).mul(0.5f).intoArray(im, k);
        }
    }

    @Override void split(float[] z, float scale, float[] re, float[] im, int count) {
        for (int i = 0; i < count; i += LANES) {
            FloatVector a = load(z, 2*i), b = load(z, 2*i + LANES);
            a.rearrange(EVEN, b).mul(scale).intoArray(re, i);
            a.rearrange(ODD, b).mul(scale).intoArray(im, i);
        }
    }

    @Override void toneSums(float[] s, float[] sums, int from, int to) {
        for (int i = from; i < to; i += LANES) {
            FloatVector v = load(s, i);
            for (int t = 2; t < 2*COSTAS_LEN; t += 2) v = v.add(load(s, i + t));
            v.intoArray(sums, i);
        }
    }

    @Override void match(float[] power, int[] tones, float[] sums, int[] symbols, float[] near, int[] nearLag, float[] far, int[] farLag, int first, int count) {
        final float others = COSTAS_LEN - 1;
        for (int i = 0; i < count; i += LANES) {
            FloatVector best = FloatVector.broadcast(V8, Float.NEGATIVE_INFINITY), nearest = FloatVector.broadcast(V8, Float.NEGATIVE_INFINITY);
            IntVector bestLag = IntVector.broadcast(I8, -SYNC_LAG_MAX), nearestLag = IntVector.broadcast(I8, -SYNC_LAG_NEAR);
            for (int lag = -SYNC_LAG_MAX, p = 0; lag <= SYNC_LAG_MAX; lag++, p += COSTAS_ARRAYS*COSTAS_LEN) {
                FloatVector ta = load(power, tones[p] + i), sa = load(sums, symbols[p] + i);
                FloatVector tb = load(power, tones[p + COSTAS_LEN] + i), sb = load(sums, symbols[p + COSTAS_LEN] + i);
                FloatVector tc = load(power, tones[p + 2*COSTAS_LEN] + i), sc = load(sums, symbols[p + 2*COSTAS_LEN] + i);
                for (int n = p + 1; n < p + COSTAS_LEN; n++) {
                    ta = ta.add(load(power, tones[n] + i));
                    sa = sa.add(load(sums, symbols[n] + i));
                    tb = tb.add(load(power, tones[COSTAS_LEN + n] + i));
                    sb = sb.add(load(sums, symbols[COSTAS_LEN + n] + i));
                    tc = tc.add(load(power, tones[2*COSTAS_LEN + n] + i));
                    sc = sc.add(load(sums, symbols[2*COSTAS_LEN + n] + i));
                }
                FloatVector x = ta.add(tb).add(tc), y = tb.add(tc);
                FloatVector v = x.div(sa.add(sb).add(sc).sub(x).div(others)).max(y.div(sb.add(sc).sub(y).div(others)));
                VectorMask<Float> better = v.compare(VectorOperators.GT, best);
                best = best.blend(v, better);
                bestLag = bestLag.blend(lag, better.cast(I8));
                if (lag < -SYNC_LAG_NEAR || lag > SYNC_LAG_NEAR) continue;
                better = v.compare(VectorOperators.GT, nearest);
                nearest = nearest.blend(v, better);
                nearestLag = nearestLag.blend(lag, better.cast(I8));
            }
            if (i + LANES <= count) {
                best.intoArray(far, first + i);
                bestLag.intoArray(farLag, first + i);
                nearest.intoArray(near, first + i);
                nearestLag.intoArray(nearLag, first + i);
            } else {                                          // the next bins may be those of another thread
                VectorMask<Float> rest = V8.indexInRange(i, count);
                best.intoArray(far, first + i, rest);
                bestLag.intoArray(farLag, first + i, rest.cast(I8));
                nearest.intoArray(near, first + i, rest);
                nearestLag.intoArray(nearLag, first + i, rest.cast(I8));
            }
        }
    }

    @Override void products(float[] x, int at, float[] taps, float[] out) {
        FloatVector x0 = load(x, at), x1 = load(x, at + LANES);
        for (int row = 0; row < 6; row++) x0.mul(load(taps, row*ZOOM_ROW)).add(x1.mul(load(taps, row*ZOOM_ROW + LANES))).intoArray(out, 6 + row*LANES);
        for (int row = 0; row < 6; row++) out[row] = fold(out, 6 + row*LANES);
    }

    @Override void addPivot(int[] part, int own, int shift, int m0, int m1, int m2, int first) {
        for (int c = first; c < BIT_PAD; c += LANES) {
            IntVector has = IntVector.fromArray(I8, part, own + c).lanewise(VectorOperators.LSHR, shift).and(1).neg();
            IntVector.fromArray(I8, part, c).lanewise(VectorOperators.XOR, has.and(m0)).intoArray(part, c);
            IntVector.fromArray(I8, part, BIT_PAD + c).lanewise(VectorOperators.XOR, has.and(m1)).intoArray(part, BIT_PAD + c);
            IntVector.fromArray(I8, part, 2*BIT_PAD + c).lanewise(VectorOperators.XOR, has.and(m2)).intoArray(part, 2*BIT_PAD + c);
        }
    }
}
