package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import java.io.File;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.ChunkIoOptimizer;

/**
 * C2ME-style parallel chunk NBT deflate compression inside {@link AnvilChunkLoader#writeNextIO}.
 * Never touches {@code writeChunkToNBT}/{@code readChunkFromNBT} (Newlight's hooks).
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderIoMixin {
    @Shadow @Final
    private Map<ChunkPos, NBTTagCompound> chunksToSave;

    @Shadow @Final
    private Set<ChunkPos> chunksBeingSaved;

    @Shadow @Final
    private File chunkSaveLocation;

    @Inject(method = "writeNextIO", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$writeCompressedBatch(CallbackInfoReturnable<Boolean> cir) {
        if (ChunkIoOptimizer.writeBatchIfQueued(this.chunkSaveLocation, this.chunksToSave, this.chunksBeingSaved)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }
}
