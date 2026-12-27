package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.DynamicTileModel;
import net.minecraft.client.model.ModelBanner;
import net.minecraft.client.renderer.tileentity.TileEntityBannerRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(TileEntityBannerRenderer.class)
public abstract class TileEntityBannerRendererMixin implements DynamicTileModel {
    @Shadow @Final private ModelBanner bannerModel;

    @Override
    public boolean liteoptimizer$usesVanillaParts() {
        return ((Object) this).getClass() == TileEntityBannerRenderer.class
                && this.bannerModel != null && this.bannerModel.getClass() == ModelBanner.class;
    }
}
