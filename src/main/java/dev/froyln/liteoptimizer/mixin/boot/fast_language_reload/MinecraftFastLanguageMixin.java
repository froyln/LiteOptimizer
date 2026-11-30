package dev.froyln.liteoptimizer.mixin.boot.fast_language_reload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.util.SearchTreeManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.FastLanguageReload;
import dev.froyln.liteoptimizer.config.Config;

/**
 * Language Reload: when {@link Minecraft#refreshResources} is triggered by a language click in
 * {@code GuiLanguage}, reloads only {@link LanguageManager} and {@link SearchTreeManager} instead
 * of rebuilding textures, block/item models, and OpenAL.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftFastLanguageMixin {
    @Shadow
    private IReloadableResourceManager resourceManager;

    @Shadow
    private LanguageManager languageManager;

    @Shadow
    private SearchTreeManager searchTreeManager;

    @Inject(method = "refreshResources", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastLanguageRefresh(CallbackInfo ci) {
        if (FastLanguageReload.consumePendingForRefreshResources()) {
            long startNs = System.nanoTime();
            this.languageManager.onResourceManagerReload(this.resourceManager);
            this.searchTreeManager.onResourceManagerReload(this.resourceManager);
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            Config.LOG.info("[LiteOptimizer] boot/fast_language_reload: switched language in {} ms (skipped full resource reload)", elapsedMs);
            ci.cancel();
        }
    }
}
