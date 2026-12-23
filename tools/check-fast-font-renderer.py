#!/usr/bin/env python3
"""Verify FastFontBatcher and FontRendererMixin against Java 8 stubs."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
SOURCES = [
    JAVA / 'dev/froyln/liteoptimizer/render/FastFontBatcher.java',
    JAVA / 'dev/froyln/liteoptimizer/mixin/render/fast_font_renderer/FontRendererMixin.java',
]

STUBS = {
    'org.lwjgl.opengl.GL11': 'public class GL11 { public static final int GL_QUADS = 7; }',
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
        public class CallbackInfo {
            public boolean cancelled;
            public CallbackInfo(boolean c) {}
            public void cancel() { cancelled = true; }
        }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> extends CallbackInfo {
            public T value;
            public CallbackInfoReturnable(boolean c) { super(c); }
            public void setReturnValue(T v) { value = v; cancelled = true; }
        }
    ''',
    'net.minecraft.util.ResourceLocation': '''
        public class ResourceLocation {
            public final String path;
            public ResourceLocation(String path) { this.path = path; }
            public String toString() { return path; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        public class VertexFormat {
            public final String name;
            public VertexFormat(String name) { this.name = name; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        public class DefaultVertexFormats {
            public static final VertexFormat POSITION_TEX_COLOR = new VertexFormat("PTC");
            public static final VertexFormat POSITION_COLOR = new VertexFormat("PC");
        }
    ''',
    'net.minecraft.client.renderer.texture.TextureManager': '''
        import java.util.*;
        import net.minecraft.util.ResourceLocation;
        public class TextureManager {
            public final List<String> binds = new ArrayList<>();
            public void bindTexture(ResourceLocation loc) { binds.add(loc.path); }
        }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        import java.util.*;
        public class GlStateManager {
            public static final List<String> events = new ArrayList<>();
            public static float lastR, lastG, lastB, lastA;
            public static int colorCalls;
            public static void enableAlpha() {}
            public static void enableTexture2D() { events.add("tex:on"); }
            public static void disableTexture2D() { events.add("tex:off"); }
            public static void color(float r, float g, float b, float a) {
                lastR = r; lastG = g; lastB = b; lastA = a; colorCalls++;
                events.add(String.format(java.util.Locale.ROOT, "color:%.2f,%.2f,%.2f,%.2f", r, g, b, a));
            }
            public static void resetColor() { lastR = lastG = lastB = lastA = -1.0F; events.add("reset"); }
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        import java.util.*;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            public static class Vertex {
                public final double x, y, z;
                public double u, v;
                public int r, g, b, a;
                public Vertex(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
            }
            public static boolean throwOnNextPos;
            public boolean drawing;
            public int mode;
            public VertexFormat format;
            public final List<Vertex> vertices = new ArrayList<>();
            private Vertex cur;
            public BufferBuilder(int init) {}
            public void begin(int mode, VertexFormat fmt) {
                if (drawing) throw new IllegalStateException("Already building!");
                drawing = true; this.mode = mode; this.format = fmt; vertices.clear();
            }
            public BufferBuilder pos(double x, double y, double z) {
                if (throwOnNextPos) {
                    throwOnNextPos = false;
                    throw new RuntimeException("decor boom");
                }
                cur = new Vertex(x, y, z);
                return this;
            }
            public BufferBuilder tex(double u, double v) { cur.u = u; cur.v = v; return this; }
            public BufferBuilder color(int r, int g, int b, int a) {
                cur.r = r; cur.g = g; cur.b = b; cur.a = a; return this;
            }
            public void endVertex() { vertices.add(cur); cur = null; }
            public void finishDrawing() {
                if (!drawing) throw new IllegalStateException("Not building!");
                drawing = false;
            }
            public void reset() { vertices.clear(); }
        }
    ''',
    'net.minecraft.client.renderer.WorldVertexBufferUploader': '''
        import java.util.*;
        import net.minecraft.client.renderer.*;
        public class WorldVertexBufferUploader {
            public static final List<String> draws = new ArrayList<>();
            public static final List<List<BufferBuilder.Vertex>> drawVerts = new ArrayList<>();
            public void draw(BufferBuilder buf) {
                if (buf.vertices.isEmpty()) throw new AssertionError("empty draw");
                draws.add(buf.format.name + ":" + buf.vertices.size());
                drawVerts.add(new ArrayList<>(buf.vertices));
                GlStateManager.events.add("draw:" + buf.format.name + ":" + buf.vertices.size());
                GlStateManager.resetColor();
                buf.reset();
            }
        }
    ''',
    'net.minecraft.client.gui.FontRenderer': '''
        import java.util.Random;
        import net.minecraft.client.renderer.texture.TextureManager;
        import net.minecraft.util.ResourceLocation;
        public class FontRenderer {
            public final int[] charWidth = new int[256];
            public final byte[] glyphWidth = new byte[65536];
            public final int[] colorCode = new int[32];
            public final ResourceLocation locationFontTexture = new ResourceLocation("ascii.png");
            public final TextureManager renderEngine = new TextureManager();
            public int FONT_HEIGHT = 9;
            public Random fontRandom = new Random(0);
            public float posX, posY;
            public boolean unicodeFlag;
            public float red, blue, green, alpha;
            public int textColor;
            public boolean randomStyle, boldStyle, italicStyle, underlineStyle, strikethroughStyle;
            public int vanillaCalls;
            public FontRenderer() {
                for (int i = 0; i < 256; i++) charWidth[i] = 6;
                charWidth[32] = 4;
                charWidth[dev.froyln.liteoptimizer.render.FastFontBatcher.glyphIndex('i')] = 2;
                for (int i = 0; i < 32; i++) colorCode[i] = (i < 16) ? 0x112233 + i : 0x04080c + i;
                glyphWidth['\\u4e2d'] = (byte) 0x0f;
                glyphWidth['\\u0100'] = (byte) 0x1e;
            }
            protected void loadGlyphTexture(int page) {
                renderEngine.bindTexture(new ResourceLocation("unicode_" + page + ".png"));
            }
            protected void resetStyles() {
                randomStyle = boldStyle = italicStyle = underlineStyle = strikethroughStyle = false;
            }
            protected int renderString(String text, float x, float y, int color, boolean shadow) {
                if (text == null) return 0;
                if ((color & -67108864) == 0) color |= -16777216;
                if (shadow) color = (color & 16579836) >> 2 | color & -16777216;
                red = (float)(color >> 16 & 255) / 255.0F;
                blue = (float)(color >> 8 & 255) / 255.0F; // green in stable_39
                green = (float)(color & 255) / 255.0F;     // blue in stable_39
                alpha = (float)(color >> 24 & 255) / 255.0F;
                net.minecraft.client.renderer.GlStateManager.color(red, blue, green, alpha);
                posX = x; posY = y;
                renderStringAtPos(text, shadow);
                return (int) posX;
            }
            protected void renderStringAtPos(String text, boolean shadow) { vanillaCalls++; }
            public int getCharWidth(char c) {
                if (c == ' ') return 4;
                int i = dev.froyln.liteoptimizer.render.FastFontBatcher.GLYPH_CHARS.indexOf(c);
                return i >= 0 && !unicodeFlag ? charWidth[i] : 6;
            }
        }
    ''',
    'fixture.FontCheck': '''
        import java.lang.reflect.*;
        import java.util.*;
        import dev.froyln.liteoptimizer.render.FastFontBatcher;
        import dev.froyln.liteoptimizer.mixin.render.fast_font_renderer.FontRendererMixin;
        import net.minecraft.client.gui.FontRenderer;
        import net.minecraft.client.renderer.*;
        import org.spongepowered.asm.mixin.injection.callback.*;

        public class FontCheck {
            static void eq(String msg, Object exp, Object got) {
                if (!Objects.equals(exp, got)) throw new AssertionError(msg + ": expected " + exp + ", got " + got);
            }
            static void clear() {
                GlStateManager.events.clear();
                WorldVertexBufferUploader.draws.clear();
                WorldVertexBufferUploader.drawVerts.clear();
            }
            public static void main(String[] args) throws Exception {
                // 1. Exact glyphIndex parity for all 65,536 chars
                for (int c = 0; c < 65536; c++) {
                    int exp = FastFontBatcher.GLYPH_CHARS.indexOf((char) c);
                    int got = FastFontBatcher.glyphIndex((char) c);
                    if (exp != got) throw new AssertionError("glyphIndex mismatch at " + c + ": " + exp + " vs " + got);
                }
                eq("null char maps to 25", 25, FastFontBatcher.glyphIndex('\\u0000'));
                eq("cell 127 canonicalizes to 25", 25, FastFontBatcher.glyphIndex(FastFontBatcher.GLYPH_CHARS.charAt(127)));
                eq("GLYPH_CHARS length", 256, FastFontBatcher.GLYPH_CHARS.length());

                // 2. Exact formatCodeIndex parity for all 65,536 chars
                String fmt = "0123456789abcdefklmnor";
                for (int c = 0; c < 65536; c++) {
                    int exp = fmt.indexOf(String.valueOf((char) c).toLowerCase(Locale.ROOT).charAt(0));
                    int got = FastFontBatcher.formatCodeIndex((char) c);
                    if (exp != got) throw new AssertionError("formatCodeIndex mismatch at " + c + ": " + exp + " vs " + got);
                }

                // 3. Batching: shadow + foreground in a single draw when same page & no decorations
                FontRenderer fr = new FontRenderer();
                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 1, 1, 6, false, 63, 63, 63, 255);
                FastFontBatcher.emitDefaultChar(34, 7, 1, 6, false, 63, 63, 63, 255);
                FastFontBatcher.flushPassEnd();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.emitDefaultChar(34, 6, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.flushPassEnd();
                FastFontBatcher.setCurrentColor(1.0F, 0.5F, 0.25F, 1.0F);
                FastFontBatcher.endScope();
                eq("single draw for shadow+fg", Collections.singletonList("PTC:16"), WorldVertexBufferUploader.draws);
                eq("single texture bind", Collections.singletonList("ascii.png"), fr.renderEngine.binds);
                eq("restored color after flush", 1.0F, GlStateManager.lastR);
                eq("restored G after flush", 0.5F, GlStateManager.lastG);
                eq("restored B after flush", 0.25F, GlStateManager.lastB);

                // 4. Decoration ordering: shadow glyphs -> shadow decorations -> fg glyphs -> fg decorations
                clear();
                fr.renderEngine.binds.clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 1, 1, 6, false, 63, 63, 63, 255);
                FastFontBatcher.queueDecoration(1, 10, 7, 9, 63, 63, 63, 255);
                FastFontBatcher.flushPassEnd();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.queueDecoration(0, 9, 6, 8, 255, 255, 255, 255);
                FastFontBatcher.flushPassEnd();
                FastFontBatcher.endScope();
                eq("shadow/fg decoration draw order",
                    Arrays.asList("PTC:4", "PC:4", "PTC:4", "PC:4"), WorldVertexBufferUploader.draws);

                // 5. Texture page switch flushes prior quads
                clear();
                fr.renderEngine.binds.clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.ensureUnicodePage(0x4e, fr.renderEngine, () -> fr.renderEngine.bindTexture(new net.minecraft.util.ResourceLocation("u_4e.png")));
                FastFontBatcher.emitUnicodeChar('\\u4e2d', (byte) 0x0f, 6, 0, false, 255, 255, 255, 255);
                FastFontBatcher.ensureUnicodePage(0x01, fr.renderEngine, () -> fr.renderEngine.bindTexture(new net.minecraft.util.ResourceLocation("u_01.png")));
                FastFontBatcher.emitUnicodeChar('\\u0100', (byte) 0x1e, 14, 0, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("page switch draws", Arrays.asList("PTC:4", "PTC:4", "PTC:4"), WorldVertexBufferUploader.draws);
                eq("page switch binds", Arrays.asList("ascii.png", "u_4e.png", "u_01.png"), fr.renderEngine.binds);

                // 6. Abort cleans up without throwing or leaking
                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.abortScope();
                eq("abort emitted no draw", Collections.emptyList(), WorldVertexBufferUploader.draws);
                // Next scope works cleanly
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                float adv = FastFontBatcher.emitUnicodeChar('\\u0100', (byte) 0x1e, 0, 0, true, 10, 20, 30, 255);
                FastFontBatcher.endScope();
                eq("unicode advance", (15.0F - 1.0F) / 2.0F + 1.0F, adv);
                eq("post-abort draw", Collections.singletonList("PTC:4"), WorldVertexBufferUploader.draws);

                // 7. Zero-width unicode glyph emits nothing
                clear();
                FastFontBatcher.beginScope();
                float zadv = FastFontBatcher.emitUnicodeChar('\\u0500', (byte) 0, 0, 0, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("zero-width advance", 0.0F, zadv);
                eq("zero-width no draw", Collections.emptyList(), WorldVertexBufferUploader.draws);

                // 8. Base color sync prevents stale color restore on plain strings & dropShadow passes
                clear();
                GlStateManager.colorCalls = 0;
                FastFontBatcher.beginScope();
                FastFontBatcher.setCurrentColor(1.0F, 0.33F, 0.33F, 1.0F);
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 84, 84, 255);
                FastFontBatcher.endScope();
                eq("formatted string restores red", 1.0F, GlStateManager.lastR);
                eq("formatted string restores red G", 0.33F, GlStateManager.lastG);

                clear();
                GlStateManager.colorCalls = 0;
                FastFontBatcher.beginScope();
                FastFontBatcher.setBaseColor(0.25F, 0.50F, 0.75F, 1.0F);
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 64, 128, 191, 255);
                FastFontBatcher.endScope();
                eq("plain string restores base R", 0.25F, GlStateManager.lastR);
                eq("plain string restores base G", 0.50F, GlStateManager.lastG);
                eq("plain string restores base B", 0.75F, GlStateManager.lastB);
                eq("plain string restores base A", 1.0F, GlStateManager.lastA);

                clear();
                GlStateManager.colorCalls = 0;
                FastFontBatcher.beginScope();
                FastFontBatcher.beginScope();
                FastFontBatcher.setBaseColor(0.25F, 0.25F, 0.25F, 1.0F);
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 1, 1, 6, false, 64, 64, 64, 255);
                FastFontBatcher.endScope();
                FastFontBatcher.beginScope();
                FastFontBatcher.setBaseColor(1.0F, 1.0F, 1.0F, 1.0F);
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                FastFontBatcher.endScope();
                eq("dropShadow scope restores fg R", 1.0F, GlStateManager.lastR);
                eq("dropShadow scope restores fg G", 1.0F, GlStateManager.lastG);
                eq("dropShadow scope restores fg B", 1.0F, GlStateManager.lastB);
                eq("dropShadow scope restores fg A", 1.0F, GlStateManager.lastA);

                clear();
                GlStateManager.colorCalls = 0;
                FastFontBatcher.beginScope();
                FastFontBatcher.setBaseColor(0.2F, 0.4F, 0.6F, 1.0F);
                FastFontBatcher.endScope();
                eq("empty scope with only setBaseColor makes no color calls", 0, GlStateManager.colorCalls);

                // 9. Zero-alloc Unicode page switch helpers leave page unbound if binding throws
                clear();
                fr.renderEngine.binds.clear();
                FastFontBatcher.beginScope();
                eq("unicode page not active initially", false, FastFontBatcher.isUnicodePageActive(0x4e, fr.renderEngine));
                FastFontBatcher.beginUnicodePageSwitch();
                boolean bindThrew = false;
                try {
                    throw new RuntimeException("bind boom");
                } catch (RuntimeException expected) {
                    bindThrew = true;
                }
                eq("simulated bind throw", true, bindThrew);
                eq("unicode page stays unbound after throw", false, FastFontBatcher.isUnicodePageActive(0x4e, fr.renderEngine));
                FastFontBatcher.beginUnicodePageSwitch();
                fr.renderEngine.bindTexture(new net.minecraft.util.ResourceLocation("u_4e_retry.png"));
                FastFontBatcher.markUnicodePageBound(0x4e, fr.renderEngine);
                eq("unicode page active after mark", true, FastFontBatcher.isUnicodePageActive(0x4e, fr.renderEngine));
                eq("unicode page inactive for other page", false, FastFontBatcher.isUnicodePageActive(0x4f, fr.renderEngine));
                FastFontBatcher.emitUnicodeChar('\\u4e2d', (byte) 0x0f, 0, 0, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("retry unicode draw emitted", Collections.singletonList("PTC:4"), WorldVertexBufferUploader.draws);

                // 10. Exception during flushDecorations() recovers BufferBuilder and re-enables texture2D
                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.queueDecoration(0, 9, 6, 8, 255, 255, 255, 255);
                BufferBuilder.throwOnNextPos = true;
                boolean decorThrew = false;
                try {
                    FastFontBatcher.endScope();
                } catch (RuntimeException expected) {
                    decorThrew = "decor boom".equals(expected.getMessage());
                }
                eq("decor exception propagated", true, decorThrew);
                eq("tex:on ran in finally", true, GlStateManager.events.contains("tex:on"));
                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("buffer recovered after decor throw", Collections.singletonList("PTC:4"), WorldVertexBufferUploader.draws);

                // 11. Decorations remain batched unless next glyph overlaps or text is translucent
                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.queueDecoration(0, 4, 6.0F, 3, 255, 255, 255, 255);
                FastFontBatcher.flushDecorationsIfOverlapping(6.0F, 255);
                FastFontBatcher.emitDefaultChar(34, 6, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.queueDecoration(6, 4, 12.0F, 3, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("non-overlapping opaque decorations stay batched", Arrays.asList("PTC:8", "PC:8"), WorldVertexBufferUploader.draws);

                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 5, false, 255, 255, 255, 255);
                FastFontBatcher.queueDecoration(0, 4, 5.5F, 3, 255, 255, 255, 255);
                FastFontBatcher.flushDecorationsIfOverlapping(5.0F, 255);
                FastFontBatcher.emitDefaultChar(34, 5, 0, 6, false, 255, 255, 255, 255);
                FastFontBatcher.endScope();
                eq("overlapping decoration flushes before next glyph", Arrays.asList("PTC:4", "PC:4", "PTC:4"), WorldVertexBufferUploader.draws);

                clear();
                FastFontBatcher.beginScope();
                FastFontBatcher.ensureDefaultPage(fr.renderEngine, fr.locationFontTexture);
                FastFontBatcher.emitDefaultChar(33, 0, 0, 6, false, 255, 255, 255, 128);
                FastFontBatcher.queueDecoration(0, 4, 6.0F, 3, 255, 255, 255, 128);
                FastFontBatcher.flushDecorationsIfOverlapping(6.0F, 128);
                FastFontBatcher.emitDefaultChar(34, 6, 0, 6, false, 255, 255, 255, 128);
                FastFontBatcher.endScope();
                eq("translucent decoration flushes before next glyph", Arrays.asList("PTC:4", "PC:4", "PTC:4"), WorldVertexBufferUploader.draws);

                // 12. Check Mixin hooks compile cleanly & target FontRenderer
                if (FontRendererMixin.class.getAnnotation(org.spongepowered.asm.mixin.Mixin.class).value()[0] != FontRenderer.class) {
                    throw new AssertionError("wrong mixin target");
                }
                System.out.println("fast_font_renderer: OK");
            }
        }
    ''',
}


def main():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    assert 'render.fast_font_renderer.FontRendererMixin' in config['client']
    mixin_src = (JAVA / 'dev/froyln/liteoptimizer/mixin/render/fast_font_renderer/FontRendererMixin.java').read_text(encoding='utf-8')
    assert '->' not in mixin_src, 'FontRendererMixin must not allocate capturing lambdas'
    rand_start = mixin_src.index('if (this.randomStyle && glyphIdx != -1)')
    rand_block = mixin_src[rand_start:mixin_src.index('float offset =', rand_start)]
    assert 'c = replacement;' in rand_block and 'glyphIdx = FastFontBatcher.glyphIndex(c);' in rand_block[rand_block.index('c = replacement;'):], (
        'FontRendererMixin must re-canonicalize glyphIdx after randomStyle replacement'
    )
    with tempfile.TemporaryDirectory(prefix='fast-font-') as tmp:
        work = Path(tmp)
        sources = list(SOURCES)
        for name, decl in STUBS.items():
            p = work / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(p)
        subprocess.run(['javac', '-proc:none', '-source', '8', '-target', '8', '-d', work, *sources], check=True)
        res = subprocess.run(['java', '-ea', '-cp', work, 'fixture.FontCheck'], capture_output=True, text=True)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, file=sys.stderr, end='')
        return res.returncode


if __name__ == '__main__':
    raise SystemExit(main())
