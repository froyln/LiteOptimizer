package dev.froyln.liteoptimizer.world;

import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

/**
 * Helper for {@code world/fast_hoppers} to locate the first destination slot that can accept
 * one item from {@code stack} before calling {@code ItemStack.copy()} / {@code decrStackSize()}.
 */
public final class HopperTransferHelper {
    private HopperTransferHelper() {
    }

    public static int findFirstInsertSlot(IInventory dest, ItemStack stack, EnumFacing side) {
        if (dest instanceof ISidedInventory && side != null) {
            ISidedInventory sided = (ISidedInventory) dest;
            int[] slots = sided.getSlotsForFace(side);
            for (int i = 0, n = slots.length; i < n; i++) {
                int slot = slots[i];
                if (canInsertIntoSlot(dest, sided, slot, stack, side)) {
                    return slot;
                }
            }
            return -1;
        }
        int size = dest.getSizeInventory();
        for (int slot = 0; slot < size; slot++) {
            if (canInsertIntoSlot(dest, null, slot, stack, side)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean canInsertIntoSlot(IInventory dest, ISidedInventory sided,
                                             int slot, ItemStack stack, EnumFacing side) {
        ItemStack existing = dest.getStackInSlot(slot);
        if (!existing.isEmpty()) {
            if (existing.getCount() >= existing.getMaxStackSize()) {
                return false;
            }
            if (existing.getItem() != stack.getItem() || existing.getMetadata() != stack.getMetadata()) {
                return false;
            }
            if (!ItemStack.areItemStackTagsEqual(existing, stack)) {
                return false;
            }
        }
        if (!dest.isItemValidForSlot(slot, stack)) {
            return false;
        }
        if (sided != null && !sided.canInsertItem(slot, stack, side)) {
            return false;
        }
        return true;
    }
}
