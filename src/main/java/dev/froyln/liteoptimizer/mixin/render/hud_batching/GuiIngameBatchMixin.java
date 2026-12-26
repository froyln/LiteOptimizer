package dev.froyln.liteoptimizer.mixin.render.hud_batching;

import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.ScaledResolution;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.HudSpriteBatcher;

@Mixin(GuiIngame.class)
public abstract class GuiIngameBatchMixin {
    @Inject(method = "renderGameOverlay", at = @At("HEAD"))
    private void liteoptimizer$resetHudBatchBeforeOverlay(float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.resetIfNeeded();
    }

    @Inject(method = "renderGameOverlay", at = @At("RETURN"))
    private void liteoptimizer$resetHudBatchAfterOverlay(float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.resetIfNeeded();
    }

    @Inject(method = "renderPlayerStats", at = @At("HEAD"))
    private void liteoptimizer$beginStatsBatch(ScaledResolution scaledRes, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(method = "renderPlayerStats", at = @At("RETURN"))
    private void liteoptimizer$endStatsBatch(ScaledResolution scaledRes, CallbackInfo ci) {
        HudSpriteBatcher.endBatch();
    }

    @Inject(method = "renderMountHealth", at = @At("HEAD"))
    private void liteoptimizer$beginMountHealthBatch(ScaledResolution scaledRes, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(method = "renderMountHealth", at = @At("RETURN"))
    private void liteoptimizer$endMountHealthBatch(ScaledResolution scaledRes, CallbackInfo ci) {
        HudSpriteBatcher.endBatch();
    }

    @Inject(method = "renderExpBar", at = @At("HEAD"))
    private void liteoptimizer$beginExpBarBatch(ScaledResolution scaledRes, int x, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(
        method = "renderExpBar",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiIngame;getFontRenderer()Lnet/minecraft/client/gui/FontRenderer;",
            ordinal = 0
        )
    )
    private void liteoptimizer$endExpBarBeforeText(ScaledResolution scaledRes, int x, CallbackInfo ci) {
        HudSpriteBatcher.endBatch();
    }

    @Inject(method = "renderExpBar", at = @At("RETURN"))
    private void liteoptimizer$flushExpBarAfter(ScaledResolution scaledRes, int x, CallbackInfo ci) {
        HudSpriteBatcher.resetIfNeeded();
    }

    @Inject(
        method = "renderHotbar",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V",
            ordinal = 0,
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginHotbarWidgetsBatch(ScaledResolution sr, float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(
        method = "renderHotbar",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;enableRescaleNormal()V"
        )
    )
    private void liteoptimizer$endHotbarWidgetsBatch(ScaledResolution sr, float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.endBatch();
    }

    @Inject(
        method = "renderHotbar",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;color(FFFF)V",
            ordinal = 1,
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginHotbarAttackBatch(ScaledResolution sr, float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(
        method = "renderHotbar",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderHelper;disableStandardItemLighting()V"
        )
    )
    private void liteoptimizer$endHotbarAttackBatch(ScaledResolution sr, float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.resetIfNeeded();
    }

    @Inject(method = "renderHotbar", at = @At("RETURN"))
    private void liteoptimizer$flushHotbarAfter(ScaledResolution sr, float partialTicks, CallbackInfo ci) {
        HudSpriteBatcher.resetIfNeeded();
    }
}
