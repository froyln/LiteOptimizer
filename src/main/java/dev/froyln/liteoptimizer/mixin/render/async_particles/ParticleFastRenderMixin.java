package dev.froyln.liteoptimizer.mixin.render.async_particles;

import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
import dev.froyln.liteoptimizer.render.particles.ParticleQuadWriter;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates per-particle {@code BlockPos} and {@code Vec3d} allocations in {@link Particle},
 * caches combined block light per frame via {@link ParticleLightCache}, and skips zero-motion
 * world collision queries in {@link Particle#move(double, double, double)}.
 */
@Mixin(Particle.class)
public abstract class ParticleFastRenderMixin {
    @Shadow
    protected World world;

    @Shadow
    protected double prevPosX;

    @Shadow
    protected double prevPosY;

    @Shadow
    protected double prevPosZ;

    @Shadow
    protected double posX;

    @Shadow
    protected double posY;

    @Shadow
    protected double posZ;

    @Shadow
    protected boolean onGround;

    @Shadow
    protected int particleTextureIndexX;

    @Shadow
    protected int particleTextureIndexY;

    @Shadow
    protected float particleScale;

    @Shadow
    protected float particleRed;

    @Shadow
    protected float particleGreen;

    @Shadow
    protected float particleBlue;

    @Shadow
    protected float particleAlpha;

    @Shadow
    protected TextureAtlasSprite particleTexture;

    @Shadow
    protected float particleAngle;

    @Shadow
    protected float prevParticleAngle;

    @Shadow
    public abstract int getBrightnessForRender(float partialTicks);

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true)
    private void liteopt$cachedBrightness(float partialTicks, CallbackInfoReturnable<Integer> cir) {
        int bx = MathHelper.floor(this.posX);
        int by = MathHelper.floor(this.posY);
        int bz = MathHelper.floor(this.posZ);
        cir.setReturnValue(ParticleLightCache.getCombinedLight(this.world, bx, by, bz));
    }

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void liteopt$skipZeroMove(double x, double y, double z, CallbackInfo ci) {
        if (x == 0.0D && y == 0.0D && z == 0.0D) {
            this.onGround = false;
            ci.cancel();
        }
    }

    @Inject(method = "renderParticle", at = @At("HEAD"), cancellable = true)
    private void liteopt$fastRenderParticle(
            BufferBuilder buffer,
            Entity entityIn,
            float partialTicks,
            float rotationX,
            float rotationZ,
            float rotationYZ,
            float rotationXY,
            float rotationXZ,
            CallbackInfo ci) {

        float minU;
        float maxU;
        float minV;
        float maxV;
        if (this.particleTexture != null) {
            minU = this.particleTexture.getMinU();
            maxU = this.particleTexture.getMaxU();
            minV = this.particleTexture.getMinV();
            maxV = this.particleTexture.getMaxV();
        } else {
            minU = (float) this.particleTextureIndexX / 16.0F;
            maxU = minU + 0.0624375F;
            minV = (float) this.particleTextureIndexY / 16.0F;
            maxV = minV + 0.0624375F;
        }

        float scale = 0.1F * this.particleScale;
        float cx = (float) (this.prevPosX + (this.posX - this.prevPosX) * (double) partialTicks - Particle.interpPosX);
        float cy = (float) (this.prevPosY + (this.posY - this.prevPosY) * (double) partialTicks - Particle.interpPosY);
        float cz = (float) (this.prevPosZ + (this.posZ - this.prevPosZ) * (double) partialTicks - Particle.interpPosZ);
        int brightness = this.getBrightnessForRender(partialTicks);

        ParticleQuadWriter.renderParticleQuad(
                buffer,
                minU, maxU, minV, maxV,
                scale,
                cx, cy, cz,
                brightness,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ,
                this.particleAngle, this.prevParticleAngle, partialTicks,
                Particle.cameraViewDir,
                this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha);
        ci.cancel();
    }
}
