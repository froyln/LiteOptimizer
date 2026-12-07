package dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer;

/** Keep Minecraft's explicit F3+T reload available for audio-device recovery. */
@Mixin(Minecraft.class)
public class MinecraftSoundManualReloadMixin {
    @Redirect(
        method = "processKeyF3(I)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;refreshResources()V"),
        require = 1, allow = 1
    )
    private void liteoptimizer$forceSoundReloadOnF3T(Minecraft minecraft) {
        SoundReloadOptimizer.runManualReload(minecraft::refreshResources);
    }
}
