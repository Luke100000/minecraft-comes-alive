package net.conczin.mca.entity.ai;

import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Owns movement rules shared by every MCA villager movement mode.
 */
public class MCAMoveControl<T extends Mob> extends MoveControl<T> {
    private static final double MOVEMENT_EPSILON = 1.0E-6D;
    // Stay within one half-block tread when checking the immediate obstacle.
    private static final double STEP_PROBE_DISTANCE = 0.25D;
    private static final double CENTERED_SQR = 0.15D * 0.15D;
    private static final double CENTERING_SPEED = 0.5D;
    private BlockPos ledge;
    private Direction requestedEdge;

    public MCAMoveControl(T mob) {
        super(mob);
    }

    public void strafe(float forwards, float right, double speedModifier) {
        super.strafe(forwards, right);
        this.speedModifier = speedModifier;
    }

    public void stopStrafing() {
        if (this.operation == Operation.STRAFE) {
            this.operation = Operation.WAIT;
        }
        // Vanilla WAIT clears forward input only; released lateral input otherwise keeps accelerating the mob.
        this.mob.setXxa(0.0F);
    }

    protected final boolean isClimbNavigationActive() {
        return this.mob.getNavigation() instanceof MCAGroundPathNavigation navigation
                && navigation.isControllingClimbableMovement();
    }

    @Override
    public void setWantedPosition(double x, double y, double z, double speedModifier) {
        if (isClimbNavigationActive() && this.operation == Operation.JUMPING) {
            this.operation = Operation.WAIT;
        }
        super.setWantedPosition(x, y, z, speedModifier);
    }

    @Override
    public void tick() {
        if (ledge != null && tickLedge()) return;
        if (!isClimbNavigationActive()) {
            if (this.operation == Operation.MOVE_TO) {
                tickMoveTo();
            } else if (this.operation == Operation.STRAFE) {
                tickStrafe();
            } else {
                super.tick();
            }
            return;
        }

        if (this.operation == Operation.MOVE_TO) {
            double dx = this.wantedX - this.mob.getX();
            double dz = this.wantedZ - this.mob.getZ();
            if (dx * dx + dz * dz > MIN_SPEED_SQR) {
                float wantedYaw = (float)(Mth.atan2(dz, dx) * 180.0F / (float)Math.PI) - 90.0F;
                this.mob.setYRot(this.rotlerp(this.mob.getYRot(), wantedYaw, MAX_TURN));
            }
        }

        this.operation = Operation.WAIT;
        this.mob.setSpeed(0.0F);
        this.mob.setXxa(0.0F);
        this.mob.setZza(0.0F);
    }

    /** One quarter of the body width remains over solid ground at the limit. */
    public double sneakEdgeOffset() {
        return 0.5D + mob.getBbWidth() * 0.25D;
    }

    /** Normal navigation owns the approach. A supported mob can then back up over one dry face. */
    public boolean sneakToEdge(BlockPos support, Direction face) {
        if (!face.getAxis().isHorizontal() || !mob.onGround() || !mob.isSupportedBy(support)
                || mob.isPassenger() || mob.isInLiquid() || mob.isSleeping() || isClimbNavigationActive()
                || !mob.getNavigation().isDone() || mob.isNoAi()) return false;
        if (ledge == null && (!mob.hasPose(Pose.STANDING) || mob.isShiftKeyDown())) return false;
        if (!isDryFullSupport(support)) return false;
        ledge = support.immutable();
        requestedEdge = face;
        return true;
    }

    /** A walk may end up to half a block short of the middle. Take that last step, without leaving the feet cell or its floor. */
    public boolean stepToCenter(BlockPos feet) {
        if (ledge != null || !feet.equals(mob.blockPosition()) || !mob.onGround() || mob.isPassenger() || mob.isInLiquid()
                || mob.isSleeping() || isClimbNavigationActive() || !mob.getNavigation().isDone() || mob.isNoAi()) return false;
        double dx = feet.getX() + 0.5D - mob.getX();
        double dz = feet.getZ() + 0.5D - mob.getZ();
        var body = mob.getBoundingBox();
        if (dx * dx + dz * dz < CENTERED_SQR
                || !mob.level().noBlockCollision(mob, body.expandTowards(dx, 0.0D, dz).deflate(MOVEMENT_EPSILON))) return false;
        // The feet can be over the next block while the body still rests on this one, so the middle needs a floor of its own.
        if (mob.level().noBlockCollision(mob, body.move(dx, -mob.maxUpStep(), dz))) return false;
        setWantedPosition(feet.getX() + 0.5D, mob.getY(), feet.getZ() + 0.5D, CENTERING_SPEED);
        return true;
    }

    public boolean isSneakingOn(BlockPos support) {
        return support.equals(ledge) && mob.isShiftKeyDown() && mob.onGround() && mob.isSupportedBy(support);
    }

    private boolean isDryFullSupport(BlockPos support) {
        var state = mob.level().getBlockState(support);
        return state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(mob.level(), support);
    }

    private boolean tickLedge() {
        // isSupportedBy remembers a position. The block can change after the request.
        Direction face = requestedEdge != null && isDryFullSupport(ledge) ? requestedEdge : null;
        requestedEdge = null;
        double dx = ledge.getX() + 0.5D - mob.getX();
        double dz = ledge.getZ() + 0.5D - mob.getZ();
        if (!mob.onGround() || !mob.isSupportedBy(ledge) || mob.isPassenger() || mob.isSleeping()
                || mob.isInLiquid() || (face == null && (dx * dx + dz * dz < CENTERED_SQR || canYieldLedgeToNavigation()))) {
            ledge = null;
            mob.setShiftKeyDown(false);
            if (mob.hasPose(Pose.CROUCHING)) mob.setPose(Pose.STANDING);
            return false;
        }
        // If the interaction is interrupted while over the edge, walk back before releasing sneak.
        mob.setShiftKeyDown(true);
        mob.setPose(Pose.CROUCHING);
        if (face != null) {
            double offset = sneakEdgeOffset();
            dx += face.getStepX() * offset;
            dz += face.getStepZ() * offset;
        }
        operation = Operation.WAIT;
        mob.setXxa(0);
        float speed = (float) Math.min(mob.getAttributeValue(Attributes.MOVEMENT_SPEED) * 0.65D,
                Math.sqrt(Math.hypot(dx, dz) * 0.3D));
        mob.setSpeed(speed);
        if (speed > 0.01F) {
            mob.setYRot((float) Math.toDegrees(Mth.atan2(dz, dx)) + 90.0F);
            mob.setZza(-speed);
        }
        return true;
    }

    private boolean canYieldLedgeToNavigation() {
        // With no replacement route, finish the ordinary retreat to the center.
        if (operation != Operation.MOVE_TO || mob.getNavigation().isDone()) return false;
        var standing = mob.getDimensions(Pose.STANDING).makeBoundingBox(mob.position());
        var motion = mob.getDeltaMovement();
        var sweep = standing.expandTowards(motion.x, 0.0D, motion.z);
        if (sweep.minX <= ledge.getX() || sweep.maxX >= ledge.getX() + 1
                || sweep.minZ <= ledge.getZ() || sweep.maxZ >= ledge.getZ() + 1) return false;

        return isDryFullSupport(ledge) && mob.level().noCollision(mob, standing.deflate(MOVEMENT_EPSILON));
    }

    /** Limit actual self-motion before vanilla collision resolution, including residual momentum. */
    public Vec3 limitLedgeStep(Vec3 movement) {
        if (ledge == null || !isSneakingOn(ledge)) return movement;
        double overhang = sneakEdgeOffset() - 0.5D;
        double x = ledge.getX() - mob.getX();
        double z = ledge.getZ() - mob.getZ();
        return new Vec3(Mth.clamp(movement.x, x - overhang, x + 1 + overhang), movement.y,
                Mth.clamp(movement.z, z - overhang, z + 1 + overhang));
    }

    @Override
    public boolean isWalkable(float x, float z) {
        // Use the same input heading as LivingEntity travel and the tactical
        // probe, preserving vanilla's probe length without its rotated bearing.
        return StrafeTerrain.findLanding(this.mob, strafeProbe(Math.hypot(x, z))) != null;
    }

    private void tickStrafe() {
        float speed = (float) (this.speedModifier * this.mob.getAttributeValue(Attributes.MOVEMENT_SPEED));
        double probe = speed * Math.min(1.0D, Math.hypot(this.strafeForwards, this.strafeRight));
        boolean walkable = probe <= MOVEMENT_EPSILON;
        if (this.mob.onGround() || !walkable) {
            // Both probes share the unchanged origin. A jump request only sets
            // a flag; each destination still gets its own full terrain checks.
            double floor = StrafeTerrain.findCurrentSupport(this.mob);
            if (this.mob.onGround()) {
                Vec3 landing = StrafeTerrain.findLanding(this.mob, strafeProbe(0.5), floor);
                if (landing != null && landing.y - this.mob.getY() > this.mob.maxUpStep() + MOVEMENT_EPSILON) {
                    this.mob.getJumpControl().jump();
                }
            }
            if (!walkable) {
                walkable = StrafeTerrain.findLanding(this.mob,
                        strafeProbe(Math.hypot((float) probe, 0.0F)), floor) != null;
            }
        }
        // Keep vanilla's strafe inputs and travel, but release a blocked step
        // instead of substituting full forward input toward the enemy.
        this.mob.setSpeed(speed);
        this.mob.setZza(walkable ? this.strafeForwards : 0.0F);
        this.mob.setXxa(walkable ? this.strafeRight : 0.0F);
        this.operation = Operation.WAIT;
    }

    private Vec3 strafeProbe(double distance) {
        float yaw = this.mob.getYRot() * ((float) Math.PI / 180.0F);
        return new Vec3(this.strafeRight * Mth.cos(yaw) - this.strafeForwards * Mth.sin(yaw), 0,
                this.strafeForwards * Mth.cos(yaw) + this.strafeRight * Mth.sin(yaw)).normalize().scale(distance);
    }

    private void tickMoveTo() {
        // Keep vanilla MOVE_TO steering, but give ordinary collision stepping a
        // chance before a high waypoint or occupied partial shape requests a jump.
        this.operation = Operation.WAIT;
        double dx = this.wantedX - this.mob.getX();
        double dy = this.wantedY - this.mob.getY();
        double dz = this.wantedZ - this.mob.getZ();
        double horizontalDistanceSqr = dx * dx + dz * dz;
        if (horizontalDistanceSqr + dy * dy < MIN_SPEED_SQR) {
            this.mob.setZza(0.0F);
            return;
        }
        if (dy < 0.0D && horizontalDistanceSqr < MIN_SPEED_SQR) {
            // Gravity handles a same-column descent; forward input would push the mob off course.
            this.mob.setSpeed(0.0F);
            this.mob.setXxa(0.0F);
            return;
        }

        float wantedYaw = (float)(Mth.atan2(dz, dx) * 180.0F / (float)Math.PI) - 90.0F;
        this.mob.setYRot(this.rotlerp(this.mob.getYRot(), wantedYaw, MAX_TURN));
        this.mob.setSpeed((float)(this.speedModifier * this.mob.getAttributeValue(Attributes.MOVEMENT_SPEED)));
        // Include the adjacent block-centre boundary that vanilla excludes.
        boolean raisedTarget = dy > this.mob.maxUpStep()
                && horizontalDistanceSqr <= Math.max(1.0F, this.mob.getBbWidth()) + MOVEMENT_EPSILON;
        BlockPos pos = this.mob.blockPosition();
        BlockState state = this.mob.level().getBlockState(pos);
        VoxelShape shape = state.getCollisionShape(this.mob.level(), pos, CollisionContext.of(this.mob));
        boolean insideShape = !shape.isEmpty() && this.mob.getY() < pos.getY() + shape.max(Direction.Axis.Y)
                && !state.is(BlockTags.DOORS) && !state.is(BlockTags.FENCES);
        if ((raisedTarget || insideShape) && !canStepTowards(dx, dz, horizontalDistanceSqr)) {
            // JUMPING retains its takeoff heading until landing. Face the actual
            // waypoint before jumping, even when it requires a larger turn.
            if (horizontalDistanceSqr >= MIN_SPEED_SQR) {
                this.mob.setYRot(wantedYaw);
            }
            this.mob.getJumpControl().jump();
            this.operation = Operation.JUMPING;
        }
    }

    private boolean canStepTowards(double dx, double dz, double horizontalDistanceSqr) {
        if (!this.mob.onGround() || this.mob.isInLiquid() || horizontalDistanceSqr < MIN_SPEED_SQR) {
            return false;
        }

        double distance = Math.sqrt(horizontalDistanceSqr);
        double scale = Math.min(STEP_PROBE_DISTANCE, distance) / distance;
        Vec3 requested = new Vec3(dx * scale, 0.0D, dz * scale);
        // Entity.collide is a query: it resolves collisions and ordinary step-up
        // using the live body and headroom without applying movement or a jump.
        Vec3 resolved = this.mob.collide(requested);
        if (Math.abs(resolved.x - requested.x) > MOVEMENT_EPSILON
                || Math.abs(resolved.z - requested.z) > MOVEMENT_EPSILON) {
            return false;
        }

        // Free horizontal movement over a ledge does not establish a safe step.
        return !this.mob.level().noBlockCollision(this.mob,
                this.mob.getBoundingBox().move(resolved).move(0.0D, -0.01D, 0.0D));
    }
}
