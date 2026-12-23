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
        ISidedInventory sided = dest instanceof ISidedInventory ? (ISidedInventory) dest : null;
        int[] slots = sided != null && side != null ? sided.getSlotsForFace(side) : null;
        int size = slots == null ? dest.getSizeInventory() : slots.length;
        ItemStack probe = null;
        for (int i = 0; i < size; i++) {
            int slot = slots == null ? i : slots[i];
            if (!canStackIntoSlot(dest, slot, stack)) {
                continue;
            }
            // Validators must see the same quantity that decrStackSize will extract.
            if (probe == null) {
                probe = stack.copy();
                probe.setCount(1);
            }
            if (isSlotAccepting(dest, sided, slot, probe, side)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean canStackIntoSlot(IInventory dest, int slot, ItemStack stack) {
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
        return true;
    }

    private static boolean isSlotAccepting(IInventory dest, ISidedInventory sided,
                                           int slot, ItemStack stack, EnumFacing side) {
        if (!dest.isItemValidForSlot(slot, stack)) {
            return false;
        }
        if (sided != null && !sided.canInsertItem(slot, stack, side)) {
            return false;
        }
        return true;
    }
}
