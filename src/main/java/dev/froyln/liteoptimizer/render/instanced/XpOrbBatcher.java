package dev.froyln.liteoptimizer.render.instanced;

import java.util.Arrays;

import org.lwjgl.opengl.GL11;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;

/**
 * Collapses all {@code RenderXPOrb} billboard draws in a frame into a single
 * {@link Tessellator#draw()} call. Automatically defers to vanilla when Koris shaders/shadows
 * are active.
 */
public final class XpOrbBatcher {
    public static final ResourceLocation XP_ORB_TEXTURE = new ResourceLocation("textures/entity/experience_orb.png");
    private static final int FLOATS_PER_ORB = 10; // x, y, z, u0, u1, v0, v1, rgbPacked, blockLight, skyLight
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0D);

    private static float[] orbs = new float[64 * FLOATS_PER_ORB];
    private static int orbCount;
    private static boolean active;

    private static float rightX = 1.0F;
    private static float rightY;
    private static float rightZ;
    private static float upX;
    private static float upY = 1.0F;
    private static float upZ;

    private XpOrbBatcher() {
    }

    public static void beginFrame() {
        orbCount = 0;
        active = !EntityShadowBatcher.isKorisShaderOrShadowActive();
    }

    public static boolean isActive() {
        return active;
    }

    public static int getOrbCount() {
        return orbCount;
    }

    public static void computeBillboardBasis(float playerViewY, float playerViewX, boolean invertedThirdPerson, float[] out) {
        float yaw = (180.0F - playerViewY) * DEG_TO_RAD;
        float pitch = (invertedThirdPerson ? -1.0F : 1.0F) * (-playerViewX) * DEG_TO_RAD;
        float cy = MathHelper.cos(yaw);
        float sy = MathHelper.sin(yaw);
        float cp = MathHelper.cos(pitch);
        float sp = MathHelper.sin(pitch);
        // R_y(yaw) * R_x(pitch) applied to right=(1,0,0) and up=(0,1,0)
        out[0] = cy;
        out[1] = 0.0F;
        out[2] = -sy;
        out[3] = sy * sp;
        out[4] = cp;
        out[5] = cy * sp;
    }

    public static boolean enqueue(
        EntityXPOrb orb,
        double x,
        double y,
        double z,
        float partialTicks,
        RenderManager renderManager
    ) {
        if (!active || orb == null || renderManager == null || orb.hasCustomName()) {
            return false;
        }
        if (orbCount == 0) {
            boolean inverted = renderManager.options != null && renderManager.options.thirdPersonView == 2;
            float[] basis = new float[6];
            computeBillboardBasis(renderManager.playerViewY, renderManager.playerViewX, inverted, basis);
            rightX = basis[0];
            rightY = basis[1];
            rightZ = basis[2];
            upX = basis[3];
            upY = basis[4];
            upZ = basis[5];
        }

        int tex = orb.getTextureByXP();
        float u0 = (float) ((tex % 4) * 16) / 64.0F;
        float u1 = (float) ((tex % 4) * 16 + 16) / 64.0F;
        float v0 = (float) ((tex / 4) * 16) / 64.0F;
        float v1 = (float) ((tex / 4) * 16 + 16) / 64.0F;

        int bright = orb.getBrightnessForRender();
        int blockLight = bright & 0xFFFF;
        int skyLight = (bright >>> 16) & 0xFFFF;

        float phase = ((float) orb.xpColor + partialTicks) * 0.5F;
        int r = (int) ((MathHelper.sin(phase) + 1.0F) * 0.5F * 255.0F);
        int g = 255;
        int b = (int) ((MathHelper.sin(phase + 4.1887903F) + 1.0F) * 0.1F * 255.0F);
        int packedColor = (128 << 24) | (b << 16) | (g << 8) | r;

        pushOrb((float) x, (float) (y + 0.1D), (float) z, u0, u1, v0, v1, packedColor, blockLight, skyLight);
        return true;
    }

    public static void pushOrb(
        float x, float y, float z,
        float u0, float u1, float v0, float v1,
        int packedColor, int blockLight, int skyLight
    ) {
        int off = orbCount * FLOATS_PER_ORB;
        if (off + FLOATS_PER_ORB > orbs.length) {
            orbs = Arrays.copyOf(orbs, orbs.length << 1);
        }
        orbs[off] = x;
        orbs[off + 1] = y;
        orbs[off + 2] = z;
        orbs[off + 3] = u0;
        orbs[off + 4] = u1;
        orbs[off + 5] = v0;
        orbs[off + 6] = v1;
        orbs[off + 7] = Float.intBitsToFloat(packedColor);
        orbs[off + 8] = (float) blockLight;
        orbs[off + 9] = (float) skyLight;
        orbCount++;
    }

    public static void flush(TextureManager textureManager) {
        int count = orbCount;
        orbCount = 0;
        active = false;
        if (count == 0 || textureManager == null) {
            return;
        }
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        boolean finished = false;
        GlStateManager.disableLighting();
        GlStateManager.enableAlpha();
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        textureManager.bindTexture(XP_ORB_TEXTURE);
        try {
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
            final float scale = 0.3F;
            final float lx = -0.5F * scale;
            final float rx = 0.5F * scale;
            final float by = -0.25F * scale;
            final float ty = 0.75F * scale;

            float[] d = orbs;
            for (int i = 0; i < count; i++) {
                int off = i * FLOATS_PER_ORB;
                float cx = d[off];
                float cy = d[off + 1];
                float cz = d[off + 2];
                float u0 = d[off + 3];
                float u1 = d[off + 4];
                float v0 = d[off + 5];
                float v1 = d[off + 6];
                int col = Float.floatToRawIntBits(d[off + 7]);
                int r = col & 255;
                int g = (col >>> 8) & 255;
                int b = (col >>> 16) & 255;
                int a = (col >>> 24) & 255;
                int bl = (int) d[off + 8];
                int sl = (int) d[off + 9];

                emitVertex(buffer, cx + rightX * lx + upX * by, cy + rightY * lx + upY * by, cz + rightZ * lx + upZ * by, u0, v1, r, g, b, a, sl, bl);
                emitVertex(buffer, cx + rightX * rx + upX * by, cy + rightY * rx + upY * by, cz + rightZ * rx + upZ * by, u1, v1, r, g, b, a, sl, bl);
                emitVertex(buffer, cx + rightX * rx + upX * ty, cy + rightY * rx + upY * ty, cz + rightZ * rx + upZ * ty, u1, v0, r, g, b, a, sl, bl);
                emitVertex(buffer, cx + rightX * lx + upX * ty, cy + rightY * lx + upY * ty, cz + rightZ * lx + upZ * ty, u0, v0, r, g, b, a, sl, bl);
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
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableBlend();
            GlStateManager.enableLighting();
        }
    }

    private static void emitVertex(
        BufferBuilder buffer,
        float x, float y, float z,
        float u, float v,
        int r, int g, int b, int a,
        int skyLight, int blockLight
    ) {
        buffer.pos((double) x, (double) y, (double) z)
            .tex((double) u, (double) v)
            .color(r, g, b, a)
            .lightmap(skyLight, blockLight)
            .endVertex();
    }
}
