package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.FastWorldgenHelper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.gen.MapGenCaves;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Single-{@code getBlock()} fast path for {@code MapGenCaves.canReplaceBlock} (vanilla calls
 * {@code state.getBlock()} up to 11 times per carved block candidate).
 */
@Mixin(MapGenCaves.class)
public abstract class MapGenCavesFastMixin {
    @Inject(method = "canReplaceBlock", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastCanReplace(IBlockState state, IBlockState above, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(FastWorldgenHelper.isCaveReplaceableBlock(state, above));
    }
}
