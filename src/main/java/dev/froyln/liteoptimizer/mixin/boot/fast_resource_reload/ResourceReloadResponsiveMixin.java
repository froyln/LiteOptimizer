package dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.client.resources.SimpleReloadableResourceManager;

import org.lwjgl.opengl.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * RRLS-style window responsiveness during resource reloads: pumps OS window events between reload
 * listeners so the desktop compositor never flags Minecraft as "Not Responding" during pack reloads.
 */
@Mixin(SimpleReloadableResourceManager.class)
public abstract class ResourceReloadResponsiveMixin {
    @Inject(
        method = "notifyReloadListeners",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/IResourceManagerReloadListener;onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$pumpDisplayEvents(CallbackInfo ci) {
        if (Display.isCreated()) {
            Display.processMessages();
        }
    }
}
