package net.conczin.mca.entity;

import net.minecraft.core.RegistryAccess;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

public class UpdatableInventory extends SimpleContainer {
    public UpdatableInventory(int size) {
        super(size);
    }

    void copyFrom(UpdatableInventory source, RegistryAccess registries) {
        fromTag(source.createTag(registries), registries);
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
