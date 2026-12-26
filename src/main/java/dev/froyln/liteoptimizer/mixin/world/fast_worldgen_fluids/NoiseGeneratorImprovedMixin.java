package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_fluids;

import net.minecraft.world.gen.NoiseGeneratorImproved;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.worldgen.FastNoiseHelper;

/**
 * Scalar-inlined bit-for-bit replacement for {@code NoiseGeneratorImproved.populateNoiseArray}.
 */
@Mixin(NoiseGeneratorImproved.class)
public abstract class NoiseGeneratorImprovedMixin {
    @Shadow @Final private int[] permutations;
    @Shadow public double xCoord;
    @Shadow public double yCoord;
    @Shadow public double zCoord;

    @Inject(method = "populateNoiseArray([DDDDIIIDDDD)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$populateNoiseArrayFast(
            double[] noiseArray,
            double xOffset,
            double yOffset,
            double zOffset,
            int xSize,
            int ySize,
            int zSize,
            double xScale,
            double yScale,
            double zScale,
            double noiseScale,
            CallbackInfo ci) {
        FastNoiseHelper.populateNoiseArray(
                this.permutations,
                this.xCoord,
                this.yCoord,
                this.zCoord,
                noiseArray,
                xOffset,
                yOffset,
                zOffset,
                xSize,
                ySize,
                zSize,
                xScale,
                yScale,
                zScale,
                noiseScale);
        ci.cancel();
    }
}
