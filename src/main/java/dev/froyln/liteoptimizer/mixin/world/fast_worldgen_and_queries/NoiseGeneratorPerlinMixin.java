package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.NoiseRegions;
import net.minecraft.world.gen.NoiseGeneratorSimplex;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseGeneratorPerlin.class)
public abstract class NoiseGeneratorPerlinMixin {
    @Shadow @Final private NoiseGeneratorSimplex[] noiseLevels;

    @Inject(method = "getRegion([DDDIIDDDD)[D", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$region(double[] out, double x, double z, int width, int depth, double sx, double sz, double frequency, double persistence,
            CallbackInfoReturnable<double[]> cir) {
        cir.setReturnValue(NoiseRegions.simplex(noiseLevels, out, x, z, width, depth, sx, sz, frequency, persistence));
    }
}
