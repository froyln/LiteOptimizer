package dev.froyln.liteoptimizer.world.villages;

import net.minecraft.world.chunk.ChunkPrimer;

/**
 * Per-thread 1-slot pool for {@link ChunkPrimer} (128 KiB {@code char[65536]}) to reduce GC churn
 * during rapid world generation.
 */
public final class ChunkPrimerPool {
    private static final ThreadLocal<ChunkPrimer> SLOT = new ThreadLocal<ChunkPrimer>();

    private ChunkPrimerPool() {
    }

    public static ChunkPrimer acquire() {
        ChunkPrimer primer = SLOT.get();
        if (primer != null) {
            SLOT.set(null);
            if (primer instanceof IChunkPrimerData) {
                ((IChunkPrimerData) primer).liteoptimizer$reset();
                return primer;
            }
        }
        return new ChunkPrimer();
    }

    public static void release(ChunkPrimer primer) {
        if (primer == null || !(primer instanceof IChunkPrimerData)) {
            return;
        }
        if (SLOT.get() == null) {
            ((IChunkPrimerData) primer).liteoptimizer$reset();
            SLOT.set(primer);
        }
    }
}
