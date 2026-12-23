#!/usr/bin/env python3
"""Run multidraw upload failure paths without a graphics context."""
from importlib import import_module
from pathlib import Path
import os
import tempfile
import subprocess

pack = import_module('check-sodium-pipeline-pack')
source = (pack.sodium / 'render/chunk/backends/multidraw/MultidrawChunkRenderBackend.java').read_text()
upload = source[source.index('public void upload('):source.index('private GlTessellation createRegionTessellation(')]
fixture = """
import java.nio.ByteBuffer;
import java.util.*;
import it.unimi.dsi.fastutil.objects.*;
class GlBuffer {}
enum GlBufferTarget { ARRAY_BUFFER }
class CommandList {
    void bindBuffer(GlBufferTarget target, GlBuffer b) {}
    void uploadData(GlBuffer b, ByteBuffer bytes) {}
    void invalidateBuffer(GlBuffer b) {}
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
    final GlBufferArena arena = new GlBufferArena();
    final ObjectArrayList<ChunkBuildResult<T>> queue = new ObjectArrayList<>();
    ObjectArrayList<ChunkBuildResult<T>> getUploadQueue() { return queue; }
    GlBufferArena getBufferArena() { return arena; }
    Object tessellation;
    Object getTessellation() { return tessellation; }
    void setTessellation(Object value) { tessellation = value; }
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
    GlBuffer uploadBuffer = new GlBuffer();
    Object vertexFormat;
    ObjectArrayFIFOQueue<ChunkRegion<MultidrawGraphicsState>> pendingUploads = new ObjectArrayFIFOQueue<>();
    void setupUploadBatches(Iterator<?> queue) {}
    int getUploadQueuePayloadSize(List<?> queue) { return 8; }
    Object createRegionTessellation(CommandList cmd, GlBuffer buffer) { return new Object(); }
    UPLOAD
    public static void main(String[] args) {
        UploadCheck backend = new UploadCheck();
        CommandList cmd = new CommandList();
        ChunkRegion<MultidrawGraphicsState> first = new ChunkRegion<>(), second = new ChunkRegion<>();
        for (ChunkRegion<MultidrawGraphicsState> region : Arrays.asList(first, second)) {
            region.queue.add(new ChunkBuildResult<>());
            backend.pendingUploads.enqueue(region);
        }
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
    path.write_text(fixture.replace('UPLOAD', upload))
    subprocess.run([pack.javac, '-cp', str(pack.fastutil), str(path)], check=True)
    subprocess.run([pack.java, '-cp', tmp + os.pathsep + str(pack.fastutil), 'UploadCheck'], check=True)
