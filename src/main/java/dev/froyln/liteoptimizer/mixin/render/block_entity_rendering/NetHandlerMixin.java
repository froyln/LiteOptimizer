package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NetHandlerPlayClient.class)
public abstract class NetHandlerMixin {
    @Inject(method = "handleUpdateTileEntity", at = @At("RETURN"))
    private void liteoptimizer$refresh(SPacketUpdateTileEntity packet, CallbackInfo ci) {
        if (!BlockEntityMesh.ENABLED) return;
        if (Minecraft.getMinecraft().world == null || !Minecraft.getMinecraft().world.isBlockLoaded(packet.getPos())) return;
        int type = packet.getTileEntityType();
        // Skull, banner, sign, shulker box and bed updates can leave the block state unchanged.
        if (type != 4 && type != 6 && type != 9 && type != 10 && type != 11) return;
        TileEntity te = Minecraft.getMinecraft().world.getTileEntity(packet.getPos());
        if (te != null) BlockEntityMesh.invalidate(te);
    }
}
