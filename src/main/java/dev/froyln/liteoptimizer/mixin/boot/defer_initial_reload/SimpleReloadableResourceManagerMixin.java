package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.client.resources.SimpleReloadableResourceManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.BootReloadDeferrer;

/** Defers eager initial reloads during {@code Minecraft.init()} and tracks completed reloads. */
@Mixin(SimpleReloadableResourceManager.class)
public abstract class SimpleReloadableResourceManagerMixin {
    @Redirect(
        method = "registerReloadListener",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/IResourceManagerReloadListener;onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V"
        )
    )
    private void liteoptimizer$deferInitialReload(IResourceManagerReloadListener listener, IResourceManager manager) {
        if (!BootReloadDeferrer.shouldDefer(listener)) {
            listener.onResourceManagerReload(manager);
        }
    }

    @Redirect(
        method = "notifyReloadListeners",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/IResourceManagerReloadListener;onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V"
        )
    )
    private void liteoptimizer$trackReload(IResourceManagerReloadListener listener, IResourceManager manager) {
        BootReloadDeferrer.markReloaded(listener);
        listener.onResourceManagerReload(manager);
    }
}
