package dev.froyln.liteoptimizer.mixin.world.entity_fluid_checks;

import net.minecraft.block.material.Material;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.IFluidCountedStorage;

/**
 * Catalog row world/entity_fluid_checks (audit A1).
 *
 * Every entity scans the blocks around it for water and then for lava on every tick
 * (handleWaterMovement / isInLava → handleMaterialAcceleration / isMaterialInBB). When every
 * chunk section the box touches is loaded and holds zero blocks of that material, the scan
 * cannot find anything and is skipped.
 *
 * The section scan uses the vanilla client's read-only lookup. Debug worlds synthesize blocks
 * independently of section storage, and the server's lookup clears unloadQueued even if the
 * probe later falls through. Leave those cases and unknown providers to vanilla.
 */
@Mixin(World.class)
public abstract class WorldMixin {
    @Shadow @Final public boolean isRemote;
    @Shadow protected IChunkProvider chunkProvider;
    @Shadow public abstract WorldType getWorldType();

    /** True if the scan can safely return false without consulting vanilla. */
    private boolean liteoptimizer$provablyNone(Material material, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean water = material == Material.WATER;
        if ((!water && material != Material.LAVA) || this.getWorldType() == WorldType.DEBUG_ALL_BLOCK_STATES) {
            return false;
        }
        // The scan's upper bound is exclusive and World.getBlockState returns air outside [0, 256).
        if (maxY <= 0 || minY >= 256 || minY >= maxY) {
            return true;
        }
        // Short-circuit on the world side before resolving the client-only provider class.
        IChunkProvider provider = this.chunkProvider;
        if (!this.isRemote || provider == null || provider.getClass() != ChunkProviderClient.class) {
            return false;
        }
        int sy0 = Math.max(minY, 0) >> 4;
        int sy1 = (Math.min(maxY, 256) - 1) >> 4;
        for (int cx = minX >> 4; cx <= (maxX - 1) >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= (maxZ - 1) >> 4; cz++) {
                Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null) {
                    return false;
                }
                ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
                for (int sy = sy0; sy <= sy1; sy++) {
                    ExtendedBlockStorage s = sections[sy];
                    if (s == Chunk.NULL_BLOCK_STORAGE) {
                        continue;
                    }
                    IFluidCountedStorage counted = (IFluidCountedStorage) s;
                    if ((water ? counted.liteoptimizer$waterCount() : counted.liteoptimizer$lavaCount()) != 0) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @Inject(method = "handleMaterialAcceleration", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipAcceleration(AxisAlignedBB bb, Material material, Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (liteoptimizer$provablyNone(material, MathHelper.floor(bb.minX), MathHelper.floor(bb.minY), MathHelper.floor(bb.minZ),
                MathHelper.ceil(bb.maxX), MathHelper.ceil(bb.maxY), MathHelper.ceil(bb.maxZ))) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isMaterialInBB", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipMaterialScan(AxisAlignedBB bb, Material material, CallbackInfoReturnable<Boolean> cir) {
        if (liteoptimizer$provablyNone(material, MathHelper.floor(bb.minX), MathHelper.floor(bb.minY), MathHelper.floor(bb.minZ),
                MathHelper.ceil(bb.maxX), MathHelper.ceil(bb.maxY), MathHelper.ceil(bb.maxZ))) {
            cir.setReturnValue(false);
        }
    }
}
