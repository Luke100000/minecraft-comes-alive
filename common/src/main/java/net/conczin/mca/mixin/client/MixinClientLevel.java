package net.conczin.mca.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class MixinClientLevel {
    @Inject(method = "addEntity(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void mca$refreshPlayerDimensions(Entity entity, CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player) {
            Minecraft client = Minecraft.getInstance();
            if (client.level == (Object) this && client.getConnection() != null) {
                // Dimension hooks can consult player state that isn't ready in the constructor.
                player.refreshDimensions();
            }
        }
    }
}
