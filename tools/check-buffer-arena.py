#!/usr/bin/env python3
"""Exercise GPU arena ownership using a counting command list."""
from importlib import import_module
from pathlib import Path
import os
import subprocess
import tempfile

pack = import_module('check-sodium-pipeline-pack')
fixture = """
import java.util.*;
class GlBuffer {}
class GlMutableBuffer extends GlBuffer {}
enum GlBufferUsage { GL_DYNAMIC_DRAW }
enum GlBufferTarget { COPY_WRITE_BUFFER }
class RenderDevice {
    final CommandList commands = new CommandList();
    CommandList createCommandList() { return commands; }
}
class GlVertexArray {}
class GlTessellation {}
class ChunkGraphicsState {}
class ChunkBuildResult<T> {}
class ModelQuadFacing { static final int COUNT = 7; }
class ChunkRegionManager { static final int BUFFER_WIDTH = 8, BUFFER_HEIGHT = 4, BUFFER_LENGTH = 8; }
class ChunkDrawCallBatcher {
    static ChunkDrawCallBatcher create(int size) { throw new IllegalStateException("batch"); }
    static ChunkDrawCallBatcher create(int size, boolean indexed) { return create(size); }
    void delete() {}
}
class GlPrimitiveType {}
class TessellationBinding {}
class GlFunctions { static boolean isVertexArraySupported() { return true; } }
class SodiumClientMod {
    static SodiumClientMod options() { return new SodiumClientMod(); }
    SodiumClientMod advanced = this;
    boolean useVertexArrayObjects = true;
}
abstract class GlAbstractTessellation {
    GlAbstractTessellation(GlPrimitiveType type, TessellationBinding[] bindings) {}
    void bindAttributes(CommandList cmd) {
        if ("attributes".equals(cmd.failure)) throw new IllegalStateException(cmd.failure);
    }
    abstract void bind(CommandList cmd);
    abstract void unbind(CommandList cmd);
    abstract void delete(CommandList cmd);
}
class GL15 { static final int GL_ELEMENT_ARRAY_BUFFER = 0; static void glBindBuffer(int t, int b) {} }
class CommandList implements AutoCloseable {
    void deleteTessellation(GlTessellation t) {}
    boolean bound;
    int deleted;
    void bindVertexArray(GlVertexArray array) { bound = true; }
    void unbindVertexArray() { bound = false; }
    void deleteVertexArray(GlVertexArray array) { deleted++; }
    final Set<GlBuffer> live = new HashSet<>();
    String failure;
    GlMutableBuffer createMutableBuffer(GlBufferUsage usage) {
        GlMutableBuffer buffer = new GlMutableBuffer();
        live.add(buffer);
        return buffer;
    }
    void allocateBuffer(GlBufferTarget target, GlMutableBuffer buffer, int size) {
        if ("allocate".equals(failure)) throw new IllegalStateException(failure);
    }
    void copyBufferSubData(GlBuffer src, GlBuffer dst, int from, int to, int count) {
        if ("copy".equals(failure)) throw new IllegalStateException(failure);
    }
    void deleteBuffer(GlBuffer buffer) {
        if (!live.remove(buffer)) throw new AssertionError("double deletion");
    }
    public void close() {}
}
class ArenaCheck {
    static void fail(CommandList commands, String stage, Runnable task) {
        Set<GlBuffer> before = new HashSet<>(commands.live);
        commands.failure = stage;
        try {
            task.run();
            throw new AssertionError("missed failure");
        } catch (IllegalStateException expected) {
            if (!stage.equals(expected.getMessage())) throw expected;
        }
        commands.failure = null;
        if (!before.equals(commands.live)) throw new AssertionError(stage + " changed live buffers");
    }
    public static void main(String[] args) {
        RenderDevice device = new RenderDevice();
        CommandList cmd = device.commands;
        fail(cmd, "batch", () -> new ChunkRegion<>(device, 8, 0, 0, 0));
        GlVertexArrayTessellation vao = new GlVertexArrayTessellation(new GlVertexArray(), null, null);
        fail(cmd, "attributes", () -> vao.init(cmd));
        if (cmd.bound || cmd.deleted != 1) throw new AssertionError("failed tessellation retained VAO");
        fail(cmd, "allocate", () -> new GlBufferArena(device, 64, 64));
        GlBufferArena arena = new GlBufferArena(device, 64, 64);
        GlBuffer original = arena.getBuffer();
        fail(cmd, "allocate", () -> arena.prepareBuffer(cmd, 80));
        fail(cmd, "copy", () -> arena.prepareBuffer(cmd, 80));
        if (arena.getBuffer() != original) throw new AssertionError("lost original");
        arena.prepareBuffer(cmd, 80);
        if (cmd.live.size() != 1 || cmd.live.contains(original)) throw new AssertionError("resize");
        GlBuffer source = new GlBuffer();
        GlBufferSegment first = arena.uploadBuffer(cmd, source, 0, 8);
        GlBufferSegment second = arena.uploadBuffer(cmd, source, 0, 8);
        first.delete();
        fail(cmd, "copy", () -> arena.uploadBuffer(cmd, source, 0, 8));
        GlBufferSegment retry = arena.uploadBuffer(cmd, source, 0, 8);
        if (retry.getStart() != 0) throw new AssertionError("lost reusable segment");
        retry.delete();
        second.delete();
        fail(cmd, "copy", () -> arena.uploadBuffer(cmd, source, 0, 8));
        if (!arena.isEmpty()) throw new AssertionError("failed upload pins arena");
        arena.delete();
        if (!cmd.live.isEmpty()) throw new AssertionError("shutdown");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    vao = Path(tmp) / 'GlVertexArrayTessellation.java'
    vao.write_text('import org.lwjgl.opengl.*;\n' + pack.strip_pkg_imports(pack.sodium / 'gl/tessellation' / vao.name))
    region = Path(tmp) / 'ChunkRegion.java'
    region.write_text('import it.unimi.dsi.fastutil.objects.*;\n' +
                      pack.strip_pkg_imports(pack.sodium / 'render/chunk/region' / region.name))
    paths = [str(vao), str(region)]
    for name in ('GlBufferArena.java', 'GlBufferSegment.java'):
        path = Path(tmp) / name
        path.write_text('import java.util.*; import it.unimi.dsi.fastutil.objects.*;\n' +
                        pack.strip_pkg_imports(pack.sodium / 'gl/arena' / name))
        paths.append(str(path))
    harness = Path(tmp) / 'ArenaCheck.java'
    harness.write_text(fixture)
    (Path(tmp) / 'org/lwjgl/opengl').mkdir(parents=True, exist_ok=True)
    (Path(tmp) / 'org/lwjgl/opengl/GL15.java').write_text('package org.lwjgl.opengl; public class GL15 { public static final int GL_ELEMENT_ARRAY_BUFFER = 0; public static void glBindBuffer(int t, int b) {} }')
    subprocess.run([pack.javac, '-cp', str(pack.fastutil), *paths, str(harness), str(Path(tmp) / 'org/lwjgl/opengl/GL15.java')], check=True)
    subprocess.run([pack.java, '-cp', tmp + os.pathsep + str(pack.fastutil), 'ArenaCheck'], check=True)
