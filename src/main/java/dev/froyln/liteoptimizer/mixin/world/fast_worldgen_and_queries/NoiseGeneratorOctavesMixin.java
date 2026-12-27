package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.NoiseRegions;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(NoiseGeneratorOctaves.class)
public abstract class NoiseGeneratorOctavesMixin {
    @Shadow @Final private NoiseGeneratorImproved[] generatorCollection;

    /**
     * @author LiteOptimizer
     * @reason Mixin 0.7.5 omits the array cast for cancellable injections. Keep the exact return type.
     */
    @Overwrite
    public double[] generateNoiseOctaves(double[] out, int x, int y, int z, int width, int height, int depth, double sx, double sy, double sz) {
        return NoiseRegions.octaves(generatorCollection, out, x, y, z, width, height, depth, sx, sy, sz);
    }
}
