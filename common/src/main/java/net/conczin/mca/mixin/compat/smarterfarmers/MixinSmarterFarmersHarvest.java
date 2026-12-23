package net.conczin.mca.mixin.compat.smarterfarmers;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.util.InventoryUtils;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.mehvahdjukaar.smarterfarmers.SFHarvestFarmland")
abstract class MixinSmarterFarmersHarvest {
    // Match the optional mod without giving Loom its class hierarchy.
    // Both 26.1.2 loaders use the named Villager descriptor.
    @WrapOperation(
            method = "start(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/npc/villager/Villager;J)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/npc/villager/Villager;setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V"),
            require = 0
    )
    private void mca$markFarmDisplay(Villager villager, EquipmentSlot slot, ItemStack display, Operation<Void> original) {
        if (villager instanceof VillagerEntityMCA && slot == EquipmentSlot.MAINHAND) {
            // Smarter Farmers creates this hoe or seed copy only for display.
            InventoryUtils.temporary(display);
        }
        original.call(villager, slot, display);
    }
}
