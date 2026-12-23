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
class CommandList implements AutoCloseable {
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
    paths = []
    for name in ('GlBufferArena.java', 'GlBufferSegment.java'):
        path = Path(tmp) / name
        path.write_text('import java.util.*; import it.unimi.dsi.fastutil.objects.*;\n' +
                        pack.strip_pkg_imports(pack.sodium / 'gl/arena' / name))
        paths.append(str(path))
    harness = Path(tmp) / 'ArenaCheck.java'
    harness.write_text(fixture)
    subprocess.run([pack.javac, '-cp', str(pack.fastutil), *paths, str(harness)], check=True)
    subprocess.run([pack.java, '-cp', tmp + os.pathsep + str(pack.fastutil), 'ArenaCheck'], check=True)
