package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Keeps {@code ExtendedBlockStorage.isEmpty()} honest everywhere while still serializing empty
 * sections that carry non-default block or sky light in chunk packets.
 */
@Mixin(SPacketChunkData.class)
public abstract class SPacketChunkDataStarlightMixin {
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
