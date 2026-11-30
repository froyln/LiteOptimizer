package dev.froyln.liteoptimizer.mixin.dev.bootbench;

import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.dev.BootBench;

/** Fires once the first title-screen frame has rendered (after LiteLoader startup completes). */
@Mixin(GuiMainMenu.class)
public abstract class GuiMainMenuBootBenchMixin extends GuiScreen {
    @Inject(method = "drawScreen", at = @At("TAIL"))
    private void liteoptimizer$bootBenchReady(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        BootBench.onMainMenuReady(this.mc);
    }
}
