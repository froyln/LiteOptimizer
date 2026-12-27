package dev.froyln.liteoptimizer.render;

import java.lang.reflect.Method;
import java.util.Arrays;

import org.lwjgl.opengl.GL11;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * Accumulates entity shadow quads emitted during {@code RenderGlobal.renderEntities} into a flat
 * primitive array and uploads them in a single {@link Tessellator#draw()} call. Automatically
 * defers to per-entity rendering when Koris shader packs or shadow depth passes are active.
 */
public final class EntityShadowBatcher {
    public static final ResourceLocation SHADOW_TEXTURE = new ResourceLocation("textures/misc/shadow.png");
    private static final int FLOATS_PER_QUAD = 10;

    private static final Method KORIS_SHADOW_CHECK = findMethod("dev.froyln.koris.render.ShadowDepthPass", "isRenderingShadow");
    private static final Method KORIS_PACK_CHECK = findMethod("dev.froyln.koris.render.WorldPostProcess", "isPackActive");

    private static float[] quads = new float[256 * FLOATS_PER_QUAD];
    private static int quadCount;
    private static boolean active;

    private static final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

    private EntityShadowBatcher() {
    }

    private static Method findMethod(String className, String methodName) {
        try {
            Class<?> cls = Class.forName(className, false, EntityShadowBatcher.class.getClassLoader());
            return cls.getMethod(methodName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean invokeBoolean(Method method) {
        if (method == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(method.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isKorisShaderOrShadowActive() {
        return invokeBoolean(KORIS_SHADOW_CHECK) || invokeBoolean(KORIS_PACK_CHECK);
    }

    public static void beginFrame() {
        quadCount = 0;
        active = !isKorisShaderOrShadowActive();
    }

    public static boolean isActive() {
        return active;
    }

    public static int getQuadCount() {
        return quadCount;
    }

    public static void reset() {
        quadCount = 0;
        active = false;
    }

    public static void pushQuad(
            float x0, float x1, float y0,
            float z0, float z1,
            float u0, float u1,
            float v0, float v1,
            float alpha) {
        int off = quadCount * FLOATS_PER_QUAD;
        if (off + FLOATS_PER_QUAD > quads.length) {
            quads = Arrays.copyOf(quads, quads.length << 1);
        }
        quads[off] = x0;
        quads[off + 1] = x1;
        quads[off + 2] = y0;
        quads[off + 3] = z0;
        quads[off + 4] = z1;
        quads[off + 5] = u0;
        quads[off + 6] = u1;
        quads[off + 7] = v0;
        quads[off + 8] = v1;
        quads[off + 9] = alpha;
        quadCount++;
    }

    public static void collectShadow(
            World world,
            Entity entityIn,
            float shadowSize,
            double x,
            double y,
            double z,
            float shadowAlpha,
            float partialTicks) {
        if (world == null || entityIn == null || shadowSize <= 0.0F || shadowAlpha <= 0.0F) {
            return;
        }
        float size = shadowSize;
        if (entityIn instanceof EntityLiving) {
            EntityLiving living = (EntityLiving) entityIn;
            size *= living.getRenderSizeModifier();
            if (living.isChild()) {
                size *= 0.5F;
            }
        }
        double entityX = entityIn.lastTickPosX + (entityIn.posX - entityIn.lastTickPosX) * (double) partialTicks;
        double entityY = entityIn.lastTickPosY + (entityIn.posY - entityIn.lastTickPosY) * (double) partialTicks;
        double entityZ = entityIn.lastTickPosZ + (entityIn.posZ - entityIn.lastTickPosZ) * (double) partialTicks;
        int minX = MathHelper.floor(entityX - (double) size);
        int maxX = MathHelper.floor(entityX + (double) size);
        int minY = MathHelper.floor(entityY - (double) size);
        int maxY = MathHelper.floor(entityY);
        int minZ = MathHelper.floor(entityZ - (double) size);
        int maxZ = MathHelper.floor(entityZ + (double) size);
        double offsetX = x - entityX;
        double offsetY = y - entityY;
        double offsetZ = z - entityZ;
        double invDoubleSize = 0.5D / (double) size;

        int lastCx = Integer.MIN_VALUE;
        int lastCz = Integer.MIN_VALUE;
        Chunk chunk = null;

        for (int bz = minZ; bz <= maxZ; bz++) {
            int cz = bz >> 4;
            for (int bx = minX; bx <= maxX; bx++) {
                int cx = bx >> 4;
                if (cx != lastCx || cz != lastCz) {
                    lastCx = cx;
                    lastCz = cz;
                    chunk = world.getChunk(cx, cz);
                }
                if (chunk == null || chunk.isEmpty()) {
                    continue;
                }
                for (int by = minY; by <= maxY; by++) {
                    IBlockState below = chunk.getBlockState(bx, by - 1, bz);
                    if (below.getRenderType() == EnumBlockRenderType.INVISIBLE || !below.isFullCube()) {
                        continue;
                    }
                    scratchPos.setPos(bx, by, bz);
                    if (world.getLightFromNeighbors(scratchPos) <= 3) {
                        continue;
                    }
                    double alpha = ((double) shadowAlpha - (y - ((double) by + offsetY)) * 0.5D)
                            * 0.5D * (double) world.getLightBrightness(scratchPos);
                    if (alpha < 0.0D) {
                        continue;
                    }
                    if (alpha > 1.0D) {
                        alpha = 1.0D;
                    }
                    AxisAlignedBB box = below.getBoundingBox(world, scratchPos);
                    double x0 = (double) bx + box.minX + offsetX;
                    double x1 = (double) bx + box.maxX + offsetX;
                    double y0 = (double) by + box.minY + offsetY + 0.015625D;
                    double z0 = (double) bz + box.minZ + offsetZ;
                    double z1 = (double) bz + box.maxZ + offsetZ;
                    float u0 = (float) ((x - x0) * invDoubleSize + 0.5D);
                    float u1 = (float) ((x - x1) * invDoubleSize + 0.5D);
                    float v0 = (float) ((z - z0) * invDoubleSize + 0.5D);
                    float v1 = (float) ((z - z1) * invDoubleSize + 0.5D);
                    pushQuad((float) x0, (float) x1, (float) y0, (float) z0, (float) z1, u0, u1, v0, v1, (float) alpha);
                }
            }
        }
    }

    public static void flush(TextureManager textureManager) {
        int count = quadCount;
        quadCount = 0;
        active = false;
        if (count == 0 || textureManager == null) {
            return;
        }
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        boolean finished = false;
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        textureManager.bindTexture(SHADOW_TEXTURE);
        GlStateManager.depthMask(false);
        try {
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            float[] data = quads;
            for (int i = 0; i < count; i++) {
                int off = i * FLOATS_PER_QUAD;
                double x0 = data[off];
                double x1 = data[off + 1];
                double y0 = data[off + 2];
                double z0 = data[off + 3];
                double z1 = data[off + 4];
                double u0 = data[off + 5];
                double u1 = data[off + 6];
                double v0 = data[off + 7];
                double v1 = data[off + 8];
                float a = data[off + 9];
                buffer.pos(x0, y0, z0).tex(u0, v0).color(1.0F, 1.0F, 1.0F, a).endVertex();
                buffer.pos(x0, y0, z1).tex(u0, v1).color(1.0F, 1.0F, 1.0F, a).endVertex();
                buffer.pos(x1, y0, z1).tex(u1, v1).color(1.0F, 1.0F, 1.0F, a).endVertex();
                buffer.pos(x1, y0, z0).tex(u1, v0).color(1.0F, 1.0F, 1.0F, a).endVertex();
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
            GlStateManager.depthMask(true);
        }
    }
}
