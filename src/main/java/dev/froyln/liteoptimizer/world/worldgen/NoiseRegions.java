package dev.froyln.liteoptimizer.world.worldgen;

import java.util.Arrays;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorSimplex;

public final class NoiseRegions {
    private NoiseRegions() {}

    private static double wrap(double value) {
        long floor = MathHelper.lfloor(value);
        // Vanilla uses a signed remainder. A plain low-bit mask changes negative coordinates.
        long low = floor < 0 ? -((-floor) & 0xffffffL) : floor & 0xffffffL;
        return value - floor + low;
    }

    public static double[] octaves(NoiseGeneratorImproved[] generators, double[] out,
            int x, int y, int z, int width, int height, int depth, double sx, double sy, double sz) {
        if (out == null) out = new double[width * height * depth];
        else Arrays.fill(out, 0.0D);
        double scale = 1.0D;
        for (NoiseGeneratorImproved generator : generators) {
            generator.populateNoiseArray(out, wrap(x * scale * sx), y * scale * sy, wrap(z * scale * sz),
                    width, height, depth, sx * scale, sy * scale, sz * scale, scale);
            scale *= 0.5D;
        }
        return out;
    }

    public static double[] simplex(NoiseGeneratorSimplex[] generators, double[] out,
            double x, double z, int width, int depth, double sx, double sz, double frequency, double persistence) {
        int length = width * depth;
        if (out == null || out.length < length) out = new double[length];
        else Arrays.fill(out, 0.0D);
        double amplitude = 1.0D;
        double scale = 1.0D;
        for (NoiseGeneratorSimplex generator : generators) {
            generator.add(out, x, z, width, depth, sx * scale * amplitude, sz * scale * amplitude, 0.55D / amplitude);
            scale *= frequency;
            amplitude *= persistence;
        }
        return out;
    }
}
