#!/usr/bin/env python3
"""Run multidraw upload failure paths without a graphics context."""
from importlib import import_module
from pathlib import Path
import os
import tempfile
import subprocess

pack = import_module('check-sodium-pipeline-pack')
source = (pack.sodium / 'render/chunk/backends/multidraw/MultidrawChunkRenderBackend.java').read_text()
constructor = source[source.index('public class MultidrawChunkRenderBackend'):source.index('    @Override')]
upload = source[source.index('public void upload('):source.index('private GlTessellation createRegionTessellation(')]
draw = source[source.index('public void render('):source.index('private static final Comparator<')]
fixture = """
import java.nio.ByteBuffer;
import java.util.*;
import it.unimi.dsi.fastutil.objects.*;
class WorkerMeshStaging {
    static WorkerMeshStaging create(RenderDevice d, ChunkVertexType t) { return null; }
    void refresh() {}
    boolean owns(ChunkMeshData mesh) { return false; }
    int take(ChunkMeshData mesh) { return -1; }
    GlPersistentRingBuffer buffer() { return null; }
}
class GlBuffer {}
class GlMutableBuffer extends GlBuffer {}
class GlPersistentRingBuffer extends GlBuffer {
    GlPersistentRingBuffer(RenderDevice d, GlBufferUsage u, int t, int a, int s) {}
    ByteBuffer acquireSlice(int n) { return null; }
    int getVersion() { return 0; }
    int getCurrentSliceOffset() { return 0; }
    boolean isFailed() { return true; }
    boolean isAllocated() { return false; }
    void signalSliceDrawn() {}
    int handle() { return 0; }
    void dispose() {}
}
class SharedQuadIndexBuffer {
    void ensureCapacity(int q) {}
    int handle() { return 0; }
    void delete() {}
}
class PersistentRingBuffer { static boolean isSupported() { return false; } }
class Config { static boolean isActive(Option o) { return false; } }
enum Option { SODIUM_INDEXED_TERRAIN, PERSISTENT_RING_BUFFERS }
class GlFunctions { static boolean isIndexedIndirectMultiDrawSupported() { return false; } }
class Logger { void info(String s) {} }
class LogManager { static Logger getLogger(String s) { return new Logger(); } }
class GL11 { static final int GL_UNSIGNED_INT = 0; }
class GL15 { static final int GL_ARRAY_BUFFER = 0; static void glBindBuffer(int t, int b) {} }
class GL31 { static final int GL_COPY_READ_BUFFER = 0; }
class GL40 { static final int GL_DRAW_INDIRECT_BUFFER = 0; }
enum GlBufferUsage { GL_STREAM_DRAW, GL_STATIC_DRAW }
class ChunkVertexType {}
class ChunkRenderShaderBackend<T> { ChunkRenderShaderBackend(ChunkVertexType t) {} }
class ChunkRegionManager<T> { ChunkRegionManager(RenderDevice device) {} ChunkRegionManager(RenderDevice device, boolean indexed) {} }
class ChunkDrawParamsVector { static ChunkDrawParamsVector create(int n) { return new ChunkDrawParamsVector(); } }
class IndirectCommandBufferVector {
    static IndirectCommandBufferVector create(int n) { return new IndirectCommandBufferVector(); }
    static IndirectCommandBufferVector create(int n, boolean indexed) { return new IndirectCommandBufferVector(); }
}
class RenderDevice {
    final CommandList cmd = new CommandList();
    CommandList createCommandList() { return cmd; }
}
CONSTRUCTOR
    private static boolean isWindowsIntelDriver() { return false; }
}
enum GlBufferTarget { ARRAY_BUFFER, DRAW_INDIRECT_BUFFER, COPY_READ_BUFFER }
class ChunkRenderListIterator<T> {}
class ChunkCameraContext {}
class ChunkDrawCallBatcher {
    boolean building;
    boolean isBuilding() { return building; }
    void end() { building = false; }
    boolean isEmpty() { return false; }
    int getCount() { return 1; }
    int getArrayLength() { return 16; }
}
class DrawCommandList implements AutoCloseable {
    void multiDrawArraysIndirect(long pointer, int count, int stride) {}
    void multiDrawArraysIndirect(ByteBuffer buffer, int count, int stride) {}
    void multiDrawElementsIndirect(int type, long pointer, int count, int stride) {}
    void multiDrawElementsIndirect(int type, ByteBuffer buffer, int count, int stride) {}
    public void close() {}
}
class CommandList implements AutoCloseable {
    int failAt;
    final Set<GlMutableBuffer> live = new HashSet<>();
    public void close() {}
    GlMutableBuffer createMutableBuffer(GlBufferUsage usage) {
        if (live.size() + 1 == failAt) throw new IllegalStateException("allocate");
        GlMutableBuffer b = new GlMutableBuffer();
        live.add(b);
        return b;
    }
    void deleteBuffer(GlMutableBuffer b) {
        if (!live.remove(b)) throw new AssertionError("invalid delete");
    }
    void bindBuffer(GlBufferTarget target, GlBuffer b) {}
    void unbindBuffer(GlBufferTarget target) {}
    void uploadData(GlBuffer b, ByteBuffer bytes) {}
    void invalidateBuffer(GlBuffer b) {}
    DrawCommandList beginTessellating(Object t) { return new DrawCommandList(); }
    int deleted;
    void deleteTessellation(Object t) { deleted++; }
}
class GlBufferSegment {
    static int live;
    GlBufferSegment() { live++; }
    void delete() { live--; }
}
class GlBufferArena {
    GlBuffer buffer = new GlBuffer();
    boolean fail;
    GlBuffer getBuffer() { return buffer; }
    void prepareBuffer(CommandList cmd, int size) {
        if (fail) throw new IllegalStateException("prepare");
        buffer = new GlBuffer();
    }
    GlBufferSegment uploadBuffer(CommandList cmd, GlBuffer b, int from, int size) { return new GlBufferSegment(); }
}
class ChunkRegion<T> {
    final ChunkDrawCallBatcher batcher = new ChunkDrawCallBatcher();
    ChunkDrawCallBatcher getDrawBatcher() { return batcher; }
    final GlBufferArena arena = new GlBufferArena();
    final ObjectArrayList<ChunkBuildResult<T>> queue = new ObjectArrayList<>();
    ObjectArrayList<ChunkBuildResult<T>> getUploadQueue() { return queue; }
    GlBufferArena getBufferArena() { return arena; }
    Object tessellation;
    Object getTessellation() { return tessellation; }
    void setTessellation(Object value) { tessellation = value; }
    int boundUniformVersion = -1;
    int getBoundUniformVersion() { return boundUniformVersion; }
    void setBoundUniformVersion(int v) { boundUniformVersion = v; }
}
enum BlockRenderPass { SOLID; boolean isTranslucent() { return false; } }
class ChunkBuildResult<T> {
    ChunkRenderContainer<T> render = new ChunkRenderContainer<>();
    ChunkRenderData data = new ChunkRenderData();
    BlockRenderPass[] passesToUpload = BlockRenderPass.values();
}
class ChunkRenderContainer<T> {
    T state;
    T getGraphicsState(BlockRenderPass pass) { return state; }
    void setGraphicsState(BlockRenderPass pass, T value) { state = value; }
    void setData(ChunkRenderData data) {}
}
class ChunkRenderData { ChunkMeshData getMesh(BlockRenderPass pass) { return new ChunkMeshData(); } }
class VertexData { ByteBuffer buffer = ByteBuffer.allocate(8); }
class ChunkMeshData {
    boolean hasVertexData() { return true; }
    VertexData getVertexData() { return new VertexData(); }
    VertexData takeVertexData() { return new VertexData(); }
}
class MultidrawGraphicsState {
    final GlBufferSegment segment;
    MultidrawGraphicsState(ChunkRenderContainer<?> c, ChunkRegion<?> r, GlBufferSegment s, ChunkMeshData m, Object fmt) {
        if (fmt == null) throw new IllegalStateException("format");
        segment = s;
    }
    void delete(CommandList cmd) { segment.delete(); }
    void setTranslucencyData(ByteBuffer buffer) {}
}
class UploadCheck {
    WorkerMeshStaging staging;
    GlMutableBuffer uploadBuffer = new GlMutableBuffer();
    GlMutableBuffer uniformBuffer = new GlMutableBuffer();
    GlPersistentRingBuffer uploadRing, uniformRing, commandRing;
    SharedQuadIndexBuffer sharedQuadIndexBuffer;
    boolean indexedTerrain, uniformRingActive, commandRingActive;
    long commandRingSliceOffset;
    int activeMaxQuads, lastUploadRingVersion = -1;
    private static boolean isWindowsIntelDriver() { return false; }
    Object vertexFormat;
    ObjectArrayFIFOQueue<ChunkRegion<MultidrawGraphicsState>> pendingUploads = new ObjectArrayFIFOQueue<>();
    void setupUploadBatches(Iterator<?> queue) {}
    int getUploadQueuePayloadSize(List<?> queue) { return 8; }
    Object createRegionTessellation(CommandList cmd, GlBuffer buffer) { return new Object(); }
    final UploadCheck bufferManager = this, commandClientBufferBuilder = this;
    final List<ChunkRegion<MultidrawGraphicsState>> pendingBatches = new ArrayList<>();
    final ChunkRegion<MultidrawGraphicsState> drawing = new ChunkRegion<>();
    GlBuffer commandBuffer;
    ChunkCameraContext regionCamera;
    ByteBuffer getBuffer() { return ByteBuffer.allocate(32); }
    void cleanup() {}
    void setupDrawBatches(CommandList cmd, ChunkRenderListIterator<?> it, ChunkCameraContext camera) {
        drawing.batcher.building = true;
        pendingBatches.add(drawing);
        throw new IllegalStateException("draw");
    }
    void buildCommandBuffer() {}
    DRAW_CODE
    UPLOAD
    public static void main(String[] args) {
        for (int slot = 1; slot <= 3; slot++) {
            RenderDevice device = new RenderDevice();
            device.cmd.failAt = slot;
            try {
                new MultidrawChunkRenderBackend(device, new ChunkVertexType());
                throw new AssertionError("expected allocation failure");
            } catch (IllegalStateException expected) {
                if (!"allocate".equals(expected.getMessage())) throw expected;
            }
            if (!device.cmd.live.isEmpty()) throw new AssertionError("leak at allocation " + slot);
        }
        UploadCheck backend = new UploadCheck();
        CommandList cmd = new CommandList();
        ChunkRegion<MultidrawGraphicsState> first = new ChunkRegion<>(), second = new ChunkRegion<>();
        for (ChunkRegion<MultidrawGraphicsState> region : Arrays.asList(first, second)) {
            region.queue.add(new ChunkBuildResult<>());
            backend.pendingUploads.enqueue(region);
        }
        try {
            backend.render(cmd, null, new ChunkCameraContext());
            throw new AssertionError("expected draw failure");
        } catch (IllegalStateException expected) {
            if (!"draw".equals(expected.getMessage())) throw expected;
        }
        if (!backend.pendingBatches.isEmpty() || backend.drawing.batcher.isBuilding())
            throw new AssertionError("draw failure retained batch");
        first.arena.fail = true;
        try {
            backend.upload(cmd, null);
            throw new AssertionError("missing prepare failure");
        } catch (IllegalStateException expected) {
            if (!"prepare".equals(expected.getMessage())) throw expected;
        }
        if (!first.queue.isEmpty() || !second.queue.isEmpty() || !backend.pendingUploads.isEmpty())
            throw new AssertionError("retained aborted uploads");
        first.arena.fail = false;
        ChunkBuildResult<MultidrawGraphicsState> result = new ChunkBuildResult<>();
        backend.vertexFormat = new Object();
        first.queue.add(result);
        backend.pendingUploads.enqueue(first);
        backend.upload(cmd, null);
        if (GlBufferSegment.live != 1) throw new AssertionError("retry failed");
        backend.vertexFormat = null;
        first.queue.add(result);
        backend.pendingUploads.enqueue(first);
        try {
            backend.upload(cmd, null);
            throw new AssertionError("missing format failure");
        } catch (IllegalStateException expected) {
            if (!"format".equals(expected.getMessage())) throw expected;
        }
        if (GlBufferSegment.live != 0 || result.render.state != null)
            throw new AssertionError("failed replacement retained segment or deleted state");
        if (cmd.deleted != 1 || first.getTessellation() != null)
            throw new AssertionError("old tessellation still references retired buffer");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / 'UploadCheck.java'
    path.write_text(fixture.replace('CONSTRUCTOR', constructor.replace('public class', 'class')).replace('UPLOAD', upload).replace('DRAW_CODE', draw))
    subprocess.run([pack.javac, '-cp', str(pack.fastutil), str(path)], check=True)
    subprocess.run([pack.java, '-cp', tmp + os.pathsep + str(pack.fastutil), 'UploadCheck'], check=True)
