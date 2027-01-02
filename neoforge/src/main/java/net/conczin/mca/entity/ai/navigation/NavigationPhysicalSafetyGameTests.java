package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.PathingBlockInteraction;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedWalkTowardsTask;
import net.conczin.mca.entity.ai.brain.tasks.VillagerStrollTask;
import net.conczin.mca.entity.ai.brain.tasks.WanderOrTeleportToTargetTask;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.gametest.GameTestTerrain;
import com.google.common.collect.ImmutableList;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.minecraft.resources.ResourceKey;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.vehicle.boat.ChestBoat;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.MoveToTargetSink;
import net.minecraft.world.entity.ai.behavior.StrollAroundPoi;
import net.minecraft.world.entity.ai.behavior.VillageBoundRandomStroll;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Physical-navigation regressions for ordinary MCA villagers, without Builder-specific behavior. */
@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = MCA.MOD_ID)
public final class NavigationPhysicalSafetyGameTests {
    private static final ResourceKey<Block> HALF_DEPTH_SHELF_KEY =
            ResourceKey.create(Registries.BLOCK, MCA.locate("gametest_half_depth_shelf"));
    private static Block halfDepthShelf;
    private static Block westFacingShelf;
    private static final String CLIMB_SAFETY_BATCH = "mca_climb_pose_hazards";
    private static final String DROP_SHAPE_BATCH = "mca_drop_shapes";
    private static final Set<ChunkPos> CLIMB_SAFETY_CHUNKS = new HashSet<>();
    private static final List<Entity> CLIMB_SAFETY_ACTORS = new ArrayList<>();
    private static final Map<BlockPos, BlockState> CLIMB_SAFETY_BLOCKS = new HashMap<>();

    private NavigationPhysicalSafetyGameTests() {
    }

    @AfterBatch(batch = DROP_SHAPE_BATCH)
    public static void cleanupDropShapeFixtures(ServerLevel level) {
        cleanupClimbSafetyFixtures(level);
    }

    @AfterBatch(batch = CLIMB_SAFETY_BATCH)
    public static void cleanupClimbSafetyFixtures(ServerLevel level) {
        CLIMB_SAFETY_ACTORS.forEach(Entity::discard);
        CLIMB_SAFETY_ACTORS.clear();
        CLIMB_SAFETY_BLOCKS.forEach((pos, state) -> level.setBlock(pos, state, 3));
        CLIMB_SAFETY_BLOCKS.clear();
        CLIMB_SAFETY_CHUNKS.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
        CLIMB_SAFETY_CHUNKS.clear();
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void openPanelDoesNotTrapTheActualLadderClimb(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        BlockPos panel = base.above(3);
        level.setBlock(panel, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(BlockStateProperties.OPEN, true)
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH), 3);
        BlockPos target = base.east().above(3);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above());
        AABB center = villager.getBoundingBox().move(0.0D, 1.0D, 0.0D);
        helper.assertTrue(level.noBlockCollision(villager, center), "centered ladder pose is blocked");
        helper.assertTrue(!level.noBlockCollision(villager, center.move(0.0D, 0.0D, -0.1D)),
                "panel does not intersect the ladder controller's offset pose");
        Path path = villager.getNavigation().createPath(Set.of(target), 0);
        helper.assertTrue(path != null && path.canReach(), "fixture cannot search to the upper platform");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "fixture path did not start");
        helper.succeedWhen(() -> helper.assertTrue(villager.blockPosition().equals(target),
                "follower could not climb through the centered clearance: pos=" + villager.position()
                        + "; box=" + villager.getBoundingBox() + "; path=" + villager.getNavigation().getPath()
                        + "; next=" + (villager.getNavigation().getPath() == null ? "none"
                        : villager.getNavigation().getPath().getNextNodeIndex())));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void ladderRouteDoesNotClimbThroughFire(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        BlockPos fire = base.above(3);
        level.setBlock(fire.south(), Blocks.OAK_PLANKS.defaultBlockState(), 3);
        level.setBlock(fire, Blocks.FIRE.defaultBlockState(), 3);
        BlockPos target = base.east().above(3);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above());
        villager.setPathfindingMalus(PathType.FIRE, -1.0F);
        helper.assertTrue(level.getBlockState(fire).is(Blocks.FIRE), "fire fixture was not placed");
        Path path = villager.getNavigation().createPath(Set.of(target), 0);
        if (path == null || !path.canReach()) {
            helper.succeed();
            return;
        }
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "fixture path did not start");
        long startedAt = level.getGameTime();
        float initialHealth = villager.getHealth();
        helper.onEachTick(() -> {
            helper.assertTrue(villager.getHealth() >= initialHealth && !villager.isOnFire(),
                    "ladder path sent the villager through fire at "
                    + villager.position() + "; fire=" + fire + "; path=" + villager.getNavigation().getPath());
            if (villager.blockPosition().equals(target)) helper.succeed();
            helper.assertTrue(level.getGameTime() - startedAt < 120L,
                    "advertised reachable ladder route did not reach its destination: " + villager.position());
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void suspendedLadderClimbAboveMagmaRemainsUsable(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        level.setBlock(base.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 3);
        level.setBlock(base.above(3), Blocks.LADDER.defaultBlockState()
                .setValue(LadderBlock.FACING, Direction.NORTH), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above());
        BlockPos target = base.above(3);
        Path path = villager.getNavigation().createPath(Set.of(target), 0);
        helper.assertTrue(path != null && path.canReach(), "safe suspended climb above magma has no path");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "safe suspended climb did not start");
        long startedAt = level.getGameTime();
        float initialHealth = villager.getHealth();
        helper.onEachTick(() -> {
            helper.assertTrue(villager.getHealth() >= initialHealth,
                    "safe suspended climb took damage above the magma: " + villager.position());
            if (villager.blockPosition().equals(target)) helper.succeed();
            helper.assertTrue(level.getGameTime() - startedAt < 140L,
                    "villager did not complete safe suspended climb: pos=" + villager.position()
                            + "; path=" + villager.getNavigation().getPath());
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void climberAlreadyTouchingFireCanDescendToSafety(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        BlockPos fire = base.above(3);
        level.setBlock(fire.south(), Blocks.OAK_PLANKS.defaultBlockState(), 3);
        level.setBlock(fire, Blocks.FIRE.defaultBlockState(), 3);
        helper.assertTrue(level.getBlockState(fire).is(Blocks.FIRE), "fire fixture was not placed");
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above(2));
        villager.setPathfindingMalus(PathType.FIRE, -1.0F);
        Path path = villager.getNavigation().createPath(Set.of(base), 0);
        helper.assertTrue(path != null && path.canReach(), "climber in fire could not find a safe downward path");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "safe downward path did not start");
        helper.succeedWhen(() -> helper.assertTrue(villager.blockPosition().equals(base),
                "climber did not descend away from fire: pos=" + villager.position()));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 70)
    public static void sneakingVillagerCanExposeSideFaceAndRetreat(GameTestHelper helper) {
        exerciseLedge(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 90)
    public static void sneakingVillagerCanAdvanceOntoNewSupport(GameTestHelper helper) {
        exerciseLedge(helper, true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 90)
    public static void changedLedgeCancelsOutwardMotion(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, support.above());
        float health = worker.getHealth();
        helper.onEachTick(new Runnable() {
            private boolean replaced;

            @Override
            public void run() {
                helper.assertTrue(worker.getHealth() == health && worker.getY() >= support.getY() + 1,
                        "worker fell during the change of support");
                if (!worker.onGround()) return;
                if (!replaced) {
                    helper.assertTrue(worker.sneakToEdge(support, Direction.EAST), "solid support rejected");
                    if (worker.getX() <= support.getX() + 1.0D) return;
                    // The top slab keeps the same feet height and supporting position.
                    level.setBlockAndUpdate(support, Blocks.STONE_SLAB.defaultBlockState()
                            .setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
                    helper.assertTrue(!worker.sneakToEdge(support, Direction.EAST),
                            "same-position slab replacement still accepted a ledge request");
                    replaced = true;
                } else if (!worker.isShiftKeyDown()) {
                    helper.assertTrue(worker.isSupportedBy(support) && worker.getBoundingBox().maxX < support.getX() + 1,
                            "worker released sneak before returning inboard");
                    helper.succeed();
                }
            }
        });
    }

    /** The villager stands at the edge of a lone pillar, so a step the wrong way would drop it. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void offCenterVillagerStepsToTheMiddleOfItsBlock(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        BlockPos feet = support.above();
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, feet);
        Vec3 middle = Vec3.atBottomCenterOf(feet);
        worker.setPos(middle.add(0.44D, 0.0D, -0.4D));
        worker.setYRot(-90.0F);
        float health = worker.getHealth();
        int[] steps = {0};
        helper.onEachTick(() -> {
            helper.assertTrue(worker.getHealth() == health && worker.getY() >= feet.getY(), "fell off at " + worker.position());
            if (!worker.onGround()) return;
            helper.assertTrue(!worker.stepToCenter(feet.east()), "accepted a block it is not standing on");
            if (worker.stepToCenter(feet)) {
                steps[0]++;
                return;
            }
            helper.assertTrue(steps[0] > 0 && worker.position().distanceTo(middle) < 0.15D && worker.blockPosition().equals(feet),
                    "stopped at " + worker.position().subtract(middle) + " after " + steps[0]);
            helper.succeed();
        });
    }

    /** A post between the villager and the middle leaves no room to step, so it must say so and stay. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void stepToTheMiddleRefusesABlockedWay(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        BlockPos feet = support.above();
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, feet);
        worker.setPos(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.02D);
        placeLedgeFixtureBlock(level, feet, Blocks.OAK_FENCE.defaultBlockState());
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(worker.onGround() && worker.blockPosition().equals(feet), "not standing beside the post: " + worker.position());
            helper.assertTrue(!worker.stepToCenter(feet), "tried to walk into the post from " + worker.position());
            helper.succeed();
        });
    }

    /** The feet can be over the next block while the body still rests on this one. The middle is then a drop. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void stepToTheMiddleRefusesAMiddleWithNoFloor(GameTestHelper helper) {
        checkStepFromOverhang(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void stepToTheMiddleAcceptsALowStep(GameTestHelper helper) {
        checkStepFromOverhang(helper, true);
    }

    private static void checkStepFromOverhang(GameTestHelper helper, boolean slabInTheMiddle) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        BlockPos feet = support.east().above();
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        if (slabInTheMiddle) placeLedgeFixtureBlock(level, support.east(), Blocks.STONE_SLAB.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, support.above());
        worker.setPos(feet.getX() + 0.1D, feet.getY(), feet.getZ() + 0.5D);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(worker.onGround() && worker.blockPosition().equals(feet), "not overhanging: " + worker.position());
            helper.assertTrue(worker.stepToCenter(feet) == slabInTheMiddle, "wrong answer over "
                    + level.getBlockState(support.east()));
            helper.succeed();
        });
    }

    /** Settling on the start block is only planned from a block the villager can stand on. Over a pit, the walk starts from its real footing. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void routeFromAnOverhangStartsAtTheRealFooting(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, support.above());
        BlockPos feet = support.east().above();
        worker.setPos(feet.getX() + 0.1D, feet.getY(), feet.getZ() + 0.5D);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(worker.onGround() && worker.blockPosition().equals(feet), "not overhanging: " + worker.position());
            MCAWalkNodeEvaluator evaluator = new MCAWalkNodeEvaluator();
            try {
                evaluator.prepare(new PathNavigationRegion(level, feet.offset(-5, -5, -5), feet.offset(5, 5, 5)), worker);
                var start = evaluator.getStart().asBlockPos();
                helper.assertTrue(start.equals(support.above()), "planned from " + start.subtract(support));
            } finally {
                evaluator.done();
            }
            helper.succeed();
        });
    }

    private static void exerciseLedge(GameTestHelper helper, boolean extend) {
        var level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        CLIMB_SAFETY_BLOCKS.put(support, level.getBlockState(support));
        level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
        var worker = spawnClimbSafetyVillager(level, support.above());
        float health = worker.getHealth();
        helper.onEachTick(new Runnable() {
            private int held;
            private BlockPos footing = support;
            private Vec3 previous = worker.position();

            @Override
            public void run() {
                Vec3 beforeMovement = previous;
                previous = worker.position();
                helper.assertTrue(worker.getY() >= support.getY() + 1 && worker.getHealth() == health,
                        "Lost the starting block while sneaking at " + worker.position());
                if (!worker.onGround()) return;
                double edge = footing.getX() + 1.0D;
                if (held < 6) {
                    helper.assertTrue(worker.sneakToEdge(footing, Direction.EAST),
                            "Stable ledge refused at " + worker.position() + " support=" + worker.mainSupportingBlockPos
                                    + " target=" + footing + " sneak=" + worker.isShiftKeyDown()
                                    + " navDone=" + worker.getNavigation().isDone());
                    if (worker.getX() <= edge) return;
                    var aim = Vec3.atCenterOf(footing).add(0.4999D, 0, 0);
                    var hit = level.clip(new ClipContext(worker.getEyePosition(), aim,
                            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, worker));
                    helper.assertTrue(worker.isShiftKeyDown() && worker.isSupportedBy(footing)
                                    && hit.getType() == HitResult.Type.BLOCK
                                    && hit.getBlockPos().equals(footing) && hit.getDirection() == Direction.EAST,
                            "Expected a supported, visible side hit from " + worker.position());
                    if (extend && footing.equals(support)) {
                        footing = support.east();
                        CLIMB_SAFETY_BLOCKS.put(footing, level.getBlockState(footing));
                        level.setBlockAndUpdate(footing, Blocks.OAK_PLANKS.defaultBlockState());
                        return;
                    }
                    held++;
                } else if (!worker.isShiftKeyDown() && worker.getBoundingBox().maxX < edge && worker.isSupportedBy(footing)) {
                    if (!extend) {
                        helper.assertTrue(worker.getNavigation().isDone()
                                        && beforeMovement.distanceToSqr(Vec3.atBottomCenterOf(footing.above())) < 0.15D * 0.15D,
                                "Ordinary cancellation must finish recentering without a replacement route: " + beforeMovement);
                    }
                    helper.succeed();
                }
            }
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void cancelledLedgeRetreatReleasesSafeFooting(GameTestHelper helper) {
        exerciseBlockedLedgeRetreat(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void cancelledLedgeRetreatKeepsUnsafeOverhangCrouched(GameTestHelper helper) {
        exerciseBlockedLedgeRetreat(helper, true);
    }

    private static void exerciseBlockedLedgeRetreat(GameTestHelper helper, boolean trapped) {
        ServerLevel level = helper.getLevel();
        BlockPos support = prepareClimbSafetyFixture(helper).north(2).above(4);
        BlockPos start = support.above();
        placeLedgeFixtureBlock(level, support, Blocks.STONE.defaultBlockState());
        placeLedgeFixtureBlock(level, support.west(), Blocks.STONE.defaultBlockState());
        // Leave standing headroom at the original footing, but not above the boat.
        placeLedgeFixtureBlock(level, start.above(2), Blocks.STONE.defaultBlockState());
        placeLedgeFixtureBlock(level, start.west().above(2), Blocks.STONE.defaultBlockState());
        BlockState stop = trapped ? Blocks.IRON_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.FACING, Direction.EAST)
                : Blocks.STONE.defaultBlockState();
        placeLedgeFixtureBlock(level, trapped ? start.west() : start.west(2), stop);

        var worker = spawnClimbSafetyVillager(level, start);
        var standing = worker.getDimensions(Pose.STANDING);
        float health = worker.getHealth();
        double edge = support.getX() + 1.0D;
        Vec3 center = Vec3.atBottomCenterOf(start);
        BlockPos exit = start.east(2);

        helper.onEachTick(new Runnable() {
            private Vec3 previous = worker.position();
            private ChestBoat blocker;
            private int ticksSinceCancellation;
            private int blockedTicks;
            private boolean installedExit;

            @Override
            public void run() {
                helper.assertTrue(worker.isAlive() && worker.getHealth() == health && !worker.isPassenger()
                                && worker.getY() >= start.getY() - 0.01D
                                && previous.distanceToSqr(worker.position()) < 0.25D,
                        "The ordinary worker fell, boarded, snapped or took damage: feet=" + worker.position()
                                + ", previous=" + previous + ", health=" + worker.getHealth()
                                + ", passenger=" + worker.isPassenger());
                previous = worker.position();
                if (blocker == null) {
                    if (!worker.onGround()) return;
                    if (!worker.isSneakingOn(support) || worker.getX() <= edge) {
                        helper.assertTrue(worker.sneakToEdge(support, Direction.EAST),
                                "Fixture could not renew the real native sneak-bridge");
                        return;
                    }
                    Vec3 face = Vec3.atCenterOf(support).add(0.4999D, 0, 0);
                    var hit = level.clip(new ClipContext(worker.getEyePosition(), face,
                            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, worker));
                    helper.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(support)
                                    && hit.getDirection() == Direction.EAST,
                            "Fixture never exposed the same placement face as Builder");
                    // A filled chest boat is a vanilla collider, but cannot auto-board this worker.
                    // Its west side is against a bulkhead, so retreat cannot push it away.
                    double westStop = support.getX() + (trapped ? -0.8125D : -1.0D);
                    blocker = EntityTypes.OAK_CHEST_BOAT.create(level, EntitySpawnReason.STRUCTURE);
                    helper.assertTrue(blocker != null, "chest boat fixture could not be created");
                    blocker.setPos(westStop + 0.6875D + 0.003D, start.getY(), center.z);
                    helper.assertTrue(level.noBlockCollision(worker, standing.makeBoundingBox(center).deflate(1.0E-6D))
                                    && !level.noBlockCollision(worker, standing.makeBoundingBox(center.add(0, blocker.getBbHeight(), 0))),
                            "Fixture needs standing room at footing height, but no room to step onto the obstacle");
                    Chicken occupant = new Chicken(EntityTypes.CHICKEN, level);
                    occupant.setPos(blocker.getX(), blocker.getY(), blocker.getZ());
                    CLIMB_SAFETY_ACTORS.add(blocker);
                    CLIMB_SAFETY_ACTORS.add(occupant);
                    helper.assertTrue(level.addFreshEntity(blocker) && level.addFreshEntity(occupant)
                                    && occupant.startRiding(blocker, true, true),
                            "Fixture could not place a full vanilla chest boat");
                    return; // Cancel the placement by stopping renewal; never move the worker by hand.
                }

                ticksSinceCancellation++;
                AABB body = standing.makeBoundingBox(worker.position());
                boolean centerBlocked = blocker.getBoundingBox().intersects(standing.makeBoundingBox(center));
                boolean groundedOnLedge = worker.onGround() && worker.isSupportedBy(support);
                boolean footprintInboard = body.minX >= support.getX() && body.maxX <= edge
                        && body.minZ >= support.getZ() && body.maxZ <= support.getZ() + 1.0D;
                if (groundedOnLedge && centerBlocked && worker.horizontalCollision
                        && (trapped ? body.maxX > edge : footprintInboard)) {
                    blockedTicks++;
                }

                if (trapped) {
                    helper.assertTrue(worker.isSneakingOn(support), "Released while the only footing still overhung air");
                    if (blockedTicks >= 12) helper.succeed();
                } else if (!installedExit && groundedOnLedge && centerBlocked && footprintInboard) {
                    helper.assertTrue(level.noCollision(worker, body.deflate(1.0E-6D))
                                    && worker.position().distanceToSqr(center) > 0.15D * 0.15D,
                            "Fixture didn't provide a clear standing pocket short of the blocked center");
                    placeLedgeFixtureBlock(level, support.east(), Blocks.STONE.defaultBlockState());
                    placeLedgeFixtureBlock(level, support.east(2), Blocks.STONE.defaultBlockState());
                    Path route = worker.getNavigation().createPath(Set.of(exit), 0);
                    helper.assertTrue(route != null && route.canReach() && worker.getNavigation().moveTo(route, 0.6D),
                            "Fixture has no real route away from the interrupted bridge");
                    installedExit = true;
                } else if (installedExit && !worker.isShiftKeyDown() && worker.onGround() && worker.blockPosition().equals(exit)) {
                    helper.succeed();
                }
                if (ticksSinceCancellation == 42) {
                    helper.assertTrue(trapped ? blockedTicks >= 12 : installedExit,
                            "Fixture did not establish the intended collision and support: feet=" + worker.position()
                                    + " body=" + body + " blocker=" + blocker.getBoundingBox() + " blockedTicks=" + blockedTicks);
                    helper.fail("Worker ignored its ordinary alternate route after cancellation from safe footing: feet="
                            + worker.position() + " crouched=" + worker.isShiftKeyDown() + " blockedTicks=" + blockedTicks);
                }
            }
        });
    }

    private static void placeLedgeFixtureBlock(ServerLevel level, BlockPos pos, BlockState state) {
        CLIMB_SAFETY_BLOCKS.putIfAbsent(pos, level.getBlockState(pos));
        level.setBlockAndUpdate(pos, state);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 90)
    public static void villagerTransfersToTheOpenScaffoldTopUnderAPane(GameTestHelper helper) {
        crossToOpenScaffoldTop(helper, true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 90)
    public static void villagerClimbsOntoTheNextScaffoldTopWithClearHeadroom(GameTestHelper helper) {
        crossToOpenScaffoldTop(helper, false);
    }

    private static void crossToOpenScaffoldTop(GameTestHelper helper, boolean capped) {
        var level = helper.getLevel();
        BlockPos top = prepareClimbSafetyFixture(helper).east(2).above(4);
        for (int i = 4; i >= 0; i--) {
            placeScaffold(level, top.below(i));
            placeScaffold(level, top.below(i).east());
        }
        if (capped) placeLedgeFixtureBlock(level, top.above(2), Blocks.STAINED_GLASS_PANE.pick(net.minecraft.world.item.DyeColor.GREEN).defaultBlockState());
        checkScaffoldCrossing(helper, top, top.east().above(), top);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 90)
    public static void scaffoldDescentUnderCeilingPrecedesHigherSideExit(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos start = prepareClimbSafetyFixture(helper).east(2).above(4);
        for (int y = 4; y > 0; y--) placeScaffold(level, start.below(y));
        placeScaffold(level, start.north().below());
        placeScaffold(level, start.north());
        CLIMB_SAFETY_BLOCKS.put(start.above(2), level.getBlockState(start.above(2)));
        level.setBlockAndUpdate(start.above(2), Blocks.STONE.defaultBlockState());
        checkScaffoldCrossing(helper, start, start.north().above(), start.below());
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void villagerLeavesRoofThroughShaftBelowIt(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos shaft = prepareClimbSafetyFixture(helper).east(2);
        for (int y = 0; y <= 5; y++) placeScaffold(level, shaft.above(y));
        BlockPos ledge = shaft.south().above(5);
        BlockPos roof = ledge.south().above();
        placeLedgeFixtureBlock(level, ledge.below(), Blocks.STONE.defaultBlockState());
        placeLedgeFixtureBlock(level, roof.below(), Blocks.STONE.defaultBlockState());
        checkScaffoldCrossing(helper, roof, shaft.north(), shaft.above(4));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void stepDownOntoScaffoldArmKeepsFeetOnTop(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos middle = prepareClimbSafetyFixture(helper).east(2).above(4);
        for (int y = -4; y <= 1; y++) placeScaffold(level, middle.above(y));
        for (int dz = 1; dz <= 4; dz++) {
            placeScaffold(level, middle.north(dz));
            placeScaffold(level, middle.south(dz).below());
        }
        checkScaffoldCrossing(helper, middle.north(4).above(), middle.south(4), middle.south());
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 240)
    public static void descendAcrossStackedScaffoldBridge(GameTestHelper helper) {
        crossStackedScaffolds(helper, 8, Gender.MALE, 0.65430474F, 0.26953775F);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 240)
    public static void descendAcrossStackedScaffoldBridgeShortAdult(GameTestHelper helper) {
        crossStackedScaffolds(helper, 8, Gender.FEMALE, 0.931885F, 0.14632934F);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 240)
    public static void descendAcrossStackedScaffoldBridgeTallAdult(GameTestHelper helper) {
        crossStackedScaffolds(helper, 8, Gender.MALE, 0.77277064F, 0.4768709F);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 240)
    public static void descendAcrossStackedScaffoldBridgeNarrowAdult(GameTestHelper helper) {
        crossStackedScaffolds(helper, 8, Gender.MALE, 0.034678996F, 0.2234785F);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 240)
    public static void descendAcrossStackedScaffoldBridgeLowerExit(GameTestHelper helper) {
        crossStackedScaffolds(helper, 7, Gender.MALE, 0.65430474F, 0.26953775F);
    }

    // The middle of the suspended bridge has two frames. Its walking surface is above the upper frame.
    private static void crossStackedScaffolds(GameTestHelper helper, int exitTop, Gender gender,
                                              float widthGene, float sizeGene) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 18, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= exitTop; y++) placeScaffold(level, base.above(y));
        var middle = base.east().above(5);
        placeScaffold(level, base.east());
        placeScaffold(level, middle);
        placeScaffold(level, middle.above());
        for (int y = 5; y <= 14; y++) placeScaffold(level, base.east(2).above(y));

        var start = base.east(2).above(15);
        var ground = base.north();
        var traveler = VillagerFactory.newVillager(level).withAge(0).withGender(gender)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.STRUCTURE);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.getGenetics().setGene(Genetics.WIDTH, widthGene);
        traveler.getGenetics().setGene(Genetics.SIZE, sizeGene);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        traveler.refreshBrain(level);
        traveler.getBrain().removeAllBehaviors();
        requireUndamagedDescent(helper, traveler);

        // Vanilla assigns the bottom plates on scheduled scaffold ticks.
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(level.getBlockState(middle).getValue(ScaffoldingBlock.BOTTOM)
                            && !level.getBlockState(middle.above()).getValue(ScaffoldingBlock.BOTTOM)
                            && level.getBlockState(start.below()).getValue(ScaffoldingBlock.DISTANCE) == 2
                            && traveler.isSupportedBy(start.below()),
                    "The two-frame bridge and tall starting column must be stable");
            var nav = (MCAGroundPathNavigation) traveler.getNavigation();
            Path path = nav.createPathForPersistentIntent(Set.of(ground), 0);
            helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(ground),
                    "No exact descent across the stacked bridge, exit height=" + exitTop
                            + ", body=" + traveler.getDimensions(traveler.getPose()) + ", route=" + describePath(path));
            helper.assertTrue(nav.moveTo(path, 0.5D), "Could not start bridge descent");
            helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.isSupportedBy(ground.below())
                            && traveler.blockPosition().equals(ground) && !traveler.onClimbable(),
                    "Did not walk off the grounded column at " + ground + ", feet=" + traveler.position()
                            + ", next=" + path.getNextNodeIndex() + ", route=" + describePath(path)));
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 120)
    public static void suspendedLipKeepsPartialApproachSafe(GameTestHelper helper) {
        crossSuspendedLip(helper, new BlockPos(4, 10, 7), true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 120)
    public static void suspendedLipReachesSameEndpointDirectly(GameTestHelper helper) {
        crossSuspendedLip(helper, new BlockPos(0, 8, 2), false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 120)
    public static void suspendedLipAllowsReturnToColumnTop(GameTestHelper helper) {
        crossSuspendedLip(helper, new BlockPos(0, 7, 0), false);
    }

    private static void crossSuspendedLip(GameTestHelper helper, BlockPos goalOffset, boolean partial) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 9, 13, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 6; y++) placeScaffold(level, base.above(y));
        placeScaffold(level, base.east().above(6));
        placeScaffold(level, base.east().above(7));
        for (int y = 6; y <= 8; y++) placeScaffold(level, base.south().above(y));
        placeScaffold(level, base.south(2).above(7));
        var lip = base.east().south().above(8);
        placeScaffold(level, lip);
        // The far stand is supported on the disconnected solid wall in the recorded approach.
        int[] heights = {11, 11, 11, 11, 11, 10, 11, 10};
        for (int z = 0; z < heights.length; z++) {
            for (int y = 0; y < heights[z]; y++) {
                var pos = base.offset(4, y, z + 2);
                CLIMB_SAFETY_BLOCKS.put(pos, level.getBlockState(pos));
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
        }

        var start = base.east().above(8);
        var goal = base.offset(goalOffset);
        var landing = partial ? base.south(2).above(8) : goal;
        var traveler = spawnClimbSafetyVillager(level, start);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.getGenetics().setGene(Genetics.WIDTH, 0.77277064F);
        traveler.getGenetics().setGene(Genetics.SIZE, 0.4768709F);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        requireUndamagedDescent(helper, traveler);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(level.getBlockState(lip).getValue(ScaffoldingBlock.BOTTOM)
                            && level.getBlockState(lip).getValue(ScaffoldingBlock.DISTANCE) == 2
                            && traveler.isSupportedBy(start.below())
                            && Math.abs(traveler.getBbHeight() - 1.7791837F) < 0.001F,
                    "Expected the supported tall adult and a suspended bottom plate");
            // First installed-path sample, before the descent. No further motion is supplied.
            traveler.setPos(start.getX() + 0.1212904994197386D, start.getY(), start.getZ() + 0.5D);
            traveler.setDeltaMovement(0.044930324845511294D, -0.0784000015258789D, 0);
            Path path = nav.createPathForPersistentIntent(Set.of(goal), 0);
            helper.assertTrue(path != null && path.canReach() != partial && path.getEndNode() != null
                            && path.getEndNode().asBlockPos().equals(landing),
                    "Expected landing " + landing + " for " + goal + ", got " + describePath(path));
            helper.assertTrue(nav.moveTo(path, 0.55F), "Could not start " + describePath(path));
            helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.isSupportedBy(landing.below())
                            && traveler.blockPosition().equals(landing),
                    "Missed " + landing + " across " + lip + ", feet=" + traveler.position()
                            + ", next=" + path.getNextNodeIndex() + ", route=" + describePath(path)));
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 260)
    public static void climbsOffsetShaftFromGroundedColumnAndReturns(GameTestHelper helper) {
        crossOffsetShaft(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_shelter_lookup", timeoutTicks = 260)
    public static void climbsOffsetShaftWithLowerConnectingRungAndReturns(GameTestHelper helper) {
        crossOffsetShaft(helper, true);
    }

    // One column ends beside a taller frame. Its extra lower connection can be removed independently.
    private static void crossOffsetShaft(GameTestHelper helper, boolean lowerConnection) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 16, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 6; y++) placeScaffold(level, base.above(y));
        for (int y = lowerConnection ? 5 : 6; y <= 12; y++) placeScaffold(level, base.west().above(y));
        var upper = base.west().above(13);
        var ground = base.north();
        var actor = spawnClimbSafetyVillager(level, ground);
        var nav = (MCAGroundPathNavigation) actor.getNavigation();
        helper.onEachTick(new Runnable() {
            private BlockPos goal;
            private Vec3 last = actor.position();

            @Override public void run() {
                helper.assertTrue(actor.isAlive() && actor.getLastDamageSource() == null
                                && actor.position().distanceToSqr(last) < 4,
                        "Injury or unexpected displacement at " + actor.position() + " from " + last);
                last = actor.position();
                if (helper.getTick() < 3) return;
                if (goal == null) {
                    helper.assertTrue(level.getBlockState(base.west().above(6)).getValue(ScaffoldingBlock.BOTTOM) != lowerConnection
                                    && level.getBlockState(base.above(6)).getValue(ScaffoldingBlock.DISTANCE) == 0,
                            "Expected a grounded column beside the settled upper shaft");
                    goal = upper;
                } else {
                    if (!actor.onGround() || !actor.isSupportedBy(goal.below()) || !actor.blockPosition().equals(goal)) return;
                    if (goal.equals(ground)) {
                        helper.succeed();
                        return;
                    }
                    goal = ground;
                }
                var path = nav.createPathForPersistentIntent(Set.of(goal), 0);
                helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(goal),
                        "Offset shaft from " + actor.position() + " to " + goal + " stopped at " + describePath(path));
                helper.assertTrue(nav.moveTo(path, 0.5D), "Could not begin " + describePath(path));
            }
        });
    }

    private static void placeScaffold(ServerLevel level, BlockPos pos) {
        CLIMB_SAFETY_BLOCKS.put(pos, level.getBlockState(pos));
        level.setBlockAndUpdate(pos, Blocks.SCAFFOLDING.defaultBlockState()
                .setValue(ScaffoldingBlock.DISTANCE, ScaffoldingBlock.getDistance(level, pos)));
    }

    private static void checkScaffoldCrossing(GameTestHelper helper, BlockPos start, BlockPos target, BlockPos step) {
        var worker = spawnClimbSafetyVillager(helper.getLevel(), start);
        var navigation = worker.getNavigation();
        float health = worker.getHealth();
        // Allow vanilla's scaffold distance and bottom-plate updates to settle.
        helper.onEachTick(new Runnable() {
            private List<BlockPos> nodes;

            @Override
            public void run() {
                if (helper.getTick() < 3) return;
                if (nodes == null) {
                    Path path = navigation.createPath(Set.of(target), 0);
                    helper.assertTrue(path != null && path.canReach(), "No exact route from " + start + " to " + target);
                    nodes = java.util.stream.IntStream.range(0, path.getNodeCount())
                            .mapToObj(i -> path.getNode(i).asBlockPos()).toList();
                    helper.assertTrue(nodes.contains(step), "Expected the physical step via " + step + ", got " + nodes);
                    helper.assertTrue(navigation.moveTo(path, 0.5D), "Unable to start " + nodes);
                }
                helper.assertTrue(worker.getHealth() == health && worker.hurtTime == 0, "Damage on the scaffold steps");
                if (navigation.isDone() || helper.getTick() >= 85) {
                    helper.assertTrue(navigation.isDone() && worker.onGround() && worker.isSupportedBy(target.below())
                                    && Math.abs(worker.getY() - target.getY()) < 0.001D,
                            "Did not land on " + target + " via " + nodes + ", feet=" + worker.position()
                                    + ", path=" + navigation.getPath() + ", velocity=" + worker.getDeltaMovement());
                    helper.succeed();
                }
            }
        });
    }

    private static BlockPos prepareClimbSafetyFixture(GameTestHelper helper) {
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        ChunkPos min = ChunkPos.containing(base.offset(-4, 0, -4));
        ChunkPos max = ChunkPos.containing(base.offset(4, 0, 4));
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                ChunkPos chunk = new ChunkPos(x, z);
                if (!helper.getLevel().getForceLoadedChunks().contains(chunk.pack())) CLIMB_SAFETY_CHUNKS.add(chunk);
            }
        }
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8);
        CLIMB_SAFETY_BLOCKS.put(base.below(), helper.getLevel().getBlockState(base.below()));
        CLIMB_SAFETY_BLOCKS.put(base.east().above(2), helper.getLevel().getBlockState(base.east().above(2)));
        for (int y = 0; y <= 4; y++) {
            CLIMB_SAFETY_BLOCKS.put(base.above(y), helper.getLevel().getBlockState(base.above(y)));
            CLIMB_SAFETY_BLOCKS.put(base.above(y).south(), helper.getLevel().getBlockState(base.above(y).south()));
            helper.getLevel().setBlock(base.above(y).south(), Blocks.STONE.defaultBlockState(), 3);
            if (y <= 2) helper.getLevel().setBlock(base.above(y), Blocks.LADDER.defaultBlockState()
                    .setValue(LadderBlock.FACING, Direction.NORTH), 3);
        }
        return base;
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void normalAdultCanDropOntoUpperTreadWithoutDetour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos stair = helper.absolutePos(new BlockPos(16, 2, 16));
        BlockPos target = stair.above();
        BlockPos start = target.north().above(3);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, stair, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        // Only this north-facing tread is within three blocks of the isolated perch.
        level.setBlock(start.below(), Blocks.COBBLESTONE.defaultBlockState(), 3);
        level.setBlock(stair, Blocks.COBBLESTONE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH), 3);
        // A solid wall bounds the landing at its far edge, so this body cannot overhang the low tread.
        var withoutStop = new HashMap<BlockPos, BlockState>();
        for (int dy = 0; dy <= 5; dy++) {
            BlockPos wall = stair.south().above(dy);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            withoutStop.put(wall, Blocks.AIR.defaultBlockState());
        }
        var traveler = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        helper.assertTrue(traveler.getBbWidth() > 0.5F && traveler.getBbWidth() < 1.0F
                        && traveler.getMaxFallDistance() == 3 && traveler.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) == 3,
                "Expected ordinary adult dimensions and fall tolerance, width=" + traveler.getBbWidth());

        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        var projected = nav.probePathWithBlockStates(Set.of(target), withoutStop);
        helper.assertTrue(projected == null || !projected.canReach(),
                "The unbacked drop overshoots the high tread " + describePath(projected));
        var path = nav.createPathForPersistentIntent(Set.of(target), 0);
        helper.assertTrue(path != null && path.canReach() && path.getNodeCount() == 2
                        && path.getEndNode().asBlockPos().equals(target) && nav.moveTo(path, 0.6D),
                "Lost the only upper-tread landing, width=" + traveler.getBbWidth() + " " + describePath(path));
        requireUndamagedDescent(helper, traveler);
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(target)
                        && Math.abs(traveler.getY() - target.getY()) < 1.0E-4D,
                "Expected grounded feet on the full-height tread, got " + traveler.position()));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void descentPastLowerTreadAvoidsDamagingShortcut(GameTestHelper helper) {
        descendStairwell(helper, true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void fullLandingAtSafeDropLimitRemainsUsable(GameTestHelper helper) {
        descendStairwell(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void laterWallTopCannotTakeDamagingDiagonal(GameTestHelper helper) {
        traverseLaterDrop(helper, true, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void fullTopKeepsNominalThreeBlockDiagonal(GameTestHelper helper) {
        traverseLaterDrop(helper, false, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void laterWallTopKeepsSupportedDetour(GameTestHelper helper) {
        traverseLaterDrop(helper, true, true);
    }

    private static void traverseLaterDrop(GameTestHelper helper, boolean raisedWall, boolean detour) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(detour ? 4 : 3);
        BlockPos start = detour ? perch.east(3) : perch.east(2).above(2);
        BlockPos landing = perch.north().west().below(3);
        BlockPos goal = detour ? landing : perch.west(2).north(5).below(2);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, detour ? 5 : 6, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);

        if (detour) {
            BlockState stone = Blocks.STONE.defaultBlockState();
            for (int dx = 1; dx <= 3; dx++) level.setBlock(perch.east(dx).below(), stone, 3);
            level.setBlock(perch.below(), Blocks.COBBLESTONE_WALL.defaultBlockState(), 3);
            level.setBlock(landing.below(), Blocks.COARSE_DIRT.defaultBlockState(), 3);
            // The supported descent starts on the far side of the wall, not from the approach.
            level.setBlock(ground.south().above(2), stone, 3);
            level.setBlock(ground.south().west().above(), stone, 3);
            for (int dy = 2; dy <= 6; dy++) level.setBlock(ground.east().south().above(dy), stone, 3);
        } else {
            prepareSmithyWallDrop(level, perch, raisedWall);
        }

        var traveler = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        helper.assertTrue(traveler.getMaxFallDistance() == 3
                        && traveler.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) == 3,
                "Fixture needs an ordinary three-block fall tolerance");

        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        Path approach = nav.createPathForPersistentIntent(Set.of(perch), 0);
        helper.assertTrue(approach != null && approach.canReach() && approach.getNodeCount() >= 3
                        && approach.getEndNode().asBlockPos().equals(perch),
                "Fixture does not have a real multi-node approach to the perch: " + describePath(approach));

        Path route = nav.createPathForPersistentIntent(Set.of(goal), 0);
        boolean exact = route != null && route.canReach() && route.getEndNode().asBlockPos().equals(goal);
        if (raisedWall && !detour && !exact) {
            helper.succeed();
            return;
        }
        helper.assertTrue(exact, "The known " + (detour ? "supported detour" : "safe full-top descent")
                + " is not reachable: " + describePath(route));
        String planned = describePath(route);
        int wallIndex = -1;
        for (int i = 1; i < route.getNodeCount() - 1; i++) {
            if (route.getNodePos(i).equals(perch)) wallIndex = i;
        }
        boolean direct = wallIndex > 0 && route.getNodePos(wallIndex + 1).equals(landing);
        helper.assertTrue(detour ? wallIndex > 0 : (raisedWall || direct),
                "Fixture missed the later perch on its matched route: " + planned);
        helper.assertTrue(nav.moveTo(route, detour ? 0.65D : 0.55D),
                "Fixture could not install the native path: " + planned);

        float health = traveler.getHealth();
        double perchY = perch.getY() + (raisedWall ? 0.5D : 0.0D);
        boolean[] stoodOnPerch = {false};
        boolean[] usedLowerTread = {false};
        Vec3[] last = {traveler.position()};
        String[] departure = {"no grounded sample"};
        helper.onEachTick(() -> {
            if (traveler.onGround() && traveler.getHealth() == health) {
                Path active = nav.getPath();
                departure[0] = traveler.position() + " support=" + traveler.mainSupportingBlockPos
                        + " sameRoute=" + (active == route) + " index="
                        + (active == null ? -1 : active.getNextNodeIndex())
                        + " next=" + (active == null || active.isDone() ? null : active.getNextNodePos());
            }
            if (traveler.onGround()) {
                stoodOnPerch[0] |= traveler.isSupportedBy(perch.below())
                        && Math.abs(traveler.getY() - perchY) < 1.0E-4D;
                usedLowerTread[0] |= traveler.isSupportedBy(ground.south().above(2))
                        || traveler.isSupportedBy(ground.south().west().above());
            }
            helper.assertTrue(traveler.isAlive() && traveler.getHealth() == health
                            && traveler.position().distanceToSqr(last[0]) < 4.0D,
                    "Damaging or relocated native descent: stoodOnPerch=" + stoodOnPerch[0]
                            + ", feet=" + traveler.position() + ", health=" + health + "->" + traveler.getHealth()
                            + ", cause=" + traveler.getLastDamageSource() + ", preceding grounded="
                            + departure[0] + ", transitionToLanding=" + direct + ", planned=" + planned);
            last[0] = traveler.position();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(goal),
                    "No physical arrival: feet=" + traveler.position() + ", stoodOnPerch=" + stoodOnPerch[0]
                            + ", route=" + planned);
            helper.assertTrue((!direct && !detour) || stoodOnPerch[0],
                    "The traveler did not stand on the modeled perch: " + planned);
            helper.assertTrue(!detour || usedLowerTread[0], "The traveler did not use a supported lower tread: " + planned);
            helper.assertTrue(!raisedWall || !direct, "Accepted an exact 3.5-block diagonal from the later wall");
        });
    }

    /** Cutting the corner steps onto the taller wall first, which turns a safe three-block drop into three and a half. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void diagonalDropBesideWallCountsTheStepOntoIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(3);
        BlockPos beside = perch.north();
        BlockPos landing = beside.west().below(3);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 3; dy++) {
            level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(beside.below(dy), Blocks.STONE.defaultBlockState(), 3);
        }
        var traveler = spawnScaffoldingTraveler(level, perch.south(2).below(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected the ordinary three-block fall tolerance");
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A level corner must keep the safe three-block diagonal");
        level.setBlock(beside.below(), Blocks.COBBLESTONE_WALL.defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "The body climbs the wall beside the corner before it falls to " + landing);
        helper.succeed();
    }

    /** An open panel's node sits a block above the floor, but the body slips past the thin panel and keeps falling. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void dropOverOpenTrapdoorCountsTheFloorBelowIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(4);
        BlockPos panel = perch.west().below(4);
        BlockPos landing = panel.above();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 4; dy++) level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected the ordinary three-block fall tolerance");
        level.setBlock(panel, Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A solid landing three blocks down must stay usable");
        level.setBlock(panel, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true)
                .setValue(TrapDoorBlock.FACING, Direction.SOUTH), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "The body misses the open panel and falls four blocks past " + landing);
        helper.succeed();
    }

    /** A body leaving at the drop limit can still rest on a slightly taller neighbor, here a closed hatch. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void straightDropBesideHatchCountsItsTallerFooting(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(3);
        BlockPos landing = perch.north().below(3);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 3; dy++) {
            level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(perch.east().below(dy), Blocks.STONE.defaultBlockState(), 3);
        }
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected the ordinary three-block fall tolerance");
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A level perch must keep the safe three-block drop");
        level.setBlock(perch.east(), Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "Feet still on the hatch start the fall too high for " + landing);
        helper.succeed();
    }

    /** Where a block can sit beside a three-block drop. Offsets are from the feet cell the villager leaves. */
    private enum DropSpot {
        AHEAD(1, 0, 0, 1),
        OUTER_CORNER(1, 1, 0, 1),
        INNER_CORNER(-1, 1, 0, 1),
        CUT_CORNER(0, 1, 1, 1),
        FLOOR(0, 1, 0, 1),
        /** Two blocks down by path cells, but the villager starts on a fence and stands half a block higher. */
        FLOOR_BELOW_FENCE(0, 1, 0, 1);

        private final int x, z, landingX, landingZ;

        private boolean isFloor() {
            return this == FLOOR || this == FLOOR_BELOW_FENCE;
        }

        DropSpot(int x, int z, int landingX, int landingZ) {
            this.x = x;
            this.z = z;
            this.landingX = landingX;
            this.landingZ = landingZ;
        }
    }

    private record DropCase(DropSpot spot, int height, BlockState state) {
    }

    private static final class DropLane {
        private final DropCase drop;
        private final VillagerEntityMCA villager;
        private final BlockPos landing;
        private final boolean offered;
        private boolean hurt;
        private double start;

        private DropLane(DropCase drop, VillagerEntityMCA villager, BlockPos landing, boolean offered) {
            this.drop = drop;
            this.villager = villager;
            this.landing = landing;
            this.offered = offered;
        }
    }

    /** Every vanilla collision shape that can raise the take-off, or lower the landing, of a drop at the fall limit. */
    @GameTest(batch = DROP_SHAPE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 6000)
    public static void noBlockBesideAThreeBlockDropHurtsTheVillager(GameTestHelper helper) {
        int across = 12;
        int pitch = 5;
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(56, 1, 56));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, center, across * pitch / 2 + 2, 7, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        var walkers = new ArrayList<VillagerEntityMCA>();
        for (int i = 0; i < across * across; i++) {
            BlockPos ground = dropLane(center, i, across, pitch);
            var walker = spawnScaffoldingTraveler(level, ground.offset(-2, 0, -2));
            CLIMB_SAFETY_ACTORS.add(walker);
            walkers.add(walker);
        }
        helper.assertTrue(walkers.get(0).getMaxFallDistance() == 3, "Expected the ordinary three-block fall tolerance");
        List<DropCase> cases = dropCases(walkers.get(0));
        var wave = new ArrayList<DropLane>();
        var unsafe = new ArrayList<String>();
        var refusedPlain = new ArrayList<String>();
        int[] next = {0};
        int[] age = {0};
        int[] totals = new int[4];
        helper.onEachTick(() -> {
            for (DropLane lane : wave) {
                var cause = lane.villager.getLastDamageSource();
                lane.hurt |= lane.villager.getHealth() < lane.villager.getMaxHealth()
                        && cause != null && cause.is(DamageTypeTags.IS_FALL);
            }
            if (!wave.isEmpty() && ++age[0] < 50) return;
            for (DropLane lane : wave) {
                boolean arrived = lane.villager.getY() < lane.landing.getY() + 1.0D;
                String text = lane.drop.spot + " " + lane.drop.state + " start=+" + lane.start + " end=" + lane.villager.position().subtract(
                        Vec3.atBottomCenterOf(lane.landing));
                if (lane.offered) totals[arrived ? 0 : 1]++;
                else totals[lane.hurt ? 2 : 3]++;
                if (lane.offered && lane.hurt) unsafe.add(text);
                boolean plain = lane.drop.state.isAir() || lane.drop.state.is(Blocks.STONE);
                if (plain && (!lane.offered || !arrived || lane.hurt)) {
                    refusedPlain.add(text + " offered=" + lane.offered + " hurt=" + lane.hurt);
                }
            }
            wave.clear();
            age[0] = 0;
            if (next[0] == cases.size()) {
                String summary = "cases=" + cases.size() + " offeredAndLanded=" + totals[0] + " offeredNotLanded=" + totals[1]
                        + " refusedHarmful=" + totals[2] + " refusedHarmless=" + totals[3] + " unsafe=" + unsafe.size();
                MCA.LOGGER.info("Drop shapes {}", summary);
                unsafe.forEach(text -> MCA.LOGGER.info("Drop shape hurts: {}", text));
                helper.assertTrue(unsafe.isEmpty() && refusedPlain.isEmpty(),
                        summary + " first=" + unsafe.stream().limit(3).toList() + " plain=" + refusedPlain);
                helper.succeed();
                return;
            }
            for (int i = 0; i < walkers.size() && next[0] < cases.size(); i++) {
                wave.add(startDrop(level, walkers.get(i), dropLane(center, i, across, pitch), cases.get(next[0]++)));
            }
        });
    }

    private static BlockPos dropLane(BlockPos center, int index, int across, int pitch) {
        return center.offset((index % across - across / 2) * pitch + 2, 0, (index / across - across / 2) * pitch + 2);
    }

    /** One state per block type and collision shape. Plain air and stone are the controls that must stay usable. */
    private static List<DropCase> dropCases(VillagerEntityMCA villager) {
        var cases = new ArrayList<DropCase>();
        for (DropSpot spot : DropSpot.values()) {
            cases.add(new DropCase(spot, 0, (spot.isFloor() ? Blocks.STONE : Blocks.AIR).defaultBlockState()));
        }
        cases.add(new DropCase(DropSpot.AHEAD, 0, Blocks.STONE.defaultBlockState()));
        cases.add(new DropCase(DropSpot.OUTER_CORNER, 0, Blocks.STONE.defaultBlockState()));
        var seen = new HashSet<String>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")) continue;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (!state.getFluidState().isEmpty()) continue;
                VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.of(villager));
                if (shape.isEmpty()) continue;
                var boxes = shape.toAabbs();
                boolean step = boxes.stream().anyMatch(box -> box.maxY > 0.0D && box.maxY <= 0.6D);
                boolean tall = boxes.stream().anyMatch(box -> box.maxY > 1.0D && box.maxY <= 1.6D);
                if (step || tall) {
                    if (seen.add(block.getClass() + boxes.toString())) {
                        for (DropSpot spot : DropSpot.values()) {
                            if (!spot.isFloor()) cases.add(new DropCase(spot, step ? 0 : -1, state));
                        }
                    }
                }
                if (!Block.isFaceFull(shape, Direction.UP) && seen.add("floor" + (block instanceof TrapDoorBlock) + boxes)) {
                    cases.add(new DropCase(DropSpot.FLOOR, 0, state));
                    cases.add(new DropCase(DropSpot.FLOOR_BELOW_FENCE, 0, state));
                }
            }
        }
        return cases;
    }

    private static DropLane startDrop(ServerLevel level, VillagerEntityMCA walker, BlockPos ground, DropCase drop) {
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = -2; y <= 6; y++) {
                    level.setBlock(ground.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), flags);
                }
            }
        }
        boolean fence = drop.spot == DropSpot.FLOOR_BELOW_FENCE;
        BlockPos perch = ground.above(fence ? 2 : 3);
        BlockPos landing = ground.offset(drop.spot.landingX, 0, drop.spot.landingZ);
        for (int y = 0; y < perch.getY() - ground.getY(); y++) {
            for (BlockPos column : List.of(ground, ground.east(), ground.offset(drop.spot.x, 0, drop.spot.z))) {
                if (!column.equals(landing)) level.setBlock(column.above(y), Blocks.STONE.defaultBlockState(), flags);
            }
        }
        if (fence) level.setBlock(perch.below(), Blocks.OAK_FENCE.defaultBlockState(), flags);
        BlockPos placed = drop.spot.isFloor() ? landing.below() : perch.offset(drop.spot.x, drop.height, drop.spot.z);
        level.setBlock(placed, drop.state, flags);

        walker.getNavigation().stop();
        walker.setHealth(walker.getMaxHealth());
        walker.setDeltaMovement(Vec3.ZERO);
        walker.fallDistance = 0.0F;
        walker.setPos(Vec3.atBottomCenterOf(ground.offset(-2, 0, -2)));
        BlockPos planned = neighborsAtPlannedNode(level, walker, perch).stream()
                .filter(pos -> pos.getX() == landing.getX() && pos.getZ() == landing.getZ() && pos.getY() < perch.getY())
                .findFirst().orElse(null);
        DropLane lane = new DropLane(drop, walker, planned == null ? landing : planned, planned != null);

        // Walking feet overshoot the middle of the cell. Start from the highest place they can stand on that side.
        VoxelShape shape = level.getBlockState(placed).getCollisionShape(level, placed, CollisionContext.of(walker));
        var heights = new ArrayList<Double>();
        if (fence) heights.add(0.5D);
        if (!drop.spot.isFloor()) {
            shape.toAabbs().forEach(box -> heights.add(drop.height + box.maxY));
        }
        heights.removeIf(height -> height <= 0.0D || height > 0.6D);
        heights.sort(Comparator.reverseOrder());
        heights.add(0.0D);
        Vec3 middle = Vec3.atBottomCenterOf(perch);
        start:
        for (double lean : new double[]{0.38D, 0.18D, 0.0D}) {
            boolean sideways = drop.spot != DropSpot.CUT_CORNER;
            double toward = drop.spot == DropSpot.INNER_CORNER ? -lean : lean;
            if (drop.spot.isFloor() && lean > 0.0D) continue;
            for (double height : heights) {
                Vec3 feet = middle.add(sideways ? toward : 0.0D, height, sideways ? 0.0D : toward);
                AABB body = walker.getDimensions(walker.getPose()).makeBoundingBox(feet);
                if (level.noBlockCollision(walker, body) && !level.noBlockCollision(walker, body.move(0.0D, -0.01D, 0.0D))) {
                    walker.setPos(feet);
                    lane.start = height;
                    break start;
                }
            }
        }
        walker.setOnGround(true);
        walker.getNavigation().moveTo(new Path(List.of(walkable(perch), walkable(lane.landing)), lane.landing, true), 0.6D);
        return lane;
    }

    /** The lower half of a stair on the outside of a turn can lift the walker just before takeoff. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void turningDropCountsLowerStepOfSideStair(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(3);
        BlockPos landing = ground.south();
        BlockPos corner = perch.east().south();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 6, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dx = 0; dx <= 3; dx++) {
            for (int dy = 0; dy < 3 + dx; dy++) {
                level.setBlock(ground.west(dx).above(dy), Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState(), 3);
            }
        }
        for (int dy = 1; dy <= 3; dy++) {
            level.setBlock(perch.east().below(dy), Blocks.COBBLED_DEEPSLATE.defaultBlockState(), 3);
            level.setBlock(corner.below(dy), Blocks.COBBLED_DEEPSLATE.defaultBlockState(), 3);
        }
        var traveler = spawnScaffoldingTraveler(level, perch.west(3).above(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected ordinary three-block tolerance");
        level.setBlock(corner, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP), 3);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A slab underside cannot raise the departing feet");
        var stair = Blocks.COBBLED_DEEPSLATE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        level.setBlock(corner, stair.setValue(BlockStateProperties.HALF, Half.TOP), 3);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "An upside-down stair has no exposed half step");
        level.setBlock(corner, stair, 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "The lower tread raises this three-block drop to a damaging 3.5 blocks");

        level.setBlock(landing, Blocks.STONE.defaultBlockState(), 3);
        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        var path = nav.createPathForPersistentIntent(Set.of(landing.above()), 0);
        helper.assertTrue(path != null && path.canReach() && nav.moveTo(path, 0.6D),
                "The supported descent with a 2.5-block drop must stay usable: " + describePath(path));
        requireUndamagedDescent(helper, traveler);
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(landing.above()),
                "Expected a safe landing beside the stair, got " + traveler.position()));
    }

    /** A closed hatch over the shaft is a door, not a ceiling: the villager opens it on the way up. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void shaftExitKeepsHandOpenableHatch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos rung = base.above();
        BlockPos floor = rung.north().above(2);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(floor.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(base, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        level.setBlock(rung, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        var hatch = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF, Half.TOP);
        level.setBlock(rung.above(), hatch, 3);
        var traveler = spawnScaffoldingTraveler(level, base.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        traveler.getGenetics().setGene(Genetics.SIZE, 0.0F);
        traveler.refreshDimensions();
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, rung).contains(floor),
                "A closed hatch the villager can open must keep the exit to " + floor + ", height=" + traveler.getBbHeight());
        level.setBlock(rung.above(), Blocks.IRON_TRAPDOOR.withPropertiesOf(hatch), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, rung).contains(floor),
                "An iron hatch stays shut and must close the exit");
        helper.succeed();
    }

    /** The climber crosses only once its feet reach the ledge, so the whole rise needs room and not just the last step. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void shaftExitNeedsRoomForTheWholeRise(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos rung = base.above();
        BlockPos ledge = rung.north().above();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(ledge.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(base, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        level.setBlock(rung, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, base.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, rung).contains(ledge), "An open shaft must keep its exit");
        level.setBlock(rung.above(2), Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, rung).contains(ledge),
                "The slab stops the body part of the way up to " + ledge + ", height=" + traveler.getBbHeight());
        helper.succeed();
    }

    /** A builder on a roof stopped one step from its scaffold tower. The top plate only blocks a body above it, not one on the ledge. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void ledgeEntersShaftWhenSearchStartsAboveIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos top = base.above(4);
        BlockPos ledge = top.south();
        BlockPos roof = ledge.south(2).above();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 5, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 4; y++) {
            level.setBlock(base.above(y), Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 0), 3);
        }
        level.setBlock(ledge.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(ledge.south().below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(roof.below(), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, roof);
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, ledge).contains(top.below()),
                "The ledge must open into the shaft at " + top.below() + " while the villager is still at " + traveler.position());
        level.setBlock(top.above(), Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, ledge).contains(top.below()),
                "A block at head height closes the shaft");
        helper.succeed();
    }

    /** Builders upstairs thought every scaffold tower on the ground was walled off, because they stood higher than its base. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void towerCanBeEnteredFromTheGroundWhenSearchStartsUpstairs(GameTestHelper helper) {
        checkTowerEntry(helper, true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void towerCanBeEnteredFromTheGroundWhenSearchStartsBesideIt(GameTestHelper helper) {
        checkTowerEntry(helper, false);
    }

    private static void checkTowerEntry(GameTestHelper helper, boolean upstairs) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos beside = base.south();
        BlockPos floor = beside.south(3).above(4);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 5, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 4; y++) {
            level.setBlock(base.above(y), Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 0), 3);
        }
        level.setBlock(floor.below(), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, upstairs ? floor : beside.south());
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, beside).contains(base),
                "The tower must be open at its base while the villager is at " + traveler.position());
        level.setBlock(base.above(), Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, beside).contains(base), "A block at head height closes the tower");
        helper.succeed();
    }

    /** A hanging scaffold has a thin floor of its own. Whether a body fits on it cannot depend on where the villager is now. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void lowRoomOnAHangingScaffoldIsJudgedTheSameFromUpstairs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 5, 11, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 3; y++) {
            level.setBlock(base.above(y), Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 0), 3);
        }
        BlockPos arm = base.above(3).east();
        level.setBlock(arm, Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 1)
                .setValue(ScaffoldingBlock.BOTTOM, true), 3);
        BlockPos beside = arm.east();
        level.setBlock(beside.below(), Blocks.STONE.defaultBlockState(), 3);
        BlockPos upstairs = beside.south(3).above(4);
        level.setBlock(upstairs.below(), Blocks.STONE.defaultBlockState(), 3);
        var near = spawnScaffoldingTraveler(level, beside);
        var above = spawnScaffoldingTraveler(level, upstairs);
        CLIMB_SAFETY_ACTORS.add(near);
        CLIMB_SAFETY_ACTORS.add(above);
        var found = new ArrayList<String>();
        boolean usable = false;
        for (BlockPos from : List.of(beside, base.above(3), base.above(4), base.above(2))) {
            for (BlockPos to : List.of(arm, arm.above())) {
                for (int ceiling = 1; ceiling <= 4; ceiling++) {
                    level.setBlock(arm.above(ceiling), Blocks.STONE.defaultBlockState(), 3);
                    helper.assertTrue(level.getBlockState(arm).getValue(ScaffoldingBlock.BOTTOM), "the scaffold must stay hanging");
                    boolean fromNear = neighborsAtPlannedNode(level, near, from).contains(to);
                    boolean fromAbove = neighborsAtPlannedNode(level, above, from).contains(to);
                    String text = from.subtract(base) + " to " + to.subtract(base) + " ceiling +" + ceiling
                            + " near=" + fromNear + " upstairs=" + fromAbove;
                    if (fromNear != fromAbove) found.add(text);
                    usable |= fromNear;
                    MCA.LOGGER.info("Hanging scaffold {}", text);
                    level.removeBlock(arm.above(ceiling), false);
                }
            }
        }
        helper.assertTrue(usable, "The hanging scaffold could never be used, so this proves nothing");
        helper.assertTrue(found.isEmpty(), "different answers: " + found);
        helper.succeed();
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void bellStrollCooldownPreservesDirectedWalk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = prepareHole(helper).above(2);
        var villager = spawnClimbSafetyVillager(level, start);
        var brain = villager.getBrain();
        brain.setMemory(MemoryModuleType.MEETING_POINT, GlobalPos.of(level.dimension(), start));
        var stroll = new VillagerStrollTask(StrollAroundPoi.create(MemoryModuleType.MEETING_POINT, 0.4F, 40));
        long now = level.getGameTime() + 1;
        helper.assertTrue(stroll.trigger(level, villager, now), "Expected a stroll near the bell");
        var directed = new WalkTarget(start.east(), 0.5F, 0);
        brain.setMemory(MemoryModuleType.WALK_TARGET, directed);
        helper.assertTrue(stroll.trigger(level, villager, now + 1), "Expected the vanilla cooldown");
        helper.assertTrue(brain.getMemory(MemoryModuleType.WALK_TARGET).orElseThrow() == directed,
                "A stroll on cooldown replaced the current walk target");
        helper.succeed();
    }

    /** Strolling villagers hopped down into holes they could never climb out of. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 650)
    public static void strollingVillagerStaysOutOfAHoleItCannotLeave(GameTestHelper helper) {
        strollBesideHole(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 650)
    public static void strollingVillagerUsesTheStepDown(GameTestHelper helper) {
        strollBesideHole(helper, true);
    }

    private static void strollBesideHole(GameTestHelper helper, boolean step) {
        ServerLevel level = helper.getLevel();
        BlockPos base = prepareHole(helper);
        if (step) level.setBlock(base.east(2), Blocks.STONE.defaultBlockState(), 3);
        var villager = spawnClimbSafetyVillager(level, base.above(2));
        villager.getBrain().addActivity(Activity.CORE, ImmutableList.of(
                Pair.of(0, new MoveToTargetSink()),
                Pair.of(1, new VillagerStrollTask(VillageBoundRandomStroll.create(0.5F)))), Set.of(), Set.of());
        boolean[] walked = {false};
        helper.onEachTick(() -> {
            walked[0] |= !villager.blockPosition().equals(base.above(2));
            boolean down = villager.onGround() && villager.getY() < base.getY() + 1;
            helper.assertTrue(step || !down, "Villager strolled into a hole it cannot leave");
            if (down || !step && helper.getTick() >= 600) {
                helper.assertTrue(walked[0], "The villager never strolled at all");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 300)
    public static void villagerDropsDownWhenTheWalkGoesOnToItsDestination(GameTestHelper helper) {
        walkAcrossHole(helper, true);
    }

    private static void walkAcrossHole(GameTestHelper helper, boolean open) {
        ServerLevel level = helper.getLevel();
        BlockPos base = prepareHole(helper);
        BlockPos destination = base.east(7);
        if (open) {
            level.removeBlock(base.east(6), false);
            level.removeBlock(base.east(6).above(), false);
        }
        var villager = spawnClimbSafetyVillager(level, base.above(2));
        villager.getBrain().addActivity(Activity.CORE, ImmutableList.of(Pair.of(0, new MoveToTargetSink())), Set.of(), Set.of());
        boolean[] walked = {false};
        helper.onEachTick(() -> {
            walked[0] |= !villager.blockPosition().equals(base.above(2));
            if (villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty()) {
                villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(destination, 0.5F, 0));
            }
            boolean down = villager.onGround() && villager.getY() < base.getY() + 1;
            helper.assertTrue(open || !down, "Villager dropped into a hole on the way to somewhere it cannot reach");
            if (open ? villager.blockPosition().equals(destination) : helper.getTick() >= 250) {
                helper.assertTrue(walked[0], "The villager never set off");
                helper.succeed();
            }
        });
    }

    /** A small platform with a walled hole, two blocks deep, all around it. */
    private static BlockPos prepareHole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 7, 7, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (BlockPos cell : BlockPos.betweenClosed(base.offset(-6, 0, -6), base.offset(6, 4, 6))) {
            int away = Math.max(Math.abs(cell.getX() - base.getX()), Math.abs(cell.getZ() - base.getZ()));
            if (away == 6 || away <= 1 && cell.getY() < base.getY() + 2) level.setBlock(cell, Blocks.STONE.defaultBlockState(), 3);
        }
        return base;
    }

    /** A builder walked along the top of open trapdoors on a wall. The panels stand upright, so it fell between them. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void openTrapdoorIsNoFloorToWalkOver(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(5);
        BlockPos over = perch.west();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 5; dy++) level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        var hatch = Blocks.OAK_TRAPDOOR.defaultBlockState();
        level.setBlock(over.below(), hatch.setValue(TrapDoorBlock.HALF, Half.TOP), 3);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(over), "A closed trapdoor is a floor");
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            level.setBlock(over.below(), hatch.setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.FACING, facing), 3);
            var offered = neighborsAtPlannedNode(level, traveler, perch);
            helper.assertTrue(!offered.contains(over) && !offered.contains(over.below()),
                    "Nothing holds the villager up over a panel facing " + facing + ": " + offered);
        }
        level.setBlock(over.below(2), Blocks.STONE.defaultBlockState(), 3);
        var offered = neighborsAtPlannedNode(level, traveler, perch);
        helper.assertTrue(!offered.contains(over) && offered.contains(over.below()),
                "With a floor under the panel the villager steps down beside it: " + offered);
        level.setBlock(over.below(2), Blocks.LAVA.defaultBlockState(), 3);
        var overLava = neighborsAtPlannedNode(level, traveler, perch);
        helper.assertTrue(!overLava.contains(over) && !overLava.contains(over.below()),
                "An open panel over lava must not offer a landing: " + overLava);
        helper.succeed();
    }

    /** The point of a stalagmite adds two blocks to any fall and doubles the damage, so only a level step onto it is harmless. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void villagerDoesNotDropOntoAStalagmite(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(5);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 5; dy++) level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int drop = 1; drop <= 2; drop++) {
            BlockPos landing = perch.west().below(drop);
            level.setBlock(landing.below(2), Blocks.STONE.defaultBlockState(), flags);
            level.setBlock(landing.below(), Blocks.STONE.defaultBlockState(), flags);
            helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing), "A drop of " + drop + " onto stone is safe");
            level.setBlock(landing.below(), Blocks.POINTED_DRIPSTONE.defaultBlockState(), flags);
            helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing), "A drop of " + drop + " onto the point hurts");
            level.setBlock(landing.below(), Blocks.AIR.defaultBlockState(), flags);
            level.setBlock(landing.below(2), Blocks.AIR.defaultBlockState(), flags);
        }
        helper.succeed();
    }

    /** A builder dropped into a cobweb. It sinks one block in about 250 ticks, so it hung there while its crew waited. Walking through one is only slow. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 60)
    public static void villagerDoesNotDropIntoACobweb(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(5);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 5; dy++) level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int drop = 0; drop <= 3; drop++) {
            BlockPos landing = perch.west().below(drop);
            level.setBlock(landing.below(), Blocks.STONE.defaultBlockState(), flags);
            helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing), "A drop of " + drop + " onto stone is safe");
            for (int web = 0; web <= drop + 1; web++) {
                level.setBlock(landing.above(web), Blocks.COBWEB.defaultBlockState(), flags);
                helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing) == (drop == 0),
                        "Drop of " + drop + " with a cobweb " + web + " above the floor");
                level.setBlock(landing.above(web), Blocks.AIR.defaultBlockState(), flags);
            }
            level.setBlock(landing.below(), Blocks.AIR.defaultBlockState(), flags);
        }
        helper.succeed();
    }

    /** A builder stood on the arm of a low wall, its back just inside the post above. No route left that spot, so it blocked its crew. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void villagerLeaningIntoAWallCanStepAway(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos feet = ground.above(4);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 9, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        BlockState post = Blocks.COBBLED_DEEPSLATE_WALL.defaultBlockState();
        level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), flags);
        level.setBlock(feet.north(), Blocks.STONE.defaultBlockState(), flags);
        level.setBlock(feet.south().below(), post.setValue(BlockStateProperties.NORTH_WALL, WallSide.LOW), flags);
        level.setBlock(feet.south(), post, flags);
        var traveler = spawnScaffoldingTraveler(level, ground.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        double half = traveler.getBbWidth() / 2;
        // Vanilla lets a body rest this far inside a block that was placed beside it.
        traveler.setPos(feet.getX() + 0.44D, feet.getY() + 0.5D, feet.getZ() + 1.25D - half + 0.01D);
        traveler.setOnGround(true);
        BlockPos beside = feet.north().above();
        var path = traveler.getNavigation().createPath(beside, 0);
        helper.assertTrue(path != null && path.canReach(), "No route onto the block beside it: " + path);
        traveler.getNavigation().moveTo(path, 0.5D);
        helper.succeedWhen(() -> helper.assertTrue(traveler.blockPosition().equals(beside) && traveler.onGround(),
                "Stayed at " + traveler.position()));
    }

    /** A builder was sent away in the middle of a hop. It landed a block above the start of its route, then took the drop anyway. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 200)
    public static void routePlannedInAHopIsNotFollowedOffAHigherBlock(GameTestHelper helper) {
        followRouteFromLedge(helper, true);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 200)
    public static void routeOffTheLedgeItWasPlannedFromIsKept(GameTestHelper helper) {
        followRouteFromLedge(helper, false);
    }

    private static void followRouteFromLedge(GameTestHelper helper, boolean landsHigher) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos ledge = ground.above(3);
        BlockPos higher = ledge.east().above();
        BlockPos destination = ground.south(3);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 5, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int y = 0; y <= 3; y++) {
            if (y < 3) level.setBlock(ground.above(y), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(ground.east().above(y), Blocks.STONE.defaultBlockState(), 3);
        }
        var villager = spawnClimbSafetyVillager(level, ledge);
        float health = villager.getHealth();
        Path[] planned = {null};
        helper.onEachTick(() -> {
            var navigation = villager.getNavigation();
            if (planned[0] == null) {
                if (!villager.onGround()) return;
                planned[0] = navigation.createPath(destination, 0);
                helper.assertTrue(planned[0] != null && planned[0].canReach()
                        && planned[0].getNodePos(1).equals(ground.south()), "Expected the three-block drop off the ledge: " + planned[0]);
                navigation.moveTo(planned[0], 0.5D);
                if (landsHigher) {
                    // Where the hop ends: over the edge of the higher block. The ledge was ticked off on the way up.
                    villager.setPos(higher.getX() + 0.1D, higher.getY(), higher.getZ() + 0.6D);
                    planned[0].setNextNodeIndex(1);
                }
                return;
            }
            helper.assertTrue(villager.getHealth() == health, "The villager was hurt at " + villager.position());
            if (villager.onGround() && villager.blockPosition().getY() == ground.getY()) helper.succeed();
            else if (!landsHigher && villager.onGround()) {
                helper.assertTrue(navigation.getPath() == planned[0], "A safe route must not be planned again");
            }
        });
    }

    /** A builder slid off a wall and hopped at it for 100 ticks. Its path began on top, and the wall is too tall to jump back onto. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void slidingOffWallDropsPathBackOntoIt(GameTestHelper helper) {
        checkPathAfterSlidingOff(helper, Blocks.COBBLED_DEEPSLATE_WALL.defaultBlockState(), false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void slidingOffFullBlockKeepsPathBackOntoIt(GameTestHelper helper) {
        checkPathAfterSlidingOff(helper, Blocks.COBBLED_DEEPSLATE.defaultBlockState(), true);
    }

    private static void checkPathAfterSlidingOff(GameTestHelper helper, BlockState perch, boolean keeps) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos stand = base.above();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(base, perch, 3);
        var traveler = spawnScaffoldingTraveler(level, base.north());
        CLIMB_SAFETY_ACTORS.add(traveler);
        traveler.move(net.minecraft.world.entity.MoverType.SELF, new net.minecraft.world.phys.Vec3(0, -0.125, 0));
        helper.assertTrue(traveler.onGround(), "The villager must have landed beside the block");
        // The path was planned from the edge of the block, one level step from the middle of its top.
        BlockPos edge = stand.north();
        var path = new net.minecraft.world.level.pathfinder.Path(java.util.List.of(
                new net.minecraft.world.level.pathfinder.Node(edge.getX(), edge.getY(), edge.getZ()),
                new net.minecraft.world.level.pathfinder.Node(stand.getX(), stand.getY(), stand.getZ())), stand, true);
        var navigation = traveler.getNavigation();
        helper.assertTrue(navigation.moveTo(path, 0.5D), "The path must be accepted");
        path.setNextNodeIndex(1);
        navigation.tick();
        var current = navigation.getPath();
        boolean leadsBack = current != null && !current.isDone() && current.getNextNodePos().equals(stand);
        helper.assertTrue(leadsBack == keeps, (keeps ? "One block is an ordinary hop, so the path stays: " : "The wall is too tall to jump: ")
                + current + " from " + traveler.position());
        helper.succeed();
    }

    /** A builder in a chimney shaft pressed its head against wool for good, trying to rise onto a hanging scaffold beside it. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void shaftExitOntoHangingScaffoldNeedsRoomToRise(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos rung = base.above();
        BlockPos hanging = rung.north();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(base, Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 0), 3);
        level.setBlock(rung, Blocks.SCAFFOLDING.defaultBlockState().setValue(ScaffoldingBlock.DISTANCE, 0), 3);
        level.setBlock(hanging, Blocks.SCAFFOLDING.defaultBlockState()
                .setValue(ScaffoldingBlock.DISTANCE, 1).setValue(ScaffoldingBlock.BOTTOM, true), 3);
        var traveler = spawnScaffoldingTraveler(level, base.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, rung).contains(hanging.above()),
                "An open shaft must keep its exit onto the hanging scaffold");
        level.setBlock(rung.above(2), Blocks.WOOL.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, rung).contains(hanging.above()),
                "The wool stops the body before it can rise onto " + hanging);
        helper.succeed();
    }

    /** Footing behind the villager is left before it reaches the edge, so it cannot make the fall longer. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void straightDropIgnoresTallerFootingBehind(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos perch = ground.above(3);
        BlockPos landing = perch.north().below(3);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (int dy = 1; dy <= 3; dy++) {
            level.setBlock(perch.below(dy), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(perch.south().below(dy), Blocks.STONE.defaultBlockState(), 3);
        }
        level.setBlock(perch.south(), Blocks.STONE_SLAB.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, ground.south(4));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A slab roof behind the wall must not close the safe drop to " + landing);
        level.setBlock(perch.south(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(perch.west().below(), Blocks.COBBLESTONE_WALL.defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, perch).contains(landing),
                "A taller footing beside the edge can still lift the body before it falls");
        helper.succeed();
    }

    /** Leaving a shaft over a ledge means rising inside it first, which a low ceiling above the shaft prevents. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void shaftExitOverLedgeNeedsRoomToRise(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos rung = base.above();
        BlockPos ledge = base.north().above(2);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, base, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(base.north(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(base.north().above(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(base, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        level.setBlock(rung, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, base.south(3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        helper.assertTrue(neighborsAtPlannedNode(level, traveler, rung).contains(ledge),
                "An open shaft must keep its exit onto the ledge");
        level.setBlock(rung.above(2), Blocks.WOOL.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState(), 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, rung).contains(ledge),
                "The wool above the shaft stops the body before it can reach " + ledge);
        helper.succeed();
    }

    private static void prepareSmithyWallDrop(ServerLevel level, BlockPos perch, boolean raisedWall) {
        // Stopped Smithy fixture's saved crop, relative to its wall node. The floor
        // materials with identical full shapes share coarse dirt; keep actual steps,
        // wall connections and hazards. Only the top support differs in the control.
        BlockState dirt = Blocks.COARSE_DIRT.defaultBlockState();
        for (int x = -3; x <= 3; x++) {
            for (int z = -5; z <= 2; z++) placeDropCrop(level, perch, dirt, x, -4, z);
        }
        BlockState full = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
        for (int y = -3; y <= 0; y++) placeDropCrop(level, perch, full, 0, y, 1, 0, y, 2);
        placeDropCrop(level, perch, full, 1, 0, 0, 1, -4, 1, 1, 0, 1, 1, 1, 1, 1, 1, 2,
                2, 1, 0, 2, -4, 1, 2, 0, 1, 2, 1, 1, 3, 1, 0, 3, -4, 1, 3, 0, 1, 3, 1, 1);
        BlockState upperStair = Blocks.COBBLED_DEEPSLATE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HALF, Half.TOP)
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        placeDropCrop(level, perch, upperStair, 1, -1, 0, 1, 0, 2, 2, 0, 0);
        placeDropCrop(level, perch, upperStair.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), 3, 0, 0);
        BlockState brickStair = Blocks.DEEPSLATE_BRICK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        placeDropCrop(level, perch, brickStair, 1, -3, -1, 1, -3, 0);
        placeDropCrop(level, perch, brickStair.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.STAIRS_SHAPE, StairsShape.INNER_LEFT), 1, -3, -2);
        placeDropCrop(level, perch, Blocks.DEEPSLATE_BRICK_SLAB.defaultBlockState(), 2, -3, -2, 3, -3, -2);
        placeDropCrop(level, perch, Blocks.MAGMA_BLOCK.defaultBlockState(), 2, -4, -1, 2, -4, 0, 3, -4, -1, 3, -4, 0);
        BlockState goalStair = Blocks.POLISHED_ANDESITE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST)
                .setValue(BlockStateProperties.STAIRS_SHAPE, StairsShape.INNER_LEFT);
        placeDropCrop(level, perch, goalStair, -2, -3, -5);
        placeDropCrop(level, perch, goalStair.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                .setValue(BlockStateProperties.STAIRS_SHAPE, StairsShape.STRAIGHT), -1, -3, -5);
        BlockState wall = Blocks.COBBLED_DEEPSLATE_WALL.defaultBlockState();
        placeDropCrop(level, perch, wall.setValue(BlockStateProperties.EAST_WALL, WallSide.LOW)
                .setValue(BlockStateProperties.SOUTH_WALL, WallSide.TALL), 0, -3, 0);
        placeDropCrop(level, perch, wall.setValue(BlockStateProperties.SOUTH_WALL, WallSide.TALL), 0, -2, 0);
        placeDropCrop(level, perch, raisedWall ? wall.setValue(BlockStateProperties.EAST_WALL, WallSide.LOW)
                .setValue(BlockStateProperties.SOUTH_WALL, WallSide.LOW) : full, 0, -1, 0);
    }

    private static void placeDropCrop(ServerLevel level, BlockPos origin, BlockState state, int... offsets) {
        for (int i = 0; i < offsets.length; i += 3) {
            // Preserve actual saved stair/connection shapes independent of fixture insertion order.
            level.setBlock(origin.offset(offsets[i], offsets[i + 1], offsets[i + 2]), state,
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void fourBlockDropAboveWalkableLedgeDoesNotPoisonLowerNodeIntoAirDrops(GameTestHelper helper) {
        var level = helper.getLevel();
        var ground = helper.absolutePos(new BlockPos(16, 2, 16));
        var landing = ground.above(13);
        var lowerApproach = landing.south();
        var upperPerch = landing.west().above(4);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 20, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        for (var feet : List.of(landing, lowerApproach, upperPerch)) {
            level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        }
        var traveler = spawnScaffoldingTraveler(level, lowerApproach);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected ordinary three-level fall limit");

        // A* can hold the canonical lower node while expanding a different parent.
        // Control expansion order without fabricating a lower node or relying on A* tie breaks.
        var evaluator = new MCAWalkNodeEvaluator();
        try {
            evaluator.prepare(new PathNavigationRegion(level, ground.offset(-5, -2, -5),
                    ground.offset(5, 21, 5)), traveler);
            var lowerStart = evaluator.getStart();
            helper.assertTrue(lowerStart.asBlockPos().equals(lowerApproach), "Invalid lower approach fixture");
            var buffer = new Node[32];
            Node lower = null;
            int count = evaluator.getNeighbors(buffer, lowerStart);
            for (int i = 0; i < count; i++) {
                if (buffer[i].asBlockPos().equals(landing)) {
                    lower = buffer[i];
                    break;
                }
            }
            helper.assertTrue(lower != null && lower.type == PathType.WALKABLE && lower.costMalus >= 0.0F,
                    "The lower ledge must first be offered as a real walkable destination");
            var before = lower.costMalus;
            var high = evaluator.findAcceptedNode(upperPerch.getX(), upperPerch.getY(), upperPerch.getZ(),
                    0, upperPerch.getY(), Direction.WEST, PathType.WALKABLE);
            helper.assertTrue(high != null && high.type == PathType.WALKABLE, "Invalid upper perch fixture");
            helper.assertTrue(!offered(evaluator, high).contains(landing), "Four-level descent must not be offered");
            helper.assertTrue(lower.type == PathType.WALKABLE && !lower.closed && lower.costMalus == before,
                    "Rejected upper descent mutated the already-offered lower ledge: " + lower.type + "/" + lower.costMalus);
            helper.assertTrue(offered(evaluator, lowerStart).contains(landing), "Lost independent safe lower approach");
        } finally {
            evaluator.done();
        }
        var navigation = (MCAGroundPathNavigation) traveler.getNavigation();
        var path = navigation.createPathForPersistentIntent(Set.of(landing), 0);
        helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(landing)
                        && navigation.moveTo(path, 0.6D),
                "Lower approach must still have a real native route " + describePath(path));
        requireUndamagedDescent(helper, traveler);
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(landing),
                "Expected physical arrival at the independently reachable lower ledge"));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void scaffoldDescentTurningUnderStartingSlabDoesNotSkipScaffold(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 1, 16));
        BlockPos underSlab = ground;
        BlockPos slab = underSlab.above(2);
        BlockPos start = slab.above();
        BlockPos shaftBase = underSlab.north();
        BlockPos shaftTop = shaftBase.above();
        BlockPos goal = underSlab.south(2);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 5, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);

        // Top slab 3 blocks above ground, with a 2-high scaffold descent directly north
        // and walls blocking east/west/south at slab height so the route must descend
        // north via the scaffold and then walk south underneath the starting slab.
        BlockState topSlab = Blocks.OAK_SLAB.defaultBlockState()
                .setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP);
        level.setBlock(slab, topSlab, 3);
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (BlockPos side : List.of(start.south(), start.east(), start.west())) {
            level.setBlock(side, stone, 3);
            level.setBlock(side.above(), stone, 3);
        }
        level.setBlock(shaftBase, Blocks.SCAFFOLDING.defaultBlockState(), 3);
        level.setBlock(shaftTop, Blocks.SCAFFOLDING.defaultBlockState(), 3);

        var traveler = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(traveler);
        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        Path route = nav.createPathForPersistentIntent(Set.of(goal), 0);
        String planned = describePath(route);
        helper.assertTrue(route != null && route.canReach() && route.getEndNode().asBlockPos().equals(goal),
                "Fixture route should reach goal under slab: " + planned);
        int scaffoldIdx = -1;
        for (int i = 1; i < route.getNodeCount() - 1; i++) {
            if (route.getNodePos(i).equals(shaftTop) && route.getNodePos(i + 1).equals(underSlab)) {
                scaffoldIdx = i;
                break;
            }
        }
        helper.assertTrue(scaffoldIdx > 0,
                "Fixture must model scaffold descent turning back under the starting slab: " + planned);
        helper.assertTrue(nav.moveTo(route, 0.55D), "Fixture could not install path: " + planned);

        float health = traveler.getHealth();
        helper.onEachTick(() -> helper.assertTrue(traveler.isAlive() && traveler.getHealth() == health,
                "Traveler suffered damage descending scaffold under slab: feet=" + traveler.position()));
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(goal),
                "Traveler stalled above slab instead of descending scaffold: feet=" + traveler.position()
                        + ", nextIndex=" + (nav.getPath() == null ? -1 : nav.getPath().getNextNodeIndex())
                        + ", next=" + (nav.getPath() == null || nav.getPath().isDone() ? null : nav.getPath().getNextNodePos())
                        + ", route=" + planned));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void villagerEscapingFireHazardStepsOntoWalkableNotBlockedDrop(GameTestHelper helper) {
        var level = helper.getLevel();
        var ground = helper.absolutePos(new BlockPos(16, 2, 16));
        var fire = ground.above(4);
        var safe = fire.east();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 11, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        level.setBlock(fire.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(safe.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(fire, Blocks.FIRE.defaultBlockState(), 3);
        var traveler = spawnScaffoldingTraveler(level, fire);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        traveler.setPathfindingMalus(PathType.FIRE, -1.0F);
        traveler.setPathfindingMalus(PathType.FIRE_IN_NEIGHBOR, 0.0F);
        helper.assertTrue(traveler.getMaxFallDistance() == 3, "Expected ordinary three-level fall limit");
        var evaluator = new MCAWalkNodeEvaluator();
        try {
            evaluator.prepare(new PathNavigationRegion(level, ground.offset(-5, -2, -5),
                    ground.offset(5, 12, 5)), traveler);
            var start = evaluator.getStart();
            helper.assertTrue(start.asBlockPos().equals(fire) && start.type == PathType.FIRE && start.costMalus < 0,
                    "Test must genuinely start at the negative-malus fire node, got " + start.type + "/" + start.costMalus);
            var buffer = new Node[32];
            int count = evaluator.getNeighbors(buffer, start);
            boolean offeredSafe = false;
            for (int i = 0; i < count; i++) {
                var next = buffer[i];
                offeredSafe |= next.asBlockPos().equals(safe);
                helper.assertTrue(!next.closed && next.type != PathType.BLOCKED && next.costMalus >= 0
                                && start.y - next.y <= traveler.getMaxFallDistance(),
                        "Negative-malus origin admitted an invalid destination " + next.asBlockPos() + "/" + next.type);
            }
            helper.assertTrue(offeredSafe, "Hazard-origin filtering must still offer the safe exit");
        } finally {
            evaluator.done();
        }
        var navigation = (MCAGroundPathNavigation) traveler.getNavigation();
        var path = navigation.createPathForPersistentIntent(Set.of(safe), 0);
        helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(safe)
                        && navigation.moveTo(path, 0.6D), "Must move off the hazard onto the supported exit " + describePath(path));
        helper.succeedWhen(() -> helper.assertTrue(traveler.isAlive() && traveler.onGround()
                        && traveler.blockPosition().equals(safe), "Expected actual safe departure, not just a path flag"));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void crossesClosedBottomTrapdoorWithoutDetour(GameTestHelper helper) {
        crossClosedTrapdoor(helper, Half.BOTTOM);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void crossesClosedTopTrapdoorWithoutDetour(GameTestHelper helper) {
        crossClosedTrapdoor(helper, Half.TOP);
    }

    private static void crossClosedTrapdoor(GameTestHelper helper, Half half) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = helper.absolutePos(new BlockPos(16, 2, 16));
        BlockPos start = middle.west(5);
        BlockPos goal = middle.east(5);
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, middle, 7, 4, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        BlockPos panel = half == Half.TOP ? middle.below() : middle;
        BlockState closed = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF, half);
        level.setBlock(panel, closed, 3);
        var walker = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(walker);
        var navigation = (MCAGroundPathNavigation) walker.getNavigation();
        Path path = navigation.createPathForPersistentIntent(Set.of(goal), 0);
        helper.assertTrue(path != null && path.canReach(), "Expected a reachable goal across the closed panel");
        for (int i = 0; i < path.getNodeCount(); i++) {
            helper.assertTrue(path.getNode(i).z == middle.getZ(), "Detour around a safe panel: " + describePath(path));
        }
        helper.assertTrue(navigation.moveTo(path, 0.6), "Could not start crossing");
        helper.onEachTick(() -> {
            helper.assertTrue(level.getBlockState(panel) == closed, "A horizontal crossing toggled the hatch");
            helper.assertTrue(walker.blockPosition().getZ() == middle.getZ(), "Walker left the direct lane");
            if (walker.onGround() && walker.blockPosition().equals(goal)) helper.succeed();
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 110)
    public static void groundedVillagerDoesNotWalkAcrossOnlyMagmaRoute(GameTestHelper helper) {
        navigateMagmaLane(helper, false);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 110)
    public static void groundedVillagerTakesDryLaneBesideMagma(GameTestHelper helper) {
        navigateMagmaLane(helper, true);
    }

    private static void navigateMagmaLane(GameTestHelper helper, boolean hasDryBypass) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(16, 2, 16));
        BlockPos goal = start.east(6);
        BlockPos hot = start.east(3);
        BlockPos dryBesideMagma = hot.south();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, start, 7, 5, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);

        int southWall = hasDryBypass ? 2 : 1;
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= southWall; z++) {
                if (x == -1 || x == 7 || z == -1 || z == southWall) {
                    for (int y = 0; y < 3; y++) {
                        level.setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
            }
        }
        level.setBlock(hot.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 3);

        var traveler = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(traveler);
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        var navigation = (MCAGroundPathNavigation) traveler.getNavigation();
        helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(start)
                        && MCAGroundPathNavigation.getLivePathType(traveler, hot) == PathType.FIRE,
                "Fixture requires a grounded villager facing a direct fire hazard");
        if (hasDryBypass) {
            helper.assertTrue(level.getBlockState(dryBesideMagma.below()).is(Blocks.STONE)
                            && MCAGroundPathNavigation.getLivePathType(traveler, dryBesideMagma) == PathType.FIRE_IN_NEIGHBOR,
                    "The only bypass must use safe footing that is adjacent to magma");
        }

        var path = navigation.createPathForPersistentIntent(Set.of(goal), 0);
        if (hasDryBypass) {
            helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(goal),
                    "A dry bypass next to magma must give an exact route: " + describePath(path));
        }
        if (path != null && (path.canReach() || MCAGroundPathNavigation.isUsefulPartialPath(path, goal))) {
            helper.assertTrue(navigation.moveTo(path, 0.6D), "Native route did not start: " + describePath(path));
        }

        float health = traveler.getHealth();
        boolean[] usedDryBypass = {false};
        helper.onEachTick(() -> {
            BlockPos feet = traveler.blockPosition();
            usedDryBypass[0] |= feet.equals(dryBesideMagma);
            helper.assertTrue(traveler.isAlive() && traveler.getHealth() >= health
                            && !level.getBlockState(feet.below()).is(Blocks.MAGMA_BLOCK),
                    "An ordinary dry-ground goal routed the villager onto magma at " + feet
                            + "; native route: " + describePath(path));
            // succeed() discards the traveler. Run the final safety check before that cleanup.
            if (!hasDryBypass && helper.getTick() == 65) {
                helper.assertTrue(
                        (path == null || !path.canReach()) && traveler.onGround() && !traveler.blockPosition().equals(goal),
                        "Only the magma route reaches the dry goal, so native navigation must not report an exact route: "
                                + describePath(path));
                helper.succeed();
            }
        });
        if (hasDryBypass) {
            helper.succeedWhen(() -> helper.assertTrue(usedDryBypass[0] && traveler.onGround()
                            && traveler.blockPosition().equals(goal),
                    "The villager must physically use the adjacent dry lane and reach the goal: " + traveler.position()));
        }
    }

    private static void requireUndamagedDescent(GameTestHelper helper, VillagerEntityMCA traveler) {
        var last = new Vec3[]{traveler.position()};
        helper.onEachTick(() -> {
            helper.assertTrue(traveler.isAlive() && traveler.getLastDamageSource() == null
                            && traveler.position().distanceToSqr(last[0]) < 4,
                    "Damaging or relocated descent " + traveler.position() + " cause=" + traveler.getLastDamageSource());
            last[0] = traveler.position();
        });
    }

    private static void descendStairwell(GameTestHelper helper, boolean splitLanding) {
        ServerLevel level = helper.getLevel();
        BlockPos ground = helper.absolutePos(new BlockPos(16, 2, 16));
        BlockPos start = ground.above(4);
        BlockPos landing = ground.east().south();
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, ground, 4, 8, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        var full = Blocks.COBBLESTONE.defaultBlockState();
        var stair = Blocks.COBBLESTONE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        for (int z = -2; z <= 2; z++) {
            for (int x = -1; x <= 0; x++) level.setBlock(start.offset(x, -1, z), full, 3);
            for (int y = 0; y < 4; y++) level.setBlock(ground.offset(2, y, z), full, 3);
        }
        level.setBlock(start.offset(1, -1, 2), full, 3);
        for (int step = 0; step < 4; step++) {
            BlockPos tread = landing.north(step).above(step);
            for (int y = 1; y <= step; y++) level.setBlock(tread.below(y), full, 3);
            level.setBlock(tread, splitLanding || step > 0 ? stair : full, 3);
        }
        var traveler = spawnScaffoldingTraveler(level, start);
        CLIMB_SAFETY_ACTORS.add(traveler);
        // A narrow adult fits entirely over the lower half of a stair.
        Traits.all().forEach(traveler.getTraits()::removeTrait);
        traveler.getGenetics().setGene(Genetics.WIDTH, 0.034679F);
        traveler.getGenetics().setGene(Genetics.SIZE, 0.2234785F);
        traveler.refreshDimensions();
        traveler.updateAttributes();
        helper.assertTrue(traveler.getBbWidth() < 0.5F && traveler.getMaxFallDistance() == 3
                        && traveler.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) == 3,
                "This drop needs a narrow traveler with ordinary fall tolerance");
        var nav = (MCAGroundPathNavigation) traveler.getNavigation();
        var offered = neighbors(level, traveler, start);
        var future = neighborsAtPlannedNode(level, traveler, start);
        // Flip just the support in a proposed world. The physical descent still uses the live floor.
        var projected = nav.probePathWithBlockStates(Set.of(ground), Map.of(landing, splitLanding ? full : stair));
        helper.assertTrue(projected != null && projected.canReach() && projected.getNodeCount() > 1
                        && projected.getNode(1).asBlockPos().equals(landing.above()) == splitLanding
                        && level.getBlockState(landing).equals(splitLanding ? stair : full),
                "Projected landing was ignored or leaked into the live world " + describePath(projected));
        var path = nav.createPathForPersistentIntent(Set.of(ground), 0);
        helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(ground)
                && nav.moveTo(path, 0.6D), "Must retain an exact natural descent " + describePath(path));
        requireUndamagedDescent(helper, traveler);
        helper.succeedWhen(() -> {
            helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(ground),
                    "Traveler did not walk back to the floor " + traveler.position());
            helper.assertTrue(offered.contains(landing.above()) != splitLanding
                            && future.contains(landing.above()) != splitLanding,
                    "Incorrect live or planned drop onto " + level.getBlockState(landing));
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void groundedPartialFloorEntersLadderAndCompletesExit(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        level.setBlock(base, Blocks.FARMLAND.defaultBlockState(), 3);
        BlockPos target = base.east().above(3);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base);
        villager.setPos(villager.getX(), base.getY() + 0.9375D, villager.getZ());
        villager.setOnGround(true);
        helper.assertTrue(!villager.onClimbable()
                        && level.noBlockCollision(villager, villager.getBoundingBox()),
                "partial-floor entry must begin grounded below the first ladder rung");
        runClimbTransition(helper, villager, List.of(base.above(), base.above(2), target), 0, target);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void ladderCompletesTwoBlockUpperPlatformExit(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        BlockPos target = base.east().above(4);
        helper.getLevel().setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(helper.getLevel(), base.above());
        runClimbTransition(helper, villager, List.of(base.above(), base.above(2), target), 0, target);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void descendingLadderClearsItsColumnBeforeSameHeightPlatformExit(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        for (int y = 3; y <= 4; y++) {
            level.setBlock(base.above(y), Blocks.LADDER.defaultBlockState()
                    .setValue(LadderBlock.FACING, Direction.NORTH), 3);
        }
        BlockPos target = base.east().above(3);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above(3));
        villager.setPos(villager.getX(), villager.getY() + 0.6D, villager.getZ());
        runClimbTransition(helper, villager, List.of(base.above(4), base.above(3), target), 1, target);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void descendingLadderLeavesSupportBeforeLowerPlatformExit(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        level.setBlock(base.above(2), Blocks.STONE.defaultBlockState(), 3);
        for (int y = 3; y <= 4; y++) {
            level.setBlock(base.above(y), Blocks.LADDER.defaultBlockState()
                    .setValue(LadderBlock.FACING, Direction.NORTH), 3);
        }
        BlockPos target = base.east().above();
        BlockState previous = level.getBlockState(target.below());
        CLIMB_SAFETY_BLOCKS.putIfAbsent(target.below(), previous);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.above(3));
        villager.setPos(villager.getX(), villager.getY() + 0.6D, villager.getZ());
        runClimbTransition(helper, villager, List.of(base.above(4), base.above(3), target), 1, target);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void completedUnreachableClimbReleasesSuspendedVillager(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(helper.getLevel(), base.above(2));
        villager.setPos(villager.getX(), villager.getY() + 0.1D, villager.getZ());
        Path partial = new Path(List.of(new Node(base.getX(), base.getY() + 2, base.getZ())), base.above(4), false);
        helper.assertTrue(villager.getNavigation().moveTo(partial, 0.5D),
                "unreachable climb fixture did not start its partial route");
        double initialY = villager.getY();
        helper.succeedWhen(() -> helper.assertTrue(villager.getY() < initialY - 0.5D,
                "completed partial climb kept its suspended endpoint forever: pos=" + villager.position()
                        + "; path=" + villager.getNavigation().getPath()));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void unreachableGlowBerryPlatformDoesNotDrawVillagerUpVine(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        BlockPos target = prepareUnreachableGlowBerryPlatform(level, base);

        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.north());
        villager.setOnGround(true);
        Path route = villager.getNavigation().createPath(Set.of(target), 0);
        List<BlockPos> routeNodes = new ArrayList<>();
        if (route != null) {
            for (int i = 0; i < route.getNodeCount(); i++) {
                routeNodes.add(route.getNodePos(i).subtract(base));
            }
            helper.assertTrue(!route.canReach(), "fixture unexpectedly reached diagonal platform: " + routeNodes);
            villager.getNavigation().moveTo(route, 0.5D);
        }
        float initialHealth = villager.getHealth();
        float initialMaxHealth = villager.getMaxHealth();
        helper.onEachTick(() -> {
            helper.assertTrue(villager.getY() <= base.getY() + 1.0D,
                    "unreachable platform drew villager up the unsupported glow berry climb: pos="
                            + villager.position() + "; path=" + routeNodes);
            helper.assertTrue(villager.isAlive() && villager.getHealth() == villager.getMaxHealth(),
                    "villager took damage attempting the unreachable platform: health=" + villager.getHealth()
                            + "/" + villager.getMaxHealth() + "; initial=" + initialHealth + "/" + initialMaxHealth
                            + "; level=" + villager.getVillagerData().level() + "; source=" + villager.getLastDamageSource()
                            + "; pos=" + villager.position() + "; path=" + routeNodes);
        });
        helper.startSequence().thenIdle(80).thenSucceed();
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 400)
    public static void repeatedUnreachableGlowBerryRequestsRemainGrounded(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        BlockPos target = prepareUnreachableGlowBerryPlatform(level, base);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.north());
        villager.setOnGround(true);
        villager.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), target));
        var producer = ExtendedWalkTowardsTask.createWithoutPoiRelease(
                MemoryModuleType.HOME, 0.5F, 0, 300, ignored -> false, ignored -> {});
        var sink = new WanderOrTeleportToTargetTask();
        Set<WalkTarget> commands = new HashSet<>();
        float initialHealth = villager.getHealth();
        float initialMaxHealth = villager.getMaxHealth();
        helper.onEachTick(() -> {
            long now = level.getGameTime();
            producer.tryStart(level, villager, now);
            villager.getBrain().getMemory(MemoryModuleType.WALK_TARGET).ifPresent(commands::add);
            if (sink.getStatus() == Behavior.Status.RUNNING) {
                sink.tickOrStop(level, villager, now);
            } else {
                sink.tryStart(level, villager, now);
            }
            helper.assertTrue(villager.getY() <= base.getY() + 1.0D,
                    "repeated unreachable home requests drew villager up the vine: " + villager.position());
            helper.assertTrue(villager.isAlive() && villager.getHealth() == villager.getMaxHealth(),
                    "villager took damage during repeated unreachable home requests: health=" + villager.getHealth()
                            + "/" + villager.getMaxHealth() + "; initial=" + initialHealth + "/" + initialMaxHealth
                            + "; level=" + villager.getVillagerData().level() + "; source=" + villager.getLastDamageSource()
                            + "; pos=" + villager.position() + "; tick=" + villager.tickCount);
        });
        helper.startSequence().thenIdle(350)
                .thenExecute(() -> helper.assertTrue(commands.size() >= 2,
                        "fixture did not exercise repeated walk target requests"))
                .thenSucceed();
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void reachableGlowBerryClimbStillReachesItsTarget(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        hangGlowBerryClimb(level, base);
        BlockPos target = base.above(2);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.north());
        villager.setOnGround(true);
        Path route = villager.getNavigation().createPath(Set.of(target), 0);
        helper.assertTrue(route != null && route.canReach(), "reachable vine target lost its route");
        helper.assertTrue(villager.getNavigation().moveTo(route, 0.5D), "vine route did not start");
        helper.succeedWhen(() -> helper.assertTrue(villager.blockPosition().equals(target)
                        && villager.getNavigation().isDone(),
                "villager did not reach its climb target: " + villager.position()));
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 600)
    public static void boundedClimbPathContinuesToUpperFloor(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        ServerLevel level = helper.getLevel();
        for (int y = 0; y <= 60; y++) {
            BlockPos rung = base.above(y);
            CLIMB_SAFETY_BLOCKS.putIfAbsent(rung, level.getBlockState(rung));
            CLIMB_SAFETY_BLOCKS.putIfAbsent(rung.south(), level.getBlockState(rung.south()));
            level.setBlock(rung.south(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(rung, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH), 3);
        }
        BlockPos target = base.north().above(61);
        CLIMB_SAFETY_BLOCKS.putIfAbsent(target.below(), level.getBlockState(target.below()));
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);

        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, base.north());
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(8.0D);
        villager.setOnGround(true);
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                new WalkTarget(new PersistentPathTarget(target), 0.5F, 0));
        Path first = villager.getNavigation().createPath(Set.of(target), 0);
        helper.assertTrue(first != null && !first.canReach(), "fixture did not produce a bounded climb segment");
        helper.assertTrue(first.getEndNode().y >= base.getY() + 20,
                "bounded search discarded the usable climb segment: " + first.getEndNode());
        helper.assertTrue(villager.getNavigation().moveTo(first, 0.5D), "bounded climb did not start");
        helper.succeedWhen(() -> helper.assertTrue(villager.blockPosition().equals(target) && villager.onGround(),
                "villager did not continue the climb to its supported destination: " + villager.position()));
    }

    private static BlockPos prepareUnreachableGlowBerryPlatform(ServerLevel level, BlockPos base) {
        BlockPos target = base.east().north().above(5);
        CLIMB_SAFETY_BLOCKS.put(target.below(), level.getBlockState(target.below()));
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        hangGlowBerryClimb(level, base);
        return target;
    }

    private static void hangGlowBerryClimb(ServerLevel level, BlockPos base) {
        BlockPos roof = base.above(5);
        CLIMB_SAFETY_BLOCKS.put(roof, level.getBlockState(roof));
        level.setBlock(roof, Blocks.STONE.defaultBlockState(), 3);
        for (int y = 4; y > 0; y--) {
            level.setBlock(base.above(y), Blocks.CAVE_VINES_PLANT.defaultBlockState(), 3);
        }
        level.setBlock(base, Blocks.CAVE_VINES.defaultBlockState()
                .setValue(BlockStateProperties.AGE_25, 25)
                .setValue(BlockStateProperties.BERRIES, true), 3);
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void completedReachableClimbKeepsItsSuspendedEndpoint(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        BlockPos target = base.above(2);
        VillagerEntityMCA villager = spawnClimbSafetyVillager(helper.getLevel(), target);
        villager.setPos(villager.getX(), villager.getY() + 0.1D, villager.getZ());
        Path path = new Path(List.of(new Node(target.getX(), target.getY(), target.getZ())), target, true);
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "reachable climb endpoint did not start");
        long startedAt = helper.getLevel().getGameTime();
        helper.onEachTick(() -> {
            helper.assertTrue(villager.getY() >= target.getY() - 0.05D,
                    "completed reachable climb lost its suspended endpoint: pos=" + villager.position());
            if (helper.getLevel().getGameTime() - startedAt >= 60L) helper.succeed();
        });
    }

    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 40)
    public static void heldLadderPoseSuppressesNativeWallCollisionBoost(GameTestHelper helper) {
        BlockPos base = prepareClimbSafetyFixture(helper);
        BlockPos rung = base.above();
        ServerLevel level = helper.getLevel();
        CLIMB_SAFETY_BLOCKS.putIfAbsent(rung.east(), level.getBlockState(rung.east()));
        level.setBlock(rung.east(), Blocks.STONE.defaultBlockState(), 3);

        Villager vanilla = EntityTypes.VILLAGER.create(level, net.minecraft.world.entity.EntitySpawnReason.STRUCTURE);
        helper.assertTrue(vanilla != null, "native collision-boost control could not be created");
        try {
            vanilla.setNoAi(true);
            vanilla.setPos(rung.getX() + 1.0D - vanilla.getBbWidth() / 2.0D - 1.0E-5D,
                    rung.getY(), rung.getZ() + 0.5D);
            vanilla.setOnGround(false);
            helper.assertTrue(level.noBlockCollision(vanilla, vanilla.getBoundingBox()),
                    "native boost control must begin outside the wall");
            vanilla.setDeltaMovement(0.15D, 0.0D, 0.0D);
            Vec3 nativeMovement = vanilla.handleRelativeFrictionAndCalculateMovement(Vec3.ZERO, 0.6F);
            helper.assertTrue(vanilla.horizontalCollision && Math.abs(nativeMovement.y - 0.2D) < 1.0E-6D,
                    "native wall contact did not produce the automatic ladder boost: " + nativeMovement);
        } finally {
            vanilla.discard();
        }

        VillagerEntityMCA villager = spawnClimbSafetyVillager(level, rung);
        villager.setNoAi(true);
        villager.setPos(rung.getX() + 1.0D - villager.getBbWidth() / 2.0D - 1.0E-5D,
                rung.getY(), rung.getZ() + 0.5D);
        ((MCAGroundPathNavigation) villager.getNavigation()).holdClimbablePosition();
        villager.setDeltaMovement(0.15D, 0.0D, 0.0D);
        Vec3 heldMovement = villager.handleRelativeFrictionAndCalculateMovement(Vec3.ZERO, 0.6F);
        helper.assertTrue(villager.horizontalCollision && Math.abs(heldMovement.y) < 1.0E-6D,
                "native collision boost overrode the controller's stationary ladder pose: " + heldMovement);
        helper.succeed();
    }

    private static void runClimbTransition(GameTestHelper helper, VillagerEntityMCA villager,
                                           List<BlockPos> positions, int nextNode, BlockPos target) {
        Path path = new Path(positions.stream().map(pos -> new Node(pos.getX(), pos.getY(), pos.getZ())).toList(),
                target, true);
        path.setNextNodeIndex(nextNode);
        // Exercise traversal and native entity physics independently of graph construction.
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "climb transition path did not start");
        helper.succeedWhen(() -> helper.assertTrue(villager.blockPosition().equals(target) && villager.onGround()
                        && villager.getNavigation().isDone(),
                "climb transition did not reach supported platform: pos=" + villager.position()
                        + "; target=" + target + "; path=" + villager.getNavigation().getPath()));
    }

    private static VillagerEntityMCA spawnClimbSafetyVillager(ServerLevel level, BlockPos start) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(level).withAge(0).withGender(Gender.MALE)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.STRUCTURE);
        CLIMB_SAFETY_ACTORS.add(villager);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setOnGround(false);
        return villager;
    }

    @SubscribeEvent
    public static void registerShelfProxy(RegisterEvent event) {
        if (event.getRegistryKey() != Registries.BLOCK || !Boolean.getBoolean("mca.gametest.enabled")) {
            return;
        }
        event.register(Registries.BLOCK, HALF_DEPTH_SHELF_KEY.identifier(), () -> {
            halfDepthShelf = new Block(BlockBehaviour.Properties.of().strength(1.0F)
                    .noOcclusion().setId(HALF_DEPTH_SHELF_KEY)) {
                @Override
                public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                    // BiblioCraft Legacy Expanded ShelfBlock NORTH_SHAPE (Fabric-1.21.1).
                    return Shapes.box(0.0D, 0.0D, 0.5D, 1.0D, 1.0D, 1.0D);
                }
            };
            return halfDepthShelf;
        });
        event.register(Registries.BLOCK, MCA.locate("gametest_west_facing_shelf"), () -> {
            westFacingShelf = new Block(BlockBehaviour.Properties.of().strength(1.0F).noOcclusion()
                    .setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, MCA.locate("gametest_west_facing_shelf")))) {
                @Override
                public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                    // Vanilla 26.3 ShelfBlock's west-facing collision shape, in sixteenths.
                    return Shapes.or(Block.box(11, 12, 0, 13, 16, 16),
                            Block.box(13, 0, 0, 16, 16, 16), Block.box(11, 0, 0, 13, 4, 16));
                }

                @Override
                protected boolean isPathfindable(BlockState state, net.minecraft.world.level.pathfinder.PathComputationType type) {
                    return false;
                }
            };
            return westFacingShelf;
        });
    }

    static BlockState westFacingShelfState() {
        return westFacingShelf.defaultBlockState();
    }

    /** A full-height, half-depth shelf is not a full cube: the villager must still reach the far side. */
    @GameTest(batch = "mca_half_depth_shelf_crossing", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 200)
    public static void narrowShelvesDoNotTrapNavigationAtTheirFrontFace(GameTestHelper helper) {
        assertShelvesCanBeCrossed(helper, shelfState());
    }

    @GameTest(batch = "mca_full_depth_shelf_control", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 200)
    public static void fullBlocksAllowEquivalentNavigation(GameTestHelper helper) {
        assertShelvesCanBeCrossed(helper, Blocks.STONE.defaultBlockState());
    }

    private static void assertShelvesCanBeCrossed(GameTestHelper helper, BlockState obstacle) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos shelf = start.north(2);
        BlockPos target = shelf.north(3);
        GameTestTerrain.prepareFlatArea(helper, start, 6, 4);
        for (int dx = -1; dx <= 1; dx++) {
            level.setBlock(shelf.offset(dx, 0, 0), obstacle, 3);
        }

        VillagerEntityMCA villager = spawnForShelfNavigation(level, Vec3.atBottomCenterOf(start));
        Path path = villager.getNavigation().createPath(target, 0);
        helper.assertTrue(path != null && path.canReach(), "The obstacle must have a reachable route");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.65D), "The obstacle route must start");
        int[] ticks = {0};
        float[] previousYaw = {villager.getYRot()};
        double[] totalRotation = {0.0D};
        helper.onEachTick(() -> {
            totalRotation[0] += Math.abs(net.minecraft.util.Mth.wrapDegrees(villager.getYRot() - previousYaw[0]));
            previousYaw[0] = villager.getYRot();
            if (villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 1.0D && villager.onGround()) {
                villager.discard();
                helper.succeed();
            } else if (++ticks[0] >= 170) {
                String error = "Navigation stalled at " + obstacle.getBlock() + ": pos=" + villager.position()
                        + ", shelf=" + shelf + ", target=" + target + ", onGround=" + villager.onGround()
                        + ", horizontalCollision=" + villager.horizontalCollision
                        + ", pathIndex=" + path.getNextNodeIndex() + "/" + path.getNodeCount()
                        + ", nextNode=" + (path.isDone() ? "done" : path.getNextNodePos())
                        + ", totalBodyYaw=" + totalRotation[0];
                villager.discard();
                helper.fail(error);
            }
        });
    }

    /** Control: a villager already standing on the narrow shelf top can physically depart. */
    @GameTest(batch = "mca_half_depth_shelf_top", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void villagerLeavesHalfDepthShelfTopWithoutCircling(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos shelf = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos target = shelf.north(3);
        GameTestTerrain.prepareFlatArea(helper, shelf, 5, 4);
        level.setBlock(shelf, shelfState(), 3);
        VillagerEntityMCA villager = spawnForShelfNavigation(level,
                new Vec3(shelf.getX() + 0.5D, shelf.getY() + 1.0D, shelf.getZ() + 0.75D));
        helper.assertTrue(level.noCollision(villager)
                        && !level.noBlockCollision(villager, villager.getBoundingBox().move(0.0D, -0.02D, 0.0D)),
                "Shelf-top start must be physically clear and supported by the half-depth shape");
        Path path = villager.getNavigation().createPath(target, 0);
        helper.assertTrue(path != null && path.canReach(), "The shelf top must have a reachable ground exit");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.65D), "The shelf-top exit must start");
        int[] ticks = {0};
        helper.onEachTick(() -> {
            if (villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 1.0D && villager.onGround()) {
                villager.discard();
                helper.succeed();
            } else if (++ticks[0] >= 130) {
                String error = "Villager did not leave shelf top: pos=" + villager.position()
                        + ", horizontalCollision=" + villager.horizontalCollision
                        + ", pathIndex=" + path.getNextNodeIndex() + "/" + path.getNodeCount();
                villager.discard();
                helper.fail(error);
            }
        });
    }

    private static BlockState shelfState() {
        if (halfDepthShelf == null) {
            throw new IllegalStateException("GameTest shelf proxy was not registered");
        }
        return halfDepthShelf.defaultBlockState();
    }

    private static VillagerEntityMCA spawnForShelfNavigation(ServerLevel level, Vec3 position) {
        VillagerEntityMCA villager = spawn(level, position);
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        return villager;
    }

    @GameTest(batch = "mca_shared_node_standing_height", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 60)
    public static void snowNodeHasSameStandingHeightInSearchAndMovement(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos snow = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, snow, 4, 4);
        level.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 3), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(snow.south(2)));
        try {
            Vec3 standing = PathNodeGeometry.walkingPosition(
                    level, snow, villager, WalkNodeEvaluator.getFloorLevel(level, snow));
            double navigationY = ((MCAGroundPathNavigation) villager.getNavigation())
                    .getGroundY(Vec3.atBottomCenterOf(snow));
            double collisionSurface = snow.getY() + level.getBlockState(snow)
                    .getCollisionShape(level, snow).max(Direction.Axis.Y);
            helper.assertTrue(Math.abs(standing.x - (snow.getX() + 0.5D)) < 1.0E-6D
                            && Math.abs(standing.z - (snow.getZ() + 0.5D)) < 1.0E-6D,
                    "search node standing position lost the node center: " + standing);
            helper.assertTrue(collisionSurface > snow.getY()
                            && Math.abs(standing.y - collisionSurface) < 1.0E-6D,
                    "search node did not account for the three-layer snow surface: " + standing);
            helper.assertTrue(Math.abs(navigationY - standing.y) < 1.0E-6D,
                    "movement and node clearance disagree on snow height: " + navigationY + " vs " + standing);
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    /** An unavailable airborne search is not evidence that a fresh destination is unreachable. */
    @GameTest(batch = "mca_landing_target", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void airborneWalkTargetWaitsForNativeSearch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, start, 4, 4);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(start).add(0, 0.5D, 0));
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        villager.setOnGround(false);
        var target = new WalkTarget(new PersistentPathTarget(start.east(2)), 0.5F, 0);
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, target);
        var sink = new WanderOrTeleportToTargetTask();
        sink.tryStart(level, villager, level.getGameTime());
        helper.assertTrue(villager.getBrain().getMemory(
                        MemoryModuleType.WALK_TARGET).orElse(null) == target
                        && !villager.getBrain().hasMemoryValue(
                        MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                "An unavailable native search during landing must preserve fresh intent without reporting failure");
        helper.onEachTick(() -> {
            if (sink.getStatus() == Behavior.Status.RUNNING) {
                sink.tickOrStop(level, villager, level.getGameTime());
            } else {
                sink.tryStart(level, villager, level.getGameTime());
            }
            if (villager.getX() > start.getX() + 1.5D && villager.onGround()) {
                villager.discard();
                helper.succeed();
            }
        });
    }

    /** The rounded start may advance along the fence, but must not commit to the 3.5-block drop. */
    @GameTest(batch = "mca_fence_departure", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 100)
    public static void roundedFenceStartKeepsSupportedDeparture(GameTestHelper helper) {
        checkFenceDeparture(helper, false);
    }

    @GameTest(batch = "mca_safe_fence_departure", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 100)
    public static void fenceTopAllowsTwoAndHalfBlockDrop(GameTestHelper helper) {
        checkFenceDeparture(helper, true);
    }

    private static void checkFenceDeparture(GameTestHelper helper, boolean safeLanding) {
        ServerLevel level = helper.getLevel();
        BlockPos fence = helper.absolutePos(new BlockPos(8, 2, 8));
        // The neighboring ground is outside the start node's permitted fall; the first exit must follow the fence.
        GameTestTerrain.prepareFlatArea(helper, fence.below(2), 4, 6);
        for (int x = 0; x < 3; x++) {
            level.setBlock(fence.east(x), Blocks.OAK_FENCE.defaultBlockState(), 3);
        }
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(fence).add(0, 1.5D, 0));
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        helper.assertTrue(level.isPositionEntityTicking(villager.blockPosition()) && level.noCollision(villager)
                        && !level.noBlockCollision(villager, villager.getBoundingBox().move(0, -0.01D, 0)),
                "The villager must start ticking in actual contact with the clear fence surface");
        // The fence stands 1.5 blocks high. Keep the surrounding drop at 3.5 and
        // raise only the intended landing to give the safe case a 2.5-block exit.
        BlockPos target = fence.east(3).below(safeLanding ? 1 : 2);
        if (safeLanding) level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(villager.getMaxFallDistance() == 3 && villager.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) == 3,
                "expected the ordinary three-block fall limit");
        float health = villager.getHealth();
        Path path = villager.getNavigation().createPath(target, 0);
        helper.assertTrue(path != null && path.canReach() == safeLanding,
                "incorrect reachability for a " + (villager.getY() - target.getY()) + "-block drop: " + describePath(path));
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "The supported fence route must start");
        if (!safeLanding) {
            helper.assertTrue(path.getEndNode() != null && path.getEndNode().asBlockPos().equals(fence.east(2).above()),
                    "the path must follow the fence but stop before the damaging drop: " + describePath(path));
        }
        // Same-tick callbacks have no ordering guarantee. Check health before discarding the actor.
        long finishTick = helper.getTick() + 70;
        helper.onEachTick(() -> {
            helper.assertTrue(villager.isAlive() && villager.getHealth() == health,
                    "villager took damage following the fence route");
            if (!safeLanding && helper.getTick() == finishTick) {
                helper.assertTrue(villager.onGround() && villager.isSupportedBy(fence.east(2)),
                        "villager did not stop on the last fence: " + villager.position());
                villager.discard();
                helper.succeed();
            }
        });
        if (!safeLanding) return;
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 0.75D
                            && villager.getY() < fence.getY() + 0.5D && villager.onGround(),
                    "The villager must physically leave the fence and reach the ground destination");
            villager.discard();
        });
    }

    @GameTest(batch = "mca_partial_floor_start", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void bedUnderLowCeilingKeepsPhysicalDeparture(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos bed = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, bed, 4, 4);
        for (int x = -3; x <= 3; x++) {
            for (int z = -2; z <= 2; z++) {
                level.setBlock(bed.offset(x, 2, z), Blocks.SPRUCE_SLAB.defaultBlockState()
                        .setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP), 3);
            }
        }
        var bedState = BuiltInRegistries.BLOCK.getOptional(Identifier.withDefaultNamespace("blue_bed"))
                .orElseThrow().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        level.setBlock(bed, bedState, 3);
        level.setBlock(bed.south(), bedState.setValue(BlockStateProperties.BED_PART,
                BedPart.HEAD), 3);
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withGender(Gender.FEMALE).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(bed).add(0, 0.5625D, 0)).spawn(EntitySpawnReason.STRUCTURE);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        villager.setOnGround(true);
        helper.assertTrue(level.isPositionEntityTicking(villager.blockPosition()),
                "The bed departure must run in an entity-ticking fixture chunk");
        helper.assertTrue(level.noCollision(villager), "The supported villager must fit below the real slab ceiling");
        helper.assertTrue(!level.noBlockCollision(villager, villager.getBoundingBox().move(0, -0.01D, 0)),
                "The departure must have actual bed contact");
        Path path = villager.getNavigation().createPath(bed.west(2), 0);
        helper.assertTrue(path != null && path.canReach(),
                "A supported bed pose under a clear ceiling must retain its native departure: "
                        + (path == null ? "none" : path.getNodePos(0) + "/" + path.getNode(0).type));
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "The native bed departure must start");
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.getX() < bed.getX() - 0.5D && villager.getY() < bed.getY() + 0.5625D,
                    "The villager must physically step off the bed under the ceiling");
            villager.discard();
        });
    }

    @GameTest(batch = "mca_snow_step", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void layeredSnowStepUsesItsPhysicalSurface(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, start, 4, 4);
        for (int z = -3; z <= 2; z++) {
            for (int y = 0; y <= 3; y++) {
                level.setBlock(start.offset(-1, y, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(start.offset(1, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        level.setBlock(start, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 5), 3);
        level.setBlock(start.north(), Blocks.SNOW_BLOCK.defaultBlockState(), 3);
        level.setBlock(start.north().above(), Blocks.SNOW.defaultBlockState()
                .setValue(BlockStateProperties.LAYERS, 4), 3);
        level.setBlock(start.north(2), Blocks.SNOW_BLOCK.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(start).add(0, 0.5D, 0));
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        villager.setOnGround(true);
        helper.assertTrue(level.isPositionEntityTicking(start) && level.noCollision(villager),
                "The snow step must start supported and collision-free in a ticking chunk");
        Path path = villager.getNavigation().createPath(start.north(2).above(), 0);
        helper.assertTrue(path != null && path.canReach(), "Native search must admit the layered-snow step");
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "Native snow traversal must start");
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.getZ() < start.getZ() - 0.5D && villager.getY() > start.getY() + 1.0D,
                    "The villager must physically climb the snow surface: pos=" + villager.position()
                            + ", wantedY=" + villager.getMoveControl().getWantedY());
            villager.discard();
        });
    }

    /** A builder resting half on the upper tread stood here for good, because a straight line to the next tread clips the post. */
    @GameTest(batch = CLIMB_SAFETY_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 200)
    public static void villagerBesidePostWalksDownSpiralSlabs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos post = helper.absolutePos(new BlockPos(16, 1, 16));
        var forced = new ArrayList<ChunkPos>();
        GameTestTerrain.prepareFlatArea(helper, post, 6, 10, forced);
        CLIMB_SAFETY_CHUNKS.addAll(forced);
        var stone = Blocks.STONE.defaultBlockState();
        for (int y = 0; y <= 5; y++) {
            level.setBlock(post.above(y), stone, 3);
            for (int along = -2; along <= 2; along++) {
                level.setBlock(post.offset(-2, y, along), stone, 3);
                level.setBlock(post.offset(along, y, 2), stone, 3);
            }
        }
        for (int x = -1; x <= 4; x++) level.setBlock(post.offset(x, 5, -2), stone, 3);
        for (int z = -1; z <= 1; z++) level.setBlock(post.offset(2, 5, z), stone, 3);
        var top = Blocks.SPRUCE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
        var bottom = Blocks.SPRUCE_SLAB.defaultBlockState();
        int[][] tops = {{0, 0, 1}, {-1, 1, 0}, {0, 2, -1}, {1, 3, 0}, {0, 4, 1}, {-1, 5, -1}, {0, 5, -1}, {-1, 5, 0}};
        int[][] bottoms = {{1, 0, 1}, {-1, 1, 1}, {-1, 2, -1}, {1, 3, -1}, {1, 4, 1}, {-1, 5, 1}};
        for (int[] at : tops) level.setBlock(post.offset(at[0], at[1], at[2]), top, 3);
        for (int[] at : bottoms) level.setBlock(post.offset(at[0], at[1], at[2]), bottom, 3);
        var panel = Blocks.SPRUCE_TRAPDOOR.defaultBlockState();
        level.setBlock(post.offset(1, 5, -1), panel.setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.FACING, Direction.WEST), 3);
        var rail = panel.setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.FACING, Direction.NORTH);
        int[][] rails = {{-1, 0}, {-1, 1}, {0, 1}, {-1, 2}, {0, 2}, {1, 2}, {-1, 3}, {0, 3}, {1, 3}};
        for (int[] at : rails) level.setBlock(post.offset(at[0], at[1], -2), rail, 3);
        for (int z = -1; z <= 1; z++) level.setBlock(post.offset(2, 3, z), rail.setValue(TrapDoorBlock.FACING, Direction.EAST), 3);

        var traveler = spawnScaffoldingTraveler(level, post.offset(4, 0, -3));
        CLIMB_SAFETY_ACTORS.add(traveler);
        traveler.getGenetics().setGene(Genetics.SIZE, 0.5F);
        traveler.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        traveler.refreshDimensions();
        traveler.setPos(post.getX() + 1.568D, post.getY() + 4.0D, post.getZ() - 0.0904D);
        traveler.setOnGround(true);
        helper.assertTrue(traveler.getBbHeight() > 1.5F && traveler.getBbHeight() < 1.81F && level.noCollision(traveler),
                "The body must fit where it stands: height=" + traveler.getBbHeight());

        BlockPos feet = traveler.blockPosition();
        BlockPos tread = post.offset(0, 3, -1);
        level.setBlock(tread.above(), stone, 3);
        helper.assertTrue(!neighborsAtPlannedNode(level, traveler, feet).contains(tread), "A blocked tread must stay closed");
        level.setBlock(tread.above(), Blocks.AIR.defaultBlockState(), 3);

        BlockPos floor = post.offset(4, 0, -3);
        var navigation = traveler.getNavigation();
        Path route = navigation.createPath(floor, 0);
        String planned = describePath(route);
        helper.assertTrue(route != null && route.canReach() && navigation.moveTo(route, 0.55D),
                "The stairs must stay usable from beside the post: " + planned);
        float health = traveler.getHealth();
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(floor)
                        && traveler.getHealth() == health,
                "The villager never walked down: feet=" + traveler.position().subtract(Vec3.atLowerCornerOf(post))
                        + ", planned=" + planned));
    }

    /** The body fits under the slab on the ground, but not while it is still level with the ledge it is leaving. */
    @GameTest(batch = "mca_ledge_top_slab", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 100)
    public static void villagerStepsAroundTopSlabBesideOneBlockLedge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, base, 4, 4);
        level.setBlock(base, Blocks.STONE.defaultBlockState(), 3);
        BlockPos sheltered = base.north();
        level.setBlock(sheltered.above(2), Blocks.OAK_SLAB.defaultBlockState()
                .setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP), 3);
        var traveler = spawnScaffoldingTraveler(level, base.above());
        helper.testInfo.addListener(new net.minecraft.gametest.framework.GameTestListener() {
            public void testStructureLoaded(net.minecraft.gametest.framework.GameTestInfo test) {}
            public void testPassed(net.minecraft.gametest.framework.GameTestInfo test, net.minecraft.gametest.framework.GameTestRunner runner) { traveler.discard(); }
            public void testFailed(net.minecraft.gametest.framework.GameTestInfo test, net.minecraft.gametest.framework.GameTestRunner runner) { traveler.discard(); }
            public void testAddedForRerun(net.minecraft.gametest.framework.GameTestInfo test, net.minecraft.gametest.framework.GameTestInfo next, net.minecraft.gametest.framework.GameTestRunner runner) { traveler.discard(); }
        });
        helper.assertTrue(traveler.getBbHeight() > 1.5F && traveler.getBbHeight() < 2.5F,
                "The traveler must fit under the slab from the ground but not from the ledge: " + traveler.getBbHeight());

        var navigation = traveler.getNavigation();
        Path route = navigation.createPath(sheltered, 0);
        helper.assertTrue(route != null && route.canReach() && navigation.moveTo(route, 0.55D),
                "The sheltered floor must stay reachable around the ledge: " + describePath(route));
        String planned = describePath(route);
        helper.succeedWhen(() -> helper.assertTrue(traveler.onGround() && traveler.blockPosition().equals(sheltered),
                "The villager never got under the slab: feet=" + traveler.position().subtract(Vec3.atLowerCornerOf(base))
                        + ", planned=" + planned));
    }

    @GameTest(batch = "mca_partial_floor_lintel", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void plannedSnowDepartureRejectsLowLintelAndKeepsDetour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos snow = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, snow, 4, 4);
        level.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 3), 3);
        level.setBlock(snow.north().above(2), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withAge(0).withGender(Gender.MALE)
                .withPosition(Vec3.atBottomCenterOf(snow.south(2))).spawn(EntitySpawnReason.STRUCTURE);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setOnGround(true);
        helper.assertTrue(villager.getBbHeight() > 1.75F && villager.getBbHeight() < 2.0F,
                "The supported snow pose must exceed lintel clearance while fitting on the lower floor");
        helper.assertTrue(!neighborsAtPlannedNode(level, villager, snow).contains(snow.north()),
                "A future route edge must not lower the body before it has physically left the snow support");
        helper.assertTrue(neighborsAtPlannedNode(level, villager, snow).contains(snow.east()),
                "A clear departure from the same partial surface must remain available");
        BlockPos target = snow.north(2);
        Path path = villager.getNavigation().createPath(target, 0);
        helper.assertTrue(path != null && path.canReach() && villager.getNavigation().moveTo(path, 0.5D),
                "Native navigation must retain a route around the obstructed lintel approach");
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 0.75D && villager.onGround(),
                    "The villager must physically complete the native detour: pos=" + villager.position()
                            + ", age=" + villager.tickCount + ", noAi=" + villager.isNoAi()
                            + ", grounded=" + villager.onGround() + ", collision=" + villager.horizontalCollision
                            + ", path=" + villager.getNavigation().getPath()
                            + ", wanted=" + villager.getMoveControl().getWantedX() + ","
                            + villager.getMoveControl().getWantedY() + "," + villager.getMoveControl().getWantedZ());
            villager.discard();
        });
    }

    /** Replays the admitted detour's waypoints; search is outside this route-following regression. */
    @GameTest(batch = "mca_partial_floor_lintel_following", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void lowerDetourWaypointRetainsItsRequiredSurface(GameTestHelper helper) {
        assertLowerDetourReachesOpening(helper, Blocks.AIR.defaultBlockState());
    }

    @GameTest(batch = "mca_partial_floor_raised_opening", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void slightlyRaisedOpeningStillNeedsTheLowerDetourSurface(GameTestHelper helper) {
        assertLowerDetourReachesOpening(helper,
                Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 2));
    }

    private static void assertLowerDetourReachesOpening(GameTestHelper helper,
                                                       net.minecraft.world.level.block.state.BlockState openingFloor) {
        ServerLevel level = helper.getLevel();
        BlockPos snow = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, snow, 4, 4);
        level.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 3), 3);
        level.setBlock(snow.north(), openingFloor, 3);
        level.setBlock(snow.north().above(2), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withAge(0).withGender(Gender.MALE)
                .withPosition(Vec3.atBottomCenterOf(snow.south(2))).spawn(EntitySpawnReason.STRUCTURE);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setOnGround(true);
        helper.assertTrue(level.isPositionEntityTicking(villager.blockPosition()) && level.noCollision(villager)
                        && villager.getBbHeight() > 1.75F && villager.getBbHeight() < 2.0F,
                "The native detour must start with a ticking, clear adult body");
        BlockPos target = snow.north(2);
        Path path = new Path(List.of(walkable(snow.south(2)), walkable(snow.south()), walkable(snow.east()),
                walkable(snow.north()), walkable(target)), target, true);
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "The observed native detour must start");
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 0.75D && villager.onGround(),
                    "Native following skipped the lower surface needed to clear the lintel: pos=" + villager.position()
                            + ", node=" + path.getNextNodeIndex() + ", collision=" + villager.horizontalCollision);
            villager.discard();
        });
    }

    @GameTest(batch = "mca_partial_floor_upward_following", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 40)
    public static void followingStepAboveActualSupportDoesNotRequireADescent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos snow = helper.absolutePos(new BlockPos(8, 2, 8));
        GameTestTerrain.prepareFlatArea(helper, snow, 4, 4);
        level.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 3), 3);
        level.setBlock(snow.north(), Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 4), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(snow).add(0.67D, 0.25D, 0.277D));
        helper.assertTrue(level.noCollision(villager)
                        && !level.noBlockCollision(villager, villager.getBoundingBox().move(0, -0.01D, 0)),
                "The positive must retain actual snow contact before a genuinely higher step");
        Path path = new Path(List.of(walkable(snow.east()), walkable(snow.north())), snow.north(), true);
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "The clear higher-step route must start");
        villager.getNavigation().tick();
        helper.assertTrue(path.getNextNodeIndex() == 1,
                "An upward step from the actual support must retain native waypoint tolerance");
        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_stair_start", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void lowerStairSurfaceKeepsSupportedNativeStart(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos stair = helper.absolutePos(new BlockPos(8, 4, 8));
        GameTestTerrain.prepareFlatArea(helper, stair.below(2), 4, 4);
        for (int step = 0; step < 3; step++) {
            level.setBlock(stair.west(step).below(step), Blocks.SPRUCE_STAIRS.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), 3);
        }
        VillagerEntityMCA villager = spawn(level,
                new Vec3(stair.getX(), stair.getY() + 0.5D, stair.getZ() + 0.5D));
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setNoAi(false);
        villager.setYRot(90.0F);
        helper.assertTrue(level.noCollision(villager), "The worker must stand on the real lower stair surface");
        var vanilla = new net.minecraft.world.level.pathfinder.WalkNodeEvaluator();
        try {
            vanilla.prepare(new PathNavigationRegion(level, stair.offset(-6, -4, -6), stair.offset(6, 6, 6)), villager);
            helper.assertTrue(vanilla.getStart().asBlockPos().equals(stair.above()),
                    "The fixture must offer vanilla's supported start above the stair");
        } finally {
            vanilla.done();
        }
        Path path = villager.getNavigation().createPath(stair.west(3).below(2), 0);
        helper.assertTrue(path != null && path.canReach(), "The stair flight must have a real native exit route");
        helper.assertTrue(path.getNodePos(0).equals(stair.above()) && path.getNode(0).type != PathType.BLOCKED,
                "MCA replaced a supported native start with a node inside the stair: "
                        + path.getNodePos(0) + '/' + path.getNode(0).type);
        helper.assertTrue(villager.getNavigation().moveTo(path, 0.5D), "Native stair departure must start");
        helper.succeedWhen(() -> {
            helper.assertTrue(villager.getX() < stair.getX() - 1.0D && villager.getY() < stair.getY(),
                    "The native worker must descend from the stair flight: " + villager.position());
            villager.discard();
        });
    }

    @GameTest(batch = "mca_trapdoor_diagonal", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void openTrapdoorsRejectBlockedDiagonalButKeepClearDiagonal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos northwest = origin.north().west();
        prepareGround(level, origin);
        VillagerEntityMCA villager = spawn(level, new Vec3(origin.getX() + 0.3D, origin.getY(), origin.getZ() + 0.3D));
        try {
            helper.assertTrue(neighbors(level, villager, origin).contains(northwest),
                    "An unobstructed diagonal must be offered");

            level.setBlock(origin.north(), Blocks.SPRUCE_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, true)
                    .setValue(TrapDoorBlock.FACING, Direction.SOUTH), 3);
            helper.assertTrue(neighbors(level, villager, origin).contains(northwest),
                    "A far-edge trapdoor panel should not block a clear diagonal");

            surroundWithOpenTrapdoors(level, origin);
            helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox()),
                    "Villager must start outside the upright trapdoor panels");
            helper.assertTrue(sweepCollides(level, villager, Vec3.atBottomCenterOf(northwest)),
                    "Fixture must physically block the diagonal sweep");
            helper.assertTrue(!neighbors(level, villager, origin).contains(northwest),
                    "MCA offered a diagonal that the villager cannot physically traverse through trapdoors");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_trapdoor_cardinal", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void openTrapdoorsRejectBlockedCardinalButKeepClearCardinal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos west = origin.west();
        prepareGround(level, origin);
        VillagerEntityMCA villager = spawn(level, new Vec3(origin.getX() + 0.3D, origin.getY(), origin.getZ() + 0.3D));
        try {
            helper.assertTrue(neighbors(level, villager, origin).contains(west),
                    "An unobstructed cardinal step must be offered");
            level.setBlock(west, Blocks.SPRUCE_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, true)
                    .setValue(TrapDoorBlock.FACING, Direction.EAST), 3);
            helper.assertTrue(neighbors(level, villager, origin).contains(west),
                    "A far-edge upright trapdoor should not block a clear cardinal step");

            surroundWithOpenTrapdoors(level, origin);
            helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox()),
                    "Villager must start outside the upright trapdoor panels");
            helper.assertTrue(sweepCollides(level, villager, Vec3.atBottomCenterOf(west)),
                    "Fixture must physically block the cardinal sweep");
            // A hand-operated panel at the next path node can be folded down before crossing.
            helper.assertTrue(neighbors(level, villager, origin).contains(west),
                    "MCA rejected a cardinal doorway whose upright trapdoor can be folded");
            level.setBlock(west.below(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            helper.assertTrue(level.getBlockState(west).getValue(TrapDoorBlock.POWERED),
                    "The wooden trapdoor must be powered by a real neighboring redstone source");
            helper.assertTrue(neighbors(level, villager, origin).contains(west),
                    "A powered wooden trapdoor can still be manually folded for passage");
            helper.assertTrue(PathingBlockInteraction.setOpen(villager, level, level.getBlockState(west), west, false)
                            && !level.getBlockState(west).getValue(TrapDoorBlock.OPEN),
                    "The villager must be able to fold a redstone-powered wooden trapdoor");
            level.setBlock(west, Blocks.IRON_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, true)
                    .setValue(TrapDoorBlock.FACING, Direction.WEST), 3);
            helper.assertTrue(!neighbors(level, villager, origin).contains(west),
                    "An iron upright trapdoor cannot be folded by hand and must block passage");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_panel_jump", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void jumpAroundUprightPanelsToReachRaisedFloor(GameTestHelper helper) {
        walkUpBesidePanels(helper, Direction.WEST, true);
    }

    @GameTest(batch = "mca_panel_jump", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void jumpAlongsideUprightPanelsToReachRaisedFloor(GameTestHelper helper) {
        walkUpBesidePanels(helper, Direction.SOUTH, true);
    }

    @GameTest(batch = "mca_panel_jump", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void jumpOverSingleUprightPanelToReachRaisedFloor(GameTestHelper helper) {
        walkUpBesidePanels(helper, Direction.WEST, false);
    }

    private static void walkUpBesidePanels(GameTestHelper helper, Direction facing, boolean upperPanel) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos goal = start.east().above();
        prepareGround(level, start);
        level.setBlock(goal.below(), Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
        BlockState panel = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true)
                .setValue(TrapDoorBlock.FACING, facing);
        level.setBlock(start, panel, 3);
        if (upperPanel) level.setBlock(start.above(), panel.setValue(TrapDoorBlock.HALF, Half.TOP), 3);

        VillagerEntityMCA villager = spawnScaffoldingTraveler(level, start);
        float health = villager.getHealth();
        boolean direct = !upperPanel || facing != Direction.WEST;
        boolean offered = neighborsAtPlannedNode(level, villager, start).contains(goal);
        Path path = villager.getNavigation().createPath(goal, 0);
        helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox())
                        && path != null && path.canReach() && villager.getNavigation().moveTo(path, 0.55D),
                "Expected a legal route onto the raised floor: " + describePath(path));
        boolean[] wentAround = {false};
        helper.onEachTick(() -> {
            Vec3 pos = villager.position();
            if (Math.abs(pos.z - (start.getZ() + 0.5D)) > 0.5D) wentAround[0] = true;
            boolean arrived = villager.onGround() && villager.blockPosition().equals(goal);
            if (!arrived && helper.getTick() < 80) return;
            villager.discard();
            helper.assertTrue(offered == direct && wentAround[0] != direct && arrived && villager.getHealth() == health,
                    "Panel jump offered=" + offered + ", detour=" + wentAround[0] + ", arrived=" + arrived
                            + ", pos=" + pos + ", " + describePath(path));
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_exact_trapdoor_target", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 40)
    public static void exactWalkTargetInsideOpenTrapdoorKeepsRequestedHeight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grass = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareGround(level, grass);
        level.setBlock(grass, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        BlockPos target = grass.south();
        level.setBlock(target, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.FACING, Direction.SOUTH)
                .setValue(TrapDoorBlock.HALF, Half.TOP)
                .setValue(TrapDoorBlock.OPEN, true), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(grass.above()));
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        try {
            helper.assertTrue(level.noBlockCollision(villager,
                            villager.getBoundingBox().move(Vec3.atBottomCenterOf(target).subtract(villager.position()))),
                    "the requested destination must fit beside the upright panel");
            villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                    new WalkTarget(new PersistentPathTarget(target), 0.5F, 0));
            Path path = villager.getNavigation().createPath(target, 0);
            helper.assertTrue(path != null && path.canReach(), "open trapdoor destination must have a route");
            helper.assertTrue(path.getTarget().equals(target),
                    "navigation raised a clear exact destination above its upright trapdoor: requested="
                            + target + ", path target=" + path.getTarget());
            helper.succeed();
        } finally {
            villager.discard();
        }
    }

    @GameTest(batch = "mca_solid_block_exact_target", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 40)
    public static void exactWalkTargetInsideFullBlockStillUsesItsTop(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos target = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareGround(level, target);
        level.setBlock(target, Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(target.south(2)));
        try {
            villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                    new WalkTarget(new PersistentPathTarget(target), 0.5F, 0));
            Path path = villager.getNavigation().createPath(target, 0);
            helper.assertTrue(path != null && path.canReach() && path.getTarget().equals(target.above()),
                    "solid block destination must still resolve to its supporting surface");
            helper.succeed();
        } finally {
            villager.discard();
        }
    }

    @GameTest(batch = "mca_fence_diagonal", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void fenceTopCornerRejectsUnsupportedDiagonal(GameTestHelper helper) {
        assertFenceTopCorner(helper, false);
    }

    @GameTest(batch = "mca_grounded_fence_diagonal", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void groundedFenceTopCornerRejectsUnsupportedDiagonal(GameTestHelper helper) {
        assertFenceTopCorner(helper, true);
    }

    private static void assertFenceTopCorner(GameTestHelper helper, boolean groundedStart) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 4, 8));
        BlockPos corner = origin.south();
        BlockPos diagonal = corner.east();
        prepareGround(level, origin.below());
        int exactShape = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(origin.below(), Blocks.ACACIA_FENCE.defaultBlockState()
                .setValue(FenceBlock.SOUTH, true), exactShape);
        level.setBlock(corner.below(), Blocks.ACACIA_FENCE.defaultBlockState()
                .setValue(FenceBlock.NORTH, true).setValue(FenceBlock.EAST, true), exactShape);
        level.setBlock(diagonal.below(), Blocks.ACACIA_FENCE.defaultBlockState()
                .setValue(FenceBlock.WEST, true), exactShape);

        // Tiny collision rounding keeps getStart in this cell, rather than the one above the fence top.
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(origin)
                .add(0.0D, groundedStart ? 0.5D - 1.0E-8D : 0.5D, 0.0D));
        try {
            helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox()),
                    "Fence-top start must be clear");
            helper.assertTrue(!level.noBlockCollision(villager, villager.getBoundingBox().move(0, -0.05D, 0)),
                    "Fence-top start must have support");
            boolean unsupported = false;
            for (int index = 1; index < 20; index++) {
                double fraction = index / 20.0D;
                unsupported |= level.noBlockCollision(villager,
                        villager.getBoundingBox().move(fraction, -0.05D, fraction));
            }
            helper.assertTrue(unsupported, "Diagonal fixture must cross an unsupported inside fence corner");
            List<BlockPos> offered = groundedStart ? neighbors(level, villager, origin)
                    : neighborsAtPlannedNode(level, villager, origin);
            helper.assertTrue(offered.contains(corner), "Supported cardinal fence route must remain available");
            helper.assertTrue(!offered.contains(diagonal),
                    "MCA offered an unsupported diagonal that drops the villager into the fence pen");

            for (BlockPos position : List.of(origin, origin.east(), corner, diagonal)) {
                level.setBlock(position.below(), Blocks.STONE.defaultBlockState(), exactShape);
            }
            villager.setPos(Vec3.atBottomCenterOf(origin));
            for (int index = 1; index < 20; index++) {
                double fraction = index / 20.0D;
                helper.assertTrue(!level.noBlockCollision(villager,
                                villager.getBoundingBox().move(fraction, -0.05D, fraction)),
                        "Broad platform must support the entire diagonal sweep");
            }
            helper.assertTrue(neighborsAtPlannedNode(level, villager, origin).contains(diagonal),
                    "Supported same-height diagonal must remain available");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void cappedSlabSeamRejectsFalseAscent(GameTestHelper helper) {
        walkSlabSeam(helper, true, slabCap(Blocks.IRON_TRAPDOOR, Direction.NORTH), SeamRoute.BLOCKED, 0.589F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void cappedSlabSeamRejectsFalseDescent(GameTestHelper helper) {
        walkSlabSeam(helper, false, slabCap(Blocks.IRON_TRAPDOOR, Direction.NORTH), SeamRoute.BLOCKED, 0.618F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void uncappedSlabSeamAllowsGroundedAscent(GameTestHelper helper) {
        walkSlabSeam(helper, true, Blocks.AIR.defaultBlockState(), SeamRoute.DIRECT, 0.589F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void uncappedSlabSeamAllowsGroundedDescent(GameTestHelper helper) {
        walkSlabSeam(helper, false, Blocks.AIR.defaultBlockState(), SeamRoute.DIRECT, 0.618F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void shorterAdultWalksUnderSlabSeamCap(GameTestHelper helper) {
        walkSlabSeam(helper, true, slabCap(Blocks.SPRUCE_TRAPDOOR, Direction.NORTH), SeamRoute.DIRECT, 0.38F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void cappedSlabSeamKeepsWalkableDetour(GameTestHelper helper) {
        walkSlabSeam(helper, true, slabCap(Blocks.IRON_TRAPDOOR, Direction.NORTH), SeamRoute.DETOUR, 0.589F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabSeamRejectsHatchThatSwingsIntoCrossing(GameTestHelper helper) {
        walkSlabSeam(helper, false, slabCap(Blocks.SPRUCE_TRAPDOOR, Direction.EAST), SeamRoute.BLOCKED, 0.618F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void openPanelAcrossSlabSeamBlocksAscent(GameTestHelper helper) {
        walkSlabSeam(helper, true, openSlabCap(Direction.EAST), SeamRoute.BLOCKED, 0.589F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void openPanelAcrossSlabSeamBlocksDescent(GameTestHelper helper) {
        walkSlabSeam(helper, false, openSlabCap(Direction.EAST), SeamRoute.BLOCKED, 0.618F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void openPanelBesideSlabSeamAllowsAscent(GameTestHelper helper) {
        walkSlabSeam(helper, true, openSlabCap(Direction.NORTH), SeamRoute.DIRECT, 0.589F);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void openPanelBesideSlabSeamAllowsDescent(GameTestHelper helper) {
        walkSlabSeam(helper, false, openSlabCap(Direction.NORTH), SeamRoute.DIRECT, 0.618F);
    }

    private enum SeamRoute { DIRECT, BLOCKED, DETOUR }

    private static BlockState openSlabCap(Direction facing) {
        return slabCap(Blocks.SPRUCE_TRAPDOOR, facing).setValue(TrapDoorBlock.OPEN, true);
    }

    private static BlockState slabCap(Block block, Direction facing) {
        return block.defaultBlockState().setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.FACING, facing);
    }

    private static BlockPos buildSlabSeam(GameTestHelper helper, boolean detour) {
        ServerLevel level = helper.getLevel();
        BlockPos low = helper.absolutePos(new BlockPos(8, 2, 8));
        // Both path nodes have the same Y, but their floors differ by half a block.
        for (int x = -3; x <= 3; x++) {
            for (int z = detour ? -3 : -1; z <= 1; z++) {
                boolean aisle = Math.abs(x) < 3 && (z == 0 || detour && (z == -2 || z == -1 && Math.abs(x) == 2));
                for (int y = -2; y <= 3; y++) {
                    BlockState state = Blocks.STONE.defaultBlockState();
                    if (aisle && y == -1) {
                        state = Blocks.SPRUCE_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE,
                                x < 0 ? SlabType.TOP : SlabType.BOTTOM);
                    } else if (aisle && y >= 0) {
                        state = Blocks.AIR.defaultBlockState();
                    }
                    level.setBlock(low.offset(x, y, z), state, 3);
                }
            }
        }
        return low;
    }

    private static void walkSlabSeam(GameTestHelper helper, boolean ascending, BlockState cap, SeamRoute route, float size) {
        boolean detour = route == SeamRoute.DETOUR;
        ServerLevel level = helper.getLevel();
        BlockPos low = buildSlabSeam(helper, detour);
        boolean capped = !cap.isAir();
        if (capped) level.setBlock(low.above(), cap, 3);
        BlockPos departure = ascending ? low : low.west();
        Vec3 start = Vec3.atBottomCenterOf(departure).add(0, ascending ? -0.5D : 0, 0);
        BlockPos goal = ascending ? low.west(2) : low.east();
        Vec3 finish = Vec3.atBottomCenterOf(goal).add(0, ascending ? 0 : -0.5D, 0);
        VillagerEntityMCA villager = VillagerFactory.newVillager(level).withAge(0).withGender(Gender.MALE)
                .withPosition(start).spawn(EntitySpawnReason.STRUCTURE);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.getGenetics().setGene(Genetics.SIZE, size);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        villager.setOnGround(true);
        var body = villager.getBoundingBox();
        boolean tooTall = size > 0.5F;
        helper.assertTrue((body.getYsize() > 1.8125D) == tooTall && Math.abs(body.minY - start.y) < 1.0E-6D
                        && level.noBlockCollision(villager, body) && !level.noBlockCollision(villager, body.move(0, -0.01D, 0)),
                "Expected a supported unobstructed start at the requested height: " + body);

        boolean offered = neighborsAtPlannedNode(level, villager, departure).contains(ascending ? low.west() : low);
        Path path = ((MCAGroundPathNavigation) villager.getNavigation()).createPathForPersistentIntent(Set.of(goal), 0);
        boolean exact = path != null && path.canReach() && path.getEndNode() != null && path.getEndNode().asBlockPos().equals(goal);
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new PersistentPathTarget(goal), 0.55F, 0));
        boolean[] usedDetour = {false};
        helper.onEachTick(() -> {
            Vec3 pos = villager.position();
            if (pos.z < low.getZ() - 1) usedDetour[0] = true;
            if (capped) helper.assertTrue(level.getBlockState(low.above()) == cap, "The overhead panel changed");
            boolean arrived = villager.onGround() && Math.abs(pos.y - finish.y) < 0.05D
                    && Math.abs(pos.x - finish.x) < 0.4D && Math.abs(pos.z - finish.z) < 0.4D;
            // The alternate aisle is ten edges instead of two. Keep the 60-tick direct crossing check.
            if (!arrived && helper.getTick() < (detour ? 90 : 60)) return;
            villager.discard();
            boolean reachable = route != SeamRoute.BLOCKED;
            helper.assertTrue(offered == (route == SeamRoute.DIRECT) && exact == reachable
                            && arrived == reachable && usedDetour[0] == detour,
                    "Slab seam height=" + body.getYsize() + ", offered=" + offered + ", arrived=" + arrived
                            + ", detour=" + usedDetour[0] + ", pos=" + pos + ", " + describePath(path));
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabHatchOpensForAscentAndClosesBeyondLip(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.ASCENT);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabHatchOpensForDescentAndClosesBeyondLanding(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.DESCENT);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabHatchWaitsForPeerBeforeClosing(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.PEER);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabHatchYieldsToRedstoneAfterOpening(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.REDSTONE);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void preopenedSlabHatchStaysOpenAfterDescent(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.OPEN);
    }

    @GameTest(batch = "mca_slab_seam", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void slabHatchClosesBehindThroughRoute(GameTestHelper helper) {
        walkThroughSlabHatch(helper, HatchWalk.THROUGH);
    }

    private enum HatchWalk { ASCENT, DESCENT, PEER, REDSTONE, OPEN, THROUGH }

    private static void walkThroughSlabHatch(GameTestHelper helper, HatchWalk walk) {
        ServerLevel level = helper.getLevel();
        BlockPos low = buildSlabSeam(helper, false);
        BlockPos cap = low.above();
        BlockState closed = slabCap(Blocks.SPRUCE_TRAPDOOR, Direction.NORTH);
        boolean firstOpen = walk == HatchWalk.OPEN;
        BlockState initial = closed.setValue(TrapDoorBlock.OPEN, firstOpen);
        level.setBlock(cap, initial, 3);
        // The lower slab is still under the hatch. Continue north to the next supported step.
        BlockPos landing = low.north().below();
        BlockState top = Blocks.SPRUCE_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP);
        level.setBlock(landing.below(), top, 3);
        level.setBlock(landing, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(landing.above(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(landing.above(2), top, 3);
        boolean ascending = walk == HatchWalk.ASCENT;
        Vec3 start = ascending ? Vec3.atBottomCenterOf(low).add(0, -0.5D, 0) : Vec3.atBottomCenterOf(low.west());
        BlockPos targetStep = ascending ? low.west(2) : landing;
        BlockPos goal = walk == HatchWalk.THROUGH ? landing.north() : targetStep;
        if (walk == HatchWalk.THROUGH) {
            level.setBlock(goal.below(), top, 3);
            for (int dy = 0; dy <= 2; dy++) level.setBlock(goal.above(dy), Blocks.AIR.defaultBlockState(), 3);
        }
        BlockPos endWall = walk == HatchWalk.THROUGH ? goal.north() : landing.north();
        for (int dy = 0; dy <= 2; dy++) level.setBlock(endWall.above(dy), Blocks.STONE.defaultBlockState(), 3);
        Vec3 finish = Vec3.atBottomCenterOf(targetStep);
        VillagerEntityMCA walker = VillagerFactory.newVillager(level).withAge(0).withGender(Gender.MALE)
                .withPosition(start).spawn(EntitySpawnReason.STRUCTURE);
        walker.getTraits().removeTrait(Traits.DWARFISM);
        walker.getTraits().removeTrait(Traits.TOUGH);
        walker.getTraits().removeTrait(Traits.WEAK);
        walker.getGenetics().setGene(Genetics.SIZE, 0.61746144F);
        walker.getGenetics().setGene(Genetics.WIDTH, 0.36019504F);
        walker.refreshDimensions();
        walker.setOnGround(true);
        AABB body = walker.getBoundingBox();
        helper.assertTrue(Math.abs(body.getYsize() - 1.905715D) < 0.006D && Math.abs(body.getXsize() - 0.558059D) < 0.006D
                        && level.noBlockCollision(walker, body) && !level.noBlockCollision(walker, body.move(0, -0.01D, 0)),
                "Expected a supported tall adult at the slab lip: " + body);
        Path path = ((MCAGroundPathNavigation) walker.getNavigation()).createPathForPersistentIntent(Set.of(goal), 0);
        helper.assertTrue(level.getBlockState(cap) == initial && walker.position().equals(start),
                "A path search must not open the hatch or move the walker");
        walker.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new PersistentPathTarget(goal), 0.55F, 0));
        helper.onEachTick(new Runnable() {
            boolean opened;
            long landed = -1;
            VillagerEntityMCA peer;

            @Override
            public void run() {
                Vec3 pos = walker.position();
                BlockState state = level.getBlockState(cap);
                if (firstOpen) helper.assertTrue(state == initial, "Should not claim an already-open hatch");
                if (!opened && state.getValue(TrapDoorBlock.OPEN)) {
                    opened = true;
                    if (walk == HatchWalk.REDSTONE) {
                        level.setBlock(cap.above(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
                        state = level.getBlockState(cap);
                    }
                }
                if (opened && walk == HatchWalk.REDSTONE) {
                    helper.assertTrue(state.getValue(TrapDoorBlock.POWERED) && state.getValue(TrapDoorBlock.OPEN),
                            "The redstone source must take over the open hatch");
                }
                if (opened && walk == HatchWalk.PEER && peer == null && landed < 0 && pos.z < low.getZ() + 0.1D) {
                    peer = VillagerFactory.newVillager(level).withAge(0).withGender(Gender.MALE)
                            .withPosition(Vec3.atBottomCenterOf(low).add(-0.65D, 0, 0)).spawn(EntitySpawnReason.STRUCTURE);
                    peer.setNoAi(true);
                }
                if (peer != null) {
                    helper.assertTrue(peer.getBoundingBox().intersects(new AABB(cap)), "The waiting peer left the hatch");
                }
                if (opened && (walker.getBoundingBox().intersects(new AABB(cap)) || peer != null)) {
                    helper.assertTrue(state.getValue(TrapDoorBlock.OPEN), "The hatch closed on a crossing villager");
                }
                long tick = helper.getTick();
                if (landed < 0 && walker.onGround() && Math.abs(pos.y - finish.y) < 0.05D
                        && Math.abs(pos.x - finish.x) < 0.4D && Math.abs(pos.z - finish.z) < 0.4D) {
                    helper.assertTrue(walk != HatchWalk.PEER || peer != null, "Peer did not occupy the hatch");
                    landed = tick;
                }
                if (peer != null && landed >= 0 && tick == landed + 5) {
                    peer.discard();
                    peer = null;
                }
                boolean complete = landed >= 0 && switch (walk) {
                    case REDSTONE -> tick >= landed + 45;
                    case OPEN -> tick >= landed + 5 && state == initial;
                    default -> state == closed;
                };
                if (!complete && tick < 95) return;
                walker.discard();
                if (peer != null) peer.discard();
                helper.assertTrue(opened && complete && landed <= 60 && path != null && path.canReach()
                                && path.getEndNode() != null && path.getEndNode().asBlockPos().equals(goal),
                        "Hatch " + walk + " opened=" + opened + ", landed=" + landed + ", state=" + state
                                + ", pos=" + pos + ", " + describePath(path));
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_roofed_rise", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void fullOverhangRejectsImpossibleOneBlockRise(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos uphill = origin.east().above();
        prepareGround(level, origin);
        level.setBlock(origin.east(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawn(level, Vec3.atBottomCenterOf(origin));
        try {
            helper.assertTrue(villager.getBbHeight() > 1.0D && neighbors(level, villager, origin).contains(uphill),
                    "Fixture must allow the unobstructed one-block rise");
            level.setBlock(origin.above(2), Blocks.DIRT.defaultBlockState(), 3);
            helper.assertTrue(!neighbors(level, villager, origin).contains(uphill),
                    "MCA offered an uphill jump that collides with the full-block overhang");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_roofed_detour", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void overhungRiseDoesNotSkipClearDetourWaypoint(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareGround(level, origin);
        level.setBlock(origin.east(), Blocks.STONE.defaultBlockState(), 3);
        VillagerEntityMCA villager = spawn(level,
                new Vec3(origin.getX() + 0.65D, origin.getY(), origin.getZ() + 0.90D));
        try {
            helper.assertTrue(villager.blockPosition().equals(origin)
                            && level.noCollision(villager, villager.getBoundingBox()),
                    "Side-approach villager must start in the clear departure cell");
            Path unobstructed = detour(origin);
            helper.assertTrue(villager.getNavigation().moveTo(unobstructed, 1.0D),
                    "Unobstructed detour control must start");
            villager.getNavigation().tick();
            helper.assertTrue(unobstructed.getNextNodeIndex() == 1, "Start node did not advance");
            villager.getNavigation().tick();
            helper.assertTrue(unobstructed.getNextNodeIndex() == 2,
                    "Open control must permit a direct path shortcut");

            villager.getNavigation().stop();
            level.setBlock(origin.above(2), Blocks.DIRT.defaultBlockState(), 3);
            Path roofed = detour(origin);
            helper.assertTrue(villager.getNavigation().moveTo(roofed, 1.0D), "Roofed detour must start");
            villager.getNavigation().tick();
            helper.assertTrue(roofed.getNextNodeIndex() == 1, "Roofed route did not advance past departure");
            villager.getNavigation().tick();
            helper.assertTrue(roofed.getNextNodeIndex() == 1,
                    "MCA skipped the only clear waypoint and targeted an impossible overhung ascent");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_farmland_rise", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void farmlandApproachPreservesUnreachedRaisedWaypoint(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos raised = origin.east().above();
        BlockPos lowerSuccessor = origin.east(2);
        prepareGround(level, origin);
        level.setBlock(origin.below(), Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(raised.below(), Blocks.ACACIA_WOOD.defaultBlockState(), 3);
        level.setBlock(lowerSuccessor.below(), Blocks.ACACIA_PLANKS.defaultBlockState(), 3);

        VillagerEntityMCA villager = spawn(level,
                new Vec3(origin.getX() + 0.70D, origin.getY() - 0.0625D, origin.getZ() + 0.50D));
        try {
            helper.assertTrue(Math.abs(villager.getBoundingBox().minY - (origin.getY() - 0.0625D)) < 1.0E-6D,
                    "Villager must stand one sixteenth below the integer node height");
            Path path = new Path(List.of(
                    walkable(origin.west(2)), walkable(origin.west()), walkable(origin),
                    walkable(raised), walkable(lowerSuccessor)
            ), lowerSuccessor, true);
            helper.assertTrue(villager.getNavigation().moveTo(path, 1.0D), "Farmland path must start");
            path.setNextNodeIndex(3);
            villager.getNavigation().tick();
            helper.assertTrue(path.getNextNodeIndex() == 3,
                    "MCA skipped the unreached raised waypoint before its lower successor");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_raised_vine_start", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void partialHeightGroundDoesNotStartAtHeadLevelVine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos vinePos = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareGround(level, vinePos);
        level.setBlock(vinePos.below(), Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(vinePos.east(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(vinePos, Blocks.VINE.defaultBlockState().setValue(BlockStateProperties.EAST, true), 3);

        VillagerEntityMCA villager = spawn(level, new Vec3(
                vinePos.getX() + 0.5D, vinePos.getY() - 0.0625D, vinePos.getZ() + 0.5D));
        MCAWalkNodeEvaluator evaluator = new MCAWalkNodeEvaluator();
        try {
            helper.assertTrue(!villager.onClimbable(),
                    "Grounded villager must not already be climbing the head-level vine");
            helper.assertTrue(level.noCollision(villager, villager.getBoundingBox()),
                    "Grounded villager must have a collision-free starting position");
            evaluator.prepare(new PathNavigationRegion(level, vinePos.offset(-4, -3, -4),
                    vinePos.offset(4, 5, 4)), villager);
            Node start = evaluator.getStart();
            helper.assertTrue(start.asBlockPos().equals(villager.blockPosition()),
                    "MCA started inside an unreached head-level vine instead of the villager's feet: "
                            + start.asBlockPos() + " vs " + villager.blockPosition());
        } finally {
            evaluator.done();
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_scaffolding_bridge", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 300)
    public static void villagerClimbsScaffoldingCrossesBridgeAndDescendsSafely(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos columnBase = helper.absolutePos(new BlockPos(16, 1, 16));
        GameTestTerrain.prepareFlatArea(helper, columnBase, 7, 12);

        List<BlockPos> scaffoldingPositions = new ArrayList<>();
        BlockState columnState = Blocks.SCAFFOLDING.defaultBlockState()
                .setValue(ScaffoldingBlock.DISTANCE, 0)
                .setValue(ScaffoldingBlock.BOTTOM, false);
        for (int y = 0; y <= 5; y++) {
            BlockPos pos = columnBase.above(y);
            level.setBlock(pos, columnState, 3);
            scaffoldingPositions.add(pos);
        }
        for (int distance = 1; distance <= 4; distance++) {
            BlockPos pos = columnBase.offset(distance, 5, 0);
            level.setBlock(pos, Blocks.SCAFFOLDING.defaultBlockState()
                    .setValue(ScaffoldingBlock.DISTANCE, distance)
                    .setValue(ScaffoldingBlock.BOTTOM, true), 3);
            scaffoldingPositions.add(pos);
        }

        BlockPos tipStand = columnBase.offset(4, 6, 0);
        BlockPos groundReturn = columnBase.west(2);
        VillagerEntityMCA villager = spawnScaffoldingTraveler(level, groundReturn);
        float initialHealth = villager.getHealth();
        boolean[] descending = {false};
        boolean[] started = {false};

        helper.runAfterDelay(2, () -> {
            for (BlockPos pos : scaffoldingPositions) {
                helper.assertTrue(level.getBlockState(pos).is(Blocks.SCAFFOLDING),
                        "scaffolding fixture did not remain settled at " + pos);
            }
            Path ascend = villager.getNavigation().createPath(Set.of(tipStand), 0);
            helper.assertTrue(ascend != null && ascend.canReach(),
                    "navigation failed to find path up 6-block scaffolding column and across 4-block arm to " + tipStand);
            helper.assertTrue(villager.getNavigation().moveTo(ascend, 0.5D),
                    "ascent/bridge path did not start");
            started[0] = true;
        });

        helper.onEachTick(() -> {
            if (!started[0]) {
                return;
            }
            helper.assertTrue(villager.getHealth() >= initialHealth,
                    "villager took damage traversing scaffolding bridge: health=" + villager.getHealth()
                            + " initial=" + initialHealth + " pos=" + villager.position());
            if (villager.getX() > columnBase.getX() + 0.9D) {
                helper.assertTrue(villager.getY() >= columnBase.getY() + 5.0D - 0.1D,
                        "villager fell off floating scaffolding bridge arm at " + villager.position());
            }
            if (!descending[0]) {
                if (villager.blockPosition().equals(tipStand) && villager.onGround()) {
                    descending[0] = true;
                    Path descend = villager.getNavigation().createPath(Set.of(groundReturn), 0);
                    helper.assertTrue(descend != null && descend.canReach(),
                            "navigation failed to find return path from bridge tip " + tipStand + " to " + groundReturn
                                    + "; pos=" + villager.position() + "; path=" + describePath(descend)
                                    + "; startNeighbors=" + neighbors(level, villager, tipStand));
                    helper.assertTrue(villager.getNavigation().moveTo(descend, 0.5D),
                            "descent path from bridge tip did not start");
                }
            } else if (villager.blockPosition().equals(groundReturn) && villager.onGround()) {
                villager.discard();
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_stale_schedule_panic", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void queuedIdleUpdateCannotCancelPanicFromFreshDamage(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(16, 1, 16));
        GameTestTerrain.prepareFlatArea(helper, start, 14);
        var villager = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.COMMAND);
        var brain = villager.getBrain();
        var queued = VillagerTasksMCA.getIdlePackage(0.5F).stream()
                .filter(task -> task.getFirst() == 99).findFirst().orElseThrow().getSecond();
        helper.assertTrue(villager.hurtServer(level, level.damageSources().hotFloor(), 1.0F), "Expected actual hot-floor damage");

        // One sensor interval later, a cached IDLE task may run after the higher-priority panic trigger.
        helper.runAtTickTime(25, () -> {
            helper.assertTrue(brain.hasMemoryValue(MemoryModuleType.HURT_BY) && brain.isActive(Activity.PANIC),
                    "Expected the live Brain to react to the injury");
            queued.tryStart(level, villager, level.getGameTime());
            helper.assertTrue(brain.isActive(Activity.PANIC), "A stale schedule task cancelled panic during the injury");
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(helper.getTick() > 25 && !brain.hasMemoryValue(MemoryModuleType.HURT_BY)
                    && !brain.isActive(Activity.PANIC), "Villager must still calm down after danger clears");
            villager.discard();
        });
    }

    @GameTest(batch = "mca_suspended_scaffold_frame", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void villagerLeavesSuspendedScaffoldFrameForGroundStand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(16, 1, 16));
        GameTestTerrain.prepareFlatArea(helper, base, 5, 10);

        BlockState column = Blocks.SCAFFOLDING.defaultBlockState()
                .setValue(ScaffoldingBlock.DISTANCE, 0).setValue(ScaffoldingBlock.BOTTOM, false);
        for (BlockPos cell : BlockPos.betweenClosed(base.offset(-2, 0, -1), base.offset(-1, 3, 0))) {
            level.setBlockAndUpdate(cell, column);
        }
        BlockPos arm = base.above(2);
        for (int offset = 0; offset <= 2; offset++) {
            level.setBlockAndUpdate(arm.east(offset), column.setValue(ScaffoldingBlock.DISTANCE, offset + 1)
                    .setValue(ScaffoldingBlock.BOTTOM, true));
        }
        for (BlockPos cell : BlockPos.betweenClosed(base.offset(-2, 0, 1), base.offset(2, 1, 1))) {
            level.setBlockAndUpdate(cell, Blocks.DIRT.defaultBlockState());
        }

        BlockPos destination = base.east();
        VillagerEntityMCA villager = spawnScaffoldingTraveler(level, arm);
        villager.setPos(arm.getX() + 0.5D, arm.getY() + 0.125D, arm.getZ() + 0.54D);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(villager.onClimbable() && level.getBlockState(arm).is(Blocks.SCAFFOLDING),
                    "The villager must start inside the lower frame of the stable arm");
            Path path = villager.getNavigation().createPath(Set.of(destination), 0);
            helper.assertTrue(path != null && path.canReach() && path.getEndNode().asBlockPos().equals(destination),
                    "The scaffold frame must have an exact route to the ground");
            helper.assertTrue(villager.getNavigation().moveTo(path, 0.55D), "The return path must start");
            helper.succeedWhen(() -> helper.assertTrue(villager.onGround()
                            && villager.blockPosition().equals(destination),
                    "The villager stalled inside the scaffold frame at " + villager.position()
                            + "; route=" + describePath(path) + "; nextIndex=" + path.getNextNodeIndex()));
        });
    }

    @GameTest(batch = "mca_scaffolding_standalone", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 300)
    public static void villagerClimbsStandaloneScaffoldingColumnTopAndDescendsDirectly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos columnBase = helper.absolutePos(new BlockPos(16, 1, 16));
        GameTestTerrain.prepareFlatArea(helper, columnBase, 5, 10);

        List<BlockPos> scaffoldingPositions = new ArrayList<>();
        BlockState columnState = Blocks.SCAFFOLDING.defaultBlockState()
                .setValue(ScaffoldingBlock.DISTANCE, 0)
                .setValue(ScaffoldingBlock.BOTTOM, false);
        for (int y = 0; y <= 3; y++) {
            BlockPos pos = columnBase.above(y);
            level.setBlock(pos, columnState, 3);
            scaffoldingPositions.add(pos);
        }

        BlockPos topStand = columnBase.above(4);
        BlockPos groundReturn = columnBase.west(2);
        VillagerEntityMCA villager = spawnScaffoldingTraveler(level, groundReturn);
        float initialHealth = villager.getHealth();
        boolean[] descending = {false};
        boolean[] started = {false};

        helper.runAfterDelay(2, () -> {
            for (BlockPos pos : scaffoldingPositions) {
                helper.assertTrue(level.getBlockState(pos).is(Blocks.SCAFFOLDING),
                        "standalone scaffolding column did not remain settled at " + pos);
            }
            Path ascend = villager.getNavigation().createPath(Set.of(topStand), 0);
            helper.assertTrue(ascend != null && ascend.canReach(),
                    "navigation failed to find path to top of standalone scaffolding column at " + topStand);
            helper.assertTrue(villager.getNavigation().moveTo(ascend, 0.5D),
                    "standalone scaffolding ascent did not start");
            started[0] = true;
        });

        helper.onEachTick(() -> {
            if (!started[0]) {
                return;
            }
            helper.assertTrue(villager.getHealth() >= initialHealth,
                    "villager took damage traversing standalone scaffolding column: health=" + villager.getHealth()
                            + " pos=" + villager.position());
            if (!descending[0]) {
                if (villager.blockPosition().equals(topStand) && villager.onGround()) {
                    descending[0] = true;
                    Path descend = villager.getNavigation().createPath(Set.of(groundReturn), 0);
                    helper.assertTrue(descend != null && descend.canReach(),
                            "navigation failed to find direct descent path from " + topStand + " to " + groundReturn
                                    + "; pos=" + villager.position() + "; path=" + describePath(descend)
                                    + "; startNeighbors=" + neighbors(level, villager, topStand)
                                    + "; topColumnNeighbors=" + neighborsAtPlannedNode(level, villager, topStand.below())
                                    + "; baseNeighbors=" + neighborsAtPlannedNode(level, villager, columnBase));
                    helper.assertTrue(villager.getNavigation().moveTo(descend, 0.5D),
                            "direct scaffolding descent did not start");
                }
            } else if (villager.blockPosition().equals(groundReturn) && villager.onGround()) {
                villager.discard();
                helper.succeed();
            }
        });
    }

    private static String describePath(Path path) {
        if (path == null) {
            return "null";
        }
        List<String> nodes = new ArrayList<>(path.getNodeCount());
        for (int i = 0; i < path.getNodeCount(); i++) {
            Node n = path.getNode(i);
            nodes.add(n.x + "," + n.y + "," + n.z + "(" + n.type + ")");
        }
        return "canReach=" + path.canReach() + " nodes=" + nodes;
    }

    private static VillagerEntityMCA spawnScaffoldingTraveler(ServerLevel level, BlockPos start) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(level).withAge(0).withGender(Gender.MALE)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.STRUCTURE);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setOnGround(true);
        return villager;
    }

    private static void surroundWithOpenTrapdoors(ServerLevel level, BlockPos origin) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            level.setBlock(origin.relative(direction), Blocks.SPRUCE_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, true)
                    .setValue(TrapDoorBlock.FACING, direction), 3);
        }
    }

    private static boolean sweepCollides(ServerLevel level, VillagerEntityMCA villager, Vec3 destination) {
        Vec3 start = villager.position();
        AABB box = villager.getBoundingBox();
        for (int index = 1; index <= 20; index++) {
            double fraction = index / 20.0D;
            if (!level.noBlockCollision(villager, box.move(
                    (destination.x - start.x) * fraction, 0.0D,
                    (destination.z - start.z) * fraction))) {
                return true;
            }
        }
        return false;
    }

    private static VillagerEntityMCA spawn(ServerLevel level, Vec3 position) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withAge(0).withPosition(position).spawn(EntitySpawnReason.STRUCTURE);
        villager.setNoAi(true);
        villager.setOnGround(true);
        return villager;
    }

    private static void prepareGround(ServerLevel level, BlockPos origin) {
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                BlockPos feet = origin.offset(x, 0, z);
                level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 0; y <= 3; y++) {
                    level.setBlock(feet.above(y), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static List<BlockPos> neighbors(ServerLevel level, VillagerEntityMCA villager, BlockPos departure) {
        MCAWalkNodeEvaluator evaluator = new MCAWalkNodeEvaluator();
        evaluator.setCanPassDoors(true);
        evaluator.setCanOpenDoors(true);
        try {
            evaluator.prepare(new PathNavigationRegion(level, departure.offset(-5, -3, -5),
                    departure.offset(5, 5, 5)), villager);
            Node start = evaluator.getStart();
            if (!start.asBlockPos().equals(departure)) {
                throw new IllegalStateException("Unexpected evaluator start " + start + " for " + departure);
            }
            return offered(evaluator, start);
        } finally {
            evaluator.done();
        }
    }

    private static List<BlockPos> neighborsAtPlannedNode(ServerLevel level, VillagerEntityMCA villager,
                                                         BlockPos departure) {
        MCAWalkNodeEvaluator evaluator = new MCAWalkNodeEvaluator();
        try {
            evaluator.prepare(new PathNavigationRegion(level, departure.offset(-5, -3, -5),
                    departure.offset(5, 5, 5)), villager);
            return offered(evaluator, walkable(departure));
        } finally {
            evaluator.done();
        }
    }

    private static List<BlockPos> offered(MCAWalkNodeEvaluator evaluator, Node start) {
        Node[] nodes = new Node[32];
        int count = evaluator.getNeighbors(nodes, start);
        ArrayList<BlockPos> offered = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            offered.add(nodes[i].asBlockPos());
        }
        return offered;
    }

    private static Path detour(BlockPos origin) {
        return new Path(List.of(walkable(origin), walkable(origin.south()), walkable(origin.east().above())),
                origin.east().above(), true);
    }

    private static Node walkable(BlockPos position) {
        Node node = new Node(position.getX(), position.getY(), position.getZ());
        node.type = PathType.WALKABLE;
        return node;
    }
}
