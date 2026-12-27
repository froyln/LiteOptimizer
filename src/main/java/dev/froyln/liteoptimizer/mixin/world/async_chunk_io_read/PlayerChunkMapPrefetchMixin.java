package dev.froyln.liteoptimizer.mixin.world.async_chunk_io_read;

import java.util.List;

import dev.froyln.liteoptimizer.world.IAnvilChunkPrefetchable;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Peeks ahead at up to 16 missing entries in {@code PlayerChunkMap.entriesWithoutChunks} so
 * disk reads and zlib NBT decompression overlap with server ticks and chunk generation.
 */
@Mixin(PlayerChunkMap.class)
public abstract class PlayerChunkMapPrefetchMixin {
    @Shadow @Final
    private WorldServer world;

    @Shadow @Final
    private List<PlayerChunkMapEntry> entriesWithoutChunks;

    @Inject(
        method = "tick",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/server/management/PlayerChunkMap;entriesWithoutChunks:Ljava/util/List;",
            ordinal = 0
        )
    )
    private void liteoptimizer$prefetchUpcomingChunks(CallbackInfo ci) {
        int n = this.entriesWithoutChunks.size();
        if (n == 0) {
            return;
        }
        ChunkProviderServer cps = this.world.getChunkProvider();
        if (!(cps instanceof IAnvilChunkPrefetchable)) {
            return;
        }
        IAnvilChunkPrefetchable prefetchable = (IAnvilChunkPrefetchable) cps;
        int limit = n < 16 ? n : 16;
        for (int i = 0; i < limit; i++) {
            PlayerChunkMapEntry entry = this.entriesWithoutChunks.get(i);
            if (entry != null && entry.getChunk() == null) {
                ChunkPos pos = entry.getPos();
                prefetchable.liteoptimizer$prefetchChunk(pos.x, pos.z);
            }
        }
    }
}
