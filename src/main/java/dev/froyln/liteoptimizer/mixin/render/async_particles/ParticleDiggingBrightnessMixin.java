package dev.froyln.liteoptimizer.mixin.render.async_particles;

import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes {@link ParticleDigging}'s {@code sourcePos} brightness lookup through
 * {@link ParticleLightCache} so parallel particle workers read the main-thread snapshot instead of
 * touching {@link World}.
 */
@Mixin(ParticleDigging.class)
public abstract class ParticleDiggingBrightnessMixin extends Particle {
    @Shadow
    private BlockPos sourcePos;

    protected ParticleDiggingBrightnessMixin(World worldIn, double posXIn, double posYIn, double posZIn) {
        super(worldIn, posXIn, posYIn, posZIn);
    }

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true)
    private void liteopt$cachedDiggingBrightness(float partialTicks, CallbackInfoReturnable<Integer> cir) {
        int i = super.getBrightnessForRender(partialTicks);
        if (i != 0) {
            cir.setReturnValue(i);
            return;
        }
        BlockPos src = this.sourcePos;
        if (src == null) {
            return;
        }
        cir.setReturnValue(ParticleLightCache.getCombinedLight(this.world, src.getX(), src.getY(), src.getZ()));
    }
}
