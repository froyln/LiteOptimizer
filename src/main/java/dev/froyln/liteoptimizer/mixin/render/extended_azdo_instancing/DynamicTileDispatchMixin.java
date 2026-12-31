package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import dev.froyln.liteoptimizer.render.instanced.DynamicTileModel;
import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityBedRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEndGatewayRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEndPortalRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnderChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityMobSpawnerRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityPistonRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySignRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySkullRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityStructureRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Low priority: Koris redirects the same call and crashes when it loses it, so this one must give way. */
@Mixin(value = TileEntityRendererDispatcher.class, priority = 900)
public abstract class DynamicTileDispatchMixin {
    @Redirect(method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V"))
    private void liteoptimizer$animatedParts(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
            double x, double y, double z, float partial, int damage, float alpha) {
        // Exact types also distinguish custom renderers in the obfuscated default package.
        Class<?> type = renderer.getClass();
        if (!GlStateShadowTracker.isTracking()
                || type == TileEntityMobSpawnerRenderer.class
                || type == TileEntityChestRenderer.class
                || type == TileEntityEnderChestRenderer.class
                || type == TileEntityBedRenderer.class
                || type == TileEntityBeaconRenderer.class
                || type == TileEntityPistonRenderer.class
                || type == TileEntitySignRenderer.class
                || type == TileEntitySkullRenderer.class
                || type == TileEntityStructureRenderer.class
                || type == TileEntityEndGatewayRenderer.class
                || type == TileEntityEndPortalRenderer.class) {
            renderer.render(tile, x, y, z, partial, damage, alpha);
            return;
        }
        boolean animated = renderer instanceof DynamicTileModel;
        boolean standard = animated && ((DynamicTileModel) renderer).liteoptimizer$usesVanillaParts()
                && damage < 0 && alpha == 1.0F && !EntityShadowBatcher.isKorisShaderOrShadowActive();
        boolean defer = !standard;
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
