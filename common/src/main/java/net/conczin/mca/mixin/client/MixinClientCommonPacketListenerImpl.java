package net.conczin.mca.mixin.client;

import net.conczin.mca.Config;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class MixinClientCommonPacketListenerImpl {
    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void mca$clearServerPolicy(DisconnectionDetails details, CallbackInfo ci) {
        Config.SERVER_SPEC.clearRemote(((ClientCommonPacketListenerImpl) (Object) this).connection);
    }
}
