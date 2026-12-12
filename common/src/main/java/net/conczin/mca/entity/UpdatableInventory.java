package net.conczin.mca.entity;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

public class UpdatableInventory extends SimpleContainer {
    public UpdatableInventory(int size) {
        super(size);
    }

    public boolean canCopyFrom(SimpleContainer source) {
        for (int slot = getContainerSize(); slot < source.getContainerSize(); slot++) {
            if (!source.getItem(slot).isEmpty()) return false;
        }
        return true;
    }

    public void copyFrom(SimpleContainer source) {
        if (source == this) return;
        clearContent();
        for (int slot = 0; slot < source.getContainerSize(); slot++) {
            ItemStack stack = source.getItem(slot);
            if (!stack.isEmpty()) setItem(slot, stack.copy());
        }
    }

    public void update(Entity entity) {
        for (int slot = 0; slot < getContainerSize(); slot++) {
            ItemStack stack = getItem(slot);
            if (!stack.isEmpty()) {
                stack.inventoryTick(entity.level(), entity, slot, false);
            }
        }
    }
}
