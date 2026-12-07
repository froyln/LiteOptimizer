package dev.froyln.liteoptimizer.mixin.memory.itemstack_is_empty;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Catalog row memory/itemstack_is_empty (audit H1, FoamFix fasterAirItemLookup).
 *
 * ItemStack.isEmpty() compares the item against Item.getItemFromBlock(Blocks.AIR), an
 * IdentityHashMap lookup, on every call — and isEmpty is called from every inventory, hopper
 * and rendering path. Cache a non-null result from the vanilla lookup without asking
 * Items to initialize: the AIR mapping is registered before the rest of the items.
 * A null result leaves the cache unset so the next call retries.
 */
@Mixin(ItemStack.class)
public abstract class ItemStackMixin {
    private static Item liteoptimizer$air;

    @Redirect(method = "isEmpty", at = @At(value = "INVOKE", target = "Lnet/minecraft/item/Item;getItemFromBlock(Lnet/minecraft/block/Block;)Lnet/minecraft/item/Item;"))
    private Item liteoptimizer$cachedAirItem(Block air) {
        Item cached = liteoptimizer$air;
        if (cached == null) {
            cached = Item.getItemFromBlock(air);
            if (cached != null) {
                liteoptimizer$air = cached;
            }
        }
        return cached;
    }
}
