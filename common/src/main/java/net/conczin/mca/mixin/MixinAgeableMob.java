package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Traits;
import net.minecraft.world.entity.AgeableMob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AgeableMob.class)
abstract class MixinAgeableMob {
    @WrapOperation(
            method = "aiStep",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/AgeableMob;setAge(I)V")
    )
    private void mca$skipNaturalAging(AgeableMob mob, int age, Operation<Void> original) {
        if (!(mob instanceof VillagerEntityMCA villager && villager.getTraits().hasTrait(Traits.NO_AGING))) {
            original.call(mob, age);
        }
    }
}
