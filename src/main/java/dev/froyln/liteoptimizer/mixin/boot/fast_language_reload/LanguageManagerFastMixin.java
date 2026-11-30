package dev.froyln.liteoptimizer.mixin.boot.fast_language_reload;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.Language;
import net.minecraft.client.resources.LanguageManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.FastLanguageBridge;
import dev.froyln.liteoptimizer.boot.FastLanguageReload;

/**
 * Language Reload hook on {@link LanguageManager}: flags language switches made in
 * {@code GuiLanguage} and refreshes {@code SearchTreeManager} even if another mod (such as
 * UsefulMod) redirected {@code Minecraft.refreshResources()}.
 */
@Mixin(LanguageManager.class)
public abstract class LanguageManagerFastMixin {
    @Inject(method = "setCurrentLanguage", at = @At("HEAD"))
    private void liteoptimizer$markLanguageSwitch(Language currentLanguageIn, CallbackInfo ci) {
        FastLanguageReload.onSetCurrentLanguage();
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void liteoptimizer$refreshSearchTreesIfNeeded(IResourceManager resourceManager, CallbackInfo ci) {
        if (FastLanguageReload.consumePendingAfterLanguageReload()) {
            FastLanguageBridge.reloadSearchTrees(resourceManager);
        }
    }
}
