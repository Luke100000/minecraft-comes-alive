package net.conczin.mca.entity.ai.navigation;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** A detached search result retains its arrival range if a caller later starts moving along it. */
final class ProbePath extends Path {
    private final int reachRange;
    @Nullable private final SablePathSpace space;

    ProbePath(Path path, int reachRange, @Nullable SablePathSpace space) {
        super(copyNodes(path), path.getTarget(), path.canReach());
        this.reachRange = reachRange;
        this.space = space;
        setNextNodeIndex(path.getNextNodeIndex());
        Path.DebugData debug = path.debugData();
        if (debug != null) {
            setDebug(debug.openSet(), debug.closedSet(), debug.targetNodes());
        }
    }

    int reachRange() {
        return this.reachRange;
    }

    @Override
    public Path copy() {
        return new ProbePath(this, this.reachRange, this.space);
    }

    BlockPos inPathSpace(BlockPos requested) {
        return space == null ? requested : space.local(requested);
    }

    BlockPos worldTarget() {
        return inWorldSpace(getTarget());
    }

    boolean isProjected() {
        return space != null;
    }

    Vec3 inPathSpace(Vec3 position) {
        return space == null ? position : space.local(position);
    }

    private BlockPos inWorldSpace(BlockPos pos) {
        return space == null ? pos : BlockPos.containing(space.world(pos.getCenter()));
    }

    // Search nodes and getTarget stay local. Movement, including indexed lookahead and
    // detached copies, must resolve the same world position as the active waypoint.
    // Sable also projects Path return values after its navigation mixin marks a path.
    // For our projected paths, avoid those patched getters and transform raw nodes once.
    @Override
    public BlockPos getNodePos(int index) {
        return space == null ? super.getNodePos(index) : inWorldSpace(getNode(index).asBlockPos());
    }

    @Override
    public BlockPos getNextNodePos() {
        return space == null ? super.getNextNodePos() : getNodePos(getNextNodeIndex());
    }

    @Override
    public Vec3 getEntityPosAtNode(Entity entity, int index) {
        Vec3 position = super.getEntityPosAtNode(entity, index);
        return space == null ? position : space.world(position);
    }

    @Override
    public Vec3 getNextEntityPos(Entity entity) {
        return space == null ? super.getNextEntityPos(entity) : getEntityPosAtNode(entity, getNextNodeIndex());
    }

    private static List<Node> copyNodes(Path path) {
        List<Node> nodes = new ArrayList<>(path.getNodeCount());
        for (int i = 0; i < path.getNodeCount(); i++) {
            nodes.add(path.getNode(i));
        }
        return nodes;
    }
}
