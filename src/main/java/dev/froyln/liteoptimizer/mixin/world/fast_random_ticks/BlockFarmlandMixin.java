package dev.froyln.liteoptimizer.mixin.world.fast_random_ticks;

import dev.froyln.liteoptimizer.world.FarmScan;
import net.minecraft.block.BlockFarmland;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockFarmland.class)
public abstract class BlockFarmlandMixin {
    @Inject(method = "hasWater", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$scan(World world, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        ExtendedBlockStorage[] sections = FarmScan.sections(world, pos, 4);
        if (sections != null) {
            cir.setReturnValue(FarmScan.hasWater(sections, pos.getX() & 15, pos.getY(), pos.getZ() & 15));
        }
    }
}
