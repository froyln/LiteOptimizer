package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.NameplateBatcher;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures {@code EntityRenderer.drawNameplate} calls so backgrounds and text flush in grouped
 * passes instead of toggling GL lighting/blend/depth/texture state per entity.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererNameplateMixin {
    @Inject(method = "drawNameplate", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$batchNameplate(
            FontRenderer fontRendererIn, String str,
            float x, float y, float z, int verticalShift,
            float viewerYaw, float viewerPitch,
            boolean isThirdPersonFrontal, boolean isSneaking, CallbackInfo ci) {
        if (NameplateBatcher.tryEnqueue(fontRendererIn, str, x, y, z, verticalShift, viewerYaw, viewerPitch, isThirdPersonFrontal, isSneaking)) {
            ci.cancel();
        }
    }
}
