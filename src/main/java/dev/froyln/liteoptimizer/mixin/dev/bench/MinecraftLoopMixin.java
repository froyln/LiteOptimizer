package dev.froyln.liteoptimizer.mixin.dev.bench;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.dev.BenchRecorder;
import dev.froyln.liteoptimizer.dev.StateCheck;

@Mixin(Minecraft.class)
public abstract class MinecraftLoopMixin {
    @Unique
    private static final boolean liteoptimizer$bench = System.getProperty("liteoptimizer.bench") != null;

    @Inject(method = "runGameLoop", at = @At("HEAD"))
    private void liteoptimizer$frame(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        if (mc.world != null && mc.player != null) {
            StateCheck.runOnce();
        }
        if (liteoptimizer$bench) {
            BenchRecorder.onFrame(mc);
        }
    }

    /**
     * Screenshot runs render every frame at partial tick 0: the beacon beam, the end portal and
     * entity interpolation otherwise depend on where inside the tick the frame happens to fall.
     */
    @ModifyArg(method = "runGameLoop", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V"), index = 0)
    private float liteoptimizer$partialTicks(float partialTicks) {
        return liteoptimizer$bench && BenchRecorder.SCREENSHOT ? 0.0F : partialTicks;
    }

    @Inject(method = "runGameLoop", at = @At("RETURN"))
    private void liteoptimizer$frameEnd(CallbackInfo ci) {
        if (liteoptimizer$bench) {
            BenchRecorder.afterFrame((Minecraft) (Object) this);
        }
    }
}
