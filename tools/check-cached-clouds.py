#!/usr/bin/env python3
"""Verify CachedCloudsRenderer cache hits, invalidation, VBO fallback, and cleanup."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
SOURCES = [
    JAVA / 'dev/froyln/liteoptimizer/render/CachedCloudsRenderer.java',
    JAVA / 'dev/froyln/liteoptimizer/mixin/render/cached_clouds/RenderGlobalCloudsMixin.java',
]

STUBS = {
    'org.lwjgl.opengl.GL11': '''
        public class GL11 {
            public static final int GL_QUADS = 7;
            public static final int GL_FLOAT = 5126;
            public static final int GL_UNSIGNED_BYTE = 5121;
            public static final int GL_BYTE = 5120;
            public static final int GL_VERTEX_ARRAY = 32884;
            public static final int GL_COLOR_ARRAY = 32886;
            public static final int GL_TEXTURE_COORD_ARRAY = 32888;
            public static final int GL_NORMAL_ARRAY = 32885;
            public static final int GL_TEXTURE = 5890;
            public static final int GL_MODELVIEW = 5888;
            public static int currentProgram;
            public static int glGetInteger(int pname) { return currentProgram; }
            public static void glNormalPointer(int t, int s, long o) {}
        }
    ''',
    'org.lwjgl.opengl.GL20': '''
        public class GL20 {
            public static final int GL_CURRENT_PROGRAM = 0x8B8D;
        }
    ''',
    'org.spongepowered.asm.mixin.Mixin': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Mixin { Class<?>[] value(); }
    ''',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '''
        public class CallbackInfo { public void cancel() {} }
    ''',
    'net.minecraft.util.ResourceLocation': 'public class ResourceLocation {}',
    'net.minecraft.client.resources.IResourceManager': 'public interface IResourceManager {}',
    'net.minecraft.client.settings.GameSettings': 'public class GameSettings { public int shouldRenderClouds() { return 2; } }',
    'net.minecraft.client.Minecraft': '''
        public class Minecraft { public net.minecraft.client.multiplayer.WorldClient world; public net.minecraft.client.settings.GameSettings gameSettings; }
    ''',
    'net.minecraft.client.renderer.RenderGlobal': 'public class RenderGlobal {}',
    'net.minecraft.util.math.MathHelper': '''
        public class MathHelper { public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; } }
    ''',
    'net.minecraft.util.math.Vec3d': '''
        public class Vec3d {
            public final double x, y, z;
            public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        }
    ''',
    'net.minecraft.world.WorldProvider': '''
        public class WorldProvider {
            public float cloudHeight = 128.0F;
            public boolean isSurfaceWorld() { return true; }
            public float getCloudHeight() { return cloudHeight; }
        }
    ''',
    'net.minecraft.world.World': '''
        import net.minecraft.util.math.Vec3d;
        public class World {
            public WorldProvider provider = new WorldProvider();
            public Vec3d color = new Vec3d(1.0D, 1.0D, 1.0D);
            public Vec3d getCloudColour(float pt) { return color; }
        }
    ''',
    'net.minecraft.client.multiplayer.WorldClient': 'public class WorldClient extends net.minecraft.world.World {}',
    'net.minecraft.client.renderer.texture.TextureManager': '''
        public class TextureManager { public void bindTexture(net.minecraft.util.ResourceLocation loc) {} }
    ''',
    'net.minecraft.client.renderer.OpenGlHelper': '''
        public class OpenGlHelper {
            public static boolean vbo = true;
            public static boolean openGL21 = true;
            public static int defaultTexUnit = 33984;
            public static boolean useVbo() { return vbo; }
            public static void setClientActiveTexture(int unit) {}
        }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        public class GlStateManager {
            public enum SourceFactor { SRC_ALPHA, ONE }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA, ZERO }
            public static int matrixDepth = 0;
            public static int texMatrixDepth = 0;
            public static int mode = 5888;
            public static boolean maskR, maskG, maskB, maskA;
            public static void disableCull() {}
            public static void enableCull() {}
            public static void enableBlend() {}
            public static void disableBlend() {}
            public static void tryBlendFuncSeparate(SourceFactor a, DestFactor b, SourceFactor c, DestFactor d) {}
            public static void matrixMode(int m) { mode = m; }
            public static void pushMatrix() { if (mode == 5890) texMatrixDepth++; else matrixDepth++; }
            public static void popMatrix() { if (mode == 5890) texMatrixDepth--; else matrixDepth--; }
            public static void translate(float x, float y, float z) {}
            public static void scale(float x, float y, float z) {}
            public static void color(float r, float g, float b, float a) {}
            public static void resetColor() {}
            public static void colorMask(boolean r, boolean g, boolean b, boolean a) { maskR = r; maskG = g; maskB = b; maskA = a; }
            public static void glVertexPointer(int c, int t, int s, int o) {}
            public static void glTexCoordPointer(int c, int t, int s, int o) {}
            public static void glColorPointer(int c, int t, int s, int o) {}
            public static void glEnableClientState(int cap) {}
            public static void glDisableClientState(int cap) {}
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        public class VertexFormat {
            public final int size, texOff, colOff, normOff;
            public VertexFormat(int size, int texOff, int colOff, int normOff) {
                this.size = size; this.texOff = texOff; this.colOff = colOff; this.normOff = normOff;
            }
            public int getSize() { return size; }
            public int getUvOffsetById(int i) { return texOff; }
            public int getColorOffset() { return colOff; }
            public int getNormalOffset() { return normOff; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        public class DefaultVertexFormats {
            public static final VertexFormat POSITION_TEX_COLOR = new VertexFormat(24, 12, 20, -1);
            public static final VertexFormat POSITION_TEX_COLOR_NORMAL = new VertexFormat(28, 12, 20, 24);
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        import java.nio.ByteBuffer;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            private boolean drawing;
            private int verts;
            public BufferBuilder(int size) {}
            public void begin(int mode, VertexFormat fmt) {
                if (drawing) throw new IllegalStateException();
                drawing = true; verts = 0;
            }
            public BufferBuilder pos(double x, double y, double z) { return this; }
            public BufferBuilder tex(double u, double v) { return this; }
            public BufferBuilder color(float r, float g, float b, float a) { return this; }
            public BufferBuilder normal(float x, float y, float z) { return this; }
            public void endVertex() { verts++; }
            public void finishDrawing() { if (!drawing) throw new IllegalStateException(); drawing = false; }
            public ByteBuffer getByteBuffer() { return ByteBuffer.allocate(verts * 4); }
            public void reset() { verts = 0; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexBuffer': '''
        import java.nio.ByteBuffer;
        public class VertexBuffer {
            public static int uploads, draws, deletes, live;
            public static boolean throwOnNextDraw;
            private boolean deleted;
            public VertexBuffer(VertexFormat fmt) { live++; }
            public void bindBuffer() {}
            public void unbindBuffer() {}
            public void bufferData(ByteBuffer buf) { uploads++; }
            public void drawArrays(int mode) {
                if (throwOnNextDraw) {
                    throwOnNextDraw = false;
                    throw new RuntimeException("cloud draw boom");
                }
                draws++;
            }
            public void deleteGlBuffers() { if (!deleted) { deleted = true; deletes++; live--; } }
        }
    ''',
    'fixture.CloudCheck': '''
        import dev.froyln.liteoptimizer.render.CachedCloudsRenderer;
        import net.minecraft.client.renderer.*;
        import net.minecraft.client.renderer.texture.TextureManager;
        import net.minecraft.client.renderer.vertex.VertexBuffer;
        import net.minecraft.util.ResourceLocation;
        import net.minecraft.util.math.Vec3d;
        import net.minecraft.world.World;
        public class CloudCheck {
            static void eq(String msg, int exp, int got) {
                if (exp != got) throw new AssertionError(msg + ": expected " + exp + ", got " + got);
            }
            static void eqB(String msg, boolean exp, boolean got) {
                if (exp != got) throw new AssertionError(msg + ": expected " + exp + ", got " + got);
            }
            public static void main(String[] args) {
                World world = new World();
                TextureManager tm = new TextureManager();
                ResourceLocation tex = new ResourceLocation();

                // VBO disabled -> returns false
                OpenGlHelper.vbo = false;
                eqB("vbo off fallback", false, CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 0, 100, 0));
                eq("no uploads when vbo off", 0, VertexBuffer.uploads);

                // Fancy: initial upload + 2 draws (depth + color)
                OpenGlHelper.vbo = true;
                eqB("fancy render 1", true, CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 0, 100, 0));
                eq("fancy upload 1", 1, VertexBuffer.uploads);
                eq("fancy draws 1", 2, VertexBuffer.draws);
                eq("matrix balanced", 0, GlStateManager.matrixDepth);

                // Sub-cell movement -> cache hit (no re-upload)
                eqB("fancy render 2", true, CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.5F, 2, 2.0, 101, 2.0));
                eq("fancy hit no upload", 1, VertexBuffer.uploads);
                eq("fancy draws 2", 4, VertexBuffer.draws);

                // Cross cloud cell -> rebuild
                CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 13.0, 100, 0);
                eq("fancy cell miss", 2, VertexBuffer.uploads);

                // Cross Y visibility threshold (128 - 133 + 0.33 = -4.67 vs -5.67) -> rebuild
                CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 13.0, 134.0, 0);
                eq("fancy y miss", 3, VertexBuffer.uploads);

                // Color change -> rebuild
                world.color = new Vec3d(0.5D, 0.5D, 0.5D);
                CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 13.0, 134.0, 0);
                eq("fancy color miss", 4, VertexBuffer.uploads);

                // Anaglyph pass 0 masks red off
                CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 0, 13.0, 134.0, 0);
                eqB("anaglyph pass 0 red off", false, GlStateManager.maskR);
                eqB("anaglyph pass 0 green on", true, GlStateManager.maskG);

                // Exception during fancy depth pre-pass restores colorMask and matrix stack
                VertexBuffer.throwOnNextDraw = true;
                boolean threw = false;
                try {
                    CachedCloudsRenderer.render(2, world, tm, tex, 0, 0.0F, 2, 13.0, 134.0, 0);
                } catch (RuntimeException ex) {
                    threw = "cloud draw boom".equals(ex.getMessage());
                }
                eqB("fancy draw exception propagated", true, threw);
                eqB("colorMask R restored", true, GlStateManager.maskR);
                eqB("colorMask G restored", true, GlStateManager.maskG);
                eqB("colorMask B restored", true, GlStateManager.maskB);
                eqB("colorMask A restored", true, GlStateManager.maskA);
                eq("matrix balanced after error", 0, GlStateManager.matrixDepth);

                // Fast clouds: single draw & cache hit across movement
                int before = VertexBuffer.uploads;
                int drawsBefore = VertexBuffer.draws;
                CachedCloudsRenderer.render(1, world, tm, tex, 10, 0.0F, 2, 0, 100, 0);
                eq("fast upload 1", before + 1, VertexBuffer.uploads);
                eq("fast draw 1", drawsBefore + 1, VertexBuffer.draws);
                CachedCloudsRenderer.render(1, world, tm, tex, 99, 0.5F, 2, 500, 110, 500);
                eq("fast hit no upload", before + 1, VertexBuffer.uploads);
                eq("fast draw 2", drawsBefore + 2, VertexBuffer.draws);
                eq("tex matrix balanced", 0, GlStateManager.texMatrixDepth);
                eq("mv matrix balanced", 0, GlStateManager.matrixDepth);

                // Active GLSL shader program -> Fast clouds fall back to vanilla, Fancy clouds still use cached VBO
                org.lwjgl.opengl.GL11.currentProgram = 42;
                int drawsWithShaderBefore = VertexBuffer.draws;
                int uploadsWithShaderBefore = VertexBuffer.uploads;
                eqB("fast clouds fallback with shader", false, CachedCloudsRenderer.render(1, world, tm, tex, 100, 0.0F, 2, 0, 100, 0));
                eq("no upload on fast fallback", uploadsWithShaderBefore, VertexBuffer.uploads);
                eq("no draw on fast fallback", drawsWithShaderBefore, VertexBuffer.draws);
                eqB("fancy clouds stay cached with shader", true, CachedCloudsRenderer.render(2, world, tm, tex, 100, 0.0F, 2, 13.0, 134.0, 0));
                eq("fancy draws with shader", drawsWithShaderBefore + 2, VertexBuffer.draws);
                org.lwjgl.opengl.GL11.currentProgram = 0;

                // Clear deletes both VBOs
                CachedCloudsRenderer.clear();
                eq("all cloud vbos deleted", 0, VertexBuffer.live);
                eq("two vbos deleted", 2, VertexBuffer.deletes);
                System.out.println("cached_clouds: OK");
            }
        }
    ''',
}


def main():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    assert 'render.cached_clouds.RenderGlobalCloudsMixin' in config['client']
    with tempfile.TemporaryDirectory(prefix='cached-clouds-') as tmp:
        work = Path(tmp)
        sources = list(SOURCES)
        for name, decl in STUBS.items():
            p = work / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(p)
        subprocess.run(['javac', '-proc:none', '-source', '8', '-target', '8', '-d', work, *sources], check=True)
        res = subprocess.run(['java', '-ea', '-cp', work, 'fixture.CloudCheck'], capture_output=True, text=True)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, file=sys.stderr, end='')
        return res.returncode


if __name__ == '__main__':
    raise SystemExit(main())
