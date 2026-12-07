package dev.froyln.liteoptimizer.mixin.boot.fast_language_reload;

import dev.froyln.liteoptimizer.boot.FastLanguageReload;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Replaces only the full Minecraft reload invoked by a language-list click. */
@Mixin(targets = "net.minecraft.client.gui.GuiLanguage$List", priority = 900)
public abstract class MinecraftFastLanguageMixin {
    // Let UsefulMod's redirect win if installed. The separate post-reload hook still updates search.
    @Redirect(method = "elementClicked(IZII)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;refreshResources()V"),
            require = 0, expect = 0, allow = 1)
    private void liteoptimizer$fastLanguageRefresh(Minecraft mc) {
        FastLanguageReload.reloadTranslations(mc);
    }
}
