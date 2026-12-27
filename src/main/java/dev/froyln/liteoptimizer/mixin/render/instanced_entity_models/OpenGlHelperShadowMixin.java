package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import net.minecraft.client.renderer.OpenGlHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks active lightmap texture coordinates and custom shader program bindings for AZDO instancing.
 */
@Mixin(OpenGlHelper.class)
public abstract class OpenGlHelperShadowMixin {
    @Inject(method = "setLightmapTextureCoords", at = @At("HEAD"))
    private static void liteoptimizer$trackLightmap(int target, float x, float y, CallbackInfo ci) {
        GlStateShadowTracker.onSetLightmap(target, x, y);
    }

    @Inject(method = "glUseProgram", at = @At("HEAD"))
    private static void liteoptimizer$trackProgram(int program, CallbackInfo ci) {
        GlStateShadowTracker.onUseProgram(program);
    }
}
