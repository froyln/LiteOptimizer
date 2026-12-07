package dev.froyln.liteoptimizer.mixin.dev.bench;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.dev.BenchTickSample;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerBenchTickMixin implements BenchTickSample.Source {
    // Publish the copied duration, not the mutable vanilla ring slot, to the render thread.
    @Unique
    private volatile BenchTickSample liteoptimizer$benchTick;

    @Inject(method = "tick", at = @At("TAIL"), require = 1)
    private void liteoptimizer$publishBenchTick(CallbackInfo ci) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        if (server instanceof IntegratedServer) {
            int index = server.getTickCounter() % server.tickTimeArray.length;
            liteoptimizer$benchTick = new BenchTickSample(server.tickTimeArray[index]);
        }
    }

    @Override
    public BenchTickSample liteoptimizer$completedBenchTick() {
        return liteoptimizer$benchTick;
    }
}
