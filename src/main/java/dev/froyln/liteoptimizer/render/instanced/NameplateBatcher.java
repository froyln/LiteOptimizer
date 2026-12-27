package dev.froyln.liteoptimizer.render.instanced;

import java.util.Arrays;

import org.lwjgl.opengl.GL11;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import repack.joml.Matrix4f;

/**
 * Batches {@code EntityRenderer.drawNameplate} calls during {@code RenderGlobal.renderEntities}
 * so all nameplate backgrounds draw in at most 2 calls (non-sneaking & sneaking) and all text
 * shares minimal GL state changes instead of toggling lighting/blend/depth/texture per entity.
 */
public final class NameplateBatcher {
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0D);
    private static final float SCALE = 0.025F;
    private static final Matrix4f SCRATCH_MAT = new Matrix4f();

    private static boolean passActive;
    private static int count;
    private static FontRenderer[] fontRenderers = new FontRenderer[32];
    private static String[] texts = new String[32];
    private static float[] posX = new float[32];
    private static float[] posY = new float[32];
    private static float[] posZ = new float[32];
    private static int[] vShifts = new int[32];
    private static float[] yawArr = new float[32];
    private static float[] pitchArr = new float[32];
    private static int[] halfWidths = new int[32];
    private static boolean[] frontalArr = new boolean[32];
    private static boolean[] sneakingArr = new boolean[32];

    private NameplateBatcher() {
    }

    public static void beginFrame() {
        clear();
        passActive = !EntityShadowBatcher.isKorisShaderOrShadowActive();
    }

    public static void resetForTest() {
        clear();
        passActive = true;
    }

    public static int getCount() {
        return count;
    }

    public static boolean tryEnqueue(
            FontRenderer fr, String str,
            float x, float y, float z, int verticalShift,
            float viewerYaw, float viewerPitch,
            boolean isThirdPersonFrontal, boolean isSneaking) {
        if (!passActive || fr == null || fr.getClass() != FontRenderer.class || str == null) {
            return false;
        }
        enqueueRaw(fr, str, fr.getStringWidth(str) / 2, x, y, z, verticalShift, viewerYaw, viewerPitch, isThirdPersonFrontal, isSneaking);
        return true;
    }

    public static void enqueueForTest(
            String str, int halfWidth,
            float x, float y, float z, int verticalShift,
            float viewerYaw, float viewerPitch,
            boolean isThirdPersonFrontal, boolean isSneaking) {
        enqueueRaw(null, str, halfWidth, x, y, z, verticalShift, viewerYaw, viewerPitch, isThirdPersonFrontal, isSneaking);
    }

    private static void enqueueRaw(
            FontRenderer fr, String str, int halfW,
            float x, float y, float z, int verticalShift,
            float viewerYaw, float viewerPitch,
            boolean isThirdPersonFrontal, boolean isSneaking) {
        if (count >= texts.length) {
            grow(texts.length << 1);
        }
        int i = count++;
        fontRenderers[i] = fr;
        texts[i] = str;
        halfWidths[i] = halfW;
        posX[i] = x;
        posY[i] = y;
        posZ[i] = z;
        vShifts[i] = verticalShift;
        yawArr[i] = viewerYaw;
        pitchArr[i] = viewerPitch;
        frontalArr[i] = isThirdPersonFrontal;
        sneakingArr[i] = isSneaking;
    }

    private static void grow(int newCap) {
        fontRenderers = Arrays.copyOf(fontRenderers, newCap);
        texts = Arrays.copyOf(texts, newCap);
        halfWidths = Arrays.copyOf(halfWidths, newCap);
        posX = Arrays.copyOf(posX, newCap);
        posY = Arrays.copyOf(posY, newCap);
        posZ = Arrays.copyOf(posZ, newCap);
        vShifts = Arrays.copyOf(vShifts, newCap);
        yawArr = Arrays.copyOf(yawArr, newCap);
        pitchArr = Arrays.copyOf(pitchArr, newCap);
        frontalArr = Arrays.copyOf(frontalArr, newCap);
        sneakingArr = Arrays.copyOf(sneakingArr, newCap);
    }

    /** Pure-Java billboard matrix matching vanilla {@code EntityRenderer.drawNameplate}. */
    public static Matrix4f buildBillboardMatrix(
            float x, float y, float z, float viewerYaw, float viewerPitch, boolean isThirdPersonFrontal, Matrix4f dst) {
        dst.identity();
        dst.translate(x, y, z);
        dst.rotateY(-viewerYaw * DEG_TO_RAD);
        dst.rotateX((isThirdPersonFrontal ? -1.0F : 1.0F) * viewerPitch * DEG_TO_RAD);
        dst.scale(-SCALE, -SCALE, SCALE);
        return dst;
    }

    public static void flush() {
        if (!passActive) {
            return;
        }
        try {
            int n = count;
            if (n == 0) {
                return;
            }
            boolean hasNormal = false;
            boolean hasSneak = false;
            for (int i = 0; i < n; i++) {
                if (sneakingArr[i]) {
                    hasSneak = true;
                } else {
                    hasNormal = true;
                }
            }

            GlStateManager.disableLighting();
            GlStateManager.depthMask(false);
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
            GlStateManager.disableTexture2D();

            Tessellator tess = Tessellator.getInstance();
            BufferBuilder buf = tess.getBuffer();

            if (hasNormal) {
                GlStateManager.disableDepth();
                emitBackgrounds(tess, buf, n, false);
            }
            if (hasSneak) {
                GlStateManager.enableDepth();
                emitBackgrounds(tess, buf, n, true);
            }

            GlStateManager.enableTexture2D();

            if (hasNormal) {
                GlStateManager.disableDepth();
                GlStateManager.depthMask(false);
                for (int i = 0; i < n; i++) {
                    if (!sneakingArr[i]) {
                        drawSingleText(i, 553648127);
                    }
                }
            }

            GlStateManager.enableDepth();
            GlStateManager.depthMask(true);
            for (int i = 0; i < n; i++) {
                drawSingleText(i, sneakingArr[i] ? 553648127 : -1);
            }

            GlStateManager.enableLighting();
            GlStateManager.disableBlend();
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        } finally {
            clear();
            passActive = false;
        }
    }

    private static void emitBackgrounds(Tessellator tess, BufferBuilder buf, int n, boolean sneakingOnly) {
        buf.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        for (int i = 0; i < n; i++) {
            if (sneakingArr[i] != sneakingOnly) {
                continue;
            }
            Matrix4f m = buildBillboardMatrix(posX[i], posY[i], posZ[i], yawArr[i], pitchArr[i], frontalArr[i], SCRATCH_MAT);
            float lx = (float) (-halfWidths[i] - 1);
            float rx = (float) (halfWidths[i] + 1);
            float ty = (float) (-1 + vShifts[i]);
            float by = (float) (8 + vShifts[i]);
            putTransformed(buf, m, lx, ty);
            putTransformed(buf, m, lx, by);
            putTransformed(buf, m, rx, by);
            putTransformed(buf, m, rx, ty);
        }
        tess.draw();
    }

    private static void putTransformed(BufferBuilder buf, Matrix4f m, float x, float y) {
        float tx = m.m00() * x + m.m10() * y + m.m30();
        float ty = m.m01() * x + m.m11() * y + m.m31();
        float tz = m.m02() * x + m.m12() * y + m.m32();
        buf.pos(tx, ty, tz).color(0.0F, 0.0F, 0.0F, 0.25F).endVertex();
    }

    private static void drawSingleText(int i, int color) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(posX[i], posY[i], posZ[i]);
        GlStateManager.glNormal3f(0.0F, 1.0F, 0.0F);
        GlStateManager.rotate(-yawArr[i], 0.0F, 1.0F, 0.0F);
        GlStateManager.rotate((frontalArr[i] ? -1.0F : 1.0F) * pitchArr[i], 1.0F, 0.0F, 0.0F);
        GlStateManager.scale(-SCALE, -SCALE, SCALE);
        fontRenderers[i].drawString(texts[i], -halfWidths[i], vShifts[i], color);
        GlStateManager.popMatrix();
    }

    private static void clear() {
        for (int i = 0; i < count; i++) {
            fontRenderers[i] = null;
            texts[i] = null;
        }
        count = 0;
    }
}
