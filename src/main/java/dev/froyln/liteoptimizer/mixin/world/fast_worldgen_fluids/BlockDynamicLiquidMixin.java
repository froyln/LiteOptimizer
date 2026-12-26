package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_fluids;

import java.util.Set;

import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.worldgen.FastLiquidFlow;

/**
 * Replaces {@code BlockDynamicLiquid.getPossibleFlowDirections} with a branch-and-bound BFS
 * using a reusable stamp grid, pooled mutable positions, and cached direction sets.
 */
@Mixin(BlockDynamicLiquid.class)
public abstract class BlockDynamicLiquidMixin extends BlockLiquid {
    protected BlockDynamicLiquidMixin(Material materialIn) {
        super(materialIn);
    }

    @Inject(
        method = "getPossibleFlowDirections(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;)Ljava/util/Set;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$getPossibleFlowDirectionsFast(
            World worldIn,
            BlockPos pos,
            CallbackInfoReturnable<Set<EnumFacing>> cir) {
        cir.setReturnValue(FastLiquidFlow.getPossibleFlowDirections(worldIn, pos, this.material));
    }
}
