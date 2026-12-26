package dev.froyln.liteoptimizer.mixin.render.hud_batching;

import net.minecraft.client.gui.Gui;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.HudSpriteBatcher;

@Mixin(Gui.class)
public abstract class GuiSpriteBatchMixin {
    @Shadow protected float zLevel;

    @Inject(method = "drawTexturedModalRect(IIIIII)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$batchTexturedRectInt(int x, int y, int textureX, int textureY, int width, int height, CallbackInfo ci) {
        if (HudSpriteBatcher.isBatching()) {
            HudSpriteBatcher.emitTexturedModalRect(x, y, textureX, textureY, width, height, this.zLevel);
            ci.cancel();
        }
    }

    @Inject(method = "drawTexturedModalRect(FFIIII)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$batchTexturedRectFloat(float xCoord, float yCoord, int minU, int minV, int maxU, int maxV, CallbackInfo ci) {
        if (HudSpriteBatcher.isBatching()) {
            HudSpriteBatcher.emitTexturedModalRect(xCoord, yCoord, minU, minV, maxU, maxV, this.zLevel);
            ci.cancel();
        }
    }
}
