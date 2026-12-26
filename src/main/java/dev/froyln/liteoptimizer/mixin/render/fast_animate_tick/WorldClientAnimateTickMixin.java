package dev.froyln.liteoptimizer.mixin.render.fast_animate_tick;

import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.AnimateTickHelper;

/**
 * Fast path for {@code WorldClient.showBarrierParticles}: consumes the exact 6 RNG calls, skips
 * empty/unloaded sections, reads directly from {@link ExtendedBlockStorage}, and skips calling
 * {@code Block.randomDisplayTick} on blocks that do not override it. Hooks
 * {@code showBarrierParticles} (not {@code doVoidFogParticles}) so {@code KisdeTweaks}'s
 * {@code alwaysRenderBarrierParticles} argument modifier keeps working.
 */
@Mixin(WorldClient.class)
public abstract class WorldClientAnimateTickMixin extends World {
    protected WorldClientAnimateTickMixin() {
        super(null, null, null, null, true);
    }

    @Inject(
        method = "showBarrierParticles(IIIILjava/util/Random;ZLnet/minecraft/util/math/BlockPos$MutableBlockPos;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$fastShowBarrierParticles(
            int posX,
            int posY,
            int posZ,
            int offset,
            Random random,
            boolean holdingBarrier,
            BlockPos.MutableBlockPos pos,
            CallbackInfo ci) {
        int x = posX + this.rand.nextInt(offset) - this.rand.nextInt(offset);
        int y = posY + this.rand.nextInt(offset) - this.rand.nextInt(offset);
        int z = posZ + this.rand.nextInt(offset) - this.rand.nextInt(offset);
        if (y < 0 || y >= 256) {
            ci.cancel();
            return;
        }
        Chunk chunk = this.getChunkProvider().getLoadedChunk(x >> 4, z >> 4);
        if (chunk == null) {
            ci.cancel();
            return;
        }
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[y >> 4];
        if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
            ci.cancel();
            return;
        }
        IBlockState state = storage.get(x & 15, y & 15, z & 15);
        Block block = state.getBlock();
        if (block != Blocks.AIR) {
            if (AnimateTickHelper.hasRandomDisplayTick(block)) {
                pos.setPos(x, y, z);
                block.randomDisplayTick(state, this, pos, random);
            }
            if (holdingBarrier && block == Blocks.BARRIER) {
                this.spawnParticle(
                        EnumParticleTypes.BARRIER,
                        (double) ((float) x + 0.5F),
                        (double) ((float) y + 0.5F),
                        (double) ((float) z + 0.5F),
                        0.0D, 0.0D, 0.0D);
            }
        }
        ci.cancel();
    }
}
