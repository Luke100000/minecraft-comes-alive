package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class MixinEntity {

    @ModifyExpressionValue(
            method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityType;canSerialize()Z")
    )
    private boolean mca$allowCarriedVillagersToRidePlayers(
            boolean original, Entity entityToRide, boolean force, boolean sendEventAndTriggers
    ) {
        if (original || !force || !(entityToRide instanceof Player) || !((Object) this instanceof VillagerEntityMCA villager)) {
            return original;
        }

        // Players are non-serializable, but can temporarily carry children.
        AgeState ageState = villager.getAgeState();
        return ageState == AgeState.BABY || ageState == AgeState.TODDLER || ageState == AgeState.CHILD;
    }
}
