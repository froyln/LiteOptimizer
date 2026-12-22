package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.lang.ref.WeakReference;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Two-level exact cache for {@link World#getSkyColor}: avoids repeating Perlin biome temperature
 * noise when the camera remains in the same block/biome, and reuses the resulting {@link Vec3d}
 * when celestial angle, rain, thunder, lightning, and biome sky color are bit-identical.
 */
@Mixin(World.class)
public abstract class WorldSkyColorMixin {
    @Shadow private int lastLightningBolt;
    @Shadow public abstract boolean isBlockLoaded(BlockPos pos);
    @Shadow public abstract Chunk getChunk(int chunkX, int chunkZ);
    @Shadow public abstract Biome getBiome(BlockPos pos);
    @Shadow public abstract float getCelestialAngle(float partialTicks);
    @Shadow public abstract float getRainStrength(float delta);
    @Shadow public abstract float getThunderStrength(float delta);

    private final BlockPos.MutableBlockPos liteoptimizer$skyPos = new BlockPos.MutableBlockPos();
    private boolean liteoptimizer$biomeCached;
    private int liteoptimizer$lastBx;
    private int liteoptimizer$lastBy;
    private int liteoptimizer$lastBz;
    private WeakReference<Chunk> liteoptimizer$lastChunk;
    private byte liteoptimizer$lastBiomeByte;
    private int liteoptimizer$lastBiomeSkyRgb;

    private Vec3d liteoptimizer$lastSkyVec;
    private int liteoptimizer$lastSkyRgb;
    private int liteoptimizer$lastCelestialBits;
    private int liteoptimizer$lastRainBits;
    private int liteoptimizer$lastThunderBits;
    private int liteoptimizer$lastLightning;
    private int liteoptimizer$lastPartialBits;

    @Inject(method = "getSkyColor", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$cachedSkyColor(Entity entityIn, float partialTicks, CallbackInfoReturnable<Vec3d> cir) {
        if (!((World) (Object) this).isRemote) {
            return;
        }
        int bx = MathHelper.floor(entityIn.posX);
        int by = MathHelper.floor(entityIn.posY);
        int bz = MathHelper.floor(entityIn.posZ);
        BlockPos.MutableBlockPos pos = this.liteoptimizer$skyPos;
        pos.setPos(bx, by, bz);

        Chunk chunk = this.isBlockLoaded(pos) ? this.getChunk(bx >> 4, bz >> 4) : null;
        byte biomeByte = chunk != null ? chunk.getBiomeArray()[((bz & 15) << 4) | (bx & 15)] : -1;
        int biomeSkyRgb;
        if (this.liteoptimizer$biomeCached
                && biomeByte != -1
                && bx == this.liteoptimizer$lastBx
                && by == this.liteoptimizer$lastBy
                && bz == this.liteoptimizer$lastBz
                && this.liteoptimizer$lastChunk != null
                && chunk == this.liteoptimizer$lastChunk.get()
                && biomeByte == this.liteoptimizer$lastBiomeByte) {
            biomeSkyRgb = this.liteoptimizer$lastBiomeSkyRgb;
        } else {
            Biome biome = this.getBiome(pos);
            float temp = biome.getTemperature(pos);
            biomeSkyRgb = biome.getSkyColorByTemp(temp);
            if (biomeByte != -1) {
                this.liteoptimizer$lastBx = bx;
                this.liteoptimizer$lastBy = by;
                this.liteoptimizer$lastBz = bz;
                if (this.liteoptimizer$lastChunk == null || this.liteoptimizer$lastChunk.get() != chunk) {
                    this.liteoptimizer$lastChunk = new WeakReference<Chunk>(chunk);
                }
                this.liteoptimizer$lastBiomeByte = biomeByte;
                this.liteoptimizer$lastBiomeSkyRgb = biomeSkyRgb;
                this.liteoptimizer$biomeCached = true;
            } else {
                this.liteoptimizer$biomeCached = false;
                this.liteoptimizer$lastChunk = null;
            }
        }

        float celestialAngle = this.getCelestialAngle(partialTicks);
        float rain = this.getRainStrength(partialTicks);
        float thunder = this.getThunderStrength(partialTicks);
        int lightning = this.lastLightningBolt;
        int celestialBits = Float.floatToRawIntBits(celestialAngle);
        int rainBits = Float.floatToRawIntBits(rain);
        int thunderBits = Float.floatToRawIntBits(thunder);
        int partialBits = Float.floatToRawIntBits(partialTicks);

        if (this.liteoptimizer$lastSkyVec != null
                && this.liteoptimizer$lastSkyRgb == biomeSkyRgb
                && this.liteoptimizer$lastCelestialBits == celestialBits
                && this.liteoptimizer$lastRainBits == rainBits
                && this.liteoptimizer$lastThunderBits == thunderBits
                && this.liteoptimizer$lastLightning == lightning
                && (lightning <= 0 || this.liteoptimizer$lastPartialBits == partialBits)) {
            cir.setReturnValue(this.liteoptimizer$lastSkyVec);
            return;
        }

        float f2 = MathHelper.cos(celestialAngle * 6.2831855F) * 2.0F + 0.5F;
        f2 = MathHelper.clamp(f2, 0.0F, 1.0F);
        float r = (float) (biomeSkyRgb >> 16 & 255) / 255.0F;
        float g = (float) (biomeSkyRgb >> 8 & 255) / 255.0F;
        float b = (float) (biomeSkyRgb & 255) / 255.0F;
        r *= f2;
        g *= f2;
        b *= f2;

        if (rain > 0.0F) {
            float luma = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.6F;
            float factor = 1.0F - rain * 0.75F;
            r = r * factor + luma * (1.0F - factor);
            g = g * factor + luma * (1.0F - factor);
            b = b * factor + luma * (1.0F - factor);
        }

        if (thunder > 0.0F) {
            float luma = (r * 0.3F + g * 0.59F + b * 0.11F) * 0.2F;
            float factor = 1.0F - thunder * 0.75F;
            r = r * factor + luma * (1.0F - factor);
            g = g * factor + luma * (1.0F - factor);
            b = b * factor + luma * (1.0F - factor);
        }

        if (lightning > 0) {
            float flash = (float) lightning - partialTicks;
            if (flash > 1.0F) {
                flash = 1.0F;
            }
            flash *= 0.45F;
            r = r * (1.0F - flash) + 0.8F * flash;
            g = g * (1.0F - flash) + 0.8F * flash;
            b = b * (1.0F - flash) + 1.0F * flash;
        }

        Vec3d vec = new Vec3d(r, g, b);
        this.liteoptimizer$lastSkyVec = vec;
        this.liteoptimizer$lastSkyRgb = biomeSkyRgb;
        this.liteoptimizer$lastCelestialBits = celestialBits;
        this.liteoptimizer$lastRainBits = rainBits;
        this.liteoptimizer$lastThunderBits = thunderBits;
        this.liteoptimizer$lastLightning = lightning;
        this.liteoptimizer$lastPartialBits = partialBits;
        cir.setReturnValue(vec);
    }
}
