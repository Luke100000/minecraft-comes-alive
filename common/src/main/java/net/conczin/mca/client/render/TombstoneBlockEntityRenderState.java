package net.conczin.mca.client.render;

import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public class TombstoneBlockEntityRenderState extends BlockEntityRenderState {
    @Nullable
    FlowingText text;
    Vec3 offset = Vec3.ZERO;
    float yaw;
    float rotation;
    float textTop;
    boolean outline;
}
