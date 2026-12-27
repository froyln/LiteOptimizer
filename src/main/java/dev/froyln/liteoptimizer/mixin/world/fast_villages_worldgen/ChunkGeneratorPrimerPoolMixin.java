package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import dev.froyln.liteoptimizer.world.villages.ChunkPrimerPool;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Pools the 128 KiB {@link ChunkPrimer} allocation inside all four vanilla chunk generators.
 */
@Mixin({
    ChunkGeneratorOverworld.class,
    ChunkGeneratorHell.class,
    ChunkGeneratorEnd.class,
    ChunkGeneratorFlat.class
})
public abstract class ChunkGeneratorPrimerPoolMixin {
    @Redirect(
        method = "generateChunk",
        at = @At(value = "NEW", target = "net/minecraft/world/chunk/ChunkPrimer")
    )
    private ChunkPrimer liteoptimizer$acquirePrimer() {
        return ChunkPrimerPool.acquire();
    }

    @Redirect(
        method = "generateChunk",
        at = @At(value = "NEW", target = "net/minecraft/world/chunk/Chunk")
    )
    private Chunk liteoptimizer$buildChunkAndReleasePrimer(World world, ChunkPrimer primer, int x, int z) {
        try {
            return new Chunk(world, primer, x, z);
        } finally {
            ChunkPrimerPool.release(primer);
        }
    }
}
