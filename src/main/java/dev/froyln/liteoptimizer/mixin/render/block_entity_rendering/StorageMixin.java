package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({TileEntityChest.class, TileEntityEnderChest.class, TileEntityShulkerBox.class})
public abstract class StorageMixin extends TileEntity {
    @Unique private boolean liteoptimizer$dynamic;

    @Unique
    private void liteoptimizer$checkPose() {
        if (!BlockEntityMesh.ENABLED || !hasWorld() || !getWorld().isRemote) return;
        boolean moving = BlockEntityMesh.moving(this);
        if (moving != liteoptimizer$dynamic) {
            liteoptimizer$dynamic = moving;
            BlockEntityMesh.invalidate(this);
        }
    }

    @Inject(method = "receiveClientEvent", at = @At("RETURN"))
    private void liteoptimizer$event(int id, int value, CallbackInfoReturnable<Boolean> cir) {
        liteoptimizer$checkPose();
    }

    @Inject(method = "update", at = @At("RETURN"))
    private void liteoptimizer$finish(CallbackInfo ci) {
        // Client events start the animation. Only active lids need a settling check.
        if (liteoptimizer$dynamic) liteoptimizer$checkPose();
    }
}
