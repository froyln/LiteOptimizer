package dev.froyln.liteoptimizer.render;

import java.util.Arrays;
import java.util.Locale;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/**
 * Batches {@link FontRenderer} glyph quads and underline/strikethrough decorations into a private
 * {@link BufferBuilder} instead of per-character immediate mode {@code glBegin/glEnd} calls.
 */
public final class FastFontBatcher {
    public static final String GLYPH_CHARS =
        "\u00c0\u00c1\u00c2\u00c8\u00ca\u00cb\u00cd\u00d3\u00d4\u00d5\u00da\u00df\u00e3\u00f5\u011f\u0130"
        + "\u0131\u0152\u0153\u015e\u015f\u0174\u0175\u017e\u0207\u0000\u0000\u0000\u0000\u0000\u0000\u0000"
        + " !\"#$%&'()*+,-./0123456789:;<=>?"
        + "@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_"
        + "`abcdefghijklmnopqrstuvwxyz{|}~\u0000"
        + "\u00c7\u00fc\u00e9\u00e2\u00e4\u00e0\u00e5\u00e7\u00ea\u00eb\u00e8\u00ef\u00ee\u00ec\u00c4\u00c5"
        + "\u00c9\u00e6\u00c6\u00f4\u00f6\u00f2\u00fb\u00f9\u00ff\u00d6\u00dc\u00f8\u00a3\u00d8\u00d7\u0192"
        + "\u00e1\u00ed\u00f3\u00fa\u00f1\u00d1\u00aa\u00ba\u00bf\u00ae\u00ac\u00bd\u00bc\u00a1\u00ab\u00bb"
        + "\u2591\u2592\u2593\u2502\u2524\u2561\u2562\u2556\u2555\u2563\u2551\u2557\u255d\u255c\u255b\u2510"
        + "\u2514\u2534\u252c\u251c\u2500\u253c\u255e\u255f\u255a\u2554\u2569\u2566\u2560\u2550\u256c\u2567"
        + "\u2568\u2564\u2565\u2559\u2558\u2552\u2553\u256b\u256a\u2518\u250c\u2588\u2584\u258c\u2590\u2580"
        + "\u03b1\u03b2\u0393\u03c0\u03a3\u03c3\u03bc\u03c4\u03a6\u0398\u03a9\u03b4\u221e\u2205\u2208\u2229"
        + "\u2261\u00b1\u2265\u2264\u2320\u2321\u00f7\u2248\u00b0\u2219\u00b7\u221a\u207f\u00b2\u25a0\u0000";

    private static final String FORMAT_CODES = "0123456789abcdefklmnor";

    private static final int PAGE_NONE = -2;
    private static final int PAGE_DEFAULT = -1;

    private static final short[] LOW_CHAR_INDEX = new short[256];
    private static final char[] HIGH_KEYS = new char[256];
    private static final short[] HIGH_VALS = new short[256];

    private static final BufferBuilder BUFFER = new BufferBuilder(4096);
    private static final WorldVertexBufferUploader UPLOADER = new WorldVertexBufferUploader();

    private static int scopeDepth;
    private static int boundPage = PAGE_NONE;
    private static boolean hasGlyphQuads;
    private static boolean didFlush;
    private static TextureManager activeTextureManager;
    private static ResourceLocation activeDefaultTexture;
    private static boolean colorDirty;
    private static float lastColorR = 1.0F;
    private static float lastColorG = 1.0F;
    private static float lastColorB = 1.0F;
    private static float lastColorA = 1.0F;

    private static float[] decorCoords = new float[64];
    private static int[] decorColors = new int[64];
    private static int decorCount;
    private static float decorMaxX = Float.NEGATIVE_INFINITY;

    static {
        Arrays.fill(LOW_CHAR_INDEX, (short) -1);
        Arrays.fill(HIGH_VALS, (short) -1);
        for (int i = GLYPH_CHARS.length() - 1; i >= 0; i--) {
            char c = GLYPH_CHARS.charAt(i);
            if (c < 256) {
                LOW_CHAR_INDEX[c] = (short) i;
            } else {
                putHighChar(c, (short) i);
            }
        }
    }

    private static void putHighChar(char c, short index) {
        int slot = (c * 31) & 255;
        while (HIGH_VALS[slot] != -1 && HIGH_KEYS[slot] != c) {
            slot = (slot + 1) & 255;
        }
        HIGH_KEYS[slot] = c;
        HIGH_VALS[slot] = index;
    }

    private FastFontBatcher() {
    }

    /** Exact O(1) equivalent of {@code GLYPH_CHARS.indexOf(ch)} (including {@code '\u0000' -> 25}). */
    public static int glyphIndex(char ch) {
        if (ch < 256) {
            return LOW_CHAR_INDEX[ch];
        }
        int slot = (ch * 31) & 255;
        while (true) {
            short val = HIGH_VALS[slot];
            if (val == -1) {
                return -1;
            }
            if (HIGH_KEYS[slot] == ch) {
                return val;
            }
            slot = (slot + 1) & 255;
        }
    }

    /** Zero-allocation equivalent of vanilla's {@code FORMAT_CODES.indexOf(String.valueOf(c).toLowerCase(Locale.ROOT).charAt(0))}. */
    public static int formatCodeIndex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return 10 + (c - 'a');
        }
        if (c >= 'A' && c <= 'F') {
            return 10 + (c - 'A');
        }
        if (c >= 'k' && c <= 'o') {
            return 16 + (c - 'k');
        }
        if (c >= 'K' && c <= 'O') {
            return 16 + (c - 'K');
        }
        if (c == 'r' || c == 'R') {
            return 21;
        }
        if (c < 128) {
            return -1;
        }
        return FORMAT_CODES.indexOf(String.valueOf(c).toLowerCase(Locale.ROOT).charAt(0));
    }

    public static void beginScope() {
        if (scopeDepth == 0) {
            boundPage = PAGE_NONE;
            hasGlyphQuads = false;
            didFlush = false;
            colorDirty = false;
            decorCount = 0;
            decorMaxX = Float.NEGATIVE_INFINITY;
            activeTextureManager = null;
            activeDefaultTexture = null;
        }
        scopeDepth++;
    }

    public static void setBaseColor(float r, float g, float b, float a) {
        lastColorR = r;
        lastColorG = g;
        lastColorB = b;
        lastColorA = a;
    }

    public static void setCurrentColor(float r, float g, float b, float a) {
        lastColorR = r;
        lastColorG = g;
        lastColorB = b;
        lastColorA = a;
        colorDirty = true;
    }

    public static void flushPassEnd() {
        if (decorCount > 0) {
            flushGlyphs();
            flushDecorations();
        }
    }

    public static void endScope() {
        if (scopeDepth <= 0) {
            return;
        }
        scopeDepth--;
        if (scopeDepth == 0) {
            try {
                flushGlyphs();
                flushDecorations();
                if (didFlush || colorDirty) {
                    GlStateManager.color(lastColorR, lastColorG, lastColorB, lastColorA);
                }
            } finally {
                boundPage = PAGE_NONE;
                activeTextureManager = null;
                activeDefaultTexture = null;
                decorCount = 0;
                decorMaxX = Float.NEGATIVE_INFINITY;
                didFlush = false;
                colorDirty = false;
            }
        }
    }

    public static void abortScope() {
        if (hasGlyphQuads) {
            hasGlyphQuads = false;
            try {
                BUFFER.finishDrawing();
            } catch (IllegalStateException ignored) {
            } finally {
                BUFFER.reset();
            }
        }
        decorCount = 0;
        decorMaxX = Float.NEGATIVE_INFINITY;
        boundPage = PAGE_NONE;
        if (scopeDepth > 0) {
            scopeDepth--;
        }
        if (scopeDepth == 0) {
            activeTextureManager = null;
            activeDefaultTexture = null;
            didFlush = false;
            colorDirty = false;
        }
    }

    public static void ensureDefaultPage(TextureManager textureManager, ResourceLocation defaultTexture) {
        if (boundPage != PAGE_DEFAULT || activeTextureManager != textureManager || activeDefaultTexture != defaultTexture) {
            flushGlyphs();
            textureManager.bindTexture(defaultTexture);
            boundPage = PAGE_DEFAULT;
            activeTextureManager = textureManager;
            activeDefaultTexture = defaultTexture;
        }
    }

    public static boolean isUnicodePageActive(int page, TextureManager textureManager) {
        return boundPage == page && activeTextureManager == textureManager;
    }

    public static void beginUnicodePageSwitch() {
        flushGlyphs();
        boundPage = PAGE_NONE;
        activeTextureManager = null;
        activeDefaultTexture = null;
    }

    public static void markUnicodePageBound(int page, TextureManager textureManager) {
        boundPage = page;
        activeTextureManager = textureManager;
        activeDefaultTexture = null;
    }

    public static void ensureUnicodePage(int page, TextureManager textureManager, Runnable bindUnicodePage) {
        if (!isUnicodePageActive(page, textureManager)) {
            beginUnicodePageSwitch();
            bindUnicodePage.run();
            markUnicodePageBound(page, textureManager);
        }
    }

    public static float emitDefaultChar(int ch, float posX, float posY, int charW, boolean italic, int r, int g, int b, int a) {
        beginGlyphsIfNeeded();
        int texX = (ch % 16) * 8;
        int texY = (ch / 16) * 8;
        float k = italic ? 1.0F : 0.0F;
        float f = (float) charW - 0.01F;
        float u0 = (float) texX / 128.0F;
        float u1 = ((float) texX + f - 1.0F) / 128.0F;
        float v0 = (float) texY / 128.0F;
        float v1 = ((float) texY + 7.99F) / 128.0F;

        // Triangle strip (TL, BL, TR, BR) converted to quad (TL, BL, BR, TR)
        BUFFER.pos(posX + k, posY, 0.0D).tex(u0, v0).color(r, g, b, a).endVertex();
        BUFFER.pos(posX - k, posY + 7.99F, 0.0D).tex(u0, v1).color(r, g, b, a).endVertex();
        BUFFER.pos(posX + f - 1.0F - k, posY + 7.99F, 0.0D).tex(u1, v1).color(r, g, b, a).endVertex();
        BUFFER.pos(posX + f - 1.0F + k, posY, 0.0D).tex(u1, v0).color(r, g, b, a).endVertex();
        return (float) charW;
    }

    public static float emitUnicodeChar(char ch, byte glyphWidthByte, float posX, float posY, boolean italic, int r, int g, int b, int a) {
        int i = glyphWidthByte & 255;
        if (i == 0) {
            return 0.0F;
        }
        beginGlyphsIfNeeded();
        int startInt = i >>> 4;
        int endInt = i & 15;
        float start = (float) startInt;
        float end = (float) (endInt + 1);
        float texX = (float) ((ch % 16) * 16) + start;
        float texY = (float) (((ch & 255) / 16) * 16);
        float width = end - start - 0.02F;
        float k = italic ? 1.0F : 0.0F;
        float u0 = texX / 256.0F;
        float u1 = (texX + width) / 256.0F;
        float v0 = texY / 256.0F;
        float v1 = (texY + 15.98F) / 256.0F;

        BUFFER.pos(posX + k, posY, 0.0D).tex(u0, v0).color(r, g, b, a).endVertex();
        BUFFER.pos(posX - k, posY + 7.99F, 0.0D).tex(u0, v1).color(r, g, b, a).endVertex();
        BUFFER.pos(posX + width / 2.0F - k, posY + 7.99F, 0.0D).tex(u1, v1).color(r, g, b, a).endVertex();
        BUFFER.pos(posX + width / 2.0F + k, posY, 0.0D).tex(u1, v0).color(r, g, b, a).endVertex();
        return (end - start) / 2.0F + 1.0F;
    }

    public static void queueDecoration(float x1, float y1, float x2, float y2, int r, int g, int b, int a) {
        int count = decorCount;
        int coordIdx = count * 4;
        if (coordIdx + 4 > decorCoords.length) {
            decorCoords = Arrays.copyOf(decorCoords, decorCoords.length * 2);
            decorColors = Arrays.copyOf(decorColors, decorColors.length * 2);
        }
        decorCoords[coordIdx] = x1;
        decorCoords[coordIdx + 1] = y1;
        decorCoords[coordIdx + 2] = x2;
        decorCoords[coordIdx + 3] = y2;
        decorColors[coordIdx] = r;
        decorColors[coordIdx + 1] = g;
        decorColors[coordIdx + 2] = b;
        decorColors[coordIdx + 3] = a;
        if (x2 > decorMaxX) {
            decorMaxX = x2;
        }
        decorCount = count + 1;
    }

    public static void flushDecorationsIfOverlapping(float glyphMinX, int alphaByte) {
        if (decorCount > 0 && (alphaByte < 255 || glyphMinX < decorMaxX)) {
            flushGlyphs();
            flushDecorations();
        }
    }

    private static void beginGlyphsIfNeeded() {
        if (!hasGlyphQuads) {
            BUFFER.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            hasGlyphQuads = true;
        }
    }

    private static void flushGlyphs() {
        if (!hasGlyphQuads) {
            return;
        }
        hasGlyphQuads = false;
        BUFFER.finishDrawing();
        UPLOADER.draw(BUFFER);
        didFlush = true;
    }

    private static void flushDecorations() {
        int count = decorCount;
        if (count == 0) {
            return;
        }
        decorCount = 0;
        decorMaxX = Float.NEGATIVE_INFINITY;
        boolean drawing = false;
        GlStateManager.disableTexture2D();
        try {
            BUFFER.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
            drawing = true;
            for (int i = 0; i < count; i++) {
                int base = i * 4;
                float x1 = decorCoords[base];
                float y1 = decorCoords[base + 1];
                float x2 = decorCoords[base + 2];
                float y2 = decorCoords[base + 3];
                int r = decorColors[base];
                int g = decorColors[base + 1];
                int b = decorColors[base + 2];
                int a = decorColors[base + 3];
                BUFFER.pos(x1, y1, 0.0D).color(r, g, b, a).endVertex();
                BUFFER.pos(x2, y1, 0.0D).color(r, g, b, a).endVertex();
                BUFFER.pos(x2, y2, 0.0D).color(r, g, b, a).endVertex();
                BUFFER.pos(x1, y2, 0.0D).color(r, g, b, a).endVertex();
            }
            BUFFER.finishDrawing();
            drawing = false;
            UPLOADER.draw(BUFFER);
            didFlush = true;
        } finally {
            if (drawing) {
                try {
                    BUFFER.finishDrawing();
                } catch (IllegalStateException ignored) {
                }
                BUFFER.reset();
            }
            GlStateManager.enableTexture2D();
        }
    }
}
