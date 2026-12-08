package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractClientPlayer.class)
public abstract class MixinAbstractClientPlayer {
    @ModifyReturnValue(method = "getSkin", at = @At("RETURN"))
    private PlayerSkin mca$useBakedPlayerSkin(PlayerSkin original) {
        var baked = DynamicSkinCache.getBakedPlayerSkin((AbstractClientPlayer) (Object) this);
        return baked == null ? original
                : baked.apply(original);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$refreshDimensionsAfterConstruction(CallbackInfo ci) {
        ((AbstractClientPlayer) (Object) this).refreshDimensions();
    }
}
