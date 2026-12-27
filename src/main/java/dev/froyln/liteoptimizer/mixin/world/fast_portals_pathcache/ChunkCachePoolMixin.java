package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import java.util.Arrays;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import dev.froyln.liteoptimizer.world.portals.IPooledChunkCache;

/**
 * Adds reset and cleanup hooks so {@code PathChunkCachePool} can safely reuse {@link ChunkCache}
 * instances without retaining unloaded chunks or worlds.
 */
@Mixin(ChunkCache.class)
public abstract class ChunkCachePoolMixin implements IPooledChunkCache {
    @Shadow protected int chunkX;
    @Shadow protected int chunkZ;
    @Shadow protected Chunk[][] chunkArray;
    @Shadow protected boolean empty;
    @Shadow protected World world;

    @Unique private int liteoptimizer$poolSlot = -1;

    @Override
    public int liteoptimizer$getPoolSlot() {
        return this.liteoptimizer$poolSlot;
    }

    @Override
    public void liteoptimizer$setPoolSlot(int slot) {
        this.liteoptimizer$poolSlot = slot;
    }

    @Override
    public void liteoptimizer$reinit(World worldIn, BlockPos from, BlockPos to, int subIn) {
        this.world = worldIn;
        this.chunkX = (from.getX() - subIn) >> 4;
        this.chunkZ = (from.getZ() - subIn) >> 4;
        int maxCx = (to.getX() + subIn) >> 4;
        int maxCz = (to.getZ() + subIn) >> 4;
        this.empty = true;
        for (int cx = this.chunkX; cx <= maxCx; cx++) {
            Chunk[] col = this.chunkArray[cx - this.chunkX];
            for (int cz = this.chunkZ; cz <= maxCz; cz++) {
                col[cz - this.chunkZ] = worldIn.getChunk(cx, cz);
            }
        }
        int startCx = from.getX() >> 4;
        int endCx = to.getX() >> 4;
        int startCz = from.getZ() >> 4;
        int endCz = to.getZ() >> 4;
        int minY = from.getY();
        int maxY = to.getY();
        for (int cx = startCx; cx <= endCx; cx++) {
            Chunk[] col = this.chunkArray[cx - this.chunkX];
            for (int cz = startCz; cz <= endCz; cz++) {
                Chunk chunk = col[cz - this.chunkZ];
                if (chunk != null && !chunk.isEmptyBetween(minY, maxY)) {
                    this.empty = false;
                }
            }
        }
    }

    @Override
    public void liteoptimizer$clear() {
        this.world = null;
        this.empty = true;
        for (int i = 0; i < this.chunkArray.length; i++) {
            Arrays.fill(this.chunkArray[i], null);
        }
    }
}
