package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import java.util.Arrays;

import dev.froyln.liteoptimizer.world.villages.IChunkPrimerData;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.ChunkPrimer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Exposes {@link ChunkPrimer}'s backing array for pooling and fast-paths air reads without
 * {@code ObjectIntIdentityMap} lookups.
 */
@Mixin(ChunkPrimer.class)
public abstract class ChunkPrimerFastMixin implements IChunkPrimerData {
    @Shadow
    @Final
    private static IBlockState DEFAULT_STATE;

    @Shadow
    @Final
    private char[] data;

    @Override
    public char[] liteoptimizer$getData() {
        return this.data;
    }

    @Override
    public void liteoptimizer$reset() {
        Arrays.fill(this.data, (char) 0);
    }

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastAirGetBlockState(int x, int y, int z, CallbackInfoReturnable<IBlockState> cir) {
        if (this.data[(x << 12) | (z << 8) | y] == 0) {
            cir.setReturnValue(DEFAULT_STATE);
        }
    }
}
