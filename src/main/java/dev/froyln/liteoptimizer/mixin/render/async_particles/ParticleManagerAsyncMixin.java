package dev.froyln.liteoptimizer.mixin.render.async_particles;

import dev.froyln.liteoptimizer.render.particles.AsyncParticleEngine;
import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Wires {@link AsyncParticleEngine} into {@link ParticleManager} without touching
 * {@code addEffect} or {@code addBlockDestroyEffects} (preserving full Tweakeroo / UsefulMod compat).
 */
@Mixin(value = ParticleManager.class, priority = 1100)
public abstract class ParticleManagerAsyncMixin {
    @Shadow
    @Final
    private static ResourceLocation PARTICLE_TEXTURES;

    @Shadow
    protected World world;

    @Shadow
    @Final
    private ArrayDeque<Particle>[][] fxLayers;

    @Shadow
    @Final
    private TextureManager renderer;

    @SuppressWarnings("unchecked")
    @Inject(method = "tickParticleList", at = @At("HEAD"), cancellable = true)
    private void liteopt$tickParticleList(Queue<Particle> queue, CallbackInfo ci) {
        if (queue instanceof ArrayDeque) {
            AsyncParticleEngine.tickParticleQueue((ArrayDeque<Particle>) queue);
            ci.cancel();
        }
    }

    @Inject(method = "renderParticles", at = @At("HEAD"), cancellable = true)
    private void liteopt$renderParticles(Entity entityIn, float partialTicks, CallbackInfo ci) {
        AsyncParticleEngine.renderParticles(
                this.world,
                this.fxLayers,
                this.renderer,
                PARTICLE_TEXTURES,
                entityIn,
                partialTicks);
        ci.cancel();
    }

    @Inject(method = "renderLitParticles", at = @At("HEAD"))
    private void liteopt$beginLitPass(Entity entityIn, float partialTicks, CallbackInfo ci) {
        ParticleLightCache.beginPass(this.world);
    }

    @Inject(method = "renderLitParticles", at = @At("RETURN"))
    private void liteopt$endLitPass(Entity entityIn, float partialTicks, CallbackInfo ci) {
        ParticleLightCache.endPass();
    }

    @Inject(method = "clearEffects", at = @At("HEAD"))
    private void liteopt$onClearEffects(World worldIn, CallbackInfo ci) {
        ParticleLightCache.endPass();
    }
}
