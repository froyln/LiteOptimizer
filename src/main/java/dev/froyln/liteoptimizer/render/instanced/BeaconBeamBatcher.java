package dev.froyln.liteoptimizer.render.instanced;

import java.util.Arrays;

import org.lwjgl.opengl.GL11;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.math.MathHelper;

/**
 * Batches all {@code TileEntityBeaconRenderer.renderBeamSegment} calls into two draws per frame:
 * one opaque inner-beam draw and one blended outer-glow draw, using vanilla 1.12.2's exact
 * rotating quad math. Automatically defers to Koris shaders/shadows.
 */
public final class BeaconBeamBatcher {
    private static final int FLOATS_PER_VERTEX = 9; // x, y, z, u, v, r, g, b, a
    private static final int FLOATS_PER_QUAD = FLOATS_PER_VERTEX * 4;
    private static final int FLOATS_PER_SEGMENT = FLOATS_PER_QUAD * 4;

    private static boolean passActive;
    private static float[] innerVerts = new float[FLOATS_PER_SEGMENT * 8];
    private static float[] outerVerts = new float[FLOATS_PER_SEGMENT * 8];
    private static int innerCount;
    private static int outerCount;
    private static int segmentCount;

    private BeaconBeamBatcher() {
    }

    public static void beginPass() {
        innerCount = 0;
        outerCount = 0;
        segmentCount = 0;
        passActive = !EntityShadowBatcher.isKorisShaderOrShadowActive();
    }

    public static boolean isActive() {
        return passActive;
    }

    public static int getSegmentCount() {
        return segmentCount;
    }

    public static int getInnerVertexCount() {
        return innerCount / FLOATS_PER_VERTEX;
    }

    public static int getOuterVertexCount() {
        return outerCount / FLOATS_PER_VERTEX;
    }

    public static void resetForTest() {
        innerCount = 0;
        outerCount = 0;
        segmentCount = 0;
        passActive = true;
    }

    public static boolean tryEnqueue(
            double x, double y, double z,
            double partialTicks, double textureScale,
            double totalWorldTime, int yOffset, int height,
            float[] colors, double beamRadius, double glowRadius) {
        if (!passActive || colors == null || colors.length < 3) {
            return false;
        }
        enqueueSegment(x, y, z, partialTicks, textureScale, totalWorldTime, yOffset, height, colors, beamRadius, glowRadius);
        return true;
    }

    public static void enqueueSegment(
            double x, double y, double z,
            double partialTicks, double textureScale,
            double totalWorldTime, int yOffset, int height,
            float[] colors, double beamRadius, double glowRadius) {
        int i = yOffset + height;
        double d0 = totalWorldTime + partialTicks;
        double d1 = height < 0 ? d0 : -d0;
        double d2 = MathHelper.frac(d1 * 0.2D - (double) MathHelper.floor(d1 * 0.1D));
        float r = colors[0];
        float g = colors[1];
        float b = colors[2];

        double d3 = d0 * 0.025D * -1.5D;
        double x1 = 0.5D + Math.cos(d3 + 2.356194490192345D) * beamRadius;
        double z1 = 0.5D + Math.sin(d3 + 2.356194490192345D) * beamRadius;
        double x2 = 0.5D + Math.cos(d3 + 0.7853981633974483D) * beamRadius;
        double z2 = 0.5D + Math.sin(d3 + 0.7853981633974483D) * beamRadius;
        double x3 = 0.5D + Math.cos(d3 + 3.9269908169872414D) * beamRadius;
        double z3 = 0.5D + Math.sin(d3 + 3.9269908169872414D) * beamRadius;
        double x4 = 0.5D + Math.cos(d3 + 5.497787143782138D) * beamRadius;
        double z4 = 0.5D + Math.sin(d3 + 5.497787143782138D) * beamRadius;

        double vBottom = -1.0D + d2;
        double vTop = (double) height * textureScale * (0.5D / beamRadius) + vBottom;

        ensureInnerCapacity(FLOATS_PER_SEGMENT);
        appendTube(innerVerts, innerCount, x, y, z, yOffset, i, x1, z1, x2, z2, x3, z3, x4, z4, vBottom, vTop, r, g, b, 1.0F);
        innerCount += FLOATS_PER_SEGMENT;

        double gx1 = 0.5D - glowRadius;
        double gz1 = 0.5D - glowRadius;
        double gx2 = 0.5D + glowRadius;
        double gz2 = 0.5D - glowRadius;
        double gx3 = 0.5D - glowRadius;
        double gz3 = 0.5D + glowRadius;
        double gx4 = 0.5D + glowRadius;
        double gz4 = 0.5D + glowRadius;
        double gvTop = (double) height * textureScale + vBottom;

        ensureOuterCapacity(FLOATS_PER_SEGMENT);
        appendTube(outerVerts, outerCount, x, y, z, yOffset, i, gx1, gz1, gx2, gz2, gx3, gz3, gx4, gz4, vBottom, gvTop, r, g, b, 0.125F);
        outerCount += FLOATS_PER_SEGMENT;
        segmentCount++;
    }

    private static void appendTube(
            float[] dst, int off,
            double x, double y, double z,
            int yBottom, int yTop,
            double x1, double z1, double x2, double z2,
            double x3, double z3, double x4, double z4,
            double vBottom, double vTop,
            float r, float g, float b, float a) {
        float fyBot = (float) (y + yBottom);
        float fyTop = (float) (y + yTop);
        float fx1 = (float) (x + x1), fz1 = (float) (z + z1);
        float fx2 = (float) (x + x2), fz2 = (float) (z + z2);
        float fx3 = (float) (x + x3), fz3 = (float) (z + z3);
        float fx4 = (float) (x + x4), fz4 = (float) (z + z4);
        float fvBot = (float) vBottom, fvTop = (float) vTop;

        off = putQuad(dst, off, fx1, fyTop, fz1, 1.0F, fvTop, fx1, fyBot, fz1, 1.0F, fvBot, fx2, fyBot, fz2, 0.0F, fvBot, fx2, fyTop, fz2, 0.0F, fvTop, r, g, b, a);
        off = putQuad(dst, off, fx4, fyTop, fz4, 1.0F, fvTop, fx4, fyBot, fz4, 1.0F, fvBot, fx3, fyBot, fz3, 0.0F, fvBot, fx3, fyTop, fz3, 0.0F, fvTop, r, g, b, a);
        off = putQuad(dst, off, fx2, fyTop, fz2, 1.0F, fvTop, fx2, fyBot, fz2, 1.0F, fvBot, fx4, fyBot, fz4, 0.0F, fvBot, fx4, fyTop, fz4, 0.0F, fvTop, r, g, b, a);
        putQuad(dst, off, fx3, fyTop, fz3, 1.0F, fvTop, fx3, fyBot, fz3, 1.0F, fvBot, fx1, fyBot, fz1, 0.0F, fvBot, fx1, fyTop, fz1, 0.0F, fvTop, r, g, b, a);
    }

    private static int putQuad(
            float[] dst, int off,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float r, float g, float b, float a) {
        dst[off] = x0; dst[off + 1] = y0; dst[off + 2] = z0; dst[off + 3] = u0; dst[off + 4] = v0;
        dst[off + 5] = r; dst[off + 6] = g; dst[off + 7] = b; dst[off + 8] = a;
        off += 9;
        dst[off] = x1; dst[off + 1] = y1; dst[off + 2] = z1; dst[off + 3] = u1; dst[off + 4] = v1;
        dst[off + 5] = r; dst[off + 6] = g; dst[off + 7] = b; dst[off + 8] = a;
        off += 9;
        dst[off] = x2; dst[off + 1] = y2; dst[off + 2] = z2; dst[off + 3] = u2; dst[off + 4] = v2;
        dst[off + 5] = r; dst[off + 6] = g; dst[off + 7] = b; dst[off + 8] = a;
        off += 9;
        dst[off] = x3; dst[off + 1] = y3; dst[off + 2] = z3; dst[off + 3] = u3; dst[off + 4] = v3;
        dst[off + 5] = r; dst[off + 6] = g; dst[off + 7] = b; dst[off + 8] = a;
        return off + 9;
    }

    private static void ensureInnerCapacity(int extra) {
        if (innerCount + extra > innerVerts.length) {
            innerVerts = Arrays.copyOf(innerVerts, Math.max(innerVerts.length << 1, innerCount + extra));
        }
    }

    private static void ensureOuterCapacity(int extra) {
        if (outerCount + extra > outerVerts.length) {
            outerVerts = Arrays.copyOf(outerVerts, Math.max(outerVerts.length << 1, outerCount + extra));
        }
    }

    public static void flush() {
        if (!passActive) {
            return;
        }
        try {
            if (segmentCount == 0) {
                return;
            }
            Minecraft.getMinecraft().getTextureManager().bindTexture(TileEntityBeaconRenderer.TEXTURE_BEACON_BEAM);
            GlStateManager.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GlStateManager.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            GlStateManager.disableLighting();
            GlStateManager.disableCull();
            GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);

            Tessellator tess = Tessellator.getInstance();
            BufferBuilder buf = tess.getBuffer();

            GlStateManager.disableBlend();
            GlStateManager.depthMask(true);
            emitBuffer(tess, buf, innerVerts, innerCount);

            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
            GlStateManager.depthMask(false);
            emitBuffer(tess, buf, outerVerts, outerCount);

            GlStateManager.depthMask(true);
            GlStateManager.disableBlend();
            GlStateManager.enableCull();
            GlStateManager.enableLighting();
            GlStateManager.enableTexture2D();
        } finally {
            innerCount = 0;
            outerCount = 0;
            segmentCount = 0;
            passActive = false;
        }
    }

    private static void emitBuffer(Tessellator tess, BufferBuilder buf, float[] data, int floatCount) {
        if (floatCount <= 0) {
            return;
        }
        buf.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        for (int i = 0; i < floatCount; i += FLOATS_PER_VERTEX) {
            buf.pos(data[i], data[i + 1], data[i + 2])
               .tex(data[i + 3], data[i + 4])
               .color(data[i + 5], data[i + 6], data[i + 7], data[i + 8])
               .endVertex();
        }
        tess.draw();
    }
}
