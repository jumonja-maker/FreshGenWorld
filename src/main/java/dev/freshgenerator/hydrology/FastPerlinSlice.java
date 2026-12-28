package dev.freshgenerator.hydrology;

import dev.freshgenerator.mixin.GradientNoiseAccessor;
import dev.freshgenerator.mixin.NoiseStackLayerAccessor;
import net.minecraft.SharedConstants;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/** Bit-exact specialized 2D slice evaluators for {@code NoiseStack$Perlin} at a constant Y (default {@code y == 0})
 * or constant {@code z == 0} ({@code shift_b}).
 * <p>Precomputes per-octave Y-permuted tables ({@code permY0/permY1}), packed pairs of 4-bit gradient indices,
 * {@code gy * dy} / {@code gy * (dy - 1)} dot terms, and {@code smoothstep(dy)}, cutting per-octave table lookups
 * from 14 masked loads + 8 object dereferences + 24 int-to-float conversions down to 4 table loads + 4 packed bytes
 * + branchless scalar floats while reproducing every IEEE-754 float operation of {@link PerlinNoise} identically. */
public final class FastPerlinSlice {
    private static final double HALF_ROUND_OFF = Math.nextDown(1.6777216E7);
    private static final double ROUND_OFF = 3.3554432E7;

    private static final float[] GX = {1, -1, 1, -1, 1, -1, 1, -1, 0, 0, 0, 0, 1, 0, -1, 0};
    private static final float[] GY = {1, 1, -1, -1, 0, 0, 0, 0, 1, -1, 1, -1, 1, -1, 1, -1};
    private static final float[] GZ = {0, 0, 0, 0, 1, 1, -1, -1, 1, 1, -1, -1, 0, 1, 0, -1};

    /** Bridge implemented by {@code NoiseStackPerlinMixin} on {@code NoiseStack$Perlin}. */
    public interface Access {
        FastPerlinSlice freshgenerator$y0();
        Z0 freshgenerator$z0();
        FastPerlinSlice freshgenerator$forY(double constY);
    }

    private final OctaveY single;
    private final OctaveY[] octaves;

    private FastPerlinSlice(OctaveY[] octaves) {
        this.octaves = octaves;
        this.single = octaves.length == 1 ? octaves[0] : null;
    }

    public static FastPerlinSlice buildY(Object[] layers, double constY) {
        OctaveY[] out = new OctaveY[layers.length];
        for (int i = 0; i < layers.length; i++) {
            if (!(layers[i] instanceof NoiseStackLayerAccessor layer)) return null;
            Noise noise = layer.freshgenerator$noise();
            if (!(noise instanceof PerlinNoise) || !((Object) noise instanceof GradientNoiseAccessor acc)) {
                return null;
            }
            out[i] = new OctaveY(acc.freshgenerator$perms(), acc.freshgenerator$offsetX(), acc.freshgenerator$offsetY(),
                    acc.freshgenerator$offsetZ(), layer.freshgenerator$frequency(), layer.freshgenerator$amplitude(), constY);
        }
        return new FastPerlinSlice(out);
    }

    static FastPerlinSlice buildDirectY(byte[][] perms, double[] ox, double[] oy, double[] oz, double[] freq, float[] amp, double constY) {
        OctaveY[] out = new OctaveY[perms.length];
        for (int i = 0; i < perms.length; i++) {
            out[i] = new OctaveY(perms[i], ox[i], oy[i], oz[i], freq[i], amp[i], constY);
        }
        return new FastPerlinSlice(out);
    }

    public float get(double x, double z) {
        OctaveY s = this.single;
        if (s != null) {
            return 0.0f + s.amp * s.sample(x, z);
        }
        float sum = 0.0f;
        OctaveY[] arr = this.octaves;
        for (int i = 0, n = arr.length; i < n; i++) {
            OctaveY o = arr[i];
            sum += o.amp * o.sample(x, z);
        }
        return sum;
    }

    private static double wrap(double d) {
        if (SharedConstants.DEBUG_ENABLE_FARLANDS) return d;
        if (d >= -HALF_ROUND_OFF && d < HALF_ROUND_OFF) return d;
        return d - Math.floor(d / ROUND_OFF + 0.5) * ROUND_OFF;
    }

    // The two corners at z and z+1 always use consecutive permutation entries.
    // Repeat the period so a sum of two 8-bit indices needs no wrap in the hot loop.
    private static byte[] gradientPairs(byte[] perms) {
        byte[] pairs = new byte[512];
        for (int i = 0; i < 256; i++) {
            pairs[i] = pairs[i + 256] = (byte) ((perms[i] & 15) | (perms[(i + 1) & 255] << 4));
        }
        return pairs;
    }

    private static final class OctaveY {
        final double freq, offsetX, offsetZ;
        final float amp, sy;
        final short[] permY0, permY1;
        final byte[] pairs;
        final float[] gyDy0, gyDy1;

        OctaveY(byte[] perms, double offsetX, double offsetY, double offsetZ, double freq, float amp, double constY) {
            this.freq = freq;
            this.amp = amp;
            this.offsetX = offsetX;
            this.offsetZ = offsetZ;
            double yf = wrap(constY * freq) + offsetY;
            int iy = Mth.floor(yf);
            float dy = (float) (yf - (double) iy);
            float dy1 = dy - 1.0f;
            this.sy = Mth.smoothstep(dy);
            short[] py0 = new short[257];
            short[] py1 = new short[257];
            for (int i = 0; i < 256; i++) {
                int p = perms[i] & 255;
                py0[i] = (short) (perms[(p + iy) & 255] & 255);
                py1[i] = (short) (perms[(p + iy + 1) & 255] & 255);
            }
            py0[256] = py0[0];
            py1[256] = py1[0];
            this.permY0 = py0;
            this.permY1 = py1;
            this.pairs = gradientPairs(perms);
            float[] gd0 = new float[16];
            float[] gd1 = new float[16];
            for (int g = 0; g < 16; g++) {
                gd0[g] = GY[g] * dy;
                gd1[g] = GY[g] * dy1;
            }
            this.gyDy0 = gd0;
            this.gyDy1 = gd1;
        }

        float sample(double x, double z) {
            double xf = wrap(x * freq) + offsetX;
            double zf = wrap(z * freq) + offsetZ;
            int ix = Mth.floor(xf);
            int iz = Mth.floor(zf);
            float dx = (float) (xf - (double) ix);
            float dz = (float) (zf - (double) iz);
            float dx1 = dx - 1.0f;
            float dz1 = dz - 1.0f;
            int ix0 = ix & 255;
            int iz0 = iz & 255;
            int p00 = permY0[ix0] + iz0;
            int p10 = permY0[ix0 + 1] + iz0;
            int p01 = permY1[ix0] + iz0;
            int p11 = permY1[ix0 + 1] + iz0;
            byte[] gr = this.pairs;
            float[] y0 = this.gyDy0;
            float[] y1 = this.gyDy1;
            int a = gr[p00] & 255, b = gr[p10] & 255, c = gr[p01] & 255, d = gr[p11] & 255;
            int g000 = a & 15, g100 = b & 15, g010 = c & 15, g110 = d & 15;
            int g001 = a >>> 4, g101 = b >>> 4, g011 = c >>> 4, g111 = d >>> 4;
            float c000 = (GX[g000] * dx + y0[g000]) + GZ[g000] * dz;
            float c100 = (GX[g100] * dx1 + y0[g100]) + GZ[g100] * dz;
            float c010 = (GX[g010] * dx + y1[g010]) + GZ[g010] * dz;
            float c110 = (GX[g110] * dx1 + y1[g110]) + GZ[g110] * dz;
            float c001 = (GX[g001] * dx + y0[g001]) + GZ[g001] * dz1;
            float c101 = (GX[g101] * dx1 + y0[g101]) + GZ[g101] * dz1;
            float c011 = (GX[g011] * dx + y1[g011]) + GZ[g011] * dz1;
            float c111 = (GX[g111] * dx1 + y1[g111]) + GZ[g111] * dz1;
            float sx = dx * dx * dx * (dx * (dx * 6.0f - 15.0f) + 10.0f);
            float sz = dz * dz * dz * (dz * (dz * 6.0f - 15.0f) + 10.0f);
            float lx00 = c000 + sx * (c100 - c000);
            float lx10 = c010 + sx * (c110 - c010);
            float ly0 = lx00 + sy * (lx10 - lx00);
            float lx01 = c001 + sx * (c101 - c001);
            float lx11 = c011 + sx * (c111 - c011);
            float ly1 = lx01 + sy * (lx11 - lx01);
            return ly0 + sz * (ly1 - ly0);
        }
    }

    /** Constant {@code z == 0} 2D slice (used by {@code ShiftNoiseFunction$ShiftB}: {@code get(z * 0.25, x * 0.25, 0.0)}).
     * Collapses both Y and Z permutations into a single table of gradient pairs. */
    public static final class Z0 {
        private final OctaveZ single;
        private final OctaveZ[] octaves;

        private Z0(OctaveZ[] octaves) {
            this.octaves = octaves;
            this.single = octaves.length == 1 ? octaves[0] : null;
        }

        public static Z0 build(Object[] layers) {
            OctaveZ[] out = new OctaveZ[layers.length];
            for (int i = 0; i < layers.length; i++) {
                if (!(layers[i] instanceof NoiseStackLayerAccessor layer)) return null;
                Noise noise = layer.freshgenerator$noise();
                if (!(noise instanceof PerlinNoise) || !((Object) noise instanceof GradientNoiseAccessor acc)) {
                    return null;
                }
                out[i] = new OctaveZ(acc.freshgenerator$perms(), acc.freshgenerator$offsetX(), acc.freshgenerator$offsetY(),
                        acc.freshgenerator$offsetZ(), layer.freshgenerator$frequency(), layer.freshgenerator$amplitude());
            }
            return new Z0(out);
        }

        static Z0 buildDirect(byte[][] perms, double[] ox, double[] oy, double[] oz, double[] freq, float[] amp) {
            OctaveZ[] out = new OctaveZ[perms.length];
            for (int i = 0; i < perms.length; i++) {
                out[i] = new OctaveZ(perms[i], ox[i], oy[i], oz[i], freq[i], amp[i]);
            }
            return new Z0(out);
        }

        public float get(double x, double y) {
            OctaveZ s = this.single;
            if (s != null) {
                return 0.0f + s.amp * s.sample(x, y);
            }
            float sum = 0.0f;
            OctaveZ[] arr = this.octaves;
            for (int i = 0, n = arr.length; i < n; i++) {
                OctaveZ o = arr[i];
                sum += o.amp * o.sample(x, y);
            }
            return sum;
        }

        private static final class OctaveZ {
            final double freq, offsetX, offsetY;
            final float amp, sz;
            final short[] perm257;
            final byte[] pairs;
            final float[] gzDz0, gzDz1;

            OctaveZ(byte[] perms, double offsetX, double offsetY, double offsetZ, double freq, float amp) {
                this.freq = freq;
                this.amp = amp;
                this.offsetX = offsetX;
                this.offsetY = offsetY;
                double zf = offsetZ; // wrap(0.0 * freq) == 0.0
                int iz = Mth.floor(zf);
                float dz = (float) (zf - (double) iz);
                float dz1 = dz - 1.0f;
                this.sz = Mth.smoothstep(dz);
                short[] p257 = new short[257];
                for (int i = 0; i < 256; i++) p257[i] = (short) (perms[i] & 255);
                p257[256] = p257[0];
                this.perm257 = p257;
                byte[] gr = new byte[512];
                for (int k = 0; k < 256; k++) {
                    int p = ((perms[k] & 255) + iz) & 255;
                    gr[k] = gr[k + 256] = (byte) ((perms[p] & 15) | (perms[(p + 1) & 255] << 4));
                }
                this.pairs = gr;
                float[] gd0 = new float[16];
                float[] gd1 = new float[16];
                for (int g = 0; g < 16; g++) {
                    gd0[g] = GZ[g] * dz;
                    gd1[g] = GZ[g] * dz1;
                }
                this.gzDz0 = gd0;
                this.gzDz1 = gd1;
            }

            float sample(double x, double y) {
                double xf = wrap(x * freq) + offsetX;
                double yf = wrap(y * freq) + offsetY;
                int ix = Mth.floor(xf);
                int iy = Mth.floor(yf);
                float dx = (float) (xf - (double) ix);
                float dy = (float) (yf - (double) iy);
                float dx1 = dx - 1.0f;
                float dy1 = dy - 1.0f;
                int ix0 = ix & 255;
                int iy0 = iy & 255;
                int p0 = perm257[ix0] + iy0;
                int p1 = perm257[ix0 + 1] + iy0;
                byte[] gr = this.pairs;
                float[] d0 = this.gzDz0;
                float[] d1 = this.gzDz1;
                int a = gr[p0] & 255, b = gr[p1] & 255, c = gr[p0 + 1] & 255, d = gr[p1 + 1] & 255;
                int g000 = a & 15, g100 = b & 15, g010 = c & 15, g110 = d & 15;
                int g001 = a >>> 4, g101 = b >>> 4, g011 = c >>> 4, g111 = d >>> 4;
                float c000 = (GX[g000] * dx + GY[g000] * dy) + d0[g000];
                float c100 = (GX[g100] * dx1 + GY[g100] * dy) + d0[g100];
                float c010 = (GX[g010] * dx + GY[g010] * dy1) + d0[g010];
                float c110 = (GX[g110] * dx1 + GY[g110] * dy1) + d0[g110];
                float c001 = (GX[g001] * dx + GY[g001] * dy) + d1[g001];
                float c101 = (GX[g101] * dx1 + GY[g101] * dy) + d1[g101];
                float c011 = (GX[g011] * dx + GY[g011] * dy1) + d1[g011];
                float c111 = (GX[g111] * dx1 + GY[g111] * dy1) + d1[g111];
                float sx = dx * dx * dx * (dx * (dx * 6.0f - 15.0f) + 10.0f);
                float sy = dy * dy * dy * (dy * (dy * 6.0f - 15.0f) + 10.0f);
                float lx00 = c000 + sx * (c100 - c000);
                float lx10 = c010 + sx * (c110 - c010);
                float ly0 = lx00 + sy * (lx10 - lx00);
                float lx01 = c001 + sx * (c101 - c001);
                float lx11 = c011 + sx * (c111 - c011);
                float ly1 = lx01 + sy * (lx11 - lx01);
                return ly0 + sz * (ly1 - ly0);
            }
        }
    }
}
