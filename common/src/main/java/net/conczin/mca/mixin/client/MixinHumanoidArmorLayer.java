package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.client.model.MCAArmorModel;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(HumanoidArmorLayer.class)
public abstract class MixinHumanoidArmorLayer {
    @Unique
    private ArmorModelSet<MCAArmorModel<AvatarRenderState>> mca$armorModels;

    @ModifyReturnValue(method = "getArmorModel", at = @At("RETURN"))
    private HumanoidModel<?> mca$selectArmorModel(HumanoidModel<?> original, HumanoidRenderState state, EquipmentSlot slot) {
        if (!(state instanceof AvatarRenderState) || state instanceof VillagerRenderState
                || !(state instanceof VillagerStateHolder holder) || holder.mca$getVillagerRenderData() == null) {
            return original;
        }
        if (mca$armorModels == null) {
            mca$armorModels = ArmorModelSet.bake(MCAModelLayers.PLAYER_ARMOR,
                    Minecraft.getInstance().getEntityModels(), MCAArmorModel<AvatarRenderState>::new);
        }
        return mca$armorModels.get(slot);
    }
}
