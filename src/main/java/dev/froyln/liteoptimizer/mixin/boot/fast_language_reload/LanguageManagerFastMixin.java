package dev.froyln.liteoptimizer.mixin.boot.fast_language_reload;

import dev.froyln.liteoptimizer.boot.FastLanguageBridge;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Updates search once the language-list reload call has completed, even if UsefulMod redirected it. */
@Mixin(targets = "net.minecraft.client.gui.GuiLanguage$List")
public abstract class LanguageManagerFastMixin {
    // The font update follows the reload, and this anchor survives either reload redirect.
    @Inject(method = "elementClicked(IZII)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/resources/LanguageManager;isCurrentLocaleUnicode()Z"),
            require = 1, allow = 1)
    private void liteoptimizer$refreshSearchTrees(CallbackInfo ci) {
        FastLanguageBridge.reloadSearchTrees(Minecraft.getMinecraft());
    }
}
