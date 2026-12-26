package dev.froyln.liteoptimizer.world;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;

/**
 * Zero-allocation helpers for {@code world/equipment_change_check}.
 *
 * Avoids calling {@link EntityEquipmentSlot#values()} (which clones a 6-element array)
 * every tick on every living entity and skips the switch/slot loop entirely when no
 * equipment slot changed.
 */
public final class EquipmentCheck {
    public static final EntityEquipmentSlot[] ALL_SLOTS = EntityEquipmentSlot.values();
    public static final EntityEquipmentSlot[] NO_SLOTS = new EntityEquipmentSlot[0];
    private static final EntityEquipmentSlot[][] SINGLE_SLOT;

    static {
        SINGLE_SLOT = new EntityEquipmentSlot[ALL_SLOTS.length][];
        for (int i = 0; i < ALL_SLOTS.length; i++) {
            SINGLE_SLOT[i] = new EntityEquipmentSlot[] { ALL_SLOTS[i] };
        }
    }

    private EquipmentCheck() {
    }

    public static boolean areStacksEqual(ItemStack a, ItemStack b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        boolean aEmpty = a.isEmpty();
        boolean bEmpty = b.isEmpty();
        if (aEmpty || bEmpty) {
            return aEmpty == bEmpty;
        }
        if (a.getCount() != b.getCount()
                || a.getItem() != b.getItem()
                || a.getMetadata() != b.getMetadata()) {
            return false;
        }
        NBTTagCompound tagA = a.getTagCompound();
        NBTTagCompound tagB = b.getTagCompound();
        if (tagA == tagB) {
            return true;
        }
        return tagA != null && tagB != null && tagA.equals(tagB);
    }

    public static EntityEquipmentSlot[] selectChangedSlots(
            EntityLivingBase entity,
            NonNullList<ItemStack> handInventory,
            NonNullList<ItemStack> armorArray) {
        EntityEquipmentSlot firstChanged = null;
        int changed = 0;

        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND), handInventory.get(0))) {
            firstChanged = EntityEquipmentSlot.MAINHAND;
            changed++;
        }
        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND), handInventory.get(1))) {
            if (++changed > 1) {
                return ALL_SLOTS;
            }
            firstChanged = EntityEquipmentSlot.OFFHAND;
        }
        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.FEET), armorArray.get(0))) {
            if (++changed > 1) {
                return ALL_SLOTS;
            }
            firstChanged = EntityEquipmentSlot.FEET;
        }
        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.LEGS), armorArray.get(1))) {
            if (++changed > 1) {
                return ALL_SLOTS;
            }
            firstChanged = EntityEquipmentSlot.LEGS;
        }
        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.CHEST), armorArray.get(2))) {
            if (++changed > 1) {
                return ALL_SLOTS;
            }
            firstChanged = EntityEquipmentSlot.CHEST;
        }
        if (!areStacksEqual(entity.getItemStackFromSlot(EntityEquipmentSlot.HEAD), armorArray.get(3))) {
            if (++changed > 1) {
                return ALL_SLOTS;
            }
            firstChanged = EntityEquipmentSlot.HEAD;
        }

        return changed == 0 ? NO_SLOTS : SINGLE_SLOT[firstChanged.ordinal()];
    }
}
