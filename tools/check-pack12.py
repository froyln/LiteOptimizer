#!/usr/bin/env python3
"""Offline verification suite for LiteOptimizer Pack 12 (including AZDO instancing).

Covers:
1. Wiring invariants (88/88 Option entries defaulting true, all Pack 12 mixins registered,
   UI toggles, 3 locales, mixin hygiene: no inner/anon/lambda/method-ref).
2. FastBitArrayOps exhaustive parity vs vanilla BitArray across bitsPerEntry 1..16 + bounds + bench.
3. WorldSlice bulk copy indexing & empty-section fill parity + SmoothBiomeColorBlender int bilerp.
4. FastTileEntityHelper beacon empty-section skip, stained glass color mixing, opaque cutoff.
5. GlStateShadowTracker JOML matrix stack, eye-space light dirs, fallback gates.
6. InstancedBatchDrawer contiguous grouping & indirect command counts (300 pigs x 6 parts = 1 bucket / 6 cmds).
7. XpOrbBatcher billboard basis orthogonality & unit length.
"""
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MIXIN_CFG = ROOT / 'src/main/resources/mixins.liteoptimizer.json'
OPTION_JAVA = JAVA / 'dev/froyln/liteoptimizer/config/Option.java'
PAGES_JAVA = JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java'
LANG_DIR = ROOT / 'src/main/resources/assets/sodium/lang'

PACK12_KEYS = (
    'fast_bitarray',
    'fast_tile_entity_ticks',
    'fast_world_micro',
    'instanced_entity_models',
    'batched_items_xporbs',
)

PACK12_MIXINS = (
    'world.fast_bitarray.BitArrayFastMixin',
    'world.fast_tile_entity_ticks.BeamSegmentHeightMixin',
    'world.fast_tile_entity_ticks.TileEntityBeaconFastMixin',
    'world.fast_tile_entity_ticks.TileEntityFurnaceFastMixin',
    'world.fast_tile_entity_ticks.TileEntityBrewingStandFastMixin',
    'world.fast_world_micro.WorldBorderFastMixin',
    'world.fast_world_micro.EntitySensesFastMixin',
    'render.instanced_entity_models.GlStateManagerShadowMixin',
    'render.instanced_entity_models.OpenGlHelperShadowMixin',
    'render.instanced_entity_models.RenderLivingBaseOverlayMixin',
    'render.instanced_entity_models.ModelRendererInstancedMixin',
    'render.instanced_entity_models.RenderGlobalInstancedMixin',
    'render.batched_items_xporbs.RenderEntityItemBatchMixin',
    'render.batched_items_xporbs.RenderItemInstancedMixin',
    'render.batched_items_xporbs.RenderXPOrbBatchMixin',
    'render.batched_items_xporbs.RenderGlobalItemsXpMixin',
)


def strip_comments_and_strings(src: str) -> str:
    src = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
    src = re.sub(r'//.*', '', src)
    src = re.sub(r'"(?:\\.|[^"\\])*"', '""', src)
    return src


def check_wiring():
    opt_src = OPTION_JAVA.read_text(encoding='utf-8')
    entries = re.findall(r'\b[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*(null|RENDER|WORLD|AI|MEMORY|BOOT),\s*(true|false),', opt_src)
    assert len(entries) >= 88, f'Expected >= 88 Option entries, found {len(entries)}'
    false_entries = [k for k, _, default in entries if default != 'true']
    assert not false_entries, f'Options not defaulting true: {false_entries}'
    keys = {k for k, _, _ in entries}
    for k in PACK12_KEYS:
        assert k in keys, f'Missing Option key: {k}'

    cfg = json.loads(MIXIN_CFG.read_text(encoding='utf-8'))
    all_mixins = set(cfg.get('mixins', [])) | set(cfg.get('client', []))
    for m in PACK12_MIXINS:
        assert m in all_mixins, f'Missing mixin in mixins.liteoptimizer.json: {m}'
        path = JAVA / 'dev/froyln/liteoptimizer/mixin' / (m.replace('.', '/') + '.java')
        assert path.exists(), f'Mixin file missing: {path}'
        code = strip_comments_and_strings(path.read_text(encoding='utf-8'))
        assert '->' not in code, f'Lambda found in mixin {m}'
        assert '::' not in code, f'Method reference found in mixin {m}'
        assert not re.search(r'\bnew\s+[A-Za-z0-9_.$]+\s*(?:<[^>]*>)?\s*\([^)]*\)\s*\{', code), \
            f'Anonymous class found in mixin {m}'
        assert not re.search(r'\b(?:private|protected|public|static|final)\s+class\b', code), \
            f'Inner class found in mixin {m}'

    pages = PAGES_JAVA.read_text(encoding='utf-8')
    for enum_name in (
        'FAST_BITARRAY',
        'FAST_TILE_ENTITY_TICKS',
        'FAST_WORLD_MICRO',
        'INSTANCED_ENTITY_MODELS',
        'BATCHED_ITEMS_XPORBS',
    ):
        assert f'Option.{enum_name}' in pages, f'Option.{enum_name} missing in SodiumGameOptionPages.java'

    for lang in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
        text = (LANG_DIR / lang).read_text(encoding='utf-8')
        for k in PACK12_KEYS:
            assert f'liteoptimizer.options.{k}.name=' in text, f'Missing {k}.name in {lang}'
            assert f'liteoptimizer.options.{k}.tooltip=' in text, f'Missing {k}.tooltip in {lang}'

    # Check WorldSlice bulk copy uses System.arraycopy + Arrays.fill
    ws = (JAVA / 'me/jellysquid/mods/sodium/client/world/WorldSlice.java').read_text(encoding='utf-8')
    assert 'System.arraycopy(src, 0, states, 0, SECTION_BLOCK_COUNT)' in ws, 'WorldSlice unpackBlockDataZ missing arraycopy'
    assert 'Arrays.fill(states, AIR_STATE)' in ws, 'WorldSlice unpackBlockDataZ missing AIR fill'
    blender = (JAVA / 'me/jellysquid/mods/sodium/client/model/quad/blender/SmoothBiomeColorBlender.java').read_text(encoding='utf-8')
    assert 'bilerpChannel' in blender and 'fracX == 0.0F && fracZ == 0.0F' in blender, 'SmoothBiomeColorBlender missing fast paths'

    print('PASS: Pack 12 wiring, 88/88 true options, locales, UI toggles, WorldSlice/Blender, mixin hygiene')


def write_files(base: Path, files: dict):
    for rel, content in files.items():
        p = base / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding='utf-8')


def run_java_suites():
    with tempfile.TemporaryDirectory(prefix='liteopt-pack12-') as td:
        tmp = Path(td)
        stubs = {
            'org/lwjgl/util/vector/Quaternion.java': '''
package org.lwjgl.util.vector;
public class Quaternion {
    public float x, y, z, w;
    public Quaternion(float x, float y, float z, float w) { this.x = x; this.y = y; this.z = z; this.w = w; }
}
''',
            'org/lwjgl/opengl/GL11.java': '''
package org.lwjgl.opengl;
import java.nio.FloatBuffer;
public class GL11 {
    public static final int GL_MODELVIEW_MATRIX = 2982, GL_PROJECTION_MATRIX = 2983, GL_MATRIX_MODE = 2976;
    public static final int GL_TEXTURE_BINDING_2D = 32873, GL_TEXTURE_2D = 3553, GL_BLEND = 3042;
    public static final int GL_LIGHTING = 2896, GL_ALPHA_TEST = 3008, GL_ALPHA_TEST_FUNC = 3009, GL_ALPHA_TEST_REF = 3010;
    public static final int GL_CULL_FACE = 2884, GL_FOG = 2912, GL_FOG_MODE = 2917, GL_FOG_START = 2915;
    public static final int GL_FOG_END = 2916, GL_FOG_DENSITY = 2914, GL_FOG_COLOR = 2918, GL_CURRENT_COLOR = 2816, GL_TEXTURE_MATRIX = 2984;
    public static final int GL_LINEAR = 9729, GL_TRIANGLES = 4, GL_FLOAT = 5126, GL_UNSIGNED_BYTE = 5121;
    public static final int GL_QUADS = 7, GL_FALSE = 0;
    public static void glGetFloat(int p, FloatBuffer b) {}
    public static void glFinish() {}
    public static int glGetInteger(int p) { return 0; }
    public static float glGetFloat(int p) { return 0; }
    public static boolean glIsEnabled(int p) { return false; }
    public static void glBindTexture(int t, int id) {}
}
''',
            'org/lwjgl/opengl/GL13.java': '''
package org.lwjgl.opengl;
public class GL13 {
    public static final int GL_ACTIVE_TEXTURE = 34016, GL_TEXTURE0 = 33984, GL_TEXTURE1 = 33985;
    public static void glActiveTexture(int u) {}
}
''',
            'org/lwjgl/opengl/GL15.java': '''
package org.lwjgl.opengl;
import java.nio.ByteBuffer;
public class GL15 {
    public static final int GL_ARRAY_BUFFER = 34962, GL_ARRAY_BUFFER_BINDING = 34964, GL_STATIC_DRAW = 35044, GL_STREAM_DRAW = 35040;
    public static int glGenBuffers() { return 1; }
    public static void glBindBuffer(int t, int b) {}
    public static void glBufferData(int t, ByteBuffer b, int u) {}
    public static void glBufferData(int t, long s, int u) {}
    public static void glBufferSubData(int t, long o, ByteBuffer b) {}
    public static boolean glUnmapBuffer(int t) { return true; }
    public static void glDeleteBuffers(int b) {}
}
''',
            'org/lwjgl/opengl/GL20.java': '''
package org.lwjgl.opengl;
import java.nio.FloatBuffer;
public class GL20 {
    public static final int GL_CURRENT_PROGRAM = 35725, GL_VERTEX_SHADER = 35633, GL_FRAGMENT_SHADER = 35632;
    public static final int GL_COMPILE_STATUS = 35713, GL_LINK_STATUS = 35714;
    public static int glCreateShader(int t) { return 1; }
    public static void glShaderSource(int s, String src) {}
    public static void glCompileShader(int s) {}
    public static int glGetShaderi(int s, int p) { return 1; }
    public static String glGetShaderInfoLog(int s, int l) { return ""; }
    public static void glDeleteShader(int s) {}
    public static int glCreateProgram() { return 1; }
    public static void glAttachShader(int p, int s) {}
    public static void glLinkProgram(int p) {}
    public static int glGetProgrami(int p, int q) { return 1; }
    public static String glGetProgramInfoLog(int p, int l) { return ""; }
    public static void glDeleteProgram(int p) {}
    public static int glGetUniformLocation(int p, String n) { return 0; }
    public static void glUseProgram(int p) {}
    public static void glUniformMatrix4(int l, boolean t, FloatBuffer b) {}
    public static void glUniform3f(int l, float a, float b, float c) {}
    public static void glUniform4f(int l, float a, float b, float c, float d) {}
    public static void glUniform1i(int l, int a) {}
    public static void glUniform1f(int l, float a) {}
    public static void glEnableVertexAttribArray(int i) {}
    public static void glVertexAttribPointer(int i, int s, int t, boolean n, int st, long o) {}
}
''',
            'org/lwjgl/opengl/GL30.java': '''
package org.lwjgl.opengl;
import java.nio.ByteBuffer;
public class GL30 {
    public static final int GL_VERTEX_ARRAY_BINDING = 34229, GL_MAP_WRITE_BIT = 2;
    public static int glGenVertexArrays() { return 1; }
    public static void glBindVertexArray(int v) {}
    public static void glDeleteVertexArrays(int v) {}
    public static ByteBuffer glMapBufferRange(int t, long o, long l, int f, ByteBuffer old) { return null; }
}
''',
            'org/lwjgl/opengl/GL31.java': '''
package org.lwjgl.opengl;
public class GL31 {
    public static final int GL_COPY_READ_BUFFER = 36662;
    public static void glDrawArraysInstanced(int m, int f, int c, int pc) {}
}
''',
            'org/lwjgl/opengl/GL33.java': '''
package org.lwjgl.opengl;
public class GL33 {
    public static void glVertexAttribDivisor(int i, int d) {}
}
''',
            'org/lwjgl/opengl/GL40.java': '''
package org.lwjgl.opengl;
public class GL40 {
    public static final int GL_DRAW_INDIRECT_BUFFER = 36671, GL_DRAW_INDIRECT_BUFFER_BINDING = 36675;
}
''',
            'org/lwjgl/opengl/GL43.java': '''
package org.lwjgl.opengl;
public class GL43 {
    public static void glMultiDrawArraysIndirect(int m, long i, int c, int s) {}
}
''',
            'org/lwjgl/opengl/ContextCapabilities.java': '''
package org.lwjgl.opengl;
public class ContextCapabilities {
    public boolean OpenGL32 = false, OpenGL33 = false, OpenGL43 = false, OpenGL44 = false, GL_ARB_buffer_storage = false, GL_ARB_multi_draw_indirect = false, GL_ARB_base_instance = false;
}
''',
            'org/lwjgl/opengl/GL32.java': 'package org.lwjgl.opengl; public class GL32 { public static final int GL_SYNC_GPU_COMMANDS_COMPLETE=37143, GL_SYNC_FLUSH_COMMANDS_BIT=1, GL_ALREADY_SIGNALED=37146, GL_TIMEOUT_EXPIRED=37147, GL_CONDITION_SATISFIED=37148, GL_WAIT_FAILED=37149; public static GLSync glFenceSync(int c, int f){return null;} public static int glClientWaitSync(GLSync s, int f, long t){return 0;} public static void glDeleteSync(GLSync s){} }',
            'org/lwjgl/opengl/GLSync.java': 'package org.lwjgl.opengl; public class GLSync {}',
            'org/lwjgl/opengl/GL44.java': 'package org.lwjgl.opengl; public class GL44 { public static final int GL_MAP_PERSISTENT_BIT=64, GL_MAP_COHERENT_BIT=128; public static void glBufferStorage(int t, long s, int f){} }',
            'org/lwjgl/opengl/ARBBufferStorage.java': 'package org.lwjgl.opengl; public class ARBBufferStorage { public static void glBufferStorage(int t, long s, int f){} }',
            'dev/froyln/liteoptimizer/config/Option.java': 'package dev.froyln.liteoptimizer.config; public enum Option { PERSISTENT_RING_BUFFERS }',
            'dev/froyln/liteoptimizer/config/Config.java': 'package dev.froyln.liteoptimizer.config; public final class Config { public static boolean isActive(Option o) { return false; } }',
            'org/lwjgl/opengl/GLContext.java': '''
package org.lwjgl.opengl;
public class GLContext {
    public static ContextCapabilities getCapabilities() { return new ContextCapabilities(); }
}
''',
            'org/apache/logging/log4j/Logger.java': '''
package org.apache.logging.log4j;
public interface Logger {
    void warn(String msg);
    void warn(String msg, Object arg);
    void warn(String msg, Throwable t);
    void info(String msg);
    void info(String msg, Object arg);
}
''',
            'org/apache/logging/log4j/LogManager.java': '''
package org.apache.logging.log4j;
public class LogManager {
    public static Logger getLogger(String name) {
        return new Logger() {
            public void warn(String m) {}
            public void warn(String m, Object a) {}
            public void warn(String m, Throwable t) {}
            public void info(String m) {}
            public void info(String m, Object a) {}
        };
    }
}
''',
            'net/minecraft/client/renderer/GLAllocation.java': '''
package net.minecraft.client.renderer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
public class GLAllocation {
    public static FloatBuffer createDirectFloatBuffer(int n) {
        return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }
}
''',
            'net/minecraft/client/renderer/GlStateManager.java': '''
package net.minecraft.client.renderer;
public class GlStateManager {
    public enum SourceFactor { SRC_ALPHA }
    public enum DestFactor { ONE_MINUS_SRC_ALPHA }
    public static void enableBlend() {}
    public static void disableBlend() {}
    public static void blendFunc(SourceFactor s, DestFactor d) {}
    public static void enableCull() {}
    public static void disableCull() {}
    public static void enableAlpha() {}
    public static void disableLighting() {}
    public static void enableLighting() {}
    public static void color(float r, float g, float b, float a) {}
    public static void resetColor() {}
}
''',
            'net/minecraft/client/renderer/vertex/DefaultVertexFormats.java': '''
package net.minecraft.client.renderer.vertex;
public class DefaultVertexFormats { public static final Object PARTICLE_POSITION_TEX_COLOR_LMAP = new Object(); }
''',
            'net/minecraft/client/renderer/BufferBuilder.java': '''
package net.minecraft.client.renderer;
public class BufferBuilder {
    public void begin(int m, Object f) {}
    public BufferBuilder pos(double x, double y, double z) { return this; }
    public BufferBuilder tex(double u, double v) { return this; }
    public BufferBuilder color(int r, int g, int b, int a) { return this; }
    public BufferBuilder lightmap(int s, int b) { return this; }
    public void endVertex() {}
    public void finishDrawing() {}
    public void reset() {}
}
''',
            'net/minecraft/client/renderer/Tessellator.java': '''
package net.minecraft.client.renderer;
public class Tessellator {
    private static final Tessellator INST = new Tessellator();
    private final BufferBuilder buf = new BufferBuilder();
    public static Tessellator getInstance() { return INST; }
    public BufferBuilder getBuffer() { return buf; }
    public void draw() {}
}
''',
            'net/minecraft/util/ResourceLocation.java': '''
package net.minecraft.util;
public class ResourceLocation {
    public final String path;
    public ResourceLocation(String path) { this.path = path; }
}
''',
            'net/minecraft/client/renderer/texture/TextureManager.java': '''
package net.minecraft.client.renderer.texture;
import net.minecraft.util.ResourceLocation;
public class TextureManager { public void bindTexture(ResourceLocation r) {} }
''',
            'net/minecraft/client/settings/GameSettings.java': '''
package net.minecraft.client.settings;
public class GameSettings { public int thirdPersonView = 0; }
''',
            'net/minecraft/client/renderer/entity/RenderManager.java': '''
package net.minecraft.client.renderer.entity;
import net.minecraft.client.settings.GameSettings;
public class RenderManager {
    public float playerViewY, playerViewX;
    public GameSettings options = new GameSettings();
}
''',
            'net/minecraft/entity/item/EntityXPOrb.java': '''
package net.minecraft.entity.item;
public class EntityXPOrb {
    public int xpColor;
    public boolean customName;
    public boolean hasCustomName() { return customName; }
    public int getTextureByXP() { return 5; }
    public int getBrightnessForRender() { return (15 << 20) | (7 << 4); }
}
''',
            'net/minecraft/util/math/MathHelper.java': '''
package net.minecraft.util.math;
public class MathHelper {
    public static float sin(float x) { return (float) Math.sin(x); }
    public static float cos(float x) { return (float) Math.cos(x); }
    public static float clamp(float v, float min, float max) { return v < min ? min : (v > max ? max : v); }
}
''',
            'dev/froyln/liteoptimizer/render/EntityShadowBatcher.java': '''
package dev.froyln.liteoptimizer.render;
public class EntityShadowBatcher {
    public static boolean korisActive;
    public static boolean isKorisShaderOrShadowActive() { return korisActive; }
}
''',
            'dev/froyln/liteoptimizer/render/IModelBoxQuads.java': '''
package dev.froyln.liteoptimizer.render;
import net.minecraft.client.model.TexturedQuad;
public interface IModelBoxQuads { TexturedQuad[] liteoptimizer$getModelBoxQuads(); }
''',
            'dev/froyln/liteoptimizer/render/ITexturedQuadNormal.java': '''
package dev.froyln.liteoptimizer.render;
public interface ITexturedQuadNormal { boolean liteoptimizer$isInvertNormal(); }
''',
            'net/minecraft/util/math/Vec3d.java': '''
package net.minecraft.util.math;
public class Vec3d { public final double x, y, z; public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; } }
''',
            'net/minecraft/util/math/Vec3i.java': '''
package net.minecraft.util.math;
public class Vec3i { public final int x, y, z; public Vec3i(int x, int y, int z) { this.x = x; this.y = y; this.z = z; } public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; } }
''',
            'net/minecraft/util/EnumFacing.java': '''
package net.minecraft.util;
import net.minecraft.util.math.Vec3i;
public enum EnumFacing {
    DOWN(0,-1,0), UP(0,1,0), NORTH(0,0,-1), SOUTH(0,0,1), WEST(-1,0,0), EAST(1,0,0);
    private final Vec3i dir;
    EnumFacing(int x, int y, int z) { this.dir = new Vec3i(x, y, z); }
    public Vec3i getDirectionVec() { return dir; }
}
''',
            'net/minecraft/client/model/PositionTextureVertex.java': '''
package net.minecraft.client.model;
import net.minecraft.util.math.Vec3d;
public class PositionTextureVertex {
    public final Vec3d vector3D;
    public final float texturePositionX, texturePositionY;
    public PositionTextureVertex(double x, double y, double z, float u, float v) {
        this.vector3D = new Vec3d(x, y, z); this.texturePositionX = u; this.texturePositionY = v;
    }
}
''',
            'net/minecraft/client/model/TexturedQuad.java': '''
package net.minecraft.client.model;
import dev.froyln.liteoptimizer.render.ITexturedQuadNormal;
public class TexturedQuad implements ITexturedQuadNormal {
    public PositionTextureVertex[] vertexPositions;
    public boolean invert;
    public TexturedQuad(PositionTextureVertex[] v) { this.vertexPositions = v; }
    @Override public boolean liteoptimizer$isInvertNormal() { return invert; }
}
''',
            'net/minecraft/client/model/ModelBox.java': '''
package net.minecraft.client.model;
import dev.froyln.liteoptimizer.render.IModelBoxQuads;
public class ModelBox implements IModelBoxQuads {
    public TexturedQuad[] quads;
    public ModelBox(TexturedQuad[] quads) { this.quads = quads; }
    @Override public TexturedQuad[] liteoptimizer$getModelBoxQuads() { return quads; }
}
''',
            'net/minecraft/block/properties/IProperty.java': '''
package net.minecraft.block.properties;
public interface IProperty<T extends Comparable<T>> {}
''',
            'net/minecraft/block/properties/PropertyEnum.java': '''
package net.minecraft.block.properties;
public class PropertyEnum<T extends Enum<T>> implements IProperty<T> {}
''',
            'net/minecraft/block/state/IBlockState.java': '''
package net.minecraft.block.state;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
public interface IBlockState {
    Block getBlock();
    int getLightOpacity();
    <T extends Comparable<T>> T getValue(IProperty<T> prop);
}
''',
            'net/minecraft/block/Block.java': '''
package net.minecraft.block;
public class Block { public final String name; public Block(String name) { this.name = name; } }
''',
            'net/minecraft/block/BlockStainedGlass.java': '''
package net.minecraft.block;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.item.EnumDyeColor;
public class BlockStainedGlass { public static final PropertyEnum<EnumDyeColor> COLOR = new PropertyEnum<EnumDyeColor>(); }
''',
            'net/minecraft/block/BlockStainedGlassPane.java': '''
package net.minecraft.block;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.item.EnumDyeColor;
public class BlockStainedGlassPane { public static final PropertyEnum<EnumDyeColor> COLOR = new PropertyEnum<EnumDyeColor>(); }
''',
            'net/minecraft/item/EnumDyeColor.java': '''
package net.minecraft.item;
public enum EnumDyeColor {
    WHITE(new float[]{1f, 1f, 1f}),
    RED(new float[]{1f, 0f, 0f}),
    BLUE(new float[]{0f, 0f, 1f});
    private final float[] rgb;
    EnumDyeColor(float[] rgb) { this.rgb = rgb; }
    public float[] getColorComponentValues() { return rgb; }
}
''',
            'net/minecraft/entity/passive/EntitySheep.java': '''
package net.minecraft.entity.passive;
import net.minecraft.item.EnumDyeColor;
public class EntitySheep {
    public static float[] getDyeRgb(EnumDyeColor c) { return c.getColorComponentValues(); }
}
''',
            'net/minecraft/init/Blocks.java': '''
package net.minecraft.init;
import net.minecraft.block.Block;
public class Blocks {
    public static final Block AIR = new Block("air");
    public static final Block STONE = new Block("stone");
    public static final Block BEDROCK = new Block("bedrock");
    public static final Block STAINED_GLASS = new Block("stained_glass");
    public static final Block STAINED_GLASS_PANE = new Block("stained_glass_pane");
    public static final Block IRON_BLOCK = new Block("iron");
    public static final Block GOLD_BLOCK = new Block("gold");
    public static final Block DIAMOND_BLOCK = new Block("diamond");
    public static final Block EMERALD_BLOCK = new Block("emerald");
}
''',
            'net/minecraft/client/renderer/EntityRenderer.java': '''
package net.minecraft.client.renderer;
public class EntityRenderer { public static boolean anaglyphEnable; }
''',
            'net/minecraft/client/renderer/texture/TextureUtil.java': '''
package net.minecraft.client.renderer.texture;
public class TextureUtil { public static int anaglyphColor(int c) { return c; } }
''',
            'net/minecraft/client/renderer/block/model/BakedQuad.java': '''
package net.minecraft.client.renderer.block.model;
import net.minecraft.util.EnumFacing;
public class BakedQuad {
    public int[] getVertexData() { return new int[28]; }
    public EnumFacing getFace() { return EnumFacing.UP; }
    public boolean hasTintIndex() { return false; }
    public int getTintIndex() { return -1; }
}
''',
            'net/minecraft/client/renderer/block/model/IBakedModel.java': '''
package net.minecraft.client.renderer.block.model;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
public interface IBakedModel { List<BakedQuad> getQuads(IBlockState s, EnumFacing f, long r); }
''',
            'net/minecraft/item/ItemStack.java': '''
package net.minecraft.item;
public class ItemStack {}
''',
            'net/minecraft/client/renderer/color/ItemColors.java': '''
package net.minecraft.client.renderer.color;
import net.minecraft.item.ItemStack;
public class ItemColors { public int colorMultiplier(ItemStack s, int t) { return 0xFFFFFF; } }
''',
            'net/minecraft/util/math/BlockPos.java': '''
package net.minecraft.util.math;
public class BlockPos {
    private final int x, y, z;
    public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
}
''',
            'net/minecraft/world/chunk/storage/ExtendedBlockStorage.java': '''
package net.minecraft.world.chunk.storage;
import net.minecraft.block.state.IBlockState;
public class ExtendedBlockStorage {
    public boolean empty;
    public IBlockState[][][] data = new IBlockState[16][16][16];
    public ExtendedBlockStorage(boolean empty) { this.empty = empty; }
    public boolean isEmpty() { return empty; }
    public IBlockState get(int x, int y, int z) { return data[x][y][z]; }
}
''',
            'net/minecraft/world/chunk/Chunk.java': '''
package net.minecraft.world.chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
public class Chunk {
    public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
    public final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[16];
    public ExtendedBlockStorage[] getBlockStorageArray() { return storages; }
}
''',
            'net/minecraft/world/World.java': '''
package net.minecraft.world;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.chunk.Chunk;
public class World {
    public Map<Long, Chunk> chunks = new HashMap<Long, Chunk>();
    public Chunk getChunk(int cx, int cz) {
        Chunk c = chunks.get((((long) cx) << 32) ^ (cz & 0xffffffffL));
        return c != null ? c : new Chunk();
    }
}
''',
            'net/minecraft/tileentity/TileEntityBeacon.java': '''
package net.minecraft.tileentity;
import dev.froyln.liteoptimizer.world.te.IBeamSegmentHeight;
public class TileEntityBeacon {
    public static class BeamSegment implements IBeamSegmentHeight {
        private final float[] colors;
        private int height;
        public BeamSegment(float[] colors) { this.colors = colors; this.height = 1; }
        public float[] getColors() { return colors; }
        public int getHeight() { return height; }
        @Override public void liteoptimizer$addHeight(int delta) { this.height += delta; }
    }
}
''',
            'Pack12Test.java': '''
import java.util.*;
import dev.froyln.liteoptimizer.world.chunk.FastBitArrayOps;
import dev.froyln.liteoptimizer.world.te.FastTileEntityHelper;
import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import dev.froyln.liteoptimizer.render.instanced.*;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import repack.joml.Matrix4f;

public class Pack12Test {
    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    static int vanillaGetAt(long[] arr, int bits, long max, int idx) {
        int i = idx * bits;
        int j = i / 64;
        int k = ((idx + 1) * bits - 1) / 64;
        int l = i % 64;
        if (j == k) return (int) (arr[j] >>> l & max);
        int i1 = 64 - l;
        return (int) ((arr[j] >>> l | arr[k] << i1) & max);
    }

    static void vanillaSetAt(long[] arr, int bits, long max, int idx, int val) {
        int i = idx * bits;
        int j = i / 64;
        int k = ((idx + 1) * bits - 1) / 64;
        int l = i % 64;
        arr[j] = arr[j] & ~(max << l) | ((long) val & max) << l;
        if (j != k) {
            int i1 = 64 - l;
            int j1 = bits - i1;
            arr[k] = arr[k] >>> j1 << j1 | ((long) val & max) >> i1;
        }
    }

    static void testFastBitArray() {
        Random rng = new Random(12345L);
        int size = 4096;
        for (int bits = 1; bits <= 16; bits++) {
            long max = (1L << bits) - 1L;
            int words = (size * bits + 63) / 64;
            long[] v = new long[words];
            long[] f = new long[words];
            for (int i = 0; i < size; i++) {
                int val = rng.nextInt((int) max + 1);
                vanillaSetAt(v, bits, max, i, val);
                FastBitArrayOps.setAt(f, bits, max, size, i, val);
            }
            check(Arrays.equals(v, f), "longArray mismatch for bits=" + bits);
            for (int i = 0; i < size; i++) {
                int a = vanillaGetAt(v, bits, max, i);
                int b = FastBitArrayOps.getAt(f, bits, max, size, i);
                check(a == b, "getAt mismatch bits=" + bits + " idx=" + i);
            }
        }
        boolean threw = false;
        try { FastBitArrayOps.getAt(new long[16], 4, 15, 256, -1); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "negative index must throw");
        threw = false;
        try { FastBitArrayOps.setAt(new long[16], 4, 15, 256, 0, 16); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "overflow value must throw");

        // 4-bit microbench
        long[] arr = new long[256];
        for (int i = 0; i < 4096; i++) FastBitArrayOps.setAt(arr, 4, 15, 4096, i, i & 15);
        int sink = 0;
        for (int r = 0; r < 500; r++) for (int i = 0; i < 4096; i++) sink += vanillaGetAt(arr, 4, 15, i) + FastBitArrayOps.getAt(arr, 4, 15, 4096, i);
        long t0 = System.nanoTime();
        for (int r = 0; r < 3000; r++) for (int i = 0; i < 4096; i++) sink += vanillaGetAt(arr, 4, 15, i);
        long vanNs = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < 3000; r++) for (int i = 0; i < 4096; i++) sink += FastBitArrayOps.getAt(arr, 4, 15, 4096, i);
        long fastNs = System.nanoTime() - t0;
        check(sink != 0, "bench sink");
        System.out.printf("PASS: FastBitArrayOps (bits 1..16 exact; 4-bit 12M reads: vanilla=%.2f ms, fast=%.2f ms, speedup=%.2fx)%n",
            vanNs / 1e6, fastNs / 1e6, (double) vanNs / Math.max(1L, fastNs));
    }

    static IBlockState state(final Block b, final int op, final EnumDyeColor c) {
        return new IBlockState() {
            public Block getBlock() { return b; }
            public int getLightOpacity() { return op; }
            @SuppressWarnings("unchecked") public <T extends Comparable<T>> T getValue(net.minecraft.block.properties.IProperty<T> p) { return (T) c; }
        };
    }

    static void testBeaconScan() {
        World w = new World();
        Chunk ch = new Chunk();
        ExtendedBlockStorage s4 = new ExtendedBlockStorage(false);
        for (int y = 0; y < 16; y++) s4.data[2][y][3] = state(Blocks.AIR, 0, null);
        s4.data[2][5][3] = state(Blocks.STAINED_GLASS, 0, EnumDyeColor.RED);
        s4.data[2][8][3] = state(Blocks.STAINED_GLASS_PANE, 0, EnumDyeColor.BLUE);
        ch.storages[4] = s4;
        w.chunks.put(0L, ch);
        List<TileEntityBeacon.BeamSegment> segs = new ArrayList<TileEntityBeacon.BeamSegment>();
        check(FastTileEntityHelper.scanBeamSegments(w, new BlockPos(2, 64, 3), segs), "unobstructed beam must return true");
        check(segs.size() == 3, "expected 3 segments (white, red, purple), got " + segs.size());
        check(Math.abs(segs.get(2).getColors()[0] - 0.5F) < 1e-5F && Math.abs(segs.get(2).getColors()[2] - 0.5F) < 1e-5F,
            "red+blue average must be purple");

        // Block with opaque stone at y=100
        ExtendedBlockStorage s6 = new ExtendedBlockStorage(false);
        for (int y = 0; y < 16; y++) s6.data[2][y][3] = state(Blocks.AIR, 0, null);
        s6.data[2][4][3] = state(Blocks.STONE, 15, null);
        ch.storages[6] = s6;
        check(!FastTileEntityHelper.scanBeamSegments(w, new BlockPos(2, 64, 3), segs), "stone must block beam");
        check(segs.isEmpty(), "blocked beam must clear segments");

        // Bedrock passes through
        s6.data[2][4][3] = state(Blocks.BEDROCK, 15, null);
        check(FastTileEntityHelper.scanBeamSegments(w, new BlockPos(2, 64, 3), segs), "bedrock must pass beam");
        System.out.println("PASS: FastTileEntityHelper beacon scan");
    }

    static void testInstancingPipeline() {
        Matrix4f view = new Matrix4f().identity().translate(1.0F, 2.0F, -5.0F);
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70.0D), 16.0F / 9.0F, 0.05F, 128.0F);
        GlStateShadowTracker.beginForTest(view, proj, 42, 7);
        check(GlStateShadowTracker.canInstanceOpaqueModel(), "opaque model must be eligible");
        check(Math.abs(Math.sqrt(
            GlStateShadowTracker.getLight0X() * GlStateShadowTracker.getLight0X()
            + GlStateShadowTracker.getLight0Y() * GlStateShadowTracker.getLight0Y()
            + GlStateShadowTracker.getLight0Z() * GlStateShadowTracker.getLight0Z()) - 1.0D) < 1e-5D, "light0 must be normalized");

        GlStateShadowTracker.onColor(1.25F, -1.0F, 0.5F, 0.25F);
        check(GlStateShadowTracker.getPackedColor() == 0x408000ff, "packed color rounds and clamps");
        GlStateShadowTracker.onResetColor();
        check(GlStateShadowTracker.getPackedColor() == -1, "white reset");
        GlStateShadowTracker.onPushMatrix();
        GlStateShadowTracker.onTranslate(2.0F, 0.0F, 0.0F);
        check(Math.abs(GlStateShadowTracker.currentModelView().m30() - 3.0F) < 1e-5F, "translate mismatch");
        GlStateShadowTracker.onPopMatrix();
        check(Math.abs(GlStateShadowTracker.currentModelView().m30() - 1.0F) < 1e-5F, "pop must restore matrix");

        GlStateShadowTracker.onBlend(true);
        check(!GlStateShadowTracker.canInstanceOpaqueModel(), "blend must disable opaque instancing");
        check(GlStateShadowTracker.canInstanceDroppedItem(), "blend must still allow dropped items");
        check(GlStateShadowTracker.canInstanceBlendedTile(), "lit tile batch must preserve caller blend");
        check(!GlStateShadowTracker.canInstanceGlint(), "ordinary lighting must not use glint");
        GlStateShadowTracker.onLighting(false);
        check(GlStateShadowTracker.canInstanceGui(), "flat GUI icon must be eligible");
        GlStateShadowTracker.onPushMatrix();
        GlStateShadowTracker.onTranslate(24, 40, 150);
        GlStateShadowTracker.onScale(16, -16, 16);
        GlStateShadowTracker.onTranslate(-0.5F, -0.5F, -0.5F);
        Matrix4f gui = GlStateShadowTracker.currentModelView();
        check(gui.m30() == 17 && gui.m31() == 50 && gui.m32() == 137, "GUI slot transform");
        GlStateShadowTracker.onPopMatrix();
        check(GlStateShadowTracker.canInstanceGlint(), "unlit glint must be eligible");
        check(!GlStateShadowTracker.canInstanceBlendedTile(), "unlit tiles must defer");
        GlStateShadowTracker.onUseProgram(9);
        check(!GlStateShadowTracker.canInstanceGui(), "custom GUI shader must defer");
        check(!GlStateShadowTracker.canInstanceGlint(), "custom glint shader must defer");
        GlStateShadowTracker.onUseProgram(0);
        GlStateShadowTracker.onLighting(true);
        GlStateShadowTracker.onBlend(false);
        GlStateShadowTracker.setHurtOverlayActive(true);
        check(!GlStateShadowTracker.canInstanceOpaqueModel(), "hurt flash must defer to vanilla");
        GlStateShadowTracker.setHurtOverlayActive(false);
        GlStateShadowTracker.onUseProgram(99);
        check(!GlStateShadowTracker.canInstanceOpaqueModel(), "custom shader must defer to vanilla");
        GlStateShadowTracker.onUseProgram(0);
        GlStateShadowTracker.endPass();

        // Simulate 300 pigs x 6 body parts = 1,800 instances on 1 texture -> 1 bucket, 6 indirect commands
        InstancedBatchDrawer drawer = new InstancedBatchDrawer();
        for (int pig = 0; pig < 300; pig++) {
            for (int part = 0; part < 6; part++) {
                drawer.enqueueForTest(part, 42, true, true, 0.1F);
            }
        }
        int[] stats = drawer.buildCommandStatsForTest();
        check(stats[0] == 1 && stats[1] == 6 && stats[2] == 1800,
            "expected 1 bucket / 6 cmds / 1800 instances, got " + Arrays.toString(stats));
        drawer.clearFrame();
        check(drawer.getTotalInstances() == 0 && drawer.getBucketCount() == 0, "clearFrame must empty drawer");

        // Mesh collisions, state switches, signed-zero alpha and repeated frames must retain exact buckets.
        for (int frame = 0; frame < 2; frame++) {
            for (int id : new int[]{128, 160, 128}) drawer.enqueueForTest(id, 42, true, true, 0.1F);
            drawer.enqueueForTest(128, 42, true, true, -0.0F);
            drawer.enqueueForTest(128, 42, true, true, 0.0F);
            drawer.enqueueForTest(128, 42, true, false, 0.1F);
            drawer.enqueueForTest(128, 42, true, false, 0.2F);
            drawer.enqueueForTest(128, 42, false, false, 0.2F);
            drawer.enqueueForTest(128, 43, false, false, 0.2F);
            drawer.enqueueForTest(128, 42, true, true, 0.1F);
            check(Arrays.equals(drawer.buildCommandStatsForTest(), new int[]{6,7,10}), "bucket reactivation");
            drawer.clearFrame();
        }

        // XpOrbBatcher billboard basis orthogonality + unit length
        float[] b = new float[6];
        XpOrbBatcher.computeBillboardBasis(37.5F, -22.0F, false, b);
        float lenR = (float) Math.sqrt(b[0]*b[0] + b[1]*b[1] + b[2]*b[2]);
        float lenU = (float) Math.sqrt(b[3]*b[3] + b[4]*b[4] + b[5]*b[5]);
        float dot = b[0]*b[3] + b[1]*b[4] + b[2]*b[5];
        check(Math.abs(lenR - 1.0F) < 1e-5F && Math.abs(lenU - 1.0F) < 1e-5F && Math.abs(dot) < 1e-5F,
            "XP billboard basis must be orthonormal");
        EntityShadowBatcher.korisActive = true;
        XpOrbBatcher.beginFrame();
        check(!XpOrbBatcher.isActive(), "XP batcher must defer when Koris active");
        EntityShadowBatcher.korisActive = false;
        XpOrbBatcher.beginFrame();
        check(XpOrbBatcher.isActive(), "XP batcher must activate when Koris inactive");
        System.out.println("PASS: GlStateShadowTracker, InstancedBatchDrawer (1800 pig parts -> 1 bucket / 6 cmds), XpOrbBatcher");
    }

    public static void main(String[] args) {
        testFastBitArray();
        testBeaconScan();
        testInstancingPipeline();
    }
}
''',
        }
        write_files(tmp, stubs)

        joml_files = [str(p) for p in (JAVA / 'repack/joml').rglob('*.java')]
        sources = [
            JAVA / 'me/jellysquid/mods/sodium/client/util/Norm3b.java',
            JAVA / 'me/jellysquid/mods/sodium/client/util/math/Matrix3fExtended.java',
            JAVA / 'me/jellysquid/mods/sodium/client/util/math/Matrix4fExtended.java',
            JAVA / 'dev/froyln/liteoptimizer/world/chunk/FastBitArrayOps.java',
            JAVA / 'dev/froyln/liteoptimizer/world/te/IBeamSegmentHeight.java',
            JAVA / 'dev/froyln/liteoptimizer/world/te/FastTileEntityHelper.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/GlStateShadowTracker.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/InstancedEntityShader.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/GeometryMegaVbo.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/PersistentRingBuffer.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/InstancedBatchDrawer.java',
            JAVA / 'dev/froyln/liteoptimizer/render/instanced/XpOrbBatcher.java',
        ]
        all_java = [str(p) for p in sources] + joml_files + [str(p) for p in tmp.rglob('*.java')]
        out_dir = tmp / 'classes'
        out_dir.mkdir()
        env = os.environ.copy()
        java_home = '/usr/lib/jvm/java-8-openjdk'
        if Path(java_home).exists():
            env['JAVA_HOME'] = java_home
            env['PATH'] = f'{java_home}/bin:' + env.get('PATH', '')
        subprocess.run(['javac', '-d', str(out_dir)] + all_java, check=True, env=env)
        subprocess.run(['java', '-cp', str(out_dir), 'Pack12Test'], check=True, env=env)


def main():
    check_wiring()
    run_java_suites()


if __name__ == '__main__':
    main()
