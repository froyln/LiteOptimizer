package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import net.minecraft.world.chunk.storage.RegionFile;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes {@code RegionFile.write(int, int, byte[], int)} to {@code ChunkIoOptimizer}. */
@Mixin(RegionFile.class)
public interface RegionFileInvoker {
    @Invoker("write")
    void liteoptimizer$writeChunk(int x, int z, byte[] data, int length);
}
