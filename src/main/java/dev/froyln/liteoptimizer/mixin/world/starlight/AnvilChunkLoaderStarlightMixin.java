package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Ensures queued Starlight updates are written before saving chunks to disk.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderStarlightMixin {
    @Inject(method = "saveChunk(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/Chunk;)V", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeSaveChunk(World worldIn, Chunk chunkIn, CallbackInfo ci) {
        StarlightEngine.flushWorld(worldIn);
    }
}
