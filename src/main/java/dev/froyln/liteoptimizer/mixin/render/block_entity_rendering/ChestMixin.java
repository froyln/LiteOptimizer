package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TileEntityChest.class)
public abstract class ChestMixin extends TileEntity {
    @Shadow public boolean adjacentChestChecked;
    @Unique private boolean liteoptimizer$wasChecked;

    @Inject(method = "updateContainingBlockInfo", at = @At("RETURN"))
    private void liteoptimizer$invalidateNeighborChest(CallbackInfo ci) {
        BlockEntityMesh.invalidate(this);
    }

    @Inject(method = "setNeighbor", at = @At("HEAD"))
    private void liteoptimizer$beforeSetNeighbor(TileEntityChest chestTe, EnumFacing side, CallbackInfo ci) {
        this.liteoptimizer$wasChecked = this.adjacentChestChecked;
    }

    @Inject(method = "setNeighbor", at = @At("RETURN"))
    private void liteoptimizer$afterSetNeighbor(TileEntityChest chestTe, EnumFacing side, CallbackInfo ci) {
        if (this.liteoptimizer$wasChecked && !this.adjacentChestChecked) {
            BlockEntityMesh.invalidate(this);
        }
    }
}
