package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Keeps {@code ExtendedBlockStorage.isEmpty()} honest everywhere while still serializing empty
 * sections that carry non-default block or sky light in chunk packets.
 */
@Mixin(SPacketChunkData.class)
public abstract class SPacketChunkDataStarlightMixin {
    @Inject(
        method = "extractChunkData(Lnet/minecraft/network/PacketBuffer;Lnet/minecraft/world/chunk/Chunk;ZI)I",
        at = @At("HEAD")
    )
    private void liteoptimizer$flushBeforeExtract(PacketBuffer buf, Chunk chunkIn, boolean writeSkylight, int changedSectionFilter, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld(chunkIn.getWorld());
    }

    @Inject(
        method = "calculateChunkSize(Lnet/minecraft/world/chunk/Chunk;ZI)I",
        at = @At("HEAD")
    )
    private void liteoptimizer$flushBeforeCalculate(Chunk chunkIn, boolean hasSkyLight, int changedSectionFilter, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld(chunkIn.getWorld());
    }
    @Redirect(
        method = "extractChunkData(Lnet/minecraft/network/PacketBuffer;Lnet/minecraft/world/chunk/Chunk;ZI)I",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;isEmpty()Z")
    )
    private boolean liteoptimizer$extractIsEffectivelyEmpty(ExtendedBlockStorage storage) {
        return StarlightEngine.isEffectivelyEmptyForPacket(storage);
    }

    @Redirect(
        method = "calculateChunkSize(Lnet/minecraft/world/chunk/Chunk;ZI)I",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;isEmpty()Z")
    )
    private boolean liteoptimizer$calculateIsEffectivelyEmpty(ExtendedBlockStorage storage) {
        return StarlightEngine.isEffectivelyEmptyForPacket(storage);
    }
}
