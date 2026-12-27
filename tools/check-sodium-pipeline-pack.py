#!/usr/bin/env python3
"""Verify Pack 2 (Sodium Pipeline Pack) on Java 8 without launching Minecraft or OpenGL."""
from importlib import import_module
import os
from pathlib import Path
import re
import subprocess
import tempfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
fastutil = dependencies.binary_jar('it.unimi.dsi/fastutil/7.1.0')
guava = dependencies.binary_jar('com.google.guava/guava/21.0')
root = Path(__file__).resolve().parent.parent
src = root / 'src/main/java'
sodium = src / 'me/jellysquid/mods/sodium/client'


def strip_pkg_imports(path):
    return '\n'.join(
        line for line in path.read_text(encoding='utf-8').splitlines()
        if not line.startswith(('import ', 'package '))
    )


def check_renderer_allocations():
    block_renderer = (sodium / 'render/pipeline/BlockRenderer.java').read_text(encoding='utf-8')
    fluid_renderer = (sodium / 'render/pipeline/FluidRenderer.java').read_text(encoding='utf-8')

    if 'EnumFacing.values()' in block_renderer:
        raise AssertionError('BlockRenderer.java still calls EnumFacing.values()')
    if 'pos.offset(' in block_renderer:
        raise AssertionError('BlockRenderer.java still calls pos.offset(')
    if 'DirectionUtil.ALL_DIRECTIONS' not in block_renderer:
        raise AssertionError('BlockRenderer.java does not use DirectionUtil.ALL_DIRECTIONS')
    if 'scratchPos.setPos(' not in block_renderer:
        raise AssertionError('BlockRenderer.java does not use scratchPos.setPos(')

    render_start = fluid_renderer.index('public boolean render(')
    render_body = fluid_renderer[render_start:]
    if 'new boolean[]' in render_body:
        raise AssertionError('FluidRenderer.render still allocates new boolean[]')
    for forbidden in ('blockPosIn.south()', 'blockPosIn.east()', 'blockPosIn.up()', 'blockPosIn.down()', 'blockPosIn.add(', 'blockpos.up()'):
        if forbidden in render_body:
            raise AssertionError('FluidRenderer.java still contains allocation: ' + forbidden)
    if 'private float getFluidHeight(IBlockAccess blockAccess, int x, int y, int z, Material blockMaterial)' not in fluid_renderer:
        raise AssertionError('FluidRenderer.getFluidHeight was not converted to int coordinates')
    if 'if (!aboolean[i1]) {' not in fluid_renderer:
        raise AssertionError('FluidRenderer.render does not skip hidden sides before getBlockState')
    print('PASS renderer allocations: BlockRenderer and FluidRenderer verified')


def check_fixed_function_vao():
    stubs = {
        'org/lwjgl/opengl/GL11.java': '''
package org.lwjgl.opengl;
public class GL11 {
    public static final int GL_VERTEX_ARRAY = 0x8074;
    public static final int GL_COLOR_ARRAY = 0x8076;
    public static final int GL_TEXTURE_COORD_ARRAY = 0x8078;
    public static final int GL_NORMAL_ARRAY = 0x8075;
    public static final int GL_FLOAT = 0x1406;
    public static final int GL_UNSIGNED_BYTE = 0x1401;
    public static final int GL_SHORT = 0x1402;
    public static final int GL_QUADS = 7;
    public static final int GL_MODELVIEW_MATRIX = 0x0BA6;
    public static int currentProgram;
    public static int normalPointerCalls;
    public static int glGetInteger(int pname) { return currentProgram; }
    public static void glNormalPointer(int type, int stride, long offset) { normalPointerCalls++; }
}
''',
        'org/lwjgl/opengl/GL20.java': '''
package org.lwjgl.opengl;
public class GL20 {
    public static final int GL_CURRENT_PROGRAM = 0x8B8D;
    public static int glGetAttribLocation(int program, String name) { return -1; }
    public static void glEnableVertexAttribArray(int index) {}
    public static void glDisableVertexAttribArray(int index) {}
    public static void glVertexAttribPointer(int index, int size, int type, boolean norm, int stride, long offset) {}
    public static void glVertexAttrib4f(int index, float x, float y, float z, float w) {}
}
''',
        'net/minecraft/client/renderer/GLAllocation.java': '''
package net.minecraft.client.renderer;
import java.nio.*;
public class GLAllocation {
    public static FloatBuffer createDirectFloatBuffer(int capacity) {
        return ByteBuffer.allocateDirect(capacity * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }
}
''',
        'net/minecraft/client/renderer/GlStateManager.java': '''
package net.minecraft.client.renderer;
import java.nio.FloatBuffer;
import java.util.*;
public class GlStateManager {
    public static final List<String> ops = new ArrayList<>();
    public static int enableClientCalls, disableClientCalls, pointerCalls, drawCalls, resetColorCalls, matrixDepth;
    public static boolean throwOnLightmapTexCoord, throwOnDraw;
    public static void reset() {
        ops.clear();
        enableClientCalls = disableClientCalls = pointerCalls = drawCalls = resetColorCalls = matrixDepth = 0;
        throwOnLightmapTexCoord = throwOnDraw = false;
    }
    public static void pushMatrix() { matrixDepth++; }
    public static void popMatrix() { matrixDepth--; }
    public static void loadIdentity() {}
    public static void translate(double x, double y, double z) {}
    public static void scale(float x, float y, float z) {}
    public static void multMatrix(FloatBuffer buf) {}
    public static void getFloat(int pname, FloatBuffer buf) {}
    public static void glEnableClientState(int cap) { enableClientCalls++; ops.add("enable:" + cap); }
    public static void glDisableClientState(int cap) { disableClientCalls++; ops.add("disable:" + cap); }
    public static void glVertexPointer(int size, int type, int stride, int offset) { pointerCalls++; ops.add("v:" + stride + ":" + offset); }
    public static void glColorPointer(int size, int type, int stride, int offset) { pointerCalls++; ops.add("c:" + stride + ":" + offset); }
    public static void glTexCoordPointer(int size, int type, int stride, int offset) {
        if (throwOnLightmapTexCoord && OpenGlHelper.activeClientTex == OpenGlHelper.lightmapTexUnit) {
            throw new RuntimeException("texcoord boom");
        }
        pointerCalls++; ops.add("t:" + type + ":" + stride + ":" + offset);
    }
    public static void glDrawArrays(int mode, int first, int count) {
        if (throwOnDraw) {
            throw new RuntimeException("draw boom");
        }
        drawCalls++; ops.add("draw:" + first + ":" + count);
    }
    public static void resetColor() { resetColorCalls++; ops.add("resetColor"); }
}
''',
        'net/minecraft/client/renderer/OpenGlHelper.java': '''
package net.minecraft.client.renderer;
public class OpenGlHelper {
    public static final int defaultTexUnit = 0x84C0;
    public static final int lightmapTexUnit = 0x84C1;
    public static final int GL_ARRAY_BUFFER = 0x8892;
    public static int activeClientTex = defaultTexUnit;
    public static int setClientTexCalls;
    public static void reset() { activeClientTex = defaultTexUnit; setClientTexCalls = 0; }
    public static void setClientActiveTexture(int unit) { activeClientTex = unit; setClientTexCalls++; }
    public static void glBindBuffer(int target, int buffer) {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/array/GlVertexArray.java': '''
package me.jellysquid.mods.sodium.client.gl.array;
public class GlVertexArray {
    public final int id;
    public GlVertexArray(int id) { this.id = id; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/buffer/GlBufferTarget.java': '''
package me.jellysquid.mods.sodium.client.gl.buffer;
public enum GlBufferTarget { ARRAY_BUFFER }
''',
        'me/jellysquid/mods/sodium/client/gl/buffer/GlBufferUsage.java': '''
package me.jellysquid.mods.sodium.client.gl.buffer;
public enum GlBufferUsage { GL_STATIC_DRAW }
''',
        'me/jellysquid/mods/sodium/client/gl/buffer/GlMutableBuffer.java': '''
package me.jellysquid.mods.sodium.client.gl.buffer;
public class GlMutableBuffer {
    public final int id;
    public GlMutableBuffer(int id) { this.id = id; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/attribute/GlVertexFormat.java': '''
package me.jellysquid.mods.sodium.client.gl.attribute;
public class GlVertexFormat<T> {
    private final int stride;
    public GlVertexFormat(int stride) { this.stride = stride; }
    public int getStride() { return this.stride; }
    public GlVertexAttributeBinding getAttribute(T attr) { return null; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/attribute/GlVertexAttributeBinding.java': '''
package me.jellysquid.mods.sodium.client.gl.attribute;
public class GlVertexAttributeBinding {
    public GlVertexAttributeBinding(Object a, Object b) {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/buffer/VertexData.java': '''
package me.jellysquid.mods.sodium.client.gl.buffer;
import java.nio.ByteBuffer;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
public class VertexData {
    public final ByteBuffer buffer;
    public final GlVertexFormat<?> format;
    public VertexData(ByteBuffer buffer, GlVertexFormat<?> format) { this.buffer = buffer; this.format = format; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/tessellation/GlPrimitiveType.java': '''
package me.jellysquid.mods.sodium.client.gl.tessellation;
public enum GlPrimitiveType { QUADS }
''',
        'me/jellysquid/mods/sodium/client/gl/tessellation/GlTessellation.java': '''
package me.jellysquid.mods.sodium.client.gl.tessellation;
public interface GlTessellation {}
''',
        'me/jellysquid/mods/sodium/client/gl/tessellation/TessellationBinding.java': '''
package me.jellysquid.mods.sodium.client.gl.tessellation;
public class TessellationBinding {
    public TessellationBinding(Object buf, Object[] attrs, boolean instanced) {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/tessellation/GlVertexArrayTessellation.java': '''
package me.jellysquid.mods.sodium.client.gl.tessellation;
public class GlVertexArrayTessellation {
    public static boolean supported = true;
    public static boolean isSupported() { return supported; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/util/BufferSlice.java': '''
package me.jellysquid.mods.sodium.client.gl.util;
public class BufferSlice {
    public final int start, len;
    public BufferSlice(int start, int len) { this.start = start; this.len = len; }
    public static long pack(int start, int len) { return ((long) start << 32) | (len & 0xFFFFFFFFL); }
    public static int unpackStart(long packed) { return (int) (packed >>> 32); }
    public static int unpackLength(long packed) { return (int) packed; }
}
''',
        'me/jellysquid/mods/sodium/client/gl/util/GlMultiDrawBatch.java': '''
package me.jellysquid.mods.sodium.client.gl.util;
import java.nio.IntBuffer;
public class GlMultiDrawBatch {
    public GlMultiDrawBatch(int cap) {}
    public void begin() {}
    public void end() {}
    public boolean isBuilding() { return false; }
    public boolean isEmpty() { return true; }
    public void addChunkRender(int first, int count) {}
    public IntBuffer getIndicesBuffer() { return null; }
    public IntBuffer getLengthBuffer() { return null; }
    public void delete() {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/device/DrawCommandList.java': '''
package me.jellysquid.mods.sodium.client.gl.device;
import java.nio.IntBuffer;
public interface DrawCommandList extends AutoCloseable {
    void multiDrawArrays(IntBuffer first, IntBuffer count);
    @Override default void close() {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/device/CommandList.java': '''
package me.jellysquid.mods.sodium.client.gl.device;
import me.jellysquid.mods.sodium.client.gl.array.GlVertexArray;
import me.jellysquid.mods.sodium.client.gl.buffer.*;
import me.jellysquid.mods.sodium.client.gl.tessellation.*;
public interface CommandList extends AutoCloseable {
    GlVertexArray createVertexArray();
    GlMutableBuffer createMutableBuffer(GlBufferUsage usage);
    GlTessellation createTessellation(GlPrimitiveType type, TessellationBinding[] bindings);
    void bindVertexArray(GlVertexArray array);
    void unbindVertexArray();
    void bindBuffer(GlBufferTarget target, GlMutableBuffer buffer);
    void unbindBuffer(GlBufferTarget target);
    void uploadData(GlMutableBuffer buffer, VertexData data);
    void deleteBuffer(GlMutableBuffer buffer);
    void deleteVertexArray(GlVertexArray array);
    void deleteTessellation(GlTessellation tess);
    DrawCommandList beginTessellating(GlTessellation tess);
    @Override default void close() {}
}
''',
        'me/jellysquid/mods/sodium/client/gl/device/RenderDevice.java': '''
package me.jellysquid.mods.sodium.client.gl.device;
public class RenderDevice {
    public static RenderDevice INSTANCE;
    public final CommandList commands;
    public RenderDevice(CommandList commands) { this.commands = commands; }
    public CommandList createCommandList() { return this.commands; }
}
''',
        'me/jellysquid/mods/sodium/client/model/quad/properties/ModelQuadFacing.java': '''
package me.jellysquid.mods.sodium.client.model.quad.properties;
public enum ModelQuadFacing { UP, DOWN, NORTH, SOUTH, WEST, EAST, UNASSIGNED; public static final int COUNT = values().length; }
''',
        'me/jellysquid/mods/sodium/client/model/vertex/type/ChunkVertexType.java': '''
package me.jellysquid.mods.sodium.client.model.vertex.type;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
public interface ChunkVertexType {
    GlVertexFormat<?> getCustomVertexFormat();
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/format/ChunkMeshAttribute.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.format;
public enum ChunkMeshAttribute { POSITION, COLOR, TEXTURE, LIGHT }
''',
        'me/jellysquid/mods/sodium/client/render/chunk/format/sfp/SFPModelVertexType.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.format.sfp;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkMeshAttribute;
public class SFPModelVertexType implements ChunkVertexType {
    public static final int BLOCK_ID_OFFSET = 28;
    public static final int NORMAL_OFFSET = 32;
    public static final int MID_TEXTURE_OFFSET = 44;
    public static final int TANGENT_OFFSET = 52;
    private final boolean hasBlockId;
    private final GlVertexFormat<ChunkMeshAttribute> fmt;
    public SFPModelVertexType(boolean hasBlockId) {
        this.hasBlockId = hasBlockId;
        this.fmt = new GlVertexFormat<>(hasBlockId ? 68 : 28);
    }
    public boolean hasBlockId() { return this.hasBlockId; }
    @Override public GlVertexFormat<ChunkMeshAttribute> getCustomVertexFormat() { return this.fmt; }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/shader/ChunkShaderBindingPoints.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.shader;
public enum ChunkShaderBindingPoints {
    POSITION, COLOR, TEX_COORD, LIGHT_COORD, MODEL_OFFSET;
    public int getGenericAttributeIndex() { return ordinal(); }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/shader/ChunkRenderShaderBackend.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.shader;
import me.jellysquid.mods.sodium.client.gl.device.*;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildResult;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkCameraContext;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderListIterator;
import java.util.Iterator;
public abstract class ChunkRenderShaderBackend<T extends ChunkGraphicsState> {
    protected final ChunkVertexType vertexType;
    public ChunkRenderShaderBackend(ChunkVertexType vertexType) { this.vertexType = vertexType; }
    public void createShaders(RenderDevice device) {}
    public void begin() {}
    public void end() {}
    public void delete() {}
    public abstract void upload(CommandList commandList, Iterator<ChunkBuildResult<T>> queue);
    public abstract void render(CommandList commandList, ChunkRenderListIterator<T> it, ChunkCameraContext camera);
    public abstract Class<T> getGraphicsStateType();
    public abstract String getRendererName();
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/ChunkCameraContext.java': '''
package me.jellysquid.mods.sodium.client.render.chunk;
public class ChunkCameraContext {
    public final double x, y, z;
    public ChunkCameraContext(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    public float getChunkModelOffset(int pos, double cam) { return (float) (pos - cam); }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/ChunkGraphicsState.java': '''
package me.jellysquid.mods.sodium.client.render.chunk;
import java.nio.ByteBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
public abstract class ChunkGraphicsState {
    private final int x, y, z;
    private ByteBuffer translucency;
    protected ChunkGraphicsState(ChunkRenderContainer<?> container) {
        this.x = container.x; this.y = container.y; this.z = container.z;
    }
    public int getX() { return this.x; }
    public int getY() { return this.y; }
    public int getZ() { return this.z; }
    public void setTranslucencyData(ByteBuffer buf) { this.translucency = buf; }
    public ByteBuffer getTranslucencyData() { return this.translucency; }
    public abstract void delete(CommandList cmd);
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/passes/BlockRenderPass.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.passes;
public enum BlockRenderPass {
    SOLID(false), TRANSLUCENT(true);
    private final boolean translucent;
    BlockRenderPass(boolean t) { this.translucent = t; }
    public boolean isTranslucent() { return this.translucent; }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/data/ChunkMeshData.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.data;
import java.util.*;
import me.jellysquid.mods.sodium.client.gl.buffer.VertexData;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
public class ChunkMeshData {
    private VertexData data;
    private final Map<ModelQuadFacing, BufferSlice> slices = new EnumMap<>(ModelQuadFacing.class);
    public void setVertexData(VertexData data) { this.data = data; }
    public boolean hasVertexData() { return this.data != null; }
    public VertexData takeVertexData() { VertexData d = this.data; this.data = null; return d; }
    public void setModelSlice(ModelQuadFacing f, BufferSlice s) { this.slices.put(f, s); }
    public Collection<Map.Entry<ModelQuadFacing, BufferSlice>> getSlices() { return this.slices.entrySet(); }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/data/ChunkRenderData.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.data;
import java.util.*;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
public class ChunkRenderData {
    private final Map<BlockRenderPass, ChunkMeshData> meshes = new EnumMap<>(BlockRenderPass.class);
    public void put(BlockRenderPass p, ChunkMeshData m) { this.meshes.put(p, m); }
    public ChunkMeshData getMesh(BlockRenderPass p) { return this.meshes.get(p); }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/ChunkRenderContainer.java': '''
package me.jellysquid.mods.sodium.client.render.chunk;
import java.util.*;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
public class ChunkRenderContainer<T extends ChunkGraphicsState> {
    public final int x, y, z;
    private final Map<BlockRenderPass, T> states = new EnumMap<>(BlockRenderPass.class);
    public ChunkRenderData data;
    public ChunkRenderContainer(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public T getGraphicsState(BlockRenderPass p) { return this.states.get(p); }
    public void setGraphicsState(BlockRenderPass p, T s) { this.states.put(p, s); }
    public void setData(ChunkRenderData d) { this.data = d; }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildResult.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.compile;
import me.jellysquid.mods.sodium.client.render.chunk.*;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkRenderData;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
public class ChunkBuildResult<T extends ChunkGraphicsState> {
    public final ChunkRenderContainer<T> render;
    public final ChunkRenderData data;
    public final BlockRenderPass[] passesToUpload;
    public ChunkBuildResult(ChunkRenderContainer<T> render, ChunkRenderData data, BlockRenderPass[] passes) {
        this.render = render; this.data = data; this.passesToUpload = passes;
    }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/lists/ChunkRenderListIterator.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.lists;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
public class ChunkRenderListIterator<T extends ChunkGraphicsState> {
    private final T[] states;
    private final int[] faces;
    private int idx;
    public ChunkRenderListIterator(T[] states, int[] faces) { this.states = states; this.faces = faces; }
    public boolean hasNext() { return this.idx < this.states.length; }
    public T getGraphicsState() { return this.states[this.idx]; }
    public int getVisibleFaces() { return this.faces[this.idx]; }
    public void advance() { this.idx++; }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/backends/oneshot/FixedFunctionVaoCheck.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.backends.oneshot;
import java.nio.ByteBuffer;
import java.util.*;
import me.jellysquid.mods.sodium.client.gl.array.GlVertexArray;
import me.jellysquid.mods.sodium.client.gl.buffer.*;
import me.jellysquid.mods.sodium.client.gl.device.*;
import me.jellysquid.mods.sodium.client.gl.tessellation.*;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.chunk.*;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildResult;
import me.jellysquid.mods.sodium.client.render.chunk.data.*;
import me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderListIterator;
import me.jellysquid.mods.sodium.client.render.chunk.passes.BlockRenderPass;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;

public class FixedFunctionVaoCheck {
    static class RecordingCommands implements CommandList {
        boolean failUpload, failBind;
        int nextVao = 1, nextBuf = 1;
        int createdVaos, deletedVaos, deletedBufs, bindVaoCalls, unbindVaoCalls, bindBufCalls, unbindBufCalls, uploads;
        final List<String> events = new ArrayList<>();
        void resetCounts() {
            bindVaoCalls = unbindVaoCalls = bindBufCalls = unbindBufCalls = uploads = 0;
            events.clear();
        }
        @Override public GlVertexArray createVertexArray() { createdVaos++; events.add("createVao:" + nextVao); return new GlVertexArray(nextVao++); }
        @Override public GlMutableBuffer createMutableBuffer(GlBufferUsage usage) { return new GlMutableBuffer(nextBuf++); }
        @Override public GlTessellation createTessellation(GlPrimitiveType t, TessellationBinding[] b) { throw new AssertionError(); }
        @Override public void bindVertexArray(GlVertexArray a) { bindVaoCalls++; events.add("bindVao:" + a.id); }
        @Override public void unbindVertexArray() { unbindVaoCalls++; events.add("unbindVao"); }
        @Override public void bindBuffer(GlBufferTarget t, GlMutableBuffer b) { if (failBind) throw new IllegalStateException("bind"); bindBufCalls++; events.add("bindBuf:" + b.id); }
        @Override public void unbindBuffer(GlBufferTarget t) { unbindBufCalls++; events.add("unbindBuf"); }
        @Override public void uploadData(GlMutableBuffer b, VertexData d) { if (failUpload) throw new IllegalStateException("upload"); uploads++; events.add("upload:" + b.id); }
        @Override public void deleteBuffer(GlMutableBuffer b) { deletedBufs++; events.add("delBuf:" + b.id); }
        @Override public void deleteVertexArray(GlVertexArray a) { deletedVaos++; events.add("delVao:" + a.id); }
        @Override public void deleteTessellation(GlTessellation t) { throw new AssertionError(); }
        @Override public DrawCommandList beginTessellating(GlTessellation t) { throw new AssertionError(); }
    }

    static ChunkBuildResult<ChunkOneshotGraphicsState> build(ChunkRenderContainer<ChunkOneshotGraphicsState> c, SFPModelVertexType fmt, int quads) {
        int stride = fmt.getCustomVertexFormat().getStride();
        ChunkMeshData mesh = new ChunkMeshData();
        mesh.setVertexData(new VertexData(ByteBuffer.allocateDirect(quads * 4 * stride), fmt.getCustomVertexFormat()));
        mesh.setModelSlice(ModelQuadFacing.UP, new BufferSlice(0, quads * 4 * stride));
        ChunkRenderData data = new ChunkRenderData();
        data.put(BlockRenderPass.SOLID, mesh);
        return new ChunkBuildResult<>(c, data, new BlockRenderPass[] { BlockRenderPass.SOLID });
    }

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 1. VAO enabled (plain fixed-function SFP 28B)
        RecordingCommands cmds = new RecordingCommands();
        RenderDevice.INSTANCE = new RenderDevice(cmds);
        SFPModelVertexType sfp = new SFPModelVertexType(false);
        ChunkRenderBackendFixedFunction backend = new ChunkRenderBackendFixedFunction(sfp, true);
        check(backend.isUsingVao(), "expected VAO enabled for plain SFP");

        GlStateManager.reset();
        OpenGlHelper.reset();
        backend.begin();
        check(GlStateManager.enableClientCalls == 0, "VAO begin() must not enable client states on VAO 0");

        ChunkRenderContainer<ChunkOneshotGraphicsState> c = new ChunkRenderContainer<>(0, 0, 0);
        backend.upload(cmds, Collections.singletonList(build(c, sfp, 2)).iterator());
        ChunkOneshotGraphicsState state = c.getGraphicsState(BlockRenderPass.SOLID);
        GlVertexArray firstVao = state.getFixedFunctionVao();
        check(firstVao != null && cmds.createdVaos == 1 && cmds.bindVaoCalls == 1 && cmds.unbindVaoCalls == 1,
                "first upload must create, bind, and unbind 1 VAO");
        check(cmds.unbindBufCalls == 1, "first upload must unbind ARRAY_BUFFER after VAO creation");
        check(GlStateManager.enableClientCalls == 4 && GlStateManager.pointerCalls == 4,
                "VAO init must enable 4 client states and set 4 pointers");
        check(OpenGlHelper.activeClientTex == OpenGlHelper.defaultTexUnit,
                "VAO init must restore client active texture to defaultTexUnit");

        // Re-upload must reuse the same VAO without gen/delete churn
        GlStateManager.reset();
        cmds.resetCounts();
        backend.upload(cmds, Collections.singletonList(build(c, sfp, 4)).iterator());
        check(cmds.createdVaos == 1 && cmds.deletedVaos == 0 && state.getFixedFunctionVao() == firstVao,
                "re-upload must reuse existing VAO");
        check(GlStateManager.pointerCalls == 0 && cmds.uploads == 1, "re-upload should only upload VBO data");

        // Render with VAO binds only VAO and draws
        GlStateManager.reset();
        OpenGlHelper.reset();
        cmds.resetCounts();
        backend.render(cmds, new ChunkRenderListIterator<>(
                new ChunkOneshotGraphicsState[] { state }, new int[] { 1 << ModelQuadFacing.UP.ordinal() }),
                new ChunkCameraContext(0, 0, 0));
        check(cmds.bindVaoCalls == 1 && cmds.unbindVaoCalls == 1, "render must bind and unbind VAO");
        check(cmds.bindBufCalls == 0 && GlStateManager.pointerCalls == 0 && OpenGlHelper.setClientTexCalls == 0,
                "VAO render must skip bindBuffer/pointer/clientTex calls");
        check(GlStateManager.drawCalls == 1 && GlStateManager.ops.contains("draw:0:16"), "expected single draw of 16 verts");

        // Empty render must not unbind VAO
        cmds.resetCounts();
        backend.render(cmds, new ChunkRenderListIterator<>(new ChunkOneshotGraphicsState[0], new int[0]),
                new ChunkCameraContext(0, 0, 0));
        check(cmds.bindVaoCalls == 0 && cmds.unbindVaoCalls == 0, "empty render must not bind/unbind VAO");

        GlStateManager.reset();
        backend.end();
        check(GlStateManager.resetColorCalls == 1 && GlStateManager.disableClientCalls == 0,
                "VAO end() must resetColor without disabling VAO-0 client states");

        state.delete(cmds);
        check(cmds.deletedVaos == 1 && cmds.deletedBufs == 1 && state.getFixedFunctionVao() == null,
                "delete() must delete both VAO and VBO");

        // 2. Fallback when useVao = false
        cmds = new RecordingCommands();
        RenderDevice.INSTANCE = new RenderDevice(cmds);
        ChunkRenderBackendFixedFunction legacy = new ChunkRenderBackendFixedFunction(sfp, false);
        check(!legacy.isUsingVao(), "expected legacy mode when useVao=false");
        ChunkRenderContainer<ChunkOneshotGraphicsState> c2 = new ChunkRenderContainer<>(16, 0, 0);
        GlStateManager.reset();
        OpenGlHelper.reset();
        legacy.begin();
        check(GlStateManager.enableClientCalls == 4, "legacy begin() must enable 4 client states");
        legacy.upload(cmds, Collections.singletonList(build(c2, sfp, 1)).iterator());
        check(cmds.createdVaos == 0 && c2.getGraphicsState(BlockRenderPass.SOLID).getFixedFunctionVao() == null,
                "legacy upload must create 0 VAOs");
        GlStateManager.reset();
        cmds.resetCounts();
        legacy.render(cmds, new ChunkRenderListIterator<>(
                new ChunkOneshotGraphicsState[] { c2.getGraphicsState(BlockRenderPass.SOLID) },
                new int[] { 1 << ModelQuadFacing.UP.ordinal() }), new ChunkCameraContext(0, 0, 0));
        check(cmds.bindVaoCalls == 0 && cmds.bindBufCalls == 1 && cmds.unbindBufCalls == 1 && GlStateManager.pointerCalls == 4,
                "legacy render must bind VBO and set 4 pointers");
        GlStateManager.reset();
        legacy.end();
        check(GlStateManager.disableClientCalls == 4, "legacy end() must disable 4 client states");

        // 3. Shader bridge (hasBlockId=true) forces non-VAO even when useVao=true
        cmds = new RecordingCommands();
        RenderDevice.INSTANCE = new RenderDevice(cmds);
        SFPModelVertexType shaderSfp = new SFPModelVertexType(true);
        ChunkRenderBackendFixedFunction shaderBackend = new ChunkRenderBackendFixedFunction(shaderSfp, true);
        check(!shaderBackend.isUsingVao(), "hasBlockId=true must disable fixed-function VAOs");
        ChunkRenderContainer<ChunkOneshotGraphicsState> c3 = new ChunkRenderContainer<>(32, 0, 0);
        shaderBackend.upload(cmds, Collections.singletonList(build(c3, shaderSfp, 1)).iterator());
        check(cmds.createdVaos == 0, "shader-bridge upload must create 0 VAOs");

        // 4. Exception cleanup in createFixedFunctionVao and VAO render()
        cmds = new RecordingCommands();
        RenderDevice.INSTANCE = new RenderDevice(cmds);
        ChunkRenderBackendFixedFunction errBackend = new ChunkRenderBackendFixedFunction(sfp, true);
        ChunkRenderContainer<ChunkOneshotGraphicsState> c4 = new ChunkRenderContainer<>(48, 0, 0);
        GlStateManager.reset();
        OpenGlHelper.reset();
        GlStateManager.throwOnLightmapTexCoord = true;
        boolean threwTexCoord = false;
        try {
            errBackend.upload(cmds, Collections.singletonList(build(c4, sfp, 1)).iterator());
        } catch (RuntimeException expected) {
            threwTexCoord = "texcoord boom".equals(expected.getMessage());
        }
        check(threwTexCoord, "expected glTexCoordPointer exception");
        check(OpenGlHelper.activeClientTex == OpenGlHelper.defaultTexUnit, "exception in VAO init must restore defaultTexUnit");
        check(cmds.unbindVaoCalls == 1 && cmds.unbindBufCalls == 1, "exception in VAO init must unbind VAO and ARRAY_BUFFER");

        GlStateManager.reset();
        OpenGlHelper.reset();
        cmds.resetCounts();
        errBackend.upload(cmds, Collections.singletonList(build(c4, sfp, 1)).iterator());
        GlStateManager.reset();
        cmds.resetCounts();
        GlStateManager.throwOnDraw = true;
        boolean threwDraw = false;
        try {
            errBackend.render(cmds, new ChunkRenderListIterator<>(
                    new ChunkOneshotGraphicsState[] { c4.getGraphicsState(BlockRenderPass.SOLID) },
                    new int[] { 1 << ModelQuadFacing.UP.ordinal() }), new ChunkCameraContext(0, 0, 0));
        } catch (RuntimeException expected) {
            threwDraw = "draw boom".equals(expected.getMessage());
        }
        check(threwDraw, "expected glDrawArrays exception");
        check(GlStateManager.matrixDepth == 0, "exception in VAO render must pop modelview matrix");
        check(cmds.unbindVaoCalls == 1, "exception in VAO render must unbind VAO");

        RecordingCommands failed = new RecordingCommands();
        RenderDevice.INSTANCE = new RenderDevice(failed);
        ChunkRenderContainer<ChunkOneshotGraphicsState> fresh = new ChunkRenderContainer<>(0, 0, 0);
        failed.failUpload = true;
        try {
            backend.upload(failed, Collections.singletonList(build(fresh, sfp, 2)).iterator());
            throw new AssertionError("missing upload failure");
        } catch (IllegalStateException expected) {
            check("upload".equals(expected.getMessage()), "wrong upload error");
        }
        check(failed.deletedBufs == 1, "first upload leaked vertex buffer");
        check(fresh.getGraphicsState(BlockRenderPass.SOLID) == null, "published failed state");

        failed.failUpload = false;
        failed.failBind = true;
        try {
            backend.upload(failed, Collections.singletonList(build(fresh, sfp, 2)).iterator());
            throw new AssertionError("missing bind failure");
        } catch (IllegalStateException expected) {
            check("bind".equals(expected.getMessage()), "wrong bind error");
        }
        check(failed.deletedVaos == 1 && failed.unbindVaoCalls == 1, "failed VAO setup leaked array");
        check(failed.deletedBufs == 2, "failed VAO setup leaked buffer");

        System.out.println("PASS fixed-function VAOs: lifecycle, reuse, legacy fallback, shader-bridge fallback, and error cleanup verified");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='ff-vao-check-') as tmp:
        sources = []
        for rel, code in stubs.items():
            p = Path(tmp) / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(code, encoding='utf-8')
            sources.append(str(p))
        for rel in (
            'render/chunk/backends/oneshot/ChunkOneshotGraphicsState.java',
            'render/chunk/backends/oneshot/ChunkRenderBackendOneshot.java',
            'render/chunk/backends/oneshot/ChunkRenderBackendFixedFunction.java',
        ):
            sources.append(str(sodium / rel))
        subprocess.run([javac, '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'me.jellysquid.mods.sodium.client.render.chunk.backends.oneshot.FixedFunctionVaoCheck'], check=True)


def check_chunk_buffer_sorter():
    stubs = {
        'me/jellysquid/mods/sodium/client/gl/attribute/BufferVertexFormat.java': '''
package me.jellysquid.mods.sodium.client.gl.attribute;
public class BufferVertexFormat {
    private final int stride;
    public BufferVertexFormat(int stride) { this.stride = stride; }
    public int getStride() { return this.stride; }
}
''',
        'me/jellysquid/mods/sodium/client/model/vertex/type/ChunkVertexType.java': '''
package me.jellysquid.mods.sodium.client.model.vertex.type;
import me.jellysquid.mods.sodium.client.gl.attribute.BufferVertexFormat;
public interface ChunkVertexType {
    BufferVertexFormat getBufferVertexFormat();
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/format/hfp/HFPModelVertexType.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.format.hfp;
import me.jellysquid.mods.sodium.client.gl.attribute.BufferVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
public class HFPModelVertexType implements ChunkVertexType {
    private final BufferVertexFormat fmt = new BufferVertexFormat(20);
    @Override public BufferVertexFormat getBufferVertexFormat() { return this.fmt; }
}
''',
        'me/jellysquid/mods/sodium/client/render/chunk/format/sfp/SFPModelVertexType.java': '''
package me.jellysquid.mods.sodium.client.render.chunk.format.sfp;
import me.jellysquid.mods.sodium.client.gl.attribute.BufferVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
public class SFPModelVertexType implements ChunkVertexType {
    private final BufferVertexFormat fmt;
    public SFPModelVertexType(int stride) { this.fmt = new BufferVertexFormat(stride); }
    @Override public BufferVertexFormat getBufferVertexFormat() { return this.fmt; }
}
''',
        'SorterCheck.java': '''
import com.google.common.primitives.Floats;
import it.unimi.dsi.fastutil.ints.AbstractIntComparator;
import it.unimi.dsi.fastutil.ints.IntArrays;
import java.nio.*;
import java.util.*;
import me.jellysquid.mods.sodium.client.gl.attribute.BufferVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBufferSorter;
import me.jellysquid.mods.sodium.client.render.chunk.format.hfp.HFPModelVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.sfp.SFPModelVertexType;

public class SorterCheck {
    static class UnknownType implements ChunkVertexType {
        @Override public BufferVertexFormat getBufferVertexFormat() { return new BufferVertexFormat(28); }
    }

    static float normShort(short s) { return (float) s / 1024.0f; }

    static float refDistSFP(FloatBuffer b, float cx, float cy, float cz, int s, int start) {
        float x1 = b.get(start), y1 = b.get(start + 1), z1 = b.get(start + 2);
        start += s;
        float x2 = b.get(start), y2 = b.get(start + 1), z2 = b.get(start + 2);
        start += s;
        float x3 = b.get(start), y3 = b.get(start + 1), z3 = b.get(start + 2);
        start += s;
        float x4 = b.get(start), y4 = b.get(start + 1), z4 = b.get(start + 2);
        float xd = ((x1 + x2 + x3 + x4) * 0.25f) - cx;
        float yd = ((y1 + y2 + y3 + y4) * 0.25f) - cy;
        float zd = ((z1 + z2 + z3 + z4) * 0.25f) - cz;
        return xd * xd + yd * yd + zd * zd;
    }

    static float refDistHFP(ShortBuffer b, float cx, float cy, float cz, int s, int start) {
        float x1 = normShort(b.get(start)), y1 = normShort(b.get(start + 1)), z1 = normShort(b.get(start + 2));
        start += s;
        float x2 = normShort(b.get(start)), y2 = normShort(b.get(start + 1)), z2 = normShort(b.get(start + 2));
        start += s;
        float x3 = normShort(b.get(start)), y3 = normShort(b.get(start + 1)), z3 = normShort(b.get(start + 2));
        start += s;
        float x4 = normShort(b.get(start)), y4 = normShort(b.get(start + 1)), z4 = normShort(b.get(start + 2));
        float xd = ((x1 + x2 + x3 + x4) * 0.25f) - cx;
        float yd = ((y1 + y2 + y3 + y4) * 0.25f) - cy;
        float zd = ((z1 + z2 + z3 + z4) * 0.25f) - cz;
        return xd * xd + yd * yd + zd * zd;
    }

    static void refSort(ChunkVertexType type, ByteBuffer slice, int bufferLen, float x, float y, float z) {
        boolean compact = type instanceof HFPModelVertexType;
        int stride = type.getBufferVertexFormat().getStride();
        int quadCount = bufferLen / stride / 4;
        float[] dist = new float[quadCount];
        int[] idx = new int[quadCount];
        if (compact) {
            ShortBuffer sb = slice.asShortBuffer();
            int vs = stride / 2;
            for (int q = 0; q < quadCount; q++) {
                dist[q] = refDistHFP(sb, x, y, z, vs, q * stride * 2);
                idx[q] = q;
            }
        } else {
            FloatBuffer fb = slice.asFloatBuffer();
            int vs = stride / 4;
            for (int q = 0; q < quadCount; q++) {
                dist[q] = refDistSFP(fb, x, y, z, vs, q * stride);
                idx[q] = q;
            }
        }
        IntArrays.mergeSort(idx, new AbstractIntComparator() {
            @Override public int compare(int a, int b) { return Floats.compare(dist[b], dist[a]); }
        });
        FloatBuffer fb = slice.asFloatBuffer();
        BitSet bits = new BitSet();
        FloatBuffer tmp = FloatBuffer.allocate(stride);
        for (int l = bits.nextClearBit(0); l < idx.length; l = bits.nextClearBit(l + 1)) {
            int m = idx[l];
            if (m != l) {
                ((Buffer) fb).limit(m * stride + stride).position(m * stride);
                ((Buffer) tmp).clear();
                tmp.put(fb);
                int n = m;
                for (int o = idx[m]; n != l; o = idx[o]) {
                    ((Buffer) fb).limit(o * stride + stride).position(o * stride);
                    FloatBuffer view = fb.slice();
                    ((Buffer) fb).limit(n * stride + stride).position(n * stride);
                    fb.put(view);
                    bits.set(n);
                    n = o;
                }
                ((Buffer) fb).limit(l * stride + stride).position(l * stride);
                ((Buffer) tmp).flip();
                fb.put(tmp);
            }
            bits.set(l);
        }
    }

    static ByteBuffer fill(Random rng, ChunkVertexType type, int quadCount, int mode, int prefixBytes, int suffixBytes) {
        int stride = type.getBufferVertexFormat().getStride();
        int quadBytes = stride * 4;
        ByteBuffer buf = ByteBuffer.allocateDirect(prefixBytes + quadCount * quadBytes + suffixBytes).order(ByteOrder.nativeOrder());
        for (int i = 0; i < buf.capacity(); i++) buf.put(i, (byte) 0xA5);
        boolean compact = type instanceof HFPModelVertexType;
        for (int q = 0; q < quadCount; q++) {
            float d = mode == 1 ? (float) (quadCount - q) : mode == 2 ? (float) q : mode == 3 ? (float) (q % 3) : rng.nextFloat() * 16.0f;
            if (compact && mode == 0 && (q % 5 == 0)) d = -0.25f - (q % 4) * 0.125f;
            int qBase = prefixBytes + q * quadBytes;
            for (int v = 0; v < 4; v++) {
                int vBase = qBase + v * stride;
                if (compact) {
                    short s = (short) Math.min(32767, Math.max(-32768, Math.round(d * 1024.0f)));
                    buf.putShort(vBase, s);
                    buf.putShort(vBase + 2, (short) ((v + 1) * 100));
                    buf.putShort(vBase + 4, (short) 512);
                    buf.putInt(vBase + 8, 0xFFFFFFFF); // white color / NaN bit pattern
                    buf.putInt(vBase + 12, q * 31 + v);
                    buf.putInt(vBase + 16, q ^ 0x55AA);
                } else {
                    buf.putFloat(vBase, d + (v & 1) * 0.5f);
                    buf.putFloat(vBase + 4, (v >> 1) * 0.5f);
                    buf.putFloat(vBase + 8, (mode == 3 ? 1.0f : (q % 5) * 0.25f));
                    buf.putInt(vBase + 12, (q % 2 == 0) ? 0xFFFFFFFF : (0x7FC00001 + q));
                    buf.putFloat(vBase + 16, q * 0.1f);
                    buf.putFloat(vBase + 20, v * 0.2f);
                    buf.putInt(vBase + 24, q * 17 + v);
                    for (int off = 28; off < stride; off += 4) {
                        buf.putInt(vBase + off, 0x10000000 + (q << 8) + off);
                    }
                }
            }
        }
        ((Buffer) buf).position(prefixBytes).limit(prefixBytes + quadCount * quadBytes);
        return buf;
    }

    static byte[] allBytes(ByteBuffer b) {
        byte[] out = new byte[b.capacity()];
        ByteBuffer dup = b.duplicate();
        ((Buffer) dup).clear();
        dup.get(out);
        return out;
    }

    static void runCase(Random rng, ChunkVertexType type, int quads, int mode, int prefix, int suffix) {
        int dataLen = quads * type.getBufferVertexFormat().getStride() * 4;
        long seed = rng.nextLong();
        ByteBuffer actual = fill(new Random(seed), type, quads, mode, prefix, suffix);
        ByteBuffer expected = fill(new Random(seed), type, quads, mode, prefix, suffix);
        int origPos = actual.position(), origLim = actual.limit();
        ByteBuffer expSlice = expected.slice().order(expected.order());
        refSort(type, expSlice, dataLen, 3.5f, 1.25f, 2.75f);
        ChunkBufferSorter.sortStandardFormat(type, actual, dataLen, 3.5f, 1.25f, 2.75f);
        if (actual.position() != origPos || actual.limit() != origLim) {
            throw new AssertionError("position/limit changed: " + actual.position() + "/" + actual.limit());
        }
        if (!Arrays.equals(allBytes(actual), allBytes(expected))) {
            throw new AssertionError("byte mismatch for " + type.getClass().getSimpleName()
                    + " stride=" + type.getBufferVertexFormat().getStride()
                    + " quads=" + quads + " mode=" + mode + " prefix=" + prefix);
        }
    }

    public static void main(String[] args) {
        Random rng = new Random(42L);
        ChunkVertexType[] types = { new SFPModelVertexType(28), new SFPModelVertexType(68), new HFPModelVertexType() };
        int[] counts = { 0, 1, 2, 15, 16, 17, 200, 1000 };
        for (ChunkVertexType type : types) {
            for (int count : counts) {
                for (int mode = 0; mode <= 3; mode++) {
                    runCase(rng, type, count, mode, 0, 0);
                }
            }
            runCase(rng, type, 53, 0, 16, 12);
        }
        // Unknown vertex type must be ignored untouched
        ByteBuffer untouched = fill(new Random(9L), new SFPModelVertexType(28), 8, 0, 0, 0);
        byte[] before = allBytes(untouched);
        ChunkBufferSorter.sortStandardFormat(new UnknownType(), untouched, before.length, 0, 0, 0);
        if (!Arrays.equals(before, allBytes(untouched))) {
            throw new AssertionError("unknown vertex type buffer was mutated");
        }
        System.out.println("PASS ChunkBufferSorter: byte-exact parity across SFP(28B/68B), HFP(20B), ties, NaN bits, and offset buffers");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='sorter-check-') as tmp:
        sources = []
        for rel, code in stubs.items():
            p = Path(tmp) / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(code, encoding='utf-8')
            sources.append(str(p))
        sources.append(str(sodium / 'render/chunk/compile/ChunkBufferSorter.java'))
        cp = str(fastutil) + os.pathsep + str(guava)
        subprocess.run([javac, '-cp', cp, '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp + os.pathsep + cp, 'SorterCheck'], check=True)


def check_chunk_builder_budget():
    chunk = sodium / 'render/chunk'
    builder_code = (
        'import java.util.*;\nimport java.util.concurrent.*;\n'
        'import java.util.concurrent.atomic.*;\nimport java.util.function.*;\n'
        'import it.unimi.dsi.fastutil.objects.*;\n'
        + strip_pkg_imports(chunk / 'compile/ChunkBuilder.java')
    )
    container_code = (
        'import java.lang.reflect.Array;\nimport java.util.concurrent.*;\n'
        + strip_pkg_imports(chunk / 'ChunkRenderContainer.java')
    )
    drain_code = (
        'import java.util.*;\n'
        + strip_pkg_imports(root / 'src/main/java/me/jellysquid/mods/sodium/common/util/collections/DequeDrain.java')
    )
    harness = r'''
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import it.unimi.dsi.fastutil.objects.*;

class ChunkGraphicsState { void delete(Object cmd) {} }
class ChunkRenderBackend<T extends ChunkGraphicsState> {
    WorkerMeshStaging workerStaging() { return null; }
    final List<String> uploaded = new ArrayList<>();
    @SuppressWarnings("unchecked") Class<T> getGraphicsStateType() { return (Class<T>) ChunkGraphicsState.class; }
    ChunkVertexType getVertexType() { return null; }
    void upload(Object cmd, Iterator<ChunkBuildResult<T>> results) {
        results.forEachRemaining(r -> uploaded.add(r.label));
    }
}
class ChunkRenderColumn<T extends ChunkGraphicsState> {}
class ChunkRenderData {
    static final ChunkRenderData ABSENT = new ChunkRenderData();
    boolean isEmpty() { return true; }
    boolean isTranslucentSortable() { return false; }
    int getTranslucentQuadCount() { return 0; }
    int getTranslucentPlaneAxis() { return -1; }
    float getTranslucentPlaneCoord() { return 0; }
    List<TextureAtlasSprite> getAnimatedSprites() { return Collections.emptyList(); }
    ChunkRenderBounds getBounds() { return null; }
    int getFacesWithData() { return 0; }
}
class ChunkRenderBounds {}
class FrustumExtended { boolean fastAabbTest(float... args) { return true; } }
class TextureAtlasSprite {}
class SpriteUtil { static void markSpriteActive(TextureAtlasSprite sprite) {} }
class HFPModelVertexType extends ChunkVertexType {}
class SodiumWorldRenderer { void onChunkRenderUpdated(int x, int y, int z, ChunkRenderData p, ChunkRenderData d) {} }
class ChunkSectionPos { static ChunkSectionPos from(int x, int y, int z) { return new ChunkSectionPos(); } }
class BlockPos { BlockPos(int x, int y, int z) {} }
class BlockRenderPass { static final int COUNT = 1; int ordinal() { return 0; } }
class BlockRenderPassManager {}
class RenderDevice { static final RenderDevice INSTANCE = new RenderDevice(); Object createCommandList() { return null; } }
class ChunkVertexType {}
class me { static class jellysquid { static class mods { static class sodium { static class client {
    static class render { static class chunk { static class format { static class sfp {
        static class SFPModelVertexType extends ChunkVertexType { long getLayoutEpoch() { return 0; } }
    } } } }
} } } } }
class Minecraft { static Minecraft getMinecraft() { return new Minecraft(); } }
class World {}
class WorldClient extends World {}
class ReportedException extends RuntimeException {}
class MathHelper { static int clamp(int n, int min, int max) { return Math.max(min, Math.min(n, max)); } }
class Vec3d { static final Vec3d ZERO = new Vec3d(0, 0, 0); final double x, y, z; Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; } }
class SodiumClientMod {
    static SodiumClientMod options() { return new SodiumClientMod(); }
    final SodiumClientMod performance = this;
    final int chunkBuilderThreads = 1;
    static Logger logger() { return new Logger(); }
}
class LogManager { static Logger getLogger(String name) { return new Logger(); } }
class Logger { void info(String s, Object... args) {} void error(String s, Throwable ex) {} }
class ChunkRenderCacheLocal { ChunkRenderCacheLocal(Minecraft mc, World world) {} }
class WorkerMeshStaging {}
class ChunkBuildBuffers { static int releases; void releaseRenderData() { releases++; } ChunkBuildBuffers(ChunkVertexType t, BlockRenderPassManager p, WorkerMeshStaging staging) {} }
class ClonedChunkSectionCache {
    ClonedChunkSectionCache(World world) {} void invalidate(int x, int y, int z) {} void invalidateColumn(int x, int z) {} void cleanup() {}
}
class WorldSlice { static ChunkRenderContext prepare(World w, ChunkSectionPos p, ClonedChunkSectionCache c) { return null; } }
class ChunkRenderContext {}
interface CancellationSource { boolean isCancelled(); }
class ChunkBuildResult<T extends ChunkGraphicsState> {
    final ChunkRenderContainer<T> render;
    final long revision, layoutEpoch = 0;
    final String label;
    final Object[] passesToUpload;
    ChunkBuildResult(ChunkRenderContainer<T> render, long revision, String label, int passes) {
        this.render = render; this.revision = revision; this.label = label; this.passesToUpload = new Object[passes];
    }
}
class ChunkRenderBuildTask<T extends ChunkGraphicsState> {
    final ChunkBuildResult<T> result;
    ChunkRenderBuildTask(ChunkBuildResult<T> result) { this.result = result; }
    ChunkBuildResult<T> performBuild(ChunkRenderCacheLocal c, ChunkBuildBuffers b, CancellationSource j) { return result; }
    void releaseResources() {}
}
class ChunkRenderEmptyBuildTask<T extends ChunkGraphicsState> extends ChunkRenderBuildTask<T> {
    ChunkRenderEmptyBuildTask(ChunkRenderContainer<T> r, long rev) { super(new ChunkBuildResult<>(r, rev, "empty", 1)); }
}
class ChunkRenderRebuildTask<T extends ChunkGraphicsState> extends ChunkRenderEmptyBuildTask<T> {
    ChunkRenderRebuildTask(ChunkRenderContainer<T> r, long rev, ChunkRenderContext ctx, BlockPos pos) { super(r, rev); }
    ChunkRenderRebuildTask<T> withCameraPosition(Vec3d pos) { return this; }
}
class ChunkRenderTranslucencySortTask<T extends ChunkGraphicsState> extends ChunkRenderBuildTask<T> {
    ChunkRenderTranslucencySortTask(ChunkRenderContainer<T> r, long rev, BlockPos o, Vec3d cam) { super(new ChunkBuildResult<>(r, rev, "sort", 1)); }
}
public class BudgetCheck {
    static void check(boolean c, String msg) { if (!c) throw new AssertionError(msg); }
    static void submitDeferred(ChunkBuilder<ChunkGraphicsState> b, ChunkRenderContainer<ChunkGraphicsState> r, String label, int passes) {
        long rev = r.cancelRebuildTask();
        b.schedule(new ChunkRenderBuildTask<>(new ChunkBuildResult<>(r, rev, label, passes)));
    }
    static void waitIdle(ChunkBuilder<ChunkGraphicsState> b) {
        // Use enqueue-style completion via reflectively invoking handleCompletion? No, deferRebuild uses it; use reflection to enqueueUpload directly.
    }
    public static void main(String[] args) throws Exception {
        ChunkRenderBackend<ChunkGraphicsState> backend = new ChunkRenderBackend<>();
        ChunkBuilder<ChunkGraphicsState> builder = new ChunkBuilder<>(new ChunkVertexType(), backend);
        SodiumWorldRenderer world = new SodiumWorldRenderer();
        builder.init(new WorldClient(), new BlockRenderPassManager());
        builder.setDeferredUploadBudgetNs(0L); // at most 1 deferred upload per call
        java.lang.reflect.Method enqueue = ChunkBuilder.class.getDeclaredMethod("enqueueUpload", ChunkBuildResult.class);
        enqueue.setAccessible(true);
        try {
            // 1. Five deferred results drain 1 per call in FIFO order
            ChunkRenderContainer<ChunkGraphicsState>[] sections = new ChunkRenderContainer[5];
            for (int i = 0; i < 5; i++) {
                sections[i] = new ChunkRenderContainer<>(backend, world, i, 0, 0, null);
                long rev = sections[i].cancelRebuildTask();
                enqueue.invoke(builder, new ChunkBuildResult<>(sections[i], rev, "d" + i, 1));
            }
            for (int i = 0; i < 5; i++) {
                check(builder.performPendingUploads(), "call " + i + " should upload");
                check(backend.uploaded.size() == i + 1, "expected " + (i + 1) + " uploads, got " + backend.uploaded.size());
                check(builder.hasPendingWork() == (i < 4), "hasPendingWork mismatch at step " + i);
            }
            check(backend.uploaded.equals(Arrays.asList("d0", "d1", "d2", "d3", "d4")), "wrong FIFO order: " + backend.uploaded);
            check(!builder.performPendingUploads(), "empty queue should return false");

            // 2. Blocking future drains in priority-only call without touching deferred backlog
            backend.uploaded.clear();
            ChunkRenderContainer<ChunkGraphicsState> pSec = new ChunkRenderContainer<>(backend, world, 9, 0, 0, null);
            for (int i = 0; i < 3; i++) {
                long rev = sections[i].cancelRebuildTask();
                enqueue.invoke(builder, new ChunkBuildResult<>(sections[i], rev, "q" + i, 1));
            }
            builder.scheduleRebuildTaskAsync(pSec).join();
            check(ChunkBuildBuffers.releases == 1, "worker retained render data");
            check(builder.enqueueFutureUploads(), "expected joined future");
            check(builder.performPendingUploads(), "priority upload should run");
            check(backend.uploaded.equals(Arrays.asList("empty")), "priority-only call should not drain deferred: " + backend.uploaded);
            check(builder.hasPendingWork(), "deferred backlog should still be pending");
            for (int i = 0; i < 3; i++) {
                check(builder.performPendingUploads(), "drain deferred " + i);
            }
            check(backend.uploaded.equals(Arrays.asList("empty", "q0", "q1", "q2")), "unexpected order: " + backend.uploaded);
            check(!builder.hasPendingWork(), "all work should be complete");

            // 3. Stale entry in readyUploads is discarded; dedup merges newer rebuild over older queued sort
            backend.uploaded.clear();
            long rev0 = sections[0].cancelRebuildTask();
            long rev1 = sections[1].cancelRebuildTask();
            enqueue.invoke(builder, new ChunkBuildResult<>(sections[0], rev0, "s0", 1));
            enqueue.invoke(builder, new ChunkBuildResult<>(sections[1], rev1, "s1-sort", 1));
            check(builder.performPendingUploads(), "uploads s0");
            // Bump section 1 revision with a newer rebuild (passes=4) while s1-sort sits in readyUploads
            long rev1New = sections[1].cancelRebuildTask();
            enqueue.invoke(builder, new ChunkBuildResult<>(sections[1], rev1New, "s1-rebuild", 4));
            // Also bump section 2 revision so a stale queued entry is discarded cleanly
            long rev2Old = sections[2].cancelRebuildTask();
            enqueue.invoke(builder, new ChunkBuildResult<>(sections[2], rev2Old, "s2-stale", 1));
            sections[2].delete();
            check(builder.performPendingUploads(), "uploads s1-rebuild");
            check(backend.uploaded.equals(Arrays.asList("s0", "s1-rebuild")), "dedup/stale mismatch: " + backend.uploaded);
            check(!builder.performPendingUploads(), "stale s2 must not upload");
            check(!builder.hasPendingWork(), "no pending work should remain after dropping stale");

            builder.scheduleRebuildTaskImmediate(pSec);
            check(ChunkBuildBuffers.releases == 2, "immediate buffers retained render data");
            check(builder.performPendingUploads(), "immediate upload missing");

            // 4. readyUploads must be ConcurrentLinkedDeque and tolerate stopWorkers() clearing while checking/iterating
            java.lang.reflect.Field readyField = ChunkBuilder.class.getDeclaredField("readyUploads");
            readyField.setAccessible(true);
            Object readyObj = readyField.get(builder);
            check(readyObj instanceof ConcurrentLinkedDeque, "readyUploads must be ConcurrentLinkedDeque");
            long rev3 = sections[0].cancelRebuildTask();
            enqueue.invoke(builder, new ChunkBuildResult<>(sections[0], rev3, "s3", 1));
            check(builder.hasPendingWork(), "expected pending work before stopWorkers");
            @SuppressWarnings("unchecked")
            Deque<ChunkBuildResult<ChunkGraphicsState>> readyQueue = (Deque<ChunkBuildResult<ChunkGraphicsState>>) readyObj;
            Class<?> itClass = Class.forName("ChunkBuilder$BudgetedUploadIterator");
            java.lang.reflect.Constructor<?> itCtor = itClass.getDeclaredConstructor(
                ChunkBuilder.class, Deque.class, long.class, long.class, long.class, boolean.class);
            itCtor.setAccessible(true);
            @SuppressWarnings("unchecked")
            Iterator<ChunkBuildResult<ChunkGraphicsState>> it = (Iterator<ChunkBuildResult<ChunkGraphicsState>>) itCtor.newInstance(
                builder, readyQueue, 0L, System.nanoTime(), 1_000_000L, false);
            builder.stopWorkers();
            check(!builder.hasPendingWork(), "hasPendingWork must be false after stopWorkers");
            check(!it.hasNext(), "iterator.hasNext must return false without throwing after stopWorkers clear");
        } finally {
            builder.stopWorkers();
        }

        // 5. Multidraw-style eager-drain backend honors 2ms budget via bounded batch limit (8)
        ChunkRenderBackend<ChunkGraphicsState> mdBackend = new ChunkRenderBackend<ChunkGraphicsState>() {
            @Override void upload(Object cmd, Iterator<ChunkBuildResult<ChunkGraphicsState>> results) {
                List<ChunkBuildResult<ChunkGraphicsState>> batch = new ArrayList<>();
                results.forEachRemaining(batch::add);
                try {
                    Thread.sleep(3L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                for (ChunkBuildResult<ChunkGraphicsState> r : batch) {
                    uploaded.add(r.label);
                }
            }
        };
        ChunkBuilder<ChunkGraphicsState> mdBuilder = new ChunkBuilder<>(new ChunkVertexType(), mdBackend);
        mdBuilder.init(new WorldClient(), new BlockRenderPassManager());
        mdBuilder.setDeferredUploadBudgetNs(2_000_000L);
        try {
            List<String> expectedOrder = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                ChunkRenderContainer<ChunkGraphicsState> c = new ChunkRenderContainer<>(mdBackend, world, i, 1, 0, null);
                long rev = c.cancelRebuildTask();
                String label = "m" + i;
                expectedOrder.add(label);
                enqueue.invoke(mdBuilder, new ChunkBuildResult<>(c, rev, label, 1));
            }
            check(mdBuilder.performPendingUploads(), "batch 1 should upload");
            check(mdBackend.uploaded.size() == 8, "expected first multidraw batch of 8, got " + mdBackend.uploaded.size());
            check(mdBuilder.hasPendingWork(), "12 sections should remain after first batch");
            check(mdBuilder.performPendingUploads(), "batch 2 should upload");
            check(mdBackend.uploaded.size() == 16, "expected 16 after second multidraw batch, got " + mdBackend.uploaded.size());
            check(mdBuilder.hasPendingWork(), "4 sections should remain after second batch");
            check(mdBuilder.performPendingUploads(), "batch 3 should upload");
            check(mdBackend.uploaded.equals(expectedOrder), "multidraw batch FIFO mismatch: " + mdBackend.uploaded);
            check(!mdBuilder.hasPendingWork(), "no pending work should remain after draining 20 sections");
        } finally {
            mdBuilder.stopWorkers();
        }
        System.out.println("PASS ChunkBuilder budget: FIFO 1/call budget, multidraw 8/batch cap, priority-only drain, dedup, and stale drop verified");
    }
}
'''
    with tempfile.TemporaryDirectory(prefix='chunk-budget-check-') as tmp:
        units = [
            ('BudgetCheck.java', harness),
            ('ChunkBuilder.java', builder_code),
            ('ChunkRenderContainer.java', container_code),
            ('DequeDrain.java', drain_code),
        ]
        for name, code in units:
            (Path(tmp) / name).write_text(code, encoding='utf-8')
        subprocess.run([javac, '-cp', str(fastutil), '-d', tmp, *(str(Path(tmp) / name) for name, _ in units)], check=True)
        subprocess.run([java, '-cp', tmp + os.pathsep + str(fastutil), 'BudgetCheck'], check=True)


def check_vertex_format_lifetime():
    source = (sodium / 'render/vertex/VertexFormatDescription.java').read_text()
    source = re.sub(r'^(?:package |import net.minecraft.).*$', '', source, flags=re.M)
    fixture = """
class VertexFormatElement {}
class DefaultVertexFormats {
    static final VertexFormatElement POSITION_3F = new VertexFormatElement(),
        COLOR_4UB = new VertexFormatElement(), TEX_2F = new VertexFormatElement(), NORMAL_3B = new VertexFormatElement();
}
class VertexFormat {
    public boolean equals(Object o) { return o instanceof VertexFormat; }
    public int hashCode() { return 1; }
    int getElementCount() { return 1; }
    VertexFormatElement getElement(int i) { return DefaultVertexFormats.COLOR_4UB; }
    int getOffset(int i) { return 8; }
}
class FormatCheck {
    static VertexFormatDescription saved;
    static java.lang.ref.WeakReference<VertexFormat> populate() {
        VertexFormat format = new VertexFormat();
        saved = VertexFormatDescription.get(format);
        if (saved != VertexFormatDescription.get(format) || saved == VertexFormatDescription.get(new VertexFormat()))
            throw new AssertionError("identity lookup");
        return new java.lang.ref.WeakReference<>(format);
    }
    public static void main(String[] args) throws Exception {
        java.lang.ref.WeakReference<VertexFormat> ref = populate();
        for (int i = 0; i < 30 && ref.get() != null; i++) { System.gc(); Thread.sleep(20); }
        if (ref.get() != null) throw new AssertionError("format retained");
        if (saved.getIndex(VertexFormatDescription.Element.COLOR) != 2) throw new AssertionError("offset");
    }
}
"""
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / 'VertexFormatDescription.java'
        path.write_text(source + fixture)
        cp = os.pathsep.join([tmp, str(guava), str(fastutil)])
        subprocess.run([javac, '-cp', cp, str(path)], check=True)
        subprocess.run([java, '-XX:-DisableExplicitGC', '-XX:+UseSerialGC', '-cp', cp, 'FormatCheck'], check=True)


def check_section_release():
    context = strip_pkg_imports(sodium / 'world/cloned/ChunkRenderContext.java')
    fixture = """
class ChunkSectionPos {}
class StructureBoundingBox {}
class ClonedChunkSection {
    int releases;
    ClonedChunkSection getBackingCache() { return this; }
    void release(ClonedChunkSection section) { releases++; }
}
class SectionRelease {
    public static void main(String[] args) {
        ClonedChunkSection first = new ClonedChunkSection(), second = new ClonedChunkSection();
        ClonedChunkSection[] slots = {first, null, second};
        ChunkRenderContext job = new ChunkRenderContext(null, slots, null);
        ClonedChunkSection[] workerView = job.getSections();
        job.releaseResources();
        for (ClonedChunkSection section : workerView) {
            if (section != null) throw new AssertionError("idle worker retained cloned section");
        }
        job.releaseResources();
        if (first.releases != 1 || second.releases != 1) throw new AssertionError("release count");
    }
}
"""
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / 'ChunkRenderContext.java'
        path.write_text(context + fixture)
        subprocess.run([javac, '-d', tmp, path], check=True)
        subprocess.run([java, '-cp', tmp, 'SectionRelease'], check=True)
    print('PASS idle world slices release their section references exactly once')


def check_tesr_thread_safety():
    rebuild_src = (sodium / 'render/chunk/tasks/ChunkRenderRebuildTask.java').read_text(encoding='utf-8')
    cloned_src = (sodium / 'world/cloned/ClonedChunkSection.java').read_text(encoding='utf-8')
    if 'TileEntityRendererDispatcher' in rebuild_src:
        raise AssertionError('ChunkRenderRebuildTask must not access TileEntityRendererDispatcher from workers')
    if 'getBlockEntityFlags(' not in rebuild_src:
        raise AssertionError('ChunkRenderRebuildTask must read pre-resolved getBlockEntityFlags')
    if 'TileEntityRendererDispatcher.instance.getRenderer' not in cloned_src or 'isGlobalRenderer' not in cloned_src:
        raise AssertionError('ClonedChunkSection must resolve TileEntityRendererDispatcher.getRenderer and isGlobalRenderer on render thread')
    print('PASS TESR thread safety: lookup resolved on render thread in ClonedChunkSection')


def main():
    check_renderer_allocations()
    check_fixed_function_vao()
    check_chunk_buffer_sorter()
    check_chunk_builder_budget()
    check_vertex_format_lifetime()
    check_section_release()
    check_tesr_thread_safety()
    print('All Sodium pipeline pack checks passed')


if __name__ == '__main__':
    main()
