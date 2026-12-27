package dev.froyln.liteoptimizer.mixin.world.fast_tile_entity_ticks;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds a zero-work early-out for idle server furnaces and caches {@code canSmelt()} against input,
 * output, and stack-limit keys.
 */
@Mixin(TileEntityFurnace.class)
public abstract class TileEntityFurnaceFastMixin {
    @Shadow
    private NonNullList<ItemStack> furnaceItemStacks;

    @Shadow
    private int furnaceBurnTime;

    @Shadow
    private int cookTime;

    @Shadow
    public abstract int getInventoryStackLimit();

    @Unique private boolean liteoptimizer$cacheValid;
    @Unique private Item liteoptimizer$lastInItem;
    @Unique private int liteoptimizer$lastInMeta;
    @Unique private boolean liteoptimizer$lastInEmpty;
    @Unique private Item liteoptimizer$lastOutItem;
    @Unique private int liteoptimizer$lastOutMeta;
    @Unique private int liteoptimizer$lastOutCount;
    @Unique private boolean liteoptimizer$lastOutEmpty;
    @Unique private int liteoptimizer$lastStackLimit;
    @Unique private boolean liteoptimizer$lastCanSmelt;

    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipIdleFurnaceUpdate(CallbackInfo ci) {
        if (this.furnaceBurnTime <= 0 && this.cookTime == 0) {
            World world = ((TileEntity) (Object) this).getWorld();
            if (world != null && !world.isRemote
                && (this.furnaceItemStacks.get(1).isEmpty() || this.furnaceItemStacks.get(0).isEmpty())) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "canSmelt", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$cachedCanSmelt(CallbackInfoReturnable<Boolean> cir) {
        if (!this.liteoptimizer$cacheValid) {
            return;
        }
        ItemStack in = this.furnaceItemStacks.get(0);
        ItemStack out = this.furnaceItemStacks.get(2);
        boolean inEmpty = in.isEmpty();
        boolean outEmpty = out.isEmpty();
        if (inEmpty == this.liteoptimizer$lastInEmpty
            && outEmpty == this.liteoptimizer$lastOutEmpty
            && this.getInventoryStackLimit() == this.liteoptimizer$lastStackLimit
            && (inEmpty || (in.getItem() == this.liteoptimizer$lastInItem && in.getMetadata() == this.liteoptimizer$lastInMeta))
            && (outEmpty || (out.getItem() == this.liteoptimizer$lastOutItem
                && out.getMetadata() == this.liteoptimizer$lastOutMeta
                && out.getCount() == this.liteoptimizer$lastOutCount))) {
            cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$lastCanSmelt));
        }
    }

    @Inject(method = "canSmelt", at = @At("RETURN"))
    private void liteoptimizer$storeCanSmelt(CallbackInfoReturnable<Boolean> cir) {
        ItemStack in = this.furnaceItemStacks.get(0);
        ItemStack out = this.furnaceItemStacks.get(2);
        this.liteoptimizer$lastInEmpty = in.isEmpty();
        this.liteoptimizer$lastInItem = this.liteoptimizer$lastInEmpty ? null : in.getItem();
        this.liteoptimizer$lastInMeta = this.liteoptimizer$lastInEmpty ? 0 : in.getMetadata();
        this.liteoptimizer$lastOutEmpty = out.isEmpty();
        this.liteoptimizer$lastOutItem = this.liteoptimizer$lastOutEmpty ? null : out.getItem();
        this.liteoptimizer$lastOutMeta = this.liteoptimizer$lastOutEmpty ? 0 : out.getMetadata();
        this.liteoptimizer$lastOutCount = this.liteoptimizer$lastOutEmpty ? 0 : out.getCount();
        this.liteoptimizer$lastStackLimit = this.getInventoryStackLimit();
        this.liteoptimizer$lastCanSmelt = cir.getReturnValueZ();
        this.liteoptimizer$cacheValid = true;
    }
}
