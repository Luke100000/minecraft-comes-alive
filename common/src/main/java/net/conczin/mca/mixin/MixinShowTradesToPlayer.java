package net.conczin.mca.mixin;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.util.InventoryUtils;
import net.minecraft.world.entity.ai.behavior.ShowTradesToPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShowTradesToPlayer.class)
public abstract class MixinShowTradesToPlayer {
    @Inject(method = "displayAsHeldItem", at = @At("HEAD"))
    private static void mca$markTradeDisplayTemporary(Villager villager, ItemStack stack, CallbackInfo ci) {
        if (villager instanceof VillagerEntityMCA) {
            // Vanilla displays an assembled copy of the offer. It must never become owned equipment.
            InventoryUtils.temporary(stack);
        }
    }
}
