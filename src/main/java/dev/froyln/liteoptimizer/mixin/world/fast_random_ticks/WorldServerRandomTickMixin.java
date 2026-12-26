package dev.froyln.liteoptimizer.mixin.world.fast_random_ticks;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Optimizes {@code WorldServer.updateBlocks} random ticks by hoisting {@code profiler.profilingEnabled},
 * chunk base coordinates, section Y location, and the LCG register, and skipping air blocks before
 * invoking {@code Block.getTickRandomly()}. Hooks inside {@code updateBlocks} (not {@code HEAD})
 * so {@code Kisde-Carpet}'s tick-freeze injection stays intact.
 */
@Mixin(WorldServer.class)
public abstract class WorldServerRandomTickMixin extends World {
    private static final ExtendedBlockStorage[] LITEOPTIMIZER$EMPTY_STORAGES = new ExtendedBlockStorage[0];

    private int liteoptimizer$randomTickSpeed;

    protected WorldServerRandomTickMixin() {
        super(null, null, null, null, false);
    }

    @Redirect(
        method = "updateBlocks",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/GameRules;getInt(Ljava/lang/String;)I")
    )
    private int liteoptimizer$captureRandomTickSpeed(GameRules rules, String name) {
        int speed = rules.getInt(name);
        this.liteoptimizer$randomTickSpeed = speed;
        return speed;
    }

    @Redirect(
        method = "updateBlocks",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;getBlockStorageArray()[Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;")
    )
    private ExtendedBlockStorage[] liteoptimizer$fastRandomTickSections(Chunk chunk) {
        int speed = this.liteoptimizer$randomTickSpeed;
        if (speed <= 0) {
            return LITEOPTIMIZER$EMPTY_STORAGES;
        }
        ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
        int baseX = chunk.x << 4;
        int baseZ = chunk.z << 4;
        boolean profiling = this.profiler.profilingEnabled;
        int lcg = this.updateLCG;
        for (int i = 0; i < storages.length; i++) {
            ExtendedBlockStorage storage = storages[i];
            if (storage == Chunk.NULL_BLOCK_STORAGE || !storage.needsRandomTick()) {
                continue;
            }
            int yLoc = storage.getYLocation();
            for (int t = 0; t < speed; t++) {
                lcg = lcg * 3 + 1013904223;
                int j1 = lcg >> 2;
                int rx = j1 & 15;
                int rz = (j1 >> 8) & 15;
                int ry = (j1 >> 16) & 15;
                IBlockState state = storage.get(rx, ry, rz);
                Block block = state.getBlock();
                if (profiling) {
                    this.profiler.startSection("randomTick");
                }
                if (block != Blocks.AIR && block.getTickRandomly()) {
                    this.updateLCG = lcg;
                    block.randomTick(this, new BlockPos(rx + baseX, ry + yLoc, rz + baseZ), state, this.rand);
                    lcg = this.updateLCG;
                }
                if (profiling) {
                    this.profiler.endSection();
                }
            }
        }
        this.updateLCG = lcg;
        return LITEOPTIMIZER$EMPTY_STORAGES;
    }
}
