package dev.froyln.liteoptimizer.mixin.boot.smooth_boot_threads;

import net.minecraft.client.audio.SoundManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.BootScheduler;

/** Lowers the Sound Library Loader thread priority during startup / sound reloads. */
@Mixin(SoundManager.class)
public abstract class SoundManagerThreadMixin {
    @Redirect(method = "loadSoundSystem", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"))
    private void liteoptimizer$startLowPrioritySoundThread(Thread thread) {
        thread.setPriority(BootScheduler.BOOT_THREAD_PRIORITY);
        thread.start();
    }
}
