package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import dev.froyln.liteoptimizer.render.instanced.DynamicTileModel;
import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class DynamicTileDispatchMixin {
    @Redirect(method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V"))
    private void liteoptimizer$animatedParts(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
            double x, double y, double z, float partial, int damage, float alpha) {
        if (!GlStateShadowTracker.isTracking()) {
            renderer.render(tile, x, y, z, partial, damage, alpha);
            return;
        }
        boolean animated = renderer instanceof DynamicTileModel;
        boolean standard = animated && ((DynamicTileModel) renderer).liteoptimizer$usesVanillaParts()
                && damage < 0 && alpha == 1.0F && !EntityShadowBatcher.isKorisShaderOrShadowActive();
        boolean custom = renderer.getClass().getPackage() != TileEntitySpecialRenderer.class.getPackage();
        boolean defer = custom || (animated && !standard);
        // Never reorder blended parts across tile boundaries. Keep vanilla animation and GL setup.
        boolean blended = standard && GlStateShadowTracker.canInstanceBlendedTile();
        if (defer) InstancedEntityRenderer.flushIfPending();
        if (blended) InstancedEntityRenderer.beginBlendedTile();
        boolean previous = InstancedEntityRenderer.bypass(defer);
        try {
            renderer.render(tile, x, y, z, partial, damage, alpha);
        } finally {
            InstancedEntityRenderer.bypass(previous);
            if (blended) InstancedEntityRenderer.endBlendedTile();
        }
    }
}
