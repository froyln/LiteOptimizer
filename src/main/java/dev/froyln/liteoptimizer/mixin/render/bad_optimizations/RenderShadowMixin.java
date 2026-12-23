package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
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
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Zero-allocation, lazy-GL replacement for {@link Render#renderShadow}: skips all OpenGL state
 * changes and {@code getLightFromNeighbors} lookups when no lit full cube receives a shadow.
 */
@Mixin(Render.class)
public abstract class RenderShadowMixin {
    @Shadow @Final private static ResourceLocation SHADOW_TEXTURES;
    @Shadow @Final protected RenderManager renderManager;
    @Shadow protected float shadowSize;

    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$lazyRenderShadow(Entity entityIn, double x, double y, double z,
                                                float shadowAlpha, float partialTicks, CallbackInfo ci) {
        World world = this.renderManager.world;
        float size = this.shadowSize;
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

        boolean started = false;
        Tessellator tessellator = null;
        BufferBuilder buffer = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int lastCx = Integer.MIN_VALUE;
        int lastCz = Integer.MIN_VALUE;
        Chunk chunk = null;

        boolean finished = false;
        try {
            for (int bz = minZ; bz <= maxZ; bz++) {
                int cz = bz >> 4;
                for (int bx = minX; bx <= maxX; bx++) {
                    int cx = bx >> 4;
                    if (cx != lastCx || cz != lastCz) {
                        lastCx = cx;
                        lastCz = cz;
                        chunk = world.getChunk(cx, cz);
                    }
                    if (chunk.isEmpty()) {
                        continue;
                    }
                    for (int by = minY; by <= maxY; by++) {
                        IBlockState below = chunk.getBlockState(bx, by - 1, bz);
                        if (below.getRenderType() == EnumBlockRenderType.INVISIBLE || !below.isFullCube()) {
                            continue;
                        }
                        pos.setPos(bx, by, bz);
                        if (world.getLightFromNeighbors(pos) <= 3) {
                            continue;
                        }
                        double alpha = ((double) shadowAlpha - (y - ((double) by + offsetY)) / 2.0D)
                            * 0.5D * (double) world.getLightBrightness(pos);
                        if (alpha < 0.0D) {
                            continue;
                        }
                        if (alpha > 1.0D) {
                            alpha = 1.0D;
                        }

                        if (!started) {
                            GlStateManager.enableBlend();
                            GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                            this.renderManager.renderEngine.bindTexture(SHADOW_TEXTURES);
                            GlStateManager.depthMask(false);
                            tessellator = Tessellator.getInstance();
                            buffer = tessellator.getBuffer();
                            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
                            started = true;
                        }

                        AxisAlignedBB box = below.getBoundingBox(world, pos);
                        double x0 = (double) bx + box.minX + offsetX;
                        double x1 = (double) bx + box.maxX + offsetX;
                        double y0 = (double) by + box.minY + offsetY + 0.015625D;
                        double z0 = (double) bz + box.minZ + offsetZ;
                        double z1 = (double) bz + box.maxZ + offsetZ;
                        float u0 = (float) ((x - x0) / 2.0D / (double) size + 0.5D);
                        float u1 = (float) ((x - x1) / 2.0D / (double) size + 0.5D);
                        float v0 = (float) ((z - z0) / 2.0D / (double) size + 0.5D);
                        float v1 = (float) ((z - z1) / 2.0D / (double) size + 0.5D);
                        float a = (float) alpha;
                        buffer.pos(x0, y0, z0).tex(u0, v0).color(1.0F, 1.0F, 1.0F, a).endVertex();
                        buffer.pos(x0, y0, z1).tex(u0, v1).color(1.0F, 1.0F, 1.0F, a).endVertex();
                        buffer.pos(x1, y0, z1).tex(u1, v1).color(1.0F, 1.0F, 1.0F, a).endVertex();
                        buffer.pos(x1, y0, z0).tex(u1, v0).color(1.0F, 1.0F, 1.0F, a).endVertex();
                    }
                }
            }
            finished = true;
        } finally {
            if (started) {
                if (finished) {
                    tessellator.draw();
                } else {
                    try {
                        buffer.finishDrawing();
                    } catch (IllegalStateException ignored) {
                    }
                    buffer.reset();
                }
            }
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableBlend();
            GlStateManager.depthMask(true);
        }
        ci.cancel();
    }
}
