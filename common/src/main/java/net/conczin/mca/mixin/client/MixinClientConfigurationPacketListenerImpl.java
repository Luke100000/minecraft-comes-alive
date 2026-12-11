package net.conczin.mca.mixin.client;

import net.conczin.mca.Config;
import net.conczin.mca.config.ServerPolicyPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientConfigurationPacketListenerImpl.class)
public abstract class MixinClientConfigurationPacketListenerImpl {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$beginServerPolicy(Minecraft minecraft, Connection connection, CommonListenerCookie cookie, CallbackInfo ci) {
        if (!connection.isMemoryConnection()) Config.SERVER_SPEC.beginRemoteSync(connection);
    }

    @Inject(method = "handleConfigurationFinished", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V",
            shift = At.Shift.AFTER), cancellable = true)
    private void mca$requireServerPolicy(ClientboundFinishConfigurationPacket packet, CallbackInfo ci) {
        Connection connection = ((ClientConfigurationPacketListenerImpl) (Object) this).connection;
        if (!connection.isMemoryConnection() && !Config.SERVER_SPEC.hasRemotePolicy(connection)) {
            connection.disconnect(ServerPolicyPayloads.VERSION_MISMATCH);
            ci.cancel();
        }
    }
}
