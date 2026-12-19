package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.Config;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Tuple;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class MixinGameRenderer {
    @Shadow
    @Final
    Minecraft minecraft;

    @Shadow
    @Nullable PostChain postEffect;
    @Unique
    private Tuple<String, ResourceLocation> mca$currentShader;

    @Shadow
    protected abstract void loadEffect(ResourceLocation resourceLocation);

    @Shadow
    public abstract void shutdownEffect();

    // Light and first-person arms perform separate renderer/skin lookups.
    @WrapMethod(method = "renderItemInHand(Lnet/minecraft/client/Camera;FLorg/joml/Matrix4f;)V")
    private void mca$sharePlayerSkinForHands(Camera camera, float tickDelta, Matrix4f handTransform, Operation<Void> original) {
        try (var state = PlayerRenderState.open(minecraft.player)) {
            original.call(camera, tickDelta, handTransform);
        }
    }

    // Vanilla resets world-owned render resources on the client thread.
    @Inject(method = "resetData", at = @At("TAIL"))
    private void mca$resetClientSession(CallbackInfo ci) {
        MCAClient.onLogout();
    }

    @Inject(method = "tick", at = @At("TAIL"))
    public void mca$injectTick(CallbackInfo ci) {
        if (MCAClient.areShadersAllowed() && minecraft.cameraEntity != null) {
            VillagerLike<?> villagerLike = MCAClient.resolveVillager(minecraft.cameraEntity);
            if (villagerLike != null) {
                if (postEffect == null) {
                    if (mca$currentShader != null) {
                        loadEffect(mca$currentShader.getB());
                    } else {
                        Config.getInstance().shaderLocationsMap.entrySet().stream()
                                .filter(entry -> villagerLike.getTraits().hasTrait(entry.getKey()))
                                .filter(entry -> MCAClient.areShadersAllowed(entry.getKey() + "_shader"))
                                .findFirst().ifPresent(entry -> {
                                    ResourceLocation shaderId = ResourceLocation.parse(entry.getValue());
                                    mca$currentShader = new Tuple<>(entry.getKey(), shaderId);
                                    loadEffect(shaderId);
                                });
                    }
                } else if (mca$currentShader != null && !villagerLike.getTraits().hasTrait(mca$currentShader.getA())) {
                    shutdownEffect();
                    this.mca$currentShader = null;
                }
            }
        }
    }
}
