package dev.froyln.liteoptimizer.mixin.world.fast_random_ticks;

import dev.froyln.liteoptimizer.world.FarmScan;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockCrops.class)
public abstract class BlockCropsMixin {
    @Inject(method = "getGrowthChance", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$scan(Block crop, World world, BlockPos pos, CallbackInfoReturnable<Float> cir) {
        ExtendedBlockStorage[] sections = FarmScan.sections(world, pos, 1);
        if (sections != null) {
            cir.setReturnValue(FarmScan.growth(crop, sections, pos.getX() & 15, pos.getY(), pos.getZ() & 15));
        }
    }
}
