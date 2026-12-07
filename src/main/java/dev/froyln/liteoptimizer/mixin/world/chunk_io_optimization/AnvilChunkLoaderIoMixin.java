package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import java.io.File;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import dev.froyln.liteoptimizer.world.ChunkIoOptimizer;

/**
 * C2ME-style parallel chunk NBT deflate compression inside {@link AnvilChunkLoader#writeNextIO}.
 * Never touches {@code writeChunkToNBT}/{@code readChunkFromNBT} (Newlight's hooks).
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderIoMixin {
    @Shadow @Final
    private static Logger LOGGER;

    @Shadow @Final
    private Map<ChunkPos, NBTTagCompound> chunksToSave;

    @Shadow @Final
    private Set<ChunkPos> chunksBeingSaved;

    @Shadow @Final
    private File chunkSaveLocation;

    @Shadow
    private boolean flushing;

    @Unique
    private final Object liteoptimizer$writeLock = new Object();

    /**
     * @author LiteOptimizer
     * @reason Serialize the background writer and flush across queue claims and disk writes.
     */
    @Overwrite
    public boolean writeNextIO() {
        synchronized (this.liteoptimizer$writeLock) {
            if (ChunkIoOptimizer.writeNextQueued(this.chunkSaveLocation, this.chunksToSave,
                    this.chunksBeingSaved, LOGGER)) {
                return true;
            }
            if (this.flushing) {
                LOGGER.info("ThreadedAnvilChunkStorage ({}): All chunks are saved", this.chunkSaveLocation.getName());
            }
            return false;
        }
    }
}
