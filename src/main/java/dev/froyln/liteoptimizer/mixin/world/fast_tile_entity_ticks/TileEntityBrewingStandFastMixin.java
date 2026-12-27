package dev.froyln.liteoptimizer.mixin.world.fast_tile_entity_ticks;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.util.NonNullList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Short-circuits {@code TileEntityBrewingStand.canBrew()} when the reagent slot or all three bottle
 * slots are empty.
 */
@Mixin(TileEntityBrewingStand.class)
public abstract class TileEntityBrewingStandFastMixin {
    @Shadow
    private NonNullList<ItemStack> brewingItemStacks;

    @Inject(method = "canBrew", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipEmptyBrewCheck(CallbackInfoReturnable<Boolean> cir) {
        if (this.brewingItemStacks.get(3).isEmpty()
            || (this.brewingItemStacks.get(0).isEmpty()
                && this.brewingItemStacks.get(1).isEmpty()
                && this.brewingItemStacks.get(2).isEmpty())) {
            cir.setReturnValue(Boolean.FALSE);
        }
    }
}
