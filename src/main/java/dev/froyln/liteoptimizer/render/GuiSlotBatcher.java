package dev.froyln.liteoptimizer.render;

import java.util.Arrays;

import org.lwjgl.opengl.GL11;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;

/**
 * Batches container slot overlays (count strings, durability bars, cooldown quads) recorded
 * during {@code GuiContainer.drawScreen} so untextured quads upload in at most two draws instead
 * of switching GL state per slot.
 */
public final class GuiSlotBatcher {
    private static boolean active;

    private static String[] countText = new String[128];
    private static int[] countX = new int[128];
    private static int[] countY = new int[128];
    private static int countSize;

    private static int[] barX = new int[64];
    private static int[] barY = new int[64];
    private static int[] barW = new int[64];
    private static int[] barRgb = new int[64];
    private static int barSize;

    private static int[] coolX = new int[32];
    private static int[] coolY = new int[32];
    private static int[] coolH = new int[32];
    private static int coolSize;

    private GuiSlotBatcher() {
    }

    public static void begin() {
        clearCounts();
        active = true;
    }

    public static boolean isActive() {
        return active;
    }

    public static void abort() {
        active = false;
        clearCounts();
    }

    private static void clearCounts() {
        if (countSize > 0) {
            Arrays.fill(countText, 0, countSize, null);
        }
        countSize = 0;
        barSize = 0;
        coolSize = 0;
    }

    public static int computeBarWidth(int damage, int maxDamage) {
        return Math.round(13.0F - (float) damage * 13.0F / (float) maxDamage);
    }

    public static int countDrawBatches(int bars, int cools, int texts) {
        return (bars > 0 ? 1 : 0) + (cools > 0 ? 1 : 0) + (texts > 0 ? 1 : 0);
    }

    public static void recordOverlay(ItemStack stack, int x, int y, String altText) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        if (stack.getCount() != 1 || altText != null) {
            String s = altText == null ? String.valueOf(stack.getCount()) : altText;
            if (countSize == countText.length) {
                int next = countText.length << 1;
                countText = Arrays.copyOf(countText, next);
                countX = Arrays.copyOf(countX, next);
                countY = Arrays.copyOf(countY, next);
            }
            countText[countSize] = s;
            countX[countSize] = x;
            countY[countSize] = y;
            countSize++;
        }
        if (stack.isItemDamaged()) {
            int damage = stack.getItemDamage();
            int maxDamage = stack.getMaxDamage();
            float frac = Math.max(0.0F, ((float) maxDamage - (float) damage) / (float) maxDamage);
            int width = computeBarWidth(damage, maxDamage);
            int rgb = MathHelper.hsvToRGB(frac / 3.0F, 1.0F, 1.0F);
            if (barSize == barX.length) {
                int next = barX.length << 1;
                barX = Arrays.copyOf(barX, next);
                barY = Arrays.copyOf(barY, next);
                barW = Arrays.copyOf(barW, next);
                barRgb = Arrays.copyOf(barRgb, next);
            }
            barX[barSize] = x;
            barY[barSize] = y;
            barW[barSize] = width;
            barRgb[barSize] = rgb;
            barSize++;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc != null ? mc.player : null;
        if (player != null) {
            float cd = player.getCooldownTracker().getCooldown(stack.getItem(), mc.getRenderPartialTicks());
            if (cd > 0.0F) {
                if (coolSize == coolX.length) {
                    int next = coolX.length << 1;
                    coolX = Arrays.copyOf(coolX, next);
                    coolY = Arrays.copyOf(coolY, next);
                    coolH = Arrays.copyOf(coolH, next);
                }
                coolX[coolSize] = x;
                coolY[coolSize] = y + MathHelper.floor(16.0F * (1.0F - cd));
                coolH[coolSize] = MathHelper.ceil(16.0F * cd);
                coolSize++;
            }
        }
    }

    public static void flush(FontRenderer fontRenderer) {
        if (!active) {
            return;
        }
        active = false;
        int cSize = countSize;
        int bSize = barSize;
        int oSize = coolSize;
        if (cSize == 0 && bSize == 0 && oSize == 0) {
            return;
        }
        try {
            if (cSize > 0 && fontRenderer != null) {
                GlStateManager.disableLighting();
                GlStateManager.disableDepth();
                GlStateManager.disableBlend();
                for (int i = 0; i < cSize; i++) {
                    String s = countText[i];
                    int x = countX[i];
                    int y = countY[i];
                    fontRenderer.drawStringWithShadow(
                            s,
                            (float) (x + 19 - 2 - fontRenderer.getStringWidth(s)),
                            (float) (y + 6 + 3),
                            16777215);
                }
            }
            if (bSize > 0 || oSize > 0) {
                Tessellator tessellator = Tessellator.getInstance();
                BufferBuilder buffer = tessellator.getBuffer();
                if (bSize > 0) {
                    GlStateManager.disableLighting();
                    GlStateManager.disableDepth();
                    GlStateManager.disableTexture2D();
                    GlStateManager.disableAlpha();
                    GlStateManager.disableBlend();
                    boolean finished = false;
                    try {
                        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
                        for (int i = 0; i < bSize; i++) {
                            int x = barX[i] + 2;
                            int y = barY[i] + 13;
                            int w = barW[i];
                            int rgb = barRgb[i];
                            emitQuad(buffer, x, y, 13, 2, 0, 0, 0, 255);
                            emitQuad(buffer, x, y, w, 1, (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, 255);
                        }
                        tessellator.draw();
                        finished = true;
                    } finally {
                        if (!finished) {
                            try {
                                buffer.finishDrawing();
                            } catch (IllegalStateException ignored) {
                            }
                            buffer.reset();
                        }
                    }
                }
                if (oSize > 0) {
                    GlStateManager.disableLighting();
                    GlStateManager.disableDepth();
                    GlStateManager.disableTexture2D();
                    GlStateManager.enableBlend();
                    GlStateManager.tryBlendFuncSeparate(
                            GlStateManager.SourceFactor.SRC_ALPHA,
                            GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                            GlStateManager.SourceFactor.ONE,
                            GlStateManager.DestFactor.ZERO);
                    boolean finished = false;
                    try {
                        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
                        for (int i = 0; i < oSize; i++) {
                            emitQuad(buffer, coolX[i], coolY[i], 16, coolH[i], 255, 255, 255, 127);
                        }
                        tessellator.draw();
                        finished = true;
                    } finally {
                        if (!finished) {
                            try {
                                buffer.finishDrawing();
                            } catch (IllegalStateException ignored) {
                            }
                            buffer.reset();
                        }
                    }
                }
            }
        } finally {
            GlStateManager.enableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.enableTexture2D();
            GlStateManager.enableLighting();
            GlStateManager.enableDepth();
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            clearCounts();
        }
    }

    private static void emitQuad(BufferBuilder buffer, int x, int y, int width, int height, int r, int g, int b, int a) {
        buffer.pos((double) x, (double) y, 0.0D).color(r, g, b, a).endVertex();
        buffer.pos((double) x, (double) (y + height), 0.0D).color(r, g, b, a).endVertex();
        buffer.pos((double) (x + width), (double) (y + height), 0.0D).color(r, g, b, a).endVertex();
        buffer.pos((double) (x + width), (double) y, 0.0D).color(r, g, b, a).endVertex();
    }
}
