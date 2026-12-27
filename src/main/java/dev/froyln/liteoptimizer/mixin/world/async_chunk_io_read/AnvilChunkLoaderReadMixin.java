package dev.froyln.liteoptimizer.mixin.world.async_chunk_io_read;

import java.io.File;
import java.io.IOException;
import java.util.Map;

import dev.froyln.liteoptimizer.world.ChunkReadPrefetcher;
import dev.froyln.liteoptimizer.world.IAnvilChunkPrefetchable;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.datafix.FixTypes;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Serves ahead-of-time decompressed chunk NBT compounds from {@link ChunkReadPrefetcher} when
 * no pending save exists. Never touches {@code writeChunkToNBT}/{@code readChunkFromNBT}.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderReadMixin implements IAnvilChunkPrefetchable {
    @Shadow @Final
    private File chunkSaveLocation;

    @Shadow @Final
    private DataFixer fixer;

    @Shadow @Final
    private Map<ChunkPos, NBTTagCompound> chunksToSave;

    @Shadow
    protected abstract Chunk checkedReadChunkFromNBT(World worldIn, int x, int z, NBTTagCompound compound);

    @Override
    public void liteoptimizer$prefetchChunk(int chunkX, int chunkZ) {
        ChunkReadPrefetcher.prefetch(this.chunkSaveLocation, chunkX, chunkZ, this.chunksToSave);
    }

    @Inject(
        method = "loadChunk",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/RegionFileCache;getChunkInputStream(Ljava/io/File;II)Ljava/io/DataInputStream;"
        ),
        cancellable = true
    )
    private void liteoptimizer$usePrefetchedChunk(World worldIn, int x, int z, CallbackInfoReturnable<Chunk> cir) throws IOException {
        NBTTagCompound prefetched = ChunkReadPrefetcher.takePrefetched(this.chunkSaveLocation, x, z);
        if (prefetched != null) {
            prefetched = this.fixer.process(FixTypes.CHUNK, prefetched);
            cir.setReturnValue(this.checkedReadChunkFromNBT(worldIn, x, z, prefetched));
        }
    }

    @Inject(method = "addChunkToPending", at = @At("HEAD"))
    private void liteoptimizer$invalidatePrefetchedOnSave(ChunkPos pos, NBTTagCompound compound, CallbackInfo ci) {
        if (pos != null) {
            ChunkReadPrefetcher.invalidate(this.chunkSaveLocation, pos.x, pos.z);
        }
    }

    @Inject(method = "flush", at = @At("HEAD"))
    private void liteoptimizer$invalidatePrefetchedOnFlush(CallbackInfo ci) {
        ChunkReadPrefetcher.invalidateDir(this.chunkSaveLocation);
    }
}
