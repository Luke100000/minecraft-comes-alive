package net.conczin.mca.mixin.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class MixinClientLevel {
    @Inject(method = "addPlayer", at = @At("TAIL"))
    private void mca$refreshPlayerDimensions(int id, AbstractClientPlayer player, CallbackInfo ci) {
        // Dimension hooks can read equipment that player subclasses initialize after super().
        player.refreshDimensions();
    }
}
