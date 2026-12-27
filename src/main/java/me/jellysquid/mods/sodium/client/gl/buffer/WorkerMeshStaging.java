package me.jellysquid.mods.sodium.client.gl.buffer;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkMeshData;
import me.jellysquid.mods.sodium.client.render.chunk.format.DefaultModelVertexFormats;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.WeakHashMap;

/**
 * The render thread publishes one fixed-size coherent page. Workers claim disjoint ranges,
 * then publish their meshes via the normal chunk result queues. A page cannot rotate while
 * any builder or pending result owns it. Dropped results may pin space until GC, in which
 * case the ordinary upload path remains available without waiting for a worker.
 */
public final class WorkerMeshStaging {
    private static final int PAGE = 2 * 1024 * 1024;
    private final GlPersistentRingBuffer ring;
    private final WeakHashMap<ChunkMeshData, Integer> offsets = new WeakHashMap<>();
    private ByteBuffer page;
    private int cursor;
    private int base;
    private boolean enabled;
    private boolean reported;

    public static WorkerMeshStaging create(RenderDevice device, ChunkVertexType format) {
        if (format != DefaultModelVertexFormats.MODEL_VERTEX_HFP && format != DefaultModelVertexFormats.MODEL_VERTEX_SFP) {
            return null;
        }
        return new WorkerMeshStaging(device);
    }

    private WorkerMeshStaging(RenderDevice device) {
        ring = new GlPersistentRingBuffer(device, GlBufferUsage.GL_STREAM_DRAW, GL31.GL_COPY_READ_BUFFER, 16, PAGE);
    }

    /** Only called on the render thread, after all uploads in this batch. */
    public synchronized void refresh() {
        enabled = !ring.isFailed() && !EntityShadowBatcher.isKorisShaderOrShadowActive();
        if (!enabled || (page != null && cursor < PAGE / 2) || !offsets.isEmpty()) return;
        page = ring.acquireSlice(PAGE);
        base = ring.getCurrentSliceOffset();
        cursor = 0;
    }

    public synchronized ByteBuffer reserve(ChunkMeshData mesh, int bytes) {
        if (!enabled || page == null || bytes <= 0 || bytes > PAGE - cursor) return null;
        ByteBuffer view = page.duplicate();
        view.position(cursor);
        view.limit(cursor + bytes);
        offsets.put(mesh, base + cursor);
        cursor += (bytes + 15) & ~15;
        return view.slice().order(ByteOrder.nativeOrder());
    }

    public synchronized boolean owns(ChunkMeshData mesh) {
        return offsets.containsKey(mesh);
    }

    public synchronized int take(ChunkMeshData mesh) {
        Integer offset = offsets.remove(mesh);
        if (offset == null) return -1;
        if (!reported) {
            org.apache.logging.log4j.LogManager.getLogger("LiteOptimizer").info(
                    "[LiteOptimizer] worker mesh staging: active (coherent opaque uploads)");
            reported = true;
        }
        ring.signalSliceDrawn();
        return offset;
    }

    public GlPersistentRingBuffer buffer() {
        return ring;
    }

    /** ChunkBuilder.stopWorkers joins all writers before backend destruction. */
    public synchronized void dispose() {
        enabled = false;
        page = null;
        offsets.clear();
        ring.dispose();
    }
}
