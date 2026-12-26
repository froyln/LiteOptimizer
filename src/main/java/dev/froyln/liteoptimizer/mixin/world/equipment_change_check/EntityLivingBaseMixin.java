package dev.froyln.liteoptimizer.mixin.world.equipment_change_check;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.world.EquipmentCheck;

/**
 * Catalog row world/equipment_change_check.
 *
 * Avoids cloning EntityEquipmentSlot.values() every tick for every living entity and
 * short-circuits the equipment sync/attribute loop when no slot changed.
 */
@Mixin(EntityLivingBase.class)
public abstract class EntityLivingBaseMixin {
    @Shadow @Final private NonNullList<ItemStack> handInventory;
    @Shadow @Final private NonNullList<ItemStack> armorArray;

    @Redirect(
        method = "onUpdate",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/EntityEquipmentSlot;values()[Lnet/minecraft/inventory/EntityEquipmentSlot;"
        )
    )
    private EntityEquipmentSlot[] liteoptimizer$selectChangedEquipmentSlots() {
        return EquipmentCheck.selectChangedSlots((EntityLivingBase) (Object) this, this.handInventory, this.armorArray);
    }

    @Redirect(
        method = "onUpdate",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/item/ItemStack;areItemStacksEqual(Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ItemStack;)Z"
        )
    )
    private boolean liteoptimizer$fastAreItemStacksEqual(ItemStack stackA, ItemStack stackB) {
        return EquipmentCheck.areStacksEqual(stackA, stackB);
    }
}
