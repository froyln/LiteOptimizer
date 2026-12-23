#!/usr/bin/env python3
"""Run real shader lifecycle code against a counting GL stub on Java 8."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

pack = import_module('check-sodium-pipeline-pack')
fixture = """
import java.util.*;
class RenderDevice {}
class ResourceLocation { ResourceLocation(String a, String b) {} }
class Logger { void warn(String s) {} }
class LogManager { static Logger getLogger(Class<?> c) { return new Logger(); } }
class GL11 { static final int GL_TRUE = 1; }
class GL20 {
    static int next, failAt;
    static String failure;
    static final int GL_LINK_STATUS = 1, GL_COMPILE_STATUS = 2;
    static final Set<Integer> live = new HashSet<>();
    static int allocate() { live.add(++next); return next; }
    static void release(int id) { if (!live.remove(id)) throw new AssertionError("double delete"); }
    static void probe(String step) {
        if (step.equals(failure) && next >= failAt) throw new IllegalStateException(step);
    }
    static int glCreateShader(int type) { return allocate(); }
    static int glCreateProgram() { return allocate(); }
    static void glDeleteShader(int id) { release(id); }
    static void glDeleteProgram(int id) { release(id); }
    static void glCompileShader(int id) {
        if ("driver".equals(failure) && next >= failAt) throw new LinkageError("driver");
        probe("compile");
    }
    static String glGetShaderInfoLog(int id, int length) { return ""; }
    static int glGetShaderi(int id, int key) { return 1; }
    static void glUseProgram(int id) {}
    static void glLinkProgram(int id) { probe("link"); }
    static int glGetUniformLocation(int id, String name) { return 0; }
    static int glGetProgrami(int id, int key) { return 1; }
    static String glGetProgramInfoLog(int id, int length) { return ""; }
    static void glAttachShader(int id, int shader) { probe("attach"); }
    static void glBindAttribLocation(int id, int index, String name) { probe("bind"); }
}
enum ShaderType { VERTEX, FRAGMENT; int id; }
class ShaderConstants { String[] getDefineStrings() { return new String[0]; } }
class ShaderWorkarounds { static void safeShaderSource(int id, String src) {} }
class ShaderLoader {
    static GlShader loadShader(RenderDevice d, ShaderType t, ResourceLocation n, ShaderConstants c) {
        return new GlShader(d, t, n, "", c);
    }
}
class ShaderBindingPoint { int getGenericAttributeIndex() { return 0; } }
class ChunkShaderBindingPoints {
    static ShaderBindingPoint POSITION = new ShaderBindingPoint(), COLOR = POSITION,
        TEX_COORD = POSITION, LIGHT_COORD = POSITION, MODEL_OFFSET = POSITION;
}
class ChunkGraphicsState {}
interface ChunkRenderBackend<T> {
    void createShaders(RenderDevice device);
    void begin();
    void end();
    void delete();
    ChunkVertexType getVertexType();
}
class GlVertexFormat<T> {}
class ChunkMeshAttribute {}
class ChunkVertexType {
    GlVertexFormat<ChunkMeshAttribute> getCustomVertexFormat() { return null; }
    float getModelScale() { return 1; }
    float getTextureScale() { return 1; }
}
enum ChunkFogMode {
    OFF, ON;
    ShaderConstants getDefines() { return new ShaderConstants(); }
    Object getFactory() { return null; }
}
class FogHelper { static ChunkFogMode getFogMode() { return ChunkFogMode.OFF; } }
class ChunkProgram extends GlProgram {
    ChunkProgram(RenderDevice device, ResourceLocation name, int id, Object factory) {
        super(device, name, id);
        GL20.probe("factory");
    }
    void setup(float model, float texture) {}
}
class Lifetime extends ChunkRenderShaderBackend<ChunkGraphicsState> {
    Lifetime() { super(new ChunkVertexType()); }
    static void fail(String stage, int offset) {
        Lifetime backend = new Lifetime();
        GL20.failure = stage;
        GL20.failAt = GL20.next + offset;
        try {
            backend.createShaders(null);
            throw new AssertionError("failure not triggered");
        } catch (IllegalStateException | LinkageError expected) {
            if (!stage.equals(expected.getMessage())) throw expected;
        }
        if (!GL20.live.isEmpty()) throw new AssertionError(stage + " leaked " + GL20.live);
        backend.delete();
    }
    public static void main(String[] args) {
        for (String stage : Arrays.asList("compile", "attach", "bind", "link", "factory")) fail(stage, 1);
        fail("link", 6);
        fail("driver", 2);
        GL20.failure = null;
        Lifetime backend = new Lifetime();
        backend.createShaders(null);
        Set<Integer> original = new HashSet<>(GL20.live);
        GL20.failure = "factory";
        GL20.failAt = GL20.next + 6;
        try {
            backend.createShaders(null);
            throw new AssertionError("expected reload failure");
        } catch (IllegalStateException expected) {
            if (!GL20.live.equals(original)) throw new AssertionError("reload lost old programs or leaked new ones");
        }
        GL20.failure = null;
        backend.createShaders(null);
        if (!Collections.disjoint(original, GL20.live)) throw new AssertionError("old programs retained");
        if (GL20.live.size() != 2) throw new AssertionError("wrong program count");
        backend.delete();
        if (!GL20.live.isEmpty()) throw new AssertionError("shutdown leak");
    }
}
"""

with tempfile.TemporaryDirectory() as tmp:
    paths = []
    for rel in ['gl/GlObject.java', 'gl/shader/GlProgram.java', 'gl/shader/GlShader.java',
                'render/chunk/shader/ChunkRenderShaderBackend.java']:
        path = Path(tmp) / Path(rel).name
        path.write_text('import java.io.*; import java.util.*;\n' + pack.strip_pkg_imports(pack.sodium / rel))
        paths.append(str(path))
    harness = Path(tmp) / 'Lifetime.java'
    harness.write_text(fixture)
    subprocess.run([pack.javac, *paths, str(harness)], check=True)
    subprocess.run([pack.java, '-cp', tmp, 'Lifetime'], check=True)
