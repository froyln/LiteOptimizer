package dev.froyln.liteoptimizer.mixin.world.chunk_io_optimization;

import java.io.File;
import java.util.Map;

import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.ChunkIoOptimizer;

/**
 * C2ME-style LRU {@link RegionFileCache}: replaces the plain {@code HashMap} with an access-order
 * {@code LinkedHashMap} and evicts only the oldest 32 region files when hitting 256 instead of
 * closing all 256 open {@code .mca} files at once.
 */
@Mixin(RegionFileCache.class)
public abstract class RegionFileCacheMixin {
    @Shadow @Final @Mutable
    private static Map<File, RegionFile> REGIONS_BY_FILE;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void liteoptimizer$useLruMap(CallbackInfo ci) {
        Map<File, RegionFile> lru = ChunkIoOptimizer.createLruMap();
        if (REGIONS_BY_FILE != null && !REGIONS_BY_FILE.isEmpty()) {
            lru.putAll(REGIONS_BY_FILE);
        }
        REGIONS_BY_FILE = lru;
    }

    @Redirect(
        method = {"createOrLoadRegionFile", "getRegionFileIfExists"},
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/RegionFileCache;clearRegionFileReferences()V"
        )
    )
    private static void liteoptimizer$evictLruOnly() {
        ChunkIoOptimizer.evictLeastRecentlyUsed(REGIONS_BY_FILE);
    }
}
