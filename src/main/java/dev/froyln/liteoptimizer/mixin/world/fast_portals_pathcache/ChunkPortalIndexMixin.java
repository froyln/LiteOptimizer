package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.portals.IPortalIndexedChunk;
import dev.froyln.liteoptimizer.world.portals.PortalBlockIndex;

/**
 * Maintains a lazy per-chunk index of Nether portal blocks.
 */
@Mixin(Chunk.class)
public abstract class ChunkPortalIndexMixin implements IPortalIndexedChunk {
    @Unique private IntOpenHashSet liteoptimizer$portalBlocks;
    @Unique private boolean liteoptimizer$portalIndexed;

    @Override
    public IntOpenHashSet liteoptimizer$getPortalBlocks() {
        return this.liteoptimizer$portalBlocks;
    }

    @Override
    public void liteoptimizer$setPortalBlocks(IntOpenHashSet set) {
        this.liteoptimizer$portalBlocks = set;
    }

    @Override
    public boolean liteoptimizer$isPortalIndexed() {
        return this.liteoptimizer$portalIndexed;
    }

    @Override
    public void liteoptimizer$setPortalIndexed(boolean indexed) {
        this.liteoptimizer$portalIndexed = indexed;
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void liteoptimizer$trackPortalBlockChange(
            BlockPos pos,
            IBlockState state,
            CallbackInfoReturnable<IBlockState> cir) {
        IBlockState oldState = cir.getReturnValue();
        if (oldState != null && oldState != state) {
            PortalBlockIndex.onBlockChanged(
                    (Chunk) (Object) this,
                    pos.getX() & 15,
                    pos.getY(),
                    pos.getZ() & 15,
                    oldState,
                    state);
        }
    }
}
