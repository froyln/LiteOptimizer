package me.jellysquid.mods.sodium.client.gl.buffer;

import java.nio.ByteBuffer;

import dev.froyln.liteoptimizer.render.instanced.PersistentRingBuffer;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;

/**
 * Sodium {@link GlBuffer} wrapper over a {@link PersistentRingBuffer}. Updates its GL handle
 * whenever the underlying ring allocates or grows without leaking an unused buffer object.
 */
public final class GlPersistentRingBuffer extends GlBuffer {
    private final PersistentRingBuffer ring;
    private int lastVersion = -1;
    private int lastHandle;

    public GlPersistentRingBuffer(RenderDevice owner, GlBufferUsage usage, int glTarget, int alignmentBytes, int initialSliceBytes) {
        super(owner, usage, 0);
        this.ring = new PersistentRingBuffer(glTarget, alignmentBytes, initialSliceBytes);
    }

    public ByteBuffer acquireSlice(int requiredBytes) {
        ByteBuffer view = this.ring.acquireSlice(requiredBytes);
        if (view != null) {
            syncHandle();
        }
        return view;
    }

    public int syncHandle() {
        int id = this.ring.getBufferId();
        if (id != 0) {
            this.setHandle(id);
            this.lastHandle = id;
            this.lastVersion = this.ring.getVersion();
        }
        return id;
    }

    public void signalSliceDrawn() {
        this.ring.signalSliceDrawn();
    }

    public int getVersion() {
        return this.ring.getVersion();
    }

    public int getLastVersion() {
        return this.lastVersion;
    }

    public int getLastHandle() {
        return this.lastHandle;
    }

    public int getCurrentSliceOffset() {
        return this.ring.getCurrentSliceOffset();
    }

    public boolean isFailed() {
        return this.ring.isFailed();
    }

    public boolean isAllocated() {
        return this.ring.getBufferId() != 0;
    }

    public void dispose() {
        this.ring.dispose();
        this.invalidateHandle();
        this.lastHandle = 0;
        this.lastVersion = -1;
    }
}
