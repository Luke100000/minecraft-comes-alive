package net.conczin.mca.mixin.client;

import net.conczin.mca.Config;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class MixinClientPacketListener {
    @Inject(method = "close", at = @At("HEAD"))
    private void mca$clearServerPolicyOnClose(CallbackInfo ci) {
        // Leaving via the pause menu closes the play listener without dispatching onDisconnect.
        Config.SERVER_SPEC.clearRemote(((ClientPacketListener) (Object) this).getConnection());
    }
}
