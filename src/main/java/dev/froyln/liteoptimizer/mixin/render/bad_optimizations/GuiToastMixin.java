package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.util.Deque;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.toasts.GuiToast;
import net.minecraft.client.gui.toasts.IToast;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BadOptimizations-style {@link GuiToast#drawToast} early-out: skips GL lighting state changes and
 * slot scanning when no toasts are visible or queued.
 */
@Mixin(GuiToast.class)
public abstract class GuiToastMixin {
    @Shadow @Final
    private Deque<IToast> toastsQueue;

    private int liteoptimizer$activeCount;

    @Inject(method = "drawToast", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipEmptyToasts(ScaledResolution resolution, CallbackInfo ci) {
        if (this.liteoptimizer$activeCount <= 0 && this.toastsQueue.isEmpty()) {
            ci.cancel();
        }
    }

    @Inject(
        method = "drawToast",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/gui/toasts/GuiToast;visible:[Lnet/minecraft/client/gui/toasts/GuiToast$ToastInstance;",
            ordinal = 2
        )
    )
    private void liteoptimizer$onToastFinished(ScaledResolution resolution, CallbackInfo ci) {
        if (this.liteoptimizer$activeCount > 0) {
            this.liteoptimizer$activeCount--;
        }
    }

    @Redirect(
        method = "drawToast",
        at = @At(value = "INVOKE", target = "Ljava/util/Deque;removeFirst()Ljava/lang/Object;")
    )
    private Object liteoptimizer$onToastActivated(Deque<IToast> queue) {
        Object toast = queue.removeFirst();
        this.liteoptimizer$activeCount++;
        return toast;
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void liteoptimizer$onClear(CallbackInfo ci) {
        this.liteoptimizer$activeCount = 0;
    }
}
