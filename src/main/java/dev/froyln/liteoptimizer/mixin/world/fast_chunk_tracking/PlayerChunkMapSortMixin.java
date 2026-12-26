package dev.froyln.liteoptimizer.mixin.world.fast_chunk_tracking;

import java.util.Comparator;
import java.util.List;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.world.FastChunkTracking;

/**
 * Replaces both {@code Collections.sort} calls in {@code PlayerChunkMap.tick()} with
 * O(N) distance precomputation and reusable-buffer stable merge sorting.
 */
@Mixin(PlayerChunkMap.class)
public abstract class PlayerChunkMapSortMixin {
    @Redirect(
        method = "tick()V",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Collections;sort(Ljava/util/List;Ljava/util/Comparator;)V"
        )
    )
    private void liteoptimizer$sortEntriesFast(
            List<PlayerChunkMapEntry> entries,
            Comparator<? super PlayerChunkMapEntry> comparator) {
        FastChunkTracking.sortEntriesByClosestPlayer(entries);
    }
}
