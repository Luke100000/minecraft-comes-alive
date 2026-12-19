package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.conczin.mca.entity.ai.navigation.MCAWalkNodeEvaluator;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WalkNodeEvaluator.class)
abstract class MixinWalkNodeEvaluator {
    @WrapOperation(
            method = "tryFindFirstGroundNodeBelow",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/WalkNodeEvaluator;getBlockedNode(III)Lnet/minecraft/world/level/pathfinder/Node;"),
            require = 3
    )
    @Nullable
    private Node mca$rejectFailedLandingWithoutMutatingNode(
            WalkNodeEvaluator evaluator, int x, int y, int z, Operation<Node> original
    ) {
        // A failed descent is not an edge. Its coordinate may already have a valid node from another approach.
        return evaluator instanceof MCAWalkNodeEvaluator ? null : original.call(evaluator, x, y, z);
    }
}

