package dev.froyln.liteoptimizer.render;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/**
 * Caches Fast and Fancy cloud meshes in GPU {@link VertexBuffer}s and translates them instead of
 * re-tessellating every cloud quad every frame.
 */
public final class CachedCloudsRenderer {
    private static final float CLOUD_TEX_SCALE = 4.8828125E-4F;
    private static final float FANCY_TEX_SCALE = 0.00390625F;
    private static final float FANCY_EPS = 9.765625E-4F;
    private static final float CLOUD_ALPHA = 0.8F;
    private static final double CLOUD_SPEED = 0.029999999329447746D;

    private static final BufferBuilder BUILDER = new BufferBuilder(4096);

    private static VertexBuffer fastVbo;
    private static boolean fastValid;
    private static int fastColorKey;

    private static VertexBuffer fancyVbo;
    private static boolean fancyValid;
    private static int fancyCellX;
    private static int fancyCellZ;
    private static boolean fancyBottomVisible;
    private static boolean fancyTopVisible;
    private static int fancyTopColorKey;
    private static int fancyBottomColorKey;
    private static int fancyXColorKey;
    private static int fancyZColorKey;

    private CachedCloudsRenderer() {
    }

    public static boolean render(
            int mode,
            World world,
            TextureManager textureManager,
            ResourceLocation cloudTexture,
            int cloudTickCounter,
            float partialTicks,
            int pass,
            double viewX,
            double viewY,
            double viewZ) {
        if (!OpenGlHelper.useVbo()) {
            return false;
        }
        if (mode == 2) {
            renderFancy(world, textureManager, cloudTexture, cloudTickCounter, partialTicks, pass, viewX, viewY, viewZ);
        } else {
            if (hasActiveShaderProgram()) {
                return false;
            }
            renderFast(world, textureManager, cloudTexture, cloudTickCounter, partialTicks, pass, viewX, viewY, viewZ);
        }
        return true;
    }

    private static boolean hasActiveShaderProgram() {
        return OpenGlHelper.openGL21 && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != 0;
    }

    private static void renderFast(
            World world,
            TextureManager textureManager,
            ResourceLocation cloudTexture,
            int cloudTickCounter,
            float partialTicks,
            int pass,
            double viewX,
            double viewY,
            double viewZ) {
        Vec3d color = world.getCloudColour(partialTicks);
        float r = (float) color.x;
        float g = (float) color.y;
        float b = (float) color.z;
        if (pass != 2) {
            float ar = (r * 30.0F + g * 59.0F + b * 11.0F) / 100.0F;
            float ag = (r * 30.0F + g * 70.0F) / 100.0F;
            float ab = (r * 30.0F + b * 70.0F) / 100.0F;
            r = ar;
            g = ag;
            b = ab;
        }

        double ticks = (double) ((float) cloudTickCounter + partialTicks);
        double d0 = viewX + ticks * CLOUD_SPEED;
        double d1 = viewZ;
        int wrapX = MathHelper.floor(d0 / 2048.0D);
        int wrapZ = MathHelper.floor(d1 / 2048.0D);
        d0 -= (double) (wrapX * 2048);
        d1 -= (double) (wrapZ * 2048);
        float yOff = world.provider.getCloudHeight() - (float) viewY + 0.33F;
        float uOff = (float) (d0 * 4.8828125E-4D);
        float vOff = (float) (d1 * 4.8828125E-4D);

        int colorKey = packRgb(r, g, b);
        if (!fastValid || fastVbo == null || fastColorKey != colorKey) {
            rebuildFastVbo(r, g, b);
            fastColorKey = colorKey;
            fastValid = true;
        }

        GlStateManager.disableCull();
        textureManager.bindTexture(cloudTexture);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
            GlStateManager.SourceFactor.SRC_ALPHA,
            GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
            GlStateManager.SourceFactor.ONE,
            GlStateManager.DestFactor.ZERO);

        VertexFormat fmt = DefaultVertexFormats.POSITION_TEX_COLOR;
        int stride = fmt.getSize();
        int texOffset = fmt.getUvOffsetById(0);
        int colorOffset = fmt.getColorOffset();

        GlStateManager.pushMatrix();
        GlStateManager.translate(0.0F, yOff, 0.0F);
        GlStateManager.matrixMode(GL11.GL_TEXTURE);
        GlStateManager.pushMatrix();
        GlStateManager.translate(uOff, vOff, 0.0F);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        try {
            fastVbo.bindBuffer();
            GlStateManager.glVertexPointer(3, GL11.GL_FLOAT, stride, 0);
            GlStateManager.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glTexCoordPointer(2, GL11.GL_FLOAT, stride, texOffset);
            GlStateManager.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GlStateManager.glColorPointer(4, GL11.GL_UNSIGNED_BYTE, stride, colorOffset);
            GlStateManager.glEnableClientState(GL11.GL_COLOR_ARRAY);

            fastVbo.drawArrays(GL11.GL_QUADS);
        } finally {
            GlStateManager.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GlStateManager.glDisableClientState(GL11.GL_COLOR_ARRAY);
            GlStateManager.resetColor();
            fastVbo.unbindBuffer();
            GlStateManager.matrixMode(GL11.GL_TEXTURE);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableBlend();
            GlStateManager.enableCull();
        }
    }

    private static void rebuildFastVbo(float r, float g, float b) {
        if (fastVbo == null) {
            fastVbo = new VertexBuffer(DefaultVertexFormats.POSITION_TEX_COLOR);
        }
        boolean drawing = false;
        try {
            BUILDER.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            drawing = true;
            for (int x = -256; x < 256; x += 32) {
                for (int z = -256; z < 256; z += 32) {
                    BUILDER.pos(x, 0.0D, z + 32).tex((float) x * CLOUD_TEX_SCALE, (float) (z + 32) * CLOUD_TEX_SCALE).color(r, g, b, CLOUD_ALPHA).endVertex();
                    BUILDER.pos(x + 32, 0.0D, z + 32).tex((float) (x + 32) * CLOUD_TEX_SCALE, (float) (z + 32) * CLOUD_TEX_SCALE).color(r, g, b, CLOUD_ALPHA).endVertex();
                    BUILDER.pos(x + 32, 0.0D, z).tex((float) (x + 32) * CLOUD_TEX_SCALE, (float) z * CLOUD_TEX_SCALE).color(r, g, b, CLOUD_ALPHA).endVertex();
                    BUILDER.pos(x, 0.0D, z).tex((float) x * CLOUD_TEX_SCALE, (float) z * CLOUD_TEX_SCALE).color(r, g, b, CLOUD_ALPHA).endVertex();
                }
            }
            BUILDER.finishDrawing();
            drawing = false;
            fastVbo.bufferData(BUILDER.getByteBuffer());
        } finally {
            if (drawing) {
                try {
                    BUILDER.finishDrawing();
                } catch (IllegalStateException ignored) {
                }
            }
            BUILDER.reset();
        }
    }

    private static void renderFancy(
            World world,
            TextureManager textureManager,
            ResourceLocation cloudTexture,
            int cloudTickCounter,
            float partialTicks,
            int pass,
            double viewX,
            double viewY,
            double viewZ) {
        double ticks = (double) ((float) cloudTickCounter + partialTicks);
        double d0 = (viewX + ticks * CLOUD_SPEED) / 12.0D;
        double d1 = viewZ / 12.0D + 0.33000001311302185D;
        float yOff = world.provider.getCloudHeight() - (float) viewY + 0.33F;
        int wrapX = MathHelper.floor(d0 / 2048.0D);
        int wrapZ = MathHelper.floor(d1 / 2048.0D);
        d0 -= (double) (wrapX * 2048);
        d1 -= (double) (wrapZ * 2048);

        Vec3d color = world.getCloudColour(partialTicks);
        float r = (float) color.x;
        float g = (float) color.y;
        float b = (float) color.z;
        if (pass != 2) {
            float ar = (r * 30.0F + g * 59.0F + b * 11.0F) / 100.0F;
            float ag = (r * 30.0F + g * 70.0F) / 100.0F;
            float ab = (r * 30.0F + b * 70.0F) / 100.0F;
            r = ar;
            g = ag;
            b = ab;
        }
        float xR = r * 0.9F;
        float xG = g * 0.9F;
        float xB = b * 0.9F;
        float bR = r * 0.7F;
        float bG = g * 0.7F;
        float bB = b * 0.7F;
        float zR = r * 0.8F;
        float zG = g * 0.8F;
        float zB = b * 0.8F;

        int cellX = MathHelper.floor(d0);
        int cellZ = MathHelper.floor(d1);
        float fracX = (float) (d0 - (double) cellX);
        float fracZ = (float) (d1 - (double) cellZ);
        boolean bottomVisible = yOff > -5.0F;
        boolean topVisible = yOff <= 5.0F;

        int topKey = packRgb(r, g, b);
        int bottomKey = packRgb(bR, bG, bB);
        int xKey = packRgb(xR, xG, xB);
        int zKey = packRgb(zR, zG, zB);

        if (!fancyValid || fancyVbo == null
                || fancyCellX != cellX || fancyCellZ != cellZ
                || fancyBottomVisible != bottomVisible || fancyTopVisible != topVisible
                || fancyTopColorKey != topKey || fancyBottomColorKey != bottomKey
                || fancyXColorKey != xKey || fancyZColorKey != zKey) {
            float uBase = (float) cellX * FANCY_TEX_SCALE;
            float vBase = (float) cellZ * FANCY_TEX_SCALE;
            rebuildFancyVbo(uBase, vBase, bottomVisible, topVisible,
                r, g, b, bR, bG, bB, xR, xG, xB, zR, zG, zB);
            fancyCellX = cellX;
            fancyCellZ = cellZ;
            fancyBottomVisible = bottomVisible;
            fancyTopVisible = topVisible;
            fancyTopColorKey = topKey;
            fancyBottomColorKey = bottomKey;
            fancyXColorKey = xKey;
            fancyZColorKey = zKey;
            fancyValid = true;
        }

        GlStateManager.disableCull();
        textureManager.bindTexture(cloudTexture);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
            GlStateManager.SourceFactor.SRC_ALPHA,
            GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
            GlStateManager.SourceFactor.ONE,
            GlStateManager.DestFactor.ZERO);

        VertexFormat fmt = DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL;
        int stride = fmt.getSize();
        int texOffset = fmt.getUvOffsetById(0);
        int colorOffset = fmt.getColorOffset();
        int normalOffset = fmt.getNormalOffset();

        GlStateManager.scale(12.0F, 1.0F, 12.0F);
        GlStateManager.pushMatrix();
        GlStateManager.translate(-fracX, yOff, -fracZ);
        boolean colorMaskDisabled = false;
        try {
            fancyVbo.bindBuffer();
            GlStateManager.glVertexPointer(3, GL11.GL_FLOAT, stride, 0);
            GlStateManager.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glTexCoordPointer(2, GL11.GL_FLOAT, stride, texOffset);
            GlStateManager.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GlStateManager.glColorPointer(4, GL11.GL_UNSIGNED_BYTE, stride, colorOffset);
            GlStateManager.glEnableClientState(GL11.GL_COLOR_ARRAY);
            GL11.glNormalPointer(GL11.GL_BYTE, stride, (long) normalOffset);
            GlStateManager.glEnableClientState(GL11.GL_NORMAL_ARRAY);

            // Pass 0 writes depth only; pass 1 writes color with the active anaglyph mask.
            colorMaskDisabled = true;
            GlStateManager.colorMask(false, false, false, false);
            fancyVbo.drawArrays(GL11.GL_QUADS);

            applyPassColorMask(pass);
            colorMaskDisabled = false;
            fancyVbo.drawArrays(GL11.GL_QUADS);
        } finally {
            if (colorMaskDisabled) {
                applyPassColorMask(pass);
            }
            GlStateManager.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GlStateManager.glDisableClientState(GL11.GL_COLOR_ARRAY);
            GlStateManager.glDisableClientState(GL11.GL_NORMAL_ARRAY);
            GlStateManager.resetColor();
            fancyVbo.unbindBuffer();
            GlStateManager.popMatrix();
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableBlend();
            GlStateManager.enableCull();
        }
    }

    private static void applyPassColorMask(int pass) {
        switch (pass) {
            case 0:
                GlStateManager.colorMask(false, true, true, true);
                break;
            case 1:
                GlStateManager.colorMask(true, false, false, true);
                break;
            default:
                GlStateManager.colorMask(true, true, true, true);
                break;
        }
    }

    private static void rebuildFancyVbo(
            float uBase, float vBase,
            boolean bottomVisible, boolean topVisible,
            float topR, float topG, float topB,
            float botR, float botG, float botB,
            float xR, float xG, float xB,
            float zR, float zG, float zB) {
        if (fancyVbo == null) {
            fancyVbo = new VertexBuffer(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        }
        boolean drawing = false;
        try {
            BUILDER.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
            drawing = true;
            for (int l1 = -3; l1 <= 4; l1++) {
                float f5 = (float) (l1 * 8);
                for (int i2 = -3; i2 <= 4; i2++) {
                    float f6 = (float) (i2 * 8);

                    if (bottomVisible) {
                        BUILDER.pos(f5, 0.0D, f6 + 8.0F).tex(f5 * FANCY_TEX_SCALE + uBase, (f6 + 8.0F) * FANCY_TEX_SCALE + vBase).color(botR, botG, botB, CLOUD_ALPHA).normal(0.0F, -1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5 + 8.0F, 0.0D, f6 + 8.0F).tex((f5 + 8.0F) * FANCY_TEX_SCALE + uBase, (f6 + 8.0F) * FANCY_TEX_SCALE + vBase).color(botR, botG, botB, CLOUD_ALPHA).normal(0.0F, -1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5 + 8.0F, 0.0D, f6).tex((f5 + 8.0F) * FANCY_TEX_SCALE + uBase, f6 * FANCY_TEX_SCALE + vBase).color(botR, botG, botB, CLOUD_ALPHA).normal(0.0F, -1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5, 0.0D, f6).tex(f5 * FANCY_TEX_SCALE + uBase, f6 * FANCY_TEX_SCALE + vBase).color(botR, botG, botB, CLOUD_ALPHA).normal(0.0F, -1.0F, 0.0F).endVertex();
                    }

                    if (topVisible) {
                        float topY = 4.0F - FANCY_EPS;
                        BUILDER.pos(f5, topY, f6 + 8.0F).tex(f5 * FANCY_TEX_SCALE + uBase, (f6 + 8.0F) * FANCY_TEX_SCALE + vBase).color(topR, topG, topB, CLOUD_ALPHA).normal(0.0F, 1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5 + 8.0F, topY, f6 + 8.0F).tex((f5 + 8.0F) * FANCY_TEX_SCALE + uBase, (f6 + 8.0F) * FANCY_TEX_SCALE + vBase).color(topR, topG, topB, CLOUD_ALPHA).normal(0.0F, 1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5 + 8.0F, topY, f6).tex((f5 + 8.0F) * FANCY_TEX_SCALE + uBase, f6 * FANCY_TEX_SCALE + vBase).color(topR, topG, topB, CLOUD_ALPHA).normal(0.0F, 1.0F, 0.0F).endVertex();
                        BUILDER.pos(f5, topY, f6).tex(f5 * FANCY_TEX_SCALE + uBase, f6 * FANCY_TEX_SCALE + vBase).color(topR, topG, topB, CLOUD_ALPHA).normal(0.0F, 1.0F, 0.0F).endVertex();
                    }

                    if (l1 > -1) {
                        for (int k = 0; k < 8; k++) {
                            float u = (f5 + (float) k + 0.5F) * FANCY_TEX_SCALE + uBase;
                            float vMax = (f6 + 8.0F) * FANCY_TEX_SCALE + vBase;
                            float vMin = f6 * FANCY_TEX_SCALE + vBase;
                            float x = f5 + (float) k;
                            BUILDER.pos(x, 0.0D, f6 + 8.0F).tex(u, vMax).color(xR, xG, xB, CLOUD_ALPHA).normal(-1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 4.0D, f6 + 8.0F).tex(u, vMax).color(xR, xG, xB, CLOUD_ALPHA).normal(-1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 4.0D, f6).tex(u, vMin).color(xR, xG, xB, CLOUD_ALPHA).normal(-1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 0.0D, f6).tex(u, vMin).color(xR, xG, xB, CLOUD_ALPHA).normal(-1.0F, 0.0F, 0.0F).endVertex();
                        }
                    }

                    if (l1 <= 1) {
                        for (int k = 0; k < 8; k++) {
                            float u = (f5 + (float) k + 0.5F) * FANCY_TEX_SCALE + uBase;
                            float vMax = (f6 + 8.0F) * FANCY_TEX_SCALE + vBase;
                            float vMin = f6 * FANCY_TEX_SCALE + vBase;
                            float x = f5 + (float) k + 1.0F - FANCY_EPS;
                            BUILDER.pos(x, 0.0D, f6 + 8.0F).tex(u, vMax).color(xR, xG, xB, CLOUD_ALPHA).normal(1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 4.0D, f6 + 8.0F).tex(u, vMax).color(xR, xG, xB, CLOUD_ALPHA).normal(1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 4.0D, f6).tex(u, vMin).color(xR, xG, xB, CLOUD_ALPHA).normal(1.0F, 0.0F, 0.0F).endVertex();
                            BUILDER.pos(x, 0.0D, f6).tex(u, vMin).color(xR, xG, xB, CLOUD_ALPHA).normal(1.0F, 0.0F, 0.0F).endVertex();
                        }
                    }

                    if (i2 > -1) {
                        for (int k = 0; k < 8; k++) {
                            float uMin = f5 * FANCY_TEX_SCALE + uBase;
                            float uMax = (f5 + 8.0F) * FANCY_TEX_SCALE + uBase;
                            float v = (f6 + (float) k + 0.5F) * FANCY_TEX_SCALE + vBase;
                            float z = f6 + (float) k;
                            BUILDER.pos(f5, 4.0D, z).tex(uMin, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, -1.0F).endVertex();
                            BUILDER.pos(f5 + 8.0F, 4.0D, z).tex(uMax, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, -1.0F).endVertex();
                            BUILDER.pos(f5 + 8.0F, 0.0D, z).tex(uMax, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, -1.0F).endVertex();
                            BUILDER.pos(f5, 0.0D, z).tex(uMin, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, -1.0F).endVertex();
                        }
                    }

                    if (i2 <= 1) {
                        for (int k = 0; k < 8; k++) {
                            float uMin = f5 * FANCY_TEX_SCALE + uBase;
                            float uMax = (f5 + 8.0F) * FANCY_TEX_SCALE + uBase;
                            float v = (f6 + (float) k + 0.5F) * FANCY_TEX_SCALE + vBase;
                            float z = f6 + (float) k + 1.0F - FANCY_EPS;
                            BUILDER.pos(f5, 4.0D, z).tex(uMin, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, 1.0F).endVertex();
                            BUILDER.pos(f5 + 8.0F, 4.0D, z).tex(uMax, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, 1.0F).endVertex();
                            BUILDER.pos(f5 + 8.0F, 0.0D, z).tex(uMax, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, 1.0F).endVertex();
                            BUILDER.pos(f5, 0.0D, z).tex(uMin, v).color(zR, zG, zB, CLOUD_ALPHA).normal(0.0F, 0.0F, 1.0F).endVertex();
                        }
                    }
                }
            }
            BUILDER.finishDrawing();
            drawing = false;
            fancyVbo.bufferData(BUILDER.getByteBuffer());
        } finally {
            if (drawing) {
                try {
                    BUILDER.finishDrawing();
                } catch (IllegalStateException ignored) {
                }
            }
            BUILDER.reset();
        }
    }

    public static void clear() {
        if (fastVbo != null) {
            fastVbo.deleteGlBuffers();
            fastVbo = null;
        }
        fastValid = false;
        if (fancyVbo != null) {
            fancyVbo.deleteGlBuffers();
            fancyVbo = null;
        }
        fancyValid = false;
    }

    private static int packRgb(float r, float g, float b) {
        return (((int) (r * 255.0F) & 255) << 16)
            | (((int) (g * 255.0F) & 255) << 8)
            | ((int) (b * 255.0F) & 255);
    }
}
