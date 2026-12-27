package dev.froyln.liteoptimizer.mixin.world.fast_bitarray;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.BlockStatePaletteLinear;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.NibbleArray;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockStateContainer.class)
public abstract class SectionDecodeMixin {
    @Shadow private int bits;
    @Shadow protected IBlockStatePalette palette;
    @Shadow protected BitArray storage;
    @Shadow protected abstract void set(int index, IBlockState state);

    /** Aligned uniform rows need only one palette lookup and one complete 64-bit write. */
    @Inject(method = "setDataFromNBT", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$decodeRows(byte[] blocks, NibbleArray metadata, NibbleArray extra, CallbackInfo ci) {
        if (((Object) this).getClass() != BlockStateContainer.class || extra != null
                || blocks == null || blocks.length != 4096 || metadata == null || metadata.getClass() != NibbleArray.class
                || bits != 4 || palette.getClass() != BlockStatePaletteLinear.class
                || storage.getClass() != BitArray.class || storage.getBackingLongArray().length != 256) return;

        for (int start = 0; start < 4096; start += 16) {
            int end = start + 16;
            if (bits == 4) {
                byte block = blocks[start];
                int meta = metadata.getFromIndex(start);
                int next = start + 1;
                while (next < end && blocks[next] == block && metadata.getFromIndex(next) == meta) next++;
                if (next == end) {
                    IBlockState state = Block.BLOCK_STATE_IDS.getByValue(((block & 255) << 4) | meta);
                    int id = palette.idFor(state);
                    // idFor can resize and replace both fields. All earlier words are already visible.
                    if (bits == 4) {
                        storage.getBackingLongArray()[start >> 4] = id * 0x1111111111111111L;
                    } else {
                        for (int i = start; i < end; i++) storage.setAt(i, id);
                    }
                    continue;
                }
            }
            for (int i = start; i < end; i++) {
                int id = ((blocks[i] & 255) << 4) | metadata.getFromIndex(i);
                set(i, Block.BLOCK_STATE_IDS.getByValue(id));
            }
        }
        ci.cancel();
    }
}
