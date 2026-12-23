package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PathNavigation.class)
public abstract class MixinPathNavigation {
    @WrapWithCondition(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/Path;advance()V")
    )
    private boolean mca$keepDescendingWaypointUntilLanding(Path path) {
        if (!((Object) this instanceof MCAGroundPathNavigation)) return true;

        // Vanilla's airborne shortcut checks X/Z alone. Turning before touching
        // a lower tread can turn two safe descents into one damaging fall.
        int index = path.getNextNodeIndex();
        var landing = path.getNextNode();
        if (index == 0 || path.getNode(index - 1).y <= landing.y) return true;
        if (index + 1 == path.getNodeCount()) return false;

        // A vertical step does not steer away from the landing. Advancing into
        // a shaft lets MCA control the descent before reaching its top.
        var following = path.getNode(index + 1);
        return following.x == landing.x && following.z == landing.z;
    }
}
