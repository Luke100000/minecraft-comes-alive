package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.MCAClient;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @ModifyReturnValue(method = "getEyeHeight()F", at = @At("RETURN"))
    private float mca$scalePlayerEyeHeight(float original) {
        if (!((Object) this instanceof Player player) || player.getPose() == Pose.SLEEPING) {
            return original;
        }

        return MCAClient.scalePlayerEyeHeight(player.getUUID(), original);
    }
}
