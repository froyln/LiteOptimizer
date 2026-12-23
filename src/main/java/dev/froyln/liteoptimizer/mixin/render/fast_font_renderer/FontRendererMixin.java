package dev.froyln.liteoptimizer.mixin.render.fast_font_renderer;

import java.util.Random;

import dev.froyln.liteoptimizer.render.FastFontBatcher;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Batches plain {@link FontRenderer} string drawing through {@link FastFontBatcher}.
 * Note: in MCP {@code stable_39}, {@code FontRenderer.blue} stores green and {@code green} stores blue.
 */
@Mixin(FontRenderer.class)
public abstract class FontRendererMixin {
    @Shadow @Final private int[] charWidth;
    @Shadow @Final private byte[] glyphWidth;
    @Shadow @Final private int[] colorCode;
    @Shadow @Final private ResourceLocation locationFontTexture;
    @Shadow @Final private TextureManager renderEngine;
    @Shadow public int FONT_HEIGHT;
    @Shadow public Random fontRandom;
    @Shadow private float posX;
    @Shadow private float posY;
    @Shadow private boolean unicodeFlag;
    @Shadow private float red;
    @Shadow private float blue;  // green channel in stable_39
    @Shadow private float green; // blue channel in stable_39
    @Shadow private float alpha;
    @Shadow private int textColor;
    @Shadow private boolean randomStyle;
    @Shadow private boolean boldStyle;
    @Shadow private boolean italicStyle;
    @Shadow private boolean underlineStyle;
    @Shadow private boolean strikethroughStyle;

    @Shadow protected abstract void loadGlyphTexture(int page);
    @Shadow protected abstract void resetStyles();
    @Shadow protected abstract int renderString(String text, float x, float y, int color, boolean dropShadow);
    @Shadow public abstract int getCharWidth(char character);

    @Inject(method = "drawString(Ljava/lang/String;FFIZ)I", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$batchDrawString(String text, float x, float y, int color, boolean dropShadow,
                                               CallbackInfoReturnable<Integer> cir) {
        if (((Object) this).getClass() != FontRenderer.class) {
            return;
        }
        GlStateManager.enableAlpha();
        this.resetStyles();
        int width;
        boolean finished = false;
        FastFontBatcher.beginScope();
        try {
            if (dropShadow) {
                width = this.renderString(text, x + 1.0F, y + 1.0F, color, true);
                width = Math.max(width, this.renderString(text, x, y, color, false));
            } else {
                width = this.renderString(text, x, y, color, false);
            }
            finished = true;
        } finally {
            if (finished) {
                FastFontBatcher.endScope();
            } else {
                FastFontBatcher.abortScope();
            }
        }
        cir.setReturnValue(width);
    }

    @Inject(method = "renderStringAtPos", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$batchRenderStringAtPos(String text, boolean shadow, CallbackInfo ci) {
        if (((Object) this).getClass() != FontRenderer.class) {
            return;
        }
        int len = text.length();
        float curR = this.red;
        float curG = this.blue;
        float curB = this.green;
        float curA = this.alpha;
        int rByte = toByte(curR);
        int gByte = toByte(curG);
        int bByte = toByte(curB);
        int aByte = toByte(curA);
        boolean finished = false;
        FastFontBatcher.beginScope();
        FastFontBatcher.setBaseColor(curR, curG, curB, curA);
        try {
            for (int i = 0; i < len; i++) {
                char c = text.charAt(i);
                if (c == '\u00a7' && i + 1 < len) {
                    int code = FastFontBatcher.formatCodeIndex(text.charAt(i + 1));
                    if (code < 16) {
                        this.randomStyle = false;
                        this.boldStyle = false;
                        this.strikethroughStyle = false;
                        this.underlineStyle = false;
                        this.italicStyle = false;
                        if (code < 0 || code > 15) {
                            code = 15;
                        }
                        if (shadow) {
                            code += 16;
                        }
                        int rgb = this.colorCode[code];
                        this.textColor = rgb;
                        rByte = (rgb >> 16) & 255;
                        gByte = (rgb >> 8) & 255;
                        bByte = rgb & 255;
                        curR = (float) (rgb >> 16) / 255.0F;
                        curG = (float) gByte / 255.0F;
                        curB = (float) bByte / 255.0F;
                        FastFontBatcher.setCurrentColor(curR, curG, curB, curA);
                    } else if (code == 16) {
                        this.randomStyle = true;
                    } else if (code == 17) {
                        this.boldStyle = true;
                    } else if (code == 18) {
                        this.strikethroughStyle = true;
                    } else if (code == 19) {
                        this.underlineStyle = true;
                    } else if (code == 20) {
                        this.italicStyle = true;
                    } else if (code == 21) {
                        this.randomStyle = false;
                        this.boldStyle = false;
                        this.strikethroughStyle = false;
                        this.underlineStyle = false;
                        this.italicStyle = false;
                        curR = this.red;
                        curG = this.blue;
                        curB = this.green;
                        curA = this.alpha;
                        rByte = toByte(curR);
                        gByte = toByte(curG);
                        bByte = toByte(curB);
                        aByte = toByte(curA);
                        FastFontBatcher.setCurrentColor(curR, curG, curB, curA);
                    }
                    i++;
                    continue;
                }

                int glyphIdx = FastFontBatcher.glyphIndex(c);
                if (this.randomStyle && glyphIdx != -1) {
                    int targetWidth = this.getCharWidth(c);
                    char replacement;
                    do {
                        glyphIdx = this.fontRandom.nextInt(FastFontBatcher.GLYPH_CHARS.length());
                        replacement = FastFontBatcher.GLYPH_CHARS.charAt(glyphIdx);
                    } while (targetWidth != this.getCharWidth(replacement));
                    c = replacement;
                    glyphIdx = FastFontBatcher.glyphIndex(c);
                }

                float offset = this.unicodeFlag ? 0.5F : 1.0F;
                boolean shift = (c == 0 || glyphIdx == -1 || this.unicodeFlag) && shadow;
                float drawX = this.posX;
                float drawY = this.posY;
                float glyphX = shift ? drawX - offset : drawX;
                float glyphY = shift ? drawY - offset : drawY;
                if (c != ' ') {
                    FastFontBatcher.flushDecorationsIfOverlapping(glyphX - (this.italicStyle ? 1.0F : 0.0F), aByte);
                }
                float advance = this.liteoptimizer$emitGlyph(c, glyphIdx,
                    glyphX,
                    glyphY,
                    this.italicStyle, rByte, gByte, bByte, aByte);

                if (this.boldStyle) {
                    float boldX = drawX + (shift ? 0.0F : offset);
                    float boldY = drawY - (shift ? offset : 0.0F);
                    this.liteoptimizer$emitGlyph(c, glyphIdx, boldX, boldY, this.italicStyle, rByte, gByte, bByte, aByte);
                    advance += 1.0F;
                }

                if (this.strikethroughStyle) {
                    float midY = drawY + (float) (this.FONT_HEIGHT / 2);
                    FastFontBatcher.queueDecoration(drawX, midY, drawX + advance, midY - 1.0F, rByte, gByte, bByte, aByte);
                }
                if (this.underlineStyle) {
                    float baseY = drawY + (float) this.FONT_HEIGHT;
                    FastFontBatcher.queueDecoration(drawX - 1.0F, baseY, drawX + advance, baseY - 1.0F, rByte, gByte, bByte, aByte);
                }

                this.posX += (float) ((int) advance);
            }
            FastFontBatcher.flushPassEnd();
            finished = true;
        } finally {
            if (finished) {
                FastFontBatcher.endScope();
            } else {
                FastFontBatcher.abortScope();
            }
        }
        ci.cancel();
    }

    private float liteoptimizer$emitGlyph(char c, int glyphIdx, float x, float y, boolean italic,
                                          int r, int g, int b, int a) {
        if (c == ' ') {
            return 4.0F;
        }
        if (glyphIdx != -1 && !this.unicodeFlag) {
            FastFontBatcher.ensureDefaultPage(this.renderEngine, this.locationFontTexture);
            return FastFontBatcher.emitDefaultChar(glyphIdx, x, y, this.charWidth[glyphIdx], italic, r, g, b, a);
        }
        byte widthByte = this.glyphWidth[c];
        if ((widthByte & 255) == 0) {
            return 0.0F;
        }
        int page = c / 256;
        if (!FastFontBatcher.isUnicodePageActive(page, this.renderEngine)) {
            FastFontBatcher.beginUnicodePageSwitch();
            this.loadGlyphTexture(page);
            FastFontBatcher.markUnicodePageBound(page, this.renderEngine);
        }
        return FastFontBatcher.emitUnicodeChar(c, widthByte, x, y, italic, r, g, b, a);
    }

    private static int toByte(float value) {
        int v = (int) (value * 255.0F + 0.5F);
        if (v < 0) {
            return 0;
        }
        return v > 255 ? 255 : v;
    }
}
