package dev.froyln.liteoptimizer.mixin.boot.smooth_boot_threads;

import net.minecraft.client.audio.SoundManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Keeps the sound engine's persistent workers from inheriting the boot priority. */
@Mixin(SoundManager.class)
public abstract class SoundManagerThreadMixin {
    @Redirect(method = "loadSoundSystem", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"))
    private void liteoptimizer$startNormalPrioritySoundThread(Thread thread) {
        // Paulscode creates its command thread here and creates its stream thread from that thread.
        thread.setPriority(Thread.NORM_PRIORITY);
        thread.start();
    }
}
