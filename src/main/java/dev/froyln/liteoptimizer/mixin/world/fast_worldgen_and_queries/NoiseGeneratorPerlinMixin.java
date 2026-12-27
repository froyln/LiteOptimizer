package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.NoiseRegions;
import net.minecraft.world.gen.NoiseGeneratorSimplex;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(NoiseGeneratorPerlin.class)
public abstract class NoiseGeneratorPerlinMixin {
    @Shadow @Final private NoiseGeneratorSimplex[] noiseLevels;

    /**
     * @author LiteOptimizer
     * @reason Mixin 0.7.5 omits the array cast for cancellable injections. Keep the exact return type.
     */
    @Overwrite
    public double[] getRegion(double[] out, double x, double z, int width, int depth, double sx, double sz, double frequency, double persistence) {
        return NoiseRegions.simplex(noiseLevels, out, x, z, width, depth, sx, sz, frequency, persistence);
    }
}
