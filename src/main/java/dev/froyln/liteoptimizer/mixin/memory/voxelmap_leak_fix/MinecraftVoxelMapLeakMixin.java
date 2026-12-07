package dev.froyln.liteoptimizer.mixin.memory.voxelmap_leak_fix;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.ModWorldLeakCleaner;

/** Clears VoxelMap's retained world references when unloading the client world. */
@Mixin(Minecraft.class)
public abstract class MinecraftVoxelMapLeakMixin {
    @Inject(method = "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Ljava/lang/System;gc()V"))
    private void liteoptimizer$clearVoxelMapOnUnload(@Nullable WorldClient worldClientIn, String loadingMessage, CallbackInfo ci) {
        if (worldClientIn == null) {
            ModWorldLeakCleaner.clearVoxelMap();
        }
    }
}
