package net.conczin.mca.mixin.compat.smarterfarmers;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.util.InventoryUtils;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.mehvahdjukaar.smarterfarmers.SFHarvestFarmland")
abstract class MixinSmarterFarmersHarvest {
    // Match the optional mod without giving Loom its class hierarchy.
    // NeoForge and named dev runs use Mojang names; production Fabric uses intermediary.
    @WrapOperation(
            method = {
                    "start{0,1}(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/npc/Villager;J)V",
                    "method_20392{0,1}(Lnet/minecraft/class_3218;Lnet/minecraft/class_1646;J)V"
            },
            at = {
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/npc/Villager;setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V", remap = false),
                    @At(value = "INVOKE", target = "Lnet/minecraft/class_1646;method_5673(Lnet/minecraft/class_1304;Lnet/minecraft/class_1799;)V", remap = false)
            },
            remap = false,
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
