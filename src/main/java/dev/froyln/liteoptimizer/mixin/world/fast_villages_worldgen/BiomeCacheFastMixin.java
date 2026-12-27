package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import java.util.List;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.biome.BiomeCache;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces {@link BiomeCache#cleanupCache()}'s O(N^2) {@code ArrayList.remove(i)} shifts with
 * O(1) swap-with-last removal while preserving vanilla's 7.5s / 30s eviction thresholds.
 */
@Mixin(BiomeCache.class)
public abstract class BiomeCacheFastMixin {
    @Shadow
    private long lastCleanupTime;

    @Shadow
    @Final
    private Long2ObjectMap<BiomeCache.Block> cacheMap;

    @Shadow
    @Final
    private List<BiomeCache.Block> cache;

    @Inject(method = "cleanupCache", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastCleanupCache(CallbackInfo ci) {
        long now = MinecraftServer.getCurrentTimeMillis();
        long elapsed = now - this.lastCleanupTime;
        if (elapsed > 7500L || elapsed < 0L) {
            this.lastCleanupTime = now;
            for (int i = 0; i < this.cache.size(); i++) {
                BiomeCache.Block block = this.cache.get(i);
                long age = now - block.lastAccessTime;
                if (age > 30000L || age < 0L) {
                    int last = this.cache.size() - 1;
                    if (i != last) {
                        this.cache.set(i, this.cache.get(last));
                    }
                    this.cache.remove(last);
                    i--;
                    long key = ((long) block.x & 4294967295L) | (((long) block.z & 4294967295L) << 32);
                    this.cacheMap.remove(key);
                }
            }
        }
        ci.cancel();
    }
}
