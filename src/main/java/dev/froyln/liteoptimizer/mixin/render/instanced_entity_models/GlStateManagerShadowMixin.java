package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import java.nio.FloatBuffer;

import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.util.vector.Quaternion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors fixed-function matrix and state changes into {@link GlStateShadowTracker} while the
 * entity rendering pass is active (single boolean branch when inactive).
 */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerShadowMixin {
    @Inject(method = "matrixMode", at = @At("HEAD"))
    private static void liteoptimizer$trackMatrixMode(int mode, CallbackInfo ci) {
        GlStateShadowTracker.onMatrixMode(mode);
    }

    @Inject(method = "pushMatrix", at = @At("HEAD"))
    private static void liteoptimizer$trackPushMatrix(CallbackInfo ci) {
        GlStateShadowTracker.onPushMatrix();
    }

    @Inject(method = "popMatrix", at = @At("HEAD"))
    private static void liteoptimizer$trackPopMatrix(CallbackInfo ci) {
        GlStateShadowTracker.onPopMatrix();
    }

    @Inject(method = "loadIdentity", at = @At("HEAD"))
    private static void liteoptimizer$trackLoadIdentity(CallbackInfo ci) {
        GlStateShadowTracker.onLoadIdentity();
    }

    @Inject(method = "translate(FFF)V", at = @At("HEAD"))
    private static void liteoptimizer$trackTranslateF(float x, float y, float z, CallbackInfo ci) {
        GlStateShadowTracker.onTranslate(x, y, z);
    }

    @Inject(method = "translate(DDD)V", at = @At("HEAD"))
    private static void liteoptimizer$trackTranslateD(double x, double y, double z, CallbackInfo ci) {
        GlStateShadowTracker.onTranslate((float) x, (float) y, (float) z);
    }

    @Inject(method = "scale(FFF)V", at = @At("HEAD"))
    private static void liteoptimizer$trackScaleF(float x, float y, float z, CallbackInfo ci) {
        GlStateShadowTracker.onScale(x, y, z);
    }

    @Inject(method = "scale(DDD)V", at = @At("HEAD"))
    private static void liteoptimizer$trackScaleD(double x, double y, double z, CallbackInfo ci) {
        GlStateShadowTracker.onScale((float) x, (float) y, (float) z);
    }

    @Inject(method = "rotate(FFFF)V", at = @At("HEAD"))
    private static void liteoptimizer$trackRotate(float angle, float x, float y, float z, CallbackInfo ci) {
        GlStateShadowTracker.onRotate(angle, x, y, z);
    }

    @Inject(method = "rotate(Lorg/lwjgl/util/vector/Quaternion;)V", at = @At("HEAD"))
    private static void liteoptimizer$trackRotateQuat(Quaternion q, CallbackInfo ci) {
        GlStateShadowTracker.onRotate(q);
    }

    @Inject(method = "multMatrix", at = @At("HEAD"))
    private static void liteoptimizer$trackMultMatrix(FloatBuffer buf, CallbackInfo ci) {
        GlStateShadowTracker.onMultMatrix(buf);
    }

    @Inject(method = "color(FFFF)V", at = @At("HEAD"))
    private static void liteoptimizer$trackColor4(float r, float g, float b, float a, CallbackInfo ci) {
        GlStateShadowTracker.onColor(r, g, b, a);
    }

    @Inject(method = "color(FFF)V", at = @At("HEAD"))
    private static void liteoptimizer$trackColor3(float r, float g, float b, CallbackInfo ci) {
        GlStateShadowTracker.onColor(r, g, b, 1.0F);
    }

    @Inject(method = "resetColor", at = @At("HEAD"))
    private static void liteoptimizer$trackResetColor(CallbackInfo ci) {
        GlStateShadowTracker.onResetColor();
    }

    @Inject(method = "setActiveTexture", at = @At("HEAD"))
    private static void liteoptimizer$trackActiveTexture(int unit, CallbackInfo ci) {
        GlStateShadowTracker.onActiveTexture(unit);
    }

    @Inject(method = "bindTexture", at = @At("HEAD"))
    private static void liteoptimizer$trackBindTexture(int texture, CallbackInfo ci) {
        GlStateShadowTracker.onBindTexture(texture);
    }

    @Inject(method = "enableBlend", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableBlend(CallbackInfo ci) {
        GlStateShadowTracker.onBlend(true);
    }

    @Inject(method = "disableBlend", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableBlend(CallbackInfo ci) {
        GlStateShadowTracker.onBlend(false);
    }

    @Inject(method = "enableLighting", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableLighting(CallbackInfo ci) {
        GlStateShadowTracker.onLighting(true);
    }

    @Inject(method = "disableLighting", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableLighting(CallbackInfo ci) {
        GlStateShadowTracker.onLighting(false);
    }

    @Inject(method = "enableAlpha", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableAlpha(CallbackInfo ci) {
        GlStateShadowTracker.onAlpha(true);
    }

    @Inject(method = "disableAlpha", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableAlpha(CallbackInfo ci) {
        GlStateShadowTracker.onAlpha(false);
    }

    @Inject(method = "alphaFunc", at = @At("HEAD"))
    private static void liteoptimizer$trackAlphaFunc(int func, float ref, CallbackInfo ci) {
        GlStateShadowTracker.onAlphaFunc(func, ref);
    }

    @Inject(method = "enableCull", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableCull(CallbackInfo ci) {
        GlStateShadowTracker.onCull(true);
    }

    @Inject(method = "disableCull", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableCull(CallbackInfo ci) {
        GlStateShadowTracker.onCull(false);
    }

    @Inject(method = "enableTexture2D", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableTex2D(CallbackInfo ci) {
        GlStateShadowTracker.onTexture2D(true);
    }

    @Inject(method = "disableTexture2D", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableTex2D(CallbackInfo ci) {
        GlStateShadowTracker.onTexture2D(false);
    }

    @Inject(method = "enableFog", at = @At("HEAD"))
    private static void liteoptimizer$trackEnableFog(CallbackInfo ci) {
        GlStateShadowTracker.onFog(true);
    }

    @Inject(method = "disableFog", at = @At("HEAD"))
    private static void liteoptimizer$trackDisableFog(CallbackInfo ci) {
        GlStateShadowTracker.onFog(false);
    }

    @Inject(method = "setFog(I)V", at = @At("HEAD"))
    private static void liteoptimizer$trackFogMode(int param, CallbackInfo ci) {
        GlStateShadowTracker.onFogMode(param);
    }

    @Inject(method = "setFogStart", at = @At("HEAD"))
    private static void liteoptimizer$trackFogStart(float start, CallbackInfo ci) {
        GlStateShadowTracker.onFogStart(start);
    }

    @Inject(method = "setFogEnd", at = @At("HEAD"))
    private static void liteoptimizer$trackFogEnd(float end, CallbackInfo ci) {
        GlStateShadowTracker.onFogEnd(end);
    }

    @Inject(method = "setFogDensity", at = @At("HEAD"))
    private static void liteoptimizer$trackFogDensity(float density, CallbackInfo ci) {
        GlStateShadowTracker.onFogDensity(density);
    }
}
