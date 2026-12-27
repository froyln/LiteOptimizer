package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.NoiseRegions;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseGeneratorOctaves.class)
public abstract class NoiseGeneratorOctavesMixin {
    @Shadow @Final private NoiseGeneratorImproved[] generatorCollection;

    @Inject(method = "generateNoiseOctaves([DIIIIIIDDD)[D", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$region(double[] out, int x, int y, int z, int width, int height, int depth, double sx, double sy, double sz,
            CallbackInfoReturnable<double[]> cir) {
        cir.setReturnValue(NoiseRegions.octaves(generatorCollection, out, x, y, z, width, height, depth, sx, sy, sz));
    }
}
