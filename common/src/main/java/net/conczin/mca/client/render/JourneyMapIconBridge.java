package net.conczin.mca.client.render;

import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

public final class JourneyMapIconBridge {
    private JourneyMapIconBridge() {
    }

    public static @Nullable ResourceLocation getOrCreateFaceIcon(VillagerLike<?> villager) {
        return villager instanceof Entity entity ? DynamicSkinCache.getOrCreateCroppedFace(entity) : null;
    }

    public static @Nullable DynamicTexture getOrCreateFaceTexture(VillagerLike<?> villager) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) return null;

        ResourceLocation icon = getOrCreateFaceIcon(villager);
        if (icon == null) {
            return null;
        }

        AbstractTexture texture = client.getTextureManager().getTexture(icon, null);
        return texture instanceof DynamicTexture dynamicTexture ? dynamicTexture : null;
    }
}
