package dev.froyln.liteoptimizer.mixin.world.fast_hoppers;

import java.util.List;

import dev.froyln.liteoptimizer.world.CarpetCompat;
import dev.froyln.liteoptimizer.world.HopperTransferHelper;
import net.minecraft.block.BlockHopper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.IHopper;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraft.tileentity.TileEntityLockableLoot;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityHopper.class, priority = 1100)
public abstract class TileEntityHopperMixin extends TileEntityLockableLoot implements IHopper {
    @Shadow private NonNullList<ItemStack> inventory;

    @Shadow
    private IInventory getInventoryForHopperTransfer() {
        throw new AssertionError();
    }

    @Shadow
    private boolean isInventoryFull(IInventory inventoryIn, EnumFacing side) {
        throw new AssertionError();
    }

    @Shadow
    public static IInventory getSourceInventory(IHopper hopper) {
        throw new AssertionError();
    }

    @Shadow
    public static List<EntityItem> getCaptureItems(World worldIn, double x, double y, double z) {
        throw new AssertionError();
    }

    @Shadow
    public static boolean putDropInInventoryAllSlots(IInventory source, IInventory destination, EntityItem entity) {
        throw new AssertionError();
    }

    @Shadow
    public static ItemStack putStackInInventoryAllSlots(IInventory source, IInventory destination, ItemStack stack, EnumFacing direction) {
        throw new AssertionError();
    }

    @Shadow
    private static boolean canExtractItemFromSlot(IInventory inventoryIn, ItemStack stack, int index, EnumFacing side) {
        throw new AssertionError();
    }

    @Shadow
    private static ItemStack insertStack(IInventory source, IInventory destination, ItemStack stack, int index, EnumFacing direction) {
        throw new AssertionError();
    }

    @Inject(method = "isInventoryEmpty()Z", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$isInventoryEmptyFast(CallbackInfoReturnable<Boolean> cir) {
        NonNullList<ItemStack> inv = this.inventory;
        for (int i = 0, n = inv.size(); i < n; i++) {
            if (!inv.get(i).isEmpty()) {
                cir.setReturnValue(Boolean.FALSE);
                return;
            }
        }
        cir.setReturnValue(Boolean.TRUE);
    }

    @Inject(method = "isFull", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$isFullFast(CallbackInfoReturnable<Boolean> cir) {
        NonNullList<ItemStack> inv = this.inventory;
        for (int i = 0, n = inv.size(); i < n; i++) {
            ItemStack stack = inv.get(i);
            if (stack.isEmpty() || stack.getCount() != stack.getMaxStackSize()) {
                cir.setReturnValue(Boolean.FALSE);
                return;
            }
        }
        cir.setReturnValue(Boolean.TRUE);
    }

    @Redirect(method = "insertStack", at = @At(value = "INVOKE", target = "Lnet/minecraft/inventory/IInventory;isEmpty()Z"))
    private static boolean liteoptimizer$skipNonHopperEmptyCheck(IInventory destination) {
        return destination instanceof TileEntityHopper && destination.isEmpty();
    }

    @Inject(method = "transferItemsOut", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$transferItemsOutFast(CallbackInfoReturnable<Boolean> cir) {
        if (CarpetCompat.hasActiveHopperTransferRules(this.world)) {
            return;
        }
        IInventory dest = this.getInventoryForHopperTransfer();
        if (dest == null) {
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        EnumFacing side = BlockHopper.getFacing(this.getBlockMetadata()).getOpposite();
        if (this.isInventoryFull(dest, side)) {
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        for (int i = 0, n = this.getSizeInventory(); i < n; i++) {
            ItemStack sourceStack = this.getStackInSlot(i);
            if (sourceStack.isEmpty()) {
                continue;
            }
            int targetSlot = HopperTransferHelper.findFirstInsertSlot(dest, sourceStack, side);
            if (targetSlot < 0) {
                continue;
            }
            ItemStack backup = sourceStack.copy();
            ItemStack extracted = this.decrStackSize(i, 1);
            ItemStack remainder = extracted;
            if (!remainder.isEmpty()) {
                remainder = insertStack(this, dest, remainder, targetSlot, side);
                if (!remainder.isEmpty()) {
                    remainder = putStackInInventoryAllSlots(this, dest, remainder, side);
                }
            }
            if (remainder.isEmpty()) {
                dest.markDirty();
                cir.setReturnValue(Boolean.TRUE);
                return;
            }
            this.setInventorySlotContents(i, backup);
        }
        cir.setReturnValue(Boolean.FALSE);
    }

    @Inject(method = "pullItems", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$pullItemsFast(IHopper hopper, CallbackInfoReturnable<Boolean> cir) {
        IInventory source = getSourceInventory(hopper);
        if (source != null) {
            EnumFacing down = EnumFacing.DOWN;
            if (source instanceof ISidedInventory) {
                ISidedInventory sided = (ISidedInventory) source;
                int[] slots = sided.getSlotsForFace(down);
                for (int i = 0, n = slots.length; i < n; i++) {
                    if (liteoptimizer$tryPullSlot(hopper, source, slots[i], down)) {
                        cir.setReturnValue(Boolean.TRUE);
                        return;
                    }
                }
            } else {
                int size = source.getSizeInventory();
                for (int i = 0; i < size; i++) {
                    if (liteoptimizer$tryPullSlot(hopper, source, i, down)) {
                        cir.setReturnValue(Boolean.TRUE);
                        return;
                    }
                }
            }
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        List<EntityItem> items = getCaptureItems(hopper.getWorld(), hopper.getXPos(), hopper.getYPos(), hopper.getZPos());
        for (int i = 0, n = items.size(); i < n; i++) {
            if (putDropInInventoryAllSlots(null, hopper, items.get(i))) {
                cir.setReturnValue(Boolean.TRUE);
                return;
            }
        }
        cir.setReturnValue(Boolean.FALSE);
    }

    private static boolean liteoptimizer$tryPullSlot(IHopper hopper, IInventory source, int index, EnumFacing side) {
        ItemStack stack = source.getStackInSlot(index);
        if (stack.isEmpty() || !canExtractItemFromSlot(source, stack, index, side)) {
            return false;
        }
        int targetSlot = HopperTransferHelper.findFirstInsertSlot(hopper, stack, null);
        if (targetSlot < 0) {
            return false;
        }
        ItemStack backup = stack.copy();
        ItemStack extracted = source.decrStackSize(index, 1);
        ItemStack remainder = extracted;
        if (!remainder.isEmpty()) {
            remainder = insertStack(source, hopper, remainder, targetSlot, null);
            if (!remainder.isEmpty()) {
                remainder = putStackInInventoryAllSlots(source, hopper, remainder, null);
            }
        }
        if (remainder.isEmpty()) {
            source.markDirty();
            return true;
        }
        source.setInventorySlotContents(index, backup);
        return false;
    }
}
