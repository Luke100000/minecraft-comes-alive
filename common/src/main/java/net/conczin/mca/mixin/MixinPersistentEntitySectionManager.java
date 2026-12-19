package net.conczin.mca.mixin;

import net.conczin.mca.ducks.ConversionCandidate;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.VillagerReplacement;
import net.conczin.mca.server.SpawnQueue;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
abstract class MixinPersistentEntitySectionManager {
    @Inject(method = "startTicking", at = @At("TAIL"))
    private void mca$scheduleConversion(EntityAccess entity, CallbackInfo ci) {
        if (entity instanceof ConversionCandidate candidate && candidate.mca$hasPendingConversion()) {
            SpawnQueue.getInstance().schedule((Mob) entity);
        }
    }

    @Inject(method = "stopTicking", at = @At("TAIL"))
    private void mca$pauseConversion(EntityAccess entity, CallbackInfo ci) {
        if (entity instanceof ConversionCandidate candidate && candidate.mca$hasPendingConversion()) {
            SpawnQueue.getInstance().unschedule((Mob) entity);
        }
    }

    @Inject(method = "addEntityUuid", at = @At("HEAD"), cancellable = true)
    private void mca$handoffConversion(EntityAccess entity, CallbackInfoReturnable<Boolean> result) {
        if (entity instanceof VillagerLike<?> && entity instanceof Mob mob && !VillagerReplacement.beforeUuidRegistration(mob)) {
            result.setReturnValue(false);
        }
    }
}
