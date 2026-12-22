package dev.froyln.liteoptimizer.render;

import java.util.Collection;
import net.minecraft.client.model.ModelBanner;
import net.minecraft.client.renderer.BannerTextures;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

/** The supports are static. Each cloth panel still waves at its own vanilla phase. */
public final class BannerCloth {
    private static final ModelBanner MODEL = new ModelBanner();

    private BannerCloth() {}

    public static void draw(Collection<TileEntityBanner> banners, float partialTicks) {
        if (banners.isEmpty()) return;
        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        float time = dispatcher.world.getTotalWorldTime();
        MODEL.bannerSlate.rotationPointY = -32;
        RenderHelper.enableStandardItemLighting();
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableRescaleNormal();
        try {
            for (TileEntityBanner banner : banners) {
                if (banner.isInvalid() || banner.getWorld() != dispatcher.world || TileEntityFrustum.isOutside(banner)
                        || banner.getDistanceSq(dispatcher.entityX, dispatcher.entityY, dispatcher.entityZ)
                        >= banner.getMaxRenderDistanceSquared()) continue;
                ResourceLocation texture = BannerTextures.BANNER_DESIGNS.getResourceLocation(
                        banner.getPatternResourceLocation(), banner.getPatternList(), banner.getColorList());
                if (texture == null) continue;
                dispatcher.renderEngine.bindTexture(texture);
                BlockPos p = banner.getPos();
                int light = dispatcher.world.getCombinedLight(p, 0);
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 65535, light >>> 16);
                int rotation = banner.getBlockMetadata() + (banner.getBlockType() == Blocks.WALL_BANNER ? 14 : 0);
                float phase = p.getX() * 7 + p.getY() * 9 + p.getZ() * 13 + time + partialTicks;
                MODEL.bannerSlate.rotateAngleX = (-0.0125f + 0.01f * MathHelper.cos(phase * (float) Math.PI * 0.02f))
                        * (float) Math.PI;
                GlStateManager.pushMatrix();
                try {
                    GlStateManager.translate(p.getX() - TileEntityRendererDispatcher.staticPlayerX + 0.5,
                            p.getY() - TileEntityRendererDispatcher.staticPlayerY + (rotation < 16 ? 0.5 : -1.0 / 6),
                            p.getZ() - TileEntityRendererDispatcher.staticPlayerZ + 0.5);
                    GlStateManager.rotate(BlockEntityModel.yaw(rotation), 0, 1, 0);
                    if (rotation >= 16) GlStateManager.translate(0, -0.3125f, -0.4375f);
                    GlStateManager.scale(2f / 3, -2f / 3, -2f / 3);
                    MODEL.bannerSlate.render(1f / 16);
                } finally {
                    GlStateManager.popMatrix();
                }
            }
        } finally {
            GlStateManager.disableRescaleNormal();
        }
    }
}
