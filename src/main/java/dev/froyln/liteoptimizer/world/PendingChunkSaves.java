package dev.froyln.liteoptimizer.world;

/** Allows the file I/O worker to recheck a loader after removing its queue entry. */
public interface PendingChunkSaves {
    boolean liteoptimizer$hasPendingSaves();
}
