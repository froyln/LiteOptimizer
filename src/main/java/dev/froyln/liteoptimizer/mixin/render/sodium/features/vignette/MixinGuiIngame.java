package dev.froyln.liteoptimizer.mixin.render.sodium.features.vignette;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Wires Sodium's existing {@code enableVignette} option into {@code GuiIngame.renderGameOverlay}.
 */
@Mixin(GuiIngame.class)
public abstract class MixinGuiIngame {
    @Redirect(
        method = "renderGameOverlay",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;isFancyGraphicsEnabled()Z")
    )
    private boolean liteoptimizer$allowVignette() {
        return SodiumClientMod.options().quality.enableVignette && Minecraft.isFancyGraphicsEnabled();
    }
}
