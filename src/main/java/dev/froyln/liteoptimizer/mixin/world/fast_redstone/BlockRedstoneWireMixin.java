package dev.froyln.liteoptimizer.mixin.world.fast_redstone;

import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.FastRedstoneHandler;
import dev.froyln.liteoptimizer.world.IRedstoneWireAccess;

/**
 * Replaces vanilla's exponential recursive redstone wire recalculation with an Alternate
 * Current-style O(V) network solver and replaces {@code EnumSet} allocation in {@code getWeakPower}
 * with a 4-bit horizontal bitmask while preserving Kisde-Carpet's {@code canConnectTo} hook.
 */
@Mixin(BlockRedstoneWire.class)
public abstract class BlockRedstoneWireMixin implements IRedstoneWireAccess {
    @Shadow private boolean canProvidePower;

    @Shadow private boolean isPowerSourceAt(IBlockAccess worldIn, BlockPos pos, EnumFacing side) {
        throw new AssertionError();
    }

    @Override
    public boolean liteoptimizer$getCanProvidePower() {
        return this.canProvidePower;
    }

    @Override
    public void liteoptimizer$setCanProvidePower(boolean value) {
        this.canProvidePower = value;
    }

    @Override
    public boolean liteoptimizer$isPowerSourceAt(IBlockAccess world, BlockPos pos, EnumFacing side) {
        return this.isPowerSourceAt(world, pos, side);
    }

    @Inject(method = "updateSurroundingRedstone", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$solveNetwork(World worldIn, BlockPos pos, IBlockState state,
                                            CallbackInfoReturnable<IBlockState> cir) {
        if (!worldIn.isRemote) {
            cir.setReturnValue(FastRedstoneHandler.updateNetwork(
                    worldIn, (BlockRedstoneWire) (Object) this, pos, state));
        }
    }

    @Inject(method = "getWeakPower", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastWeakPower(IBlockState blockState, IBlockAccess blockAccess,
                                             BlockPos pos, EnumFacing side,
                                             CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(Integer.valueOf(FastRedstoneHandler.computeWeakPower(
                (BlockRedstoneWire) (Object) this, blockState, blockAccess, pos, side)));
    }
}
