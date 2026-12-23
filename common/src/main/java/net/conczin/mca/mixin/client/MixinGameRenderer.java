package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.Config;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.resources.data.SerializablePair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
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
    public abstract void clearPostEffect();

    @Shadow
    public abstract void setPostEffect(Identifier id);

    @Shadow
    public abstract @Nullable Identifier currentPostEffect();

    @Unique
    private SerializablePair<String, Identifier> mca$currentShader;

    // The light and hand lookups use the same local player.
    @WrapMethod(method = "renderItemInHand(Lnet/minecraft/client/renderer/state/level/CameraRenderState;FLorg/joml/Matrix4fc;)V")
    private void mca$sharePlayerSkinForHands(CameraRenderState camera, float delta, Matrix4fc modelView, Operation<Void> original) {
        try (var scope = PlayerRenderState.openIfNeeded(minecraft.player)) {
            original.call(camera, delta, modelView);
        }
    }

    // Vanilla resets world-owned render resources on the client thread.
    @Inject(method = "resetData", at = @At("TAIL"))
    private void mca$resetClientSession(CallbackInfo ci) {
        MCAClient.onLogout();
    }

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"))
    private void mca$beginTextureFrame(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        GeneratedTextures.beginFrame();
    }

    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("TAIL"))
    private void mca$finishTextureFrame(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        GeneratedTextures.endFrame(minecraft.getTextureManager());
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void mca$finishTextureRetirementOnClose(CallbackInfo ci) {
        GeneratedTextures.endFrame(minecraft.getTextureManager());
    }

    @Unique
    private static @Nullable VillagerLike<?> mca$getCameraVillager(Entity entity) {
        if (entity instanceof VillagerLike<?> villager) {
            return villager;
        }
        if (entity instanceof Player player) {
            return MCAClient.resolveVillager(player);
        }
        return null;
    }

    @Unique
    private static Identifier mca$normalizePostEffectId(String id) {
        Identifier identifier = Identifier.parse(id);
        String path = identifier.getPath();
        if (path.startsWith("shaders/post/") && path.endsWith(".json")) {
            String name = path.substring("shaders/post/".length(), path.length() - ".json".length());
            return Identifier.fromNamespaceAndPath(identifier.getNamespace(), name);
        }
        if (path.startsWith("post_effect/") && path.endsWith(".json")) {
            String name = path.substring("post_effect/".length(), path.length() - ".json".length());
            return Identifier.fromNamespaceAndPath(identifier.getNamespace(), name);
        }
        return identifier;
    }

    @Unique
    private static @Nullable SerializablePair<String, Identifier> mca$findShader(VillagerLike<?> villager) {
        for (var entry : Config.getInstance().shaderLocationsMap.entrySet()) {
            if (villager.getTraits().hasTrait(entry.getKey()) && MCAClient.areShadersAllowed(entry.getKey() + "_shader")) {
                return new SerializablePair<>(entry.getKey(), mca$normalizePostEffectId(entry.getValue()));
            }
        }
        return null;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    public void mca$injectTick(CallbackInfo ci) {
        Entity cameraEntity = minecraft.getCameraEntity();
        if (!MCAClient.areShadersAllowed() || cameraEntity == null) {
            if (mca$currentShader != null) {
                clearPostEffect();
                this.mca$currentShader = null;
            }
            return;
        }

        VillagerLike<?> villagerLike = mca$getCameraVillager(cameraEntity);
        if (villagerLike != null) {
            if (currentPostEffect() == null) {
                if (mca$currentShader != null) {
                    setPostEffect(mca$currentShader.right());
                } else {
                    mca$currentShader = mca$findShader(villagerLike);
                    if (mca$currentShader != null) {
                        setPostEffect(mca$currentShader.right());
                    }
                }
            } else if (mca$currentShader != null && !villagerLike.getTraits().hasTrait(mca$currentShader.left())) {
                clearPostEffect();
                this.mca$currentShader = null;
            }
        } else if (mca$currentShader != null) {
            clearPostEffect();
            this.mca$currentShader = null;
        }
    }
}
