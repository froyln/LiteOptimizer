#!/usr/bin/env python3
"""Verify ItemModelVbos caching, display-list bypass, empty models, error cleanup, and reload clear."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
SOURCES = [
    JAVA / 'dev/froyln/liteoptimizer/render/ItemModelVbos.java',
    JAVA / 'dev/froyln/liteoptimizer/render/BlockModelLists.java',
    JAVA / 'dev/froyln/liteoptimizer/mixin/render/item_model_vbos/RenderItemVboMixin.java',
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
            public static final int GL_COMPILE = 4864;
            public static void glNormalPointer(int t, int s, long o) {}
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
    'net.minecraft.block.state.IBlockState': 'public interface IBlockState {}',
    'net.minecraft.client.resources.IResourceManager': 'public interface IResourceManager {}',
    'net.minecraft.util.math.Vec3i': '''
        public class Vec3i {
            public final int x, y, z;
            public Vec3i(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
        }
    ''',
    'net.minecraft.util.EnumFacing': '''
        import net.minecraft.util.math.Vec3i;
        public enum EnumFacing {
            DOWN(0,-1,0), UP(0,1,0), NORTH(0,0,-1), SOUTH(0,0,1), WEST(-1,0,0), EAST(1,0,0);
            private final Vec3i vec;
            EnumFacing(int x, int y, int z) { this.vec = new Vec3i(x, y, z); }
            public Vec3i getDirectionVec() { return vec; }
        }
    ''',
    'net.minecraft.item.ItemStack': '''
        public class ItemStack {
            public static final ItemStack EMPTY = new ItemStack(true);
            private final boolean empty;
            public ItemStack(boolean empty) { this.empty = empty; }
            public boolean isEmpty() { return empty; }
        }
    ''',
    'net.minecraft.client.renderer.EntityRenderer': 'public class EntityRenderer { public static boolean anaglyphEnable; }',
    'net.minecraft.client.renderer.texture.TextureUtil': 'public class TextureUtil { public static int anaglyphColor(int c) { return c ^ 0x001100; } }',
    'net.minecraft.client.renderer.color.ItemColors': '''
        import net.minecraft.item.ItemStack;
        public class ItemColors { public int colorMultiplier(ItemStack s, int i) { return 0x102030 + i; } }
    ''',
    'net.minecraft.client.renderer.RenderItem': 'public class RenderItem {}',
    'net.minecraft.client.renderer.Tessellator': '''
        public class Tessellator { public BufferBuilder getBuffer() { return null; } public void draw() {} }
    ''',
    'net.minecraft.client.renderer.GLAllocation': '''
        public class GLAllocation {
            public static int generateDisplayLists(int n) { return 1; }
            public static void deleteDisplayLists(int id) {}
        }
    ''',
    'net.minecraft.client.renderer.OpenGlHelper': '''
        public class OpenGlHelper {
            public static boolean vbo = true;
            public static int defaultTexUnit = 33984;
            public static boolean useVbo() { return vbo; }
            public static void setClientActiveTexture(int unit) {}
        }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        public class GlStateManager {
            public static void glNewList(int id, int mode) {}
            public static void glEndList() {}
            public static void callList(int id) {}
            public static void resetColor() {}
            public static void glVertexPointer(int c, int t, int s, int o) {}
            public static void glTexCoordPointer(int c, int t, int s, int o) {}
            public static void glColorPointer(int c, int t, int s, int o) {}
            public static void glEnableClientState(int cap) {}
            public static void glDisableClientState(int cap) {}
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        public class VertexFormat {
            public int getSize() { return 28; }
            public int getColorOffset() { return 12; }
            public int getUvOffsetById(int i) { return 16; }
            public int getNormalOffset() { return 24; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        public class DefaultVertexFormats { public static final VertexFormat ITEM = new VertexFormat(); }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        import java.nio.ByteBuffer;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            private boolean drawing;
            private int verts;
            public BufferBuilder(int size) {}
            public void begin(int mode, VertexFormat fmt) { if (drawing) throw new IllegalStateException(); drawing = true; verts = 0; }
            public void addVertexData(int[] data) { verts += data.length / 7; }
            public void putColor4(int c) {}
            public void putNormal(float x, float y, float z) {}
            public int getVertexCount() { return verts; }
            public void finishDrawing() { if (!drawing) throw new IllegalStateException(); drawing = false; }
            public ByteBuffer getByteBuffer() { return ByteBuffer.allocate(verts * 28); }
            public void reset() { verts = 0; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexBuffer': '''
        import java.nio.ByteBuffer;
        public class VertexBuffer {
            public static int created, uploads, draws, deletes, live;
            private boolean deleted;
            public VertexBuffer(VertexFormat fmt) { created++; live++; }
            public void bindBuffer() {}
            public void unbindBuffer() {}
            public void bufferData(ByteBuffer buf) { uploads++; }
            public void drawArrays(int mode) { draws++; }
            public void deleteGlBuffers() { if (!deleted) { deleted = true; deletes++; live--; } }
        }
    ''',
    'net.minecraft.client.renderer.block.model.BakedQuad': '''
        import net.minecraft.util.EnumFacing;
        public class BakedQuad {
            private final int[] data;
            private final int tint;
            private final EnumFacing face;
            public BakedQuad(int tint, EnumFacing face) { this.data = new int[28]; this.tint = tint; this.face = face; }
            public int[] getVertexData() { return data; }
            public boolean hasTintIndex() { return tint >= 0; }
            public int getTintIndex() { return tint; }
            public EnumFacing getFace() { return face; }
        }
    ''',
    'net.minecraft.client.renderer.block.model.IBakedModel': '''
        import java.util.List;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.EnumFacing;
        public interface IBakedModel { List<BakedQuad> getQuads(IBlockState s, EnumFacing f, long seed); }
    ''',
    'net.minecraft.client.renderer.block.model.SimpleBakedModel': '''
        import java.util.*;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.EnumFacing;
        public class SimpleBakedModel implements IBakedModel {
            private final List<BakedQuad> quads;
            public SimpleBakedModel(BakedQuad... quads) { this.quads = Arrays.asList(quads); }
            public List<BakedQuad> getQuads(IBlockState s, EnumFacing f, long seed) {
                return f == null ? quads : Collections.emptyList();
            }
        }
    ''',
    'fixture.VboCheck': '''
        import java.util.*;
        import dev.froyln.liteoptimizer.render.*;
        import net.minecraft.client.renderer.*;
        import net.minecraft.client.renderer.block.model.*;
        import net.minecraft.client.renderer.color.ItemColors;
        import net.minecraft.client.renderer.vertex.VertexBuffer;
        import net.minecraft.item.ItemStack;
        import net.minecraft.util.EnumFacing;
        public class VboCheck {
            static void eq(String msg, int exp, int got) {
                if (exp != got) throw new AssertionError(msg + ": expected " + exp + ", got " + got);
            }
            static void eqB(String msg, boolean exp, boolean got) {
                if (exp != got) throw new AssertionError(msg + ": expected " + exp + ", got " + got);
            }
            public static void main(String[] args) {
                ItemStack stack = new ItemStack(false);
                ItemColors colors = new ItemColors();

                // 1. Plain + glint caching
                IBakedModel plain = new SimpleBakedModel(new BakedQuad(-1, EnumFacing.UP));
                eqB("plain first", true, ItemModelVbos.render(plain, -1, stack, colors));
                eqB("plain cached", true, ItemModelVbos.render(plain, -1, stack, colors));
                eq("plain 1 upload", 1, VertexBuffer.uploads);
                eq("plain 2 draws", 2, VertexBuffer.draws);
                eqB("glint first", true, ItemModelVbos.render(plain, -8372020, stack, colors));
                eq("glint 2 uploads", 2, VertexBuffer.uploads);

                // 2. Empty model allocates no GL buffer and emits no draw
                IBakedModel empty = new SimpleBakedModel();
                eqB("empty first", true, ItemModelVbos.render(empty, -1, stack, colors));
                eqB("empty second", true, ItemModelVbos.render(empty, -1, stack, colors));
                eq("empty no upload", 2, VertexBuffer.uploads);
                eq("empty no draw", 3, VertexBuffer.draws);

                // 3. Tinted model caches per resolved tint color
                IBakedModel tinted = new SimpleBakedModel(new BakedQuad(0, EnumFacing.NORTH));
                ItemColors varying = new ItemColors() {
                    int val = 0x112233;
                    public int colorMultiplier(ItemStack s, int i) { return val; }
                };
                eqB("tint 1", true, ItemModelVbos.render(tinted, -1, stack, varying));
                eqB("tint 1 hit", true, ItemModelVbos.render(tinted, -1, stack, varying));
                eq("tint hit no extra upload", 3, VertexBuffer.uploads);

                // 4. Rejects non-SimpleBakedModel subclass and custom colors
                IBakedModel custom = new SimpleBakedModel(new BakedQuad(-1, EnumFacing.UP)) {};
                eqB("reject subclass", false, ItemModelVbos.render(custom, -1, stack, colors));
                eqB("reject custom color", false, ItemModelVbos.render(plain, 12345, stack, colors));

                // 5. Bypasses while BlockModelLists is compiling display lists
                BlockModelLists.render(null, plain, 1, 1, 1, 1, () -> {
                    eqB("bypass during display-list compile", false, ItemModelVbos.render(plain, -1, stack, colors));
                });

                // 6. Exception mid-build leaks no VBO and leaves cache clean
                boolean[] fail = {true};
                IBakedModel broken = new SimpleBakedModel(new BakedQuad(-1, EnumFacing.UP) {
                    public int[] getVertexData() {
                        if (fail[0]) throw new RuntimeException("boom");
                        return super.getVertexData();
                    }
                });
                int liveBefore = VertexBuffer.live;
                try {
                    ItemModelVbos.render(broken, -1, stack, colors);
                    throw new AssertionError("expected exception");
                } catch (RuntimeException expected) {}
                eq("no leak on throw", liveBefore, VertexBuffer.live);
                fail[0] = false;
                eqB("retry after throw succeeds", true, ItemModelVbos.render(broken, -1, stack, colors));

                // 7. VBO disabled frees cached VBOs and falls back cleanly; re-enabling rebuilds
                OpenGlHelper.vbo = false;
                eqB("vbo off fallback", false, ItemModelVbos.render(plain, -1, stack, colors));
                eq("vbo off frees live vbos", 0, VertexBuffer.live);
                OpenGlHelper.vbo = true;
                eqB("rebuild after vbo re-enabled", true, ItemModelVbos.render(plain, -1, stack, colors));
                eq("one live vbo after rebuild", 1, VertexBuffer.live);

                // 8. Clear frees all VBOs
                ItemModelVbos.clear();
                eq("all live vbos deleted", 0, VertexBuffer.live);
                System.out.println("item_model_vbos: OK");
            }
        }
    ''',
}


def main():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    assert 'render.item_model_vbos.RenderItemVboMixin' in config['client']
    with tempfile.TemporaryDirectory(prefix='item-model-vbos-') as tmp:
        work = Path(tmp)
        sources = list(SOURCES)
        for name, decl in STUBS.items():
            p = work / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(p)
        subprocess.run(['javac', '-proc:none', '-source', '8', '-target', '8', '-d', work, *sources], check=True)
        res = subprocess.run(['java', '-ea', '-cp', work, 'fixture.VboCheck'], capture_output=True, text=True)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, file=sys.stderr, end='')
        return res.returncode


if __name__ == '__main__':
    raise SystemExit(main())
