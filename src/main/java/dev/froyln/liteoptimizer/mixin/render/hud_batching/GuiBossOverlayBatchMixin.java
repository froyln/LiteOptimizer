package dev.froyln.liteoptimizer.mixin.render.hud_batching;

import net.minecraft.client.gui.GuiBossOverlay;
import net.minecraft.world.BossInfo;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.HudSpriteBatcher;

@Mixin(GuiBossOverlay.class)
public abstract class GuiBossOverlayBatchMixin {
    @Inject(method = "render(IILnet/minecraft/world/BossInfo;)V", at = @At("HEAD"))
    private void liteoptimizer$beginBossBarBatch(int x, int y, BossInfo info, CallbackInfo ci) {
        HudSpriteBatcher.beginBatch();
    }

    @Inject(method = "render(IILnet/minecraft/world/BossInfo;)V", at = @At("RETURN"))
    private void liteoptimizer$endBossBarBatch(int x, int y, BossInfo info, CallbackInfo ci) {
        HudSpriteBatcher.endBatch();
    }
}
