package net.conczin.mca.client.render;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class VillagerRenderState extends AvatarRenderState {
    public boolean isConverting;
    public DynamicSkinCache.BodyTextures body = DynamicSkinCache.BodyTextures.EMPTY;
    public DynamicSkinCache.BodyTextures wideBody = DynamicSkinCache.BodyTextures.EMPTY;
    public boolean vanillaBaby;
    public float panicAnimationProgress;
    public @Nullable Vec3 fishingHookPosition;
}
