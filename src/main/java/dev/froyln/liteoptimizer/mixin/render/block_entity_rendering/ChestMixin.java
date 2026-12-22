package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TileEntityChest.class)
public abstract class ChestMixin extends TileEntity {
    @Inject(method = "updateContainingBlockInfo", at = @At("RETURN"))
    private void liteoptimizer$invalidateNeighborChest(CallbackInfo ci) {
        BlockEntityMesh.invalidate(this);
    }
}
