package dev.froyln.liteoptimizer.mixin.world.fast_chunk_lookup;

import java.util.Arrays;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds a 4x4 direct-mapped cache in front of {@link ChunkProviderServer}'s {@code Long2ObjectMap}
 * lookup while preserving vanilla's {@code unloadQueued = false} side effect.
 */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderServerCacheMixin {
    @Unique
    private final Chunk[] liteoptimizer$cache = new Chunk[16];

    @Inject(method = "getLoadedChunk", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getCachedServerChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk chunk = this.liteoptimizer$cache[(x & 3) | ((z & 3) << 2)];
        if (chunk != null && chunk.x == x && chunk.z == z && chunk.isLoaded()) {
            chunk.unloadQueued = false;
            cir.setReturnValue(chunk);
        }
    }

    @Inject(method = "getLoadedChunk", at = @At("RETURN"))
    private void liteoptimizer$storeCachedServerChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk chunk = cir.getReturnValue();
        if (chunk != null && chunk.isLoaded()) {
            this.liteoptimizer$cache[(x & 3) | ((z & 3) << 2)] = chunk;
        }
    }

    @Inject(method = "chunkExists", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastChunkExists(int x, int z, CallbackInfoReturnable<Boolean> cir) {
        Chunk chunk = this.liteoptimizer$cache[(x & 3) | ((z & 3) << 2)];
        if (chunk != null && chunk.x == x && chunk.z == z && chunk.isLoaded()) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;onUnload()V")
    )
    private void liteoptimizer$clearServerChunkCacheOnUnload(CallbackInfoReturnable<Boolean> cir) {
        Arrays.fill(this.liteoptimizer$cache, null);
    }
}
