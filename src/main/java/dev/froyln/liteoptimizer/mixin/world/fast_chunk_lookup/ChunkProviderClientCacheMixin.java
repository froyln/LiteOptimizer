package dev.froyln.liteoptimizer.mixin.world.fast_chunk_lookup;

import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds a 4x4 direct-mapped cache in front of {@link ChunkProviderClient}'s {@code Long2ObjectMap}
 * lookup, invalidated on unload and updated on load.
 */
@Mixin(ChunkProviderClient.class)
public abstract class ChunkProviderClientCacheMixin {
    @Unique
    private final Chunk[] liteoptimizer$clientChunkCache = new Chunk[16];

    @Inject(method = "getLoadedChunk", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getCachedClientChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk chunk = this.liteoptimizer$clientChunkCache[(x & 3) | ((z & 3) << 2)];
        if (chunk != null && chunk.x == x && chunk.z == z && chunk.isLoaded()) {
            cir.setReturnValue(chunk);
        }
    }

    @Inject(method = "getLoadedChunk", at = @At("RETURN"))
    private void liteoptimizer$storeCachedClientChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk chunk = cir.getReturnValue();
        if (chunk != null && chunk.isLoaded()) {
            this.liteoptimizer$clientChunkCache[(x & 3) | ((z & 3) << 2)] = chunk;
        }
    }

    @Inject(method = "loadChunk", at = @At("RETURN"))
    private void liteoptimizer$cacheLoadedClientChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk chunk = cir.getReturnValue();
        if (chunk != null && chunk.isLoaded()) {
            this.liteoptimizer$clientChunkCache[(x & 3) | ((z & 3) << 2)] = chunk;
        }
    }

    @Inject(method = "unloadChunk", at = @At("HEAD"))
    private void liteoptimizer$invalidateClientChunk(int x, int z, CallbackInfo ci) {
        this.liteoptimizer$clientChunkCache[(x & 3) | ((z & 3) << 2)] = null;
    }
}
