package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.client.render.PlayerRenderState;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractClientPlayer.class)
public abstract class MixinAbstractClientPlayer implements PlayerRenderState.Holder {
    @Unique
    private @Nullable PlayerRenderState mca$renderState;

    @Override
    public @Nullable PlayerRenderState mca$getRenderState() {
        return mca$renderState;
    }

    @Override
    public void mca$setRenderState(@Nullable PlayerRenderState state) {
        mca$renderState = state;
    }

    @ModifyReturnValue(method = "getSkin", at = @At("RETURN"))
    private PlayerSkin mca$useBakedPlayerSkin(PlayerSkin original) {
        var baked = PlayerRenderState.skin((AbstractClientPlayer) (Object) this);
        return baked == null ? original
                : new PlayerSkin(baked.texture(), null, original.capeTexture(), original.elytraTexture(), baked.model(), false);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$refreshDimensionsAfterConstruction(CallbackInfo ci) {
        ((AbstractClientPlayer) (Object) this).refreshDimensions();
    }
}
