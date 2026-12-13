package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.gametest.GameTestBrain;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import net.conczin.mca.MCA;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedWalkTowardsTask;
import net.conczin.mca.entity.ai.brain.tasks.SmarterOpenDoorsTask;
import net.conczin.mca.entity.ai.brain.tasks.WanderOrTeleportToTargetTask;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.DoNothing;
import net.minecraft.world.entity.ai.behavior.Swim;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static net.conczin.mca.gametest.GameTestTerrain.prepareFlatArea;
import static net.conczin.mca.gametest.GameTestTerrain.prepareFlatPath;

/**
 * End-to-end pathfinding contracts: real destination producer, real CORE movement
 * sink and natural entity ticks. No test creates a path, advances a node, moves
 * a mob or invokes a behavior's start method directly.
 */
@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class AutonomousPathfindingGameTests {
    private static final String BERRY_BRIDGE_BATCH = "mca_autonomous_berry_bridge";
    private static final String DETOUR_BATCH = "mca_autonomous_live_detour";
    private static final String GATE_BATCH = "mca_autonomous_closed_gate";
    private static final String ENCLOSED_GATE_BATCH = "mca_autonomous_enclosed_gate_exit";
    private static final String ENCLOSED_RAISED_GATE_BATCH = "mca_autonomous_enclosed_raised_gate_exit";
    private static final String ENCLOSED_HATCH_BATCH = "mca_autonomous_enclosed_hatch_exit";
    private static final String LADDER_HATCH_BATCH = "mca_autonomous_ladder_hatch";
    private static final String UPRIGHT_TRAPDOOR_BATCH = "mca_autonomous_upright_trapdoor_doorway";
    private static final String DECORATIVE_GATE_BATCH = "mca_autonomous_decorative_raised_gate";
    private static final String WALL_GATE_BATCH = "mca_autonomous_wall_gate_approaches";
    private static final String SLOW_HEAD_GATE_BATCH = "mca_autonomous_slow_head_gate";
    private static final String SEGMENT_BATCH = "mca_autonomous_progressive_segments";
    private static final String BOUNDED_DETOUR_BATCH = "mca_autonomous_bounded_detour";
    private static final String FLANK_CROSSING_BATCH = "mca_autonomous_flank_crossing";
    private static final String LONG_CORRIDOR_BATCH = "mca_autonomous_long_corridor";
    private static final String BED_CORRIDOR_BATCH = "mca_autonomous_bedside_long_corridor";
    private static final String FLOWING_WATER_BATCH = "mca_autonomous_flowing_water";
    private static final String DEEP_WATER_BATCH = "mca_autonomous_deep_water";
    private static final String HOMELESS_SWIMMING_BATCH = "mca_autonomous_homeless_swimming";
    private static final String WATER_FALL_BATCH = "mca_autonomous_water_fall";
    private static final String QUEUED_WATER_FALL_BATCH = "mca_admitted_bridge_route_after_fall";
    private static final String SHELF_HOME_BATCH = "mca_autonomous_shelf_home";
    private static final String SHELF_FULL_BRAIN_BATCH = "mca_shelf_home_full_brain";
    private static final String SHELF_NIGHT_BATCH = "mca_shelf_home_night";
    private static Long originalShelfDayTime;
    private static Boolean originalShelfDaylightCycle;
    private static final Set<VillagerEntityMCA> HOME_RESIDENTS = new HashSet<>();
    private static final Set<VillagerEntityMCA> VILLAGERS = new HashSet<>();
    private static final Map<BlockPos, BlockState> ORIGINAL_BLOCKS = new LinkedHashMap<>();
    private static final Set<DynamicGameEventListener<GameEventListener>> GATE_LISTENERS = new HashSet<>();
    private static Boolean originalGateConfig;
    private static Integer originalPathDistance;
    private static Boolean originalTeleportConfig;

    @GameTest(batch = BERRY_BRIDGE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 210)
    public static void brainCrossesBerryBridgeWithoutClimbing(GameTestHelper helper) {
        BlockPos center = CaveVineNavigationGameTests.prepareBerryBridge(helper);
        BlockPos start = center.west(5);
        BlockPos target = center.east(5);
        // The HOME task and movement sink must walk the route, not accept a path or teleport.
        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().allowVillagerTeleporting = false;
        var villager = spawnAutonomousVillager(helper, start, target, 0.6F, false);
        boolean[] touchedVine = {false};
        helper.onEachTick(() -> {
            BlockPos feet = villager.blockPosition();
            if (helper.getLevel().getBlockState(feet).is(Blocks.CAVE_VINES)) touchedVine[0] = true;
            helper.assertTrue(villager.getY() - start.getY() < 0.5D,
                    "the HOME route climbed a decorative vine at " + villager.position());
            if (villager.onGround() && villager.distanceToSqr(Vec3.atBottomCenterOf(target)) < 2.0D) {
                helper.assertTrue(touchedVine[0], "the HOME route never encountered the bridge vines");
                helper.succeed();
            } else if (helper.getTick() >= 170) {
                helper.fail("HOME route stalled under the bridge at " + villager.position()
                        + ", path=" + villager.getNavigation().getPath() + ", touchedVine=" + touchedVine[0]);
            }
        });
    }

    @GameTest(batch = LONG_CORRIDOR_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_100)
    public static void brainFinishesLongNearbyDetourInsteadOfTimingOutAndWalkingBack(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos target = start.east(2);
        BlockPos center = start.offset(1, 0, 28);
        rememberArea(helper.getLevel(), center, 32);
        prepareFlatArea(helper, center, 32, 3);
        for (int x = -2; x <= 4; x++) {
            for (int z = -1; z <= 58; z++) {
                boolean passage = z >= 0 && z <= 56 && x >= 0 && x <= 2
                        && (z == 56 || x == 0 || x == 2);
                if (!passage) {
                    for (int y = 0; y < 3; y++) {
                        helper.getLevel().setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
            }
        }
        originalPathDistance = Config.getInstance().villagerPathfindingDistance;
        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().villagerPathfindingDistance = 160;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.5F, false);
        villager.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5D);
        // Match the work-count fixture's settled start, without directly starting a path.
        villager.getBrain().eraseMemory(MemoryModuleType.HOME);
        helper.runAfterDelay(10L, () -> villager.getBrain().setMemory(MemoryModuleType.HOME,
                GlobalPos.of(helper.getLevel().dimension(), target)));
        long started = helper.getLevel().getGameTime();
        boolean[] passedTurn = {false};
        Vec3[] previous = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            helper.assertTrue(villager.position().distanceTo(previous[0]) < 3.0D,
                    "long nearby detour teleported instead of walking");
            previous[0] = villager.position();
            passedTurn[0] |= villager.getZ() > start.getZ() + 55.5D;
            if (villager.blockPosition().equals(target)) {
                var searches = PathRequestDiagnostics.snapshot(villager);
                helper.assertTrue(passedTurn[0] && elapsed > 250L,
                        "fixture did not walk the long route beyond vanilla's movement timeout");
                helper.assertTrue(searches.sinkRequests() > 0 && searches.extendedSearches() == 1,
                        "reachable nearby detour was repeatedly replanned: " + searches);
                helper.succeed();
            } else if (elapsed >= 1_000L) {
                helper.fail("Brain abandoned its reachable long detour; position=" + villager.blockPosition()
                        + ", path=" + villager.getNavigation().getPath()
                        + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    @GameTest(batch = BED_CORRIDOR_BATCH, templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 1_100)
    public static void ownedBedApproachCompletesLongNearbyDetour(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos bedHead = start.east(4);
        BlockPos center = start.offset(1, 0, 28);
        ServerLevel level = helper.getLevel();
        rememberArea(level, center, 32);
        prepareFlatArea(helper, center, 32, 3);
        for (int x = -2; x <= 4; x++) {
            for (int z = -1; z <= 58; z++) {
                boolean passage = z >= 0 && z <= 56 && x >= 0 && x <= 2
                        && (z == 56 || x == 0 || x == 2);
                boolean bedCell = z == 0 && (x == 3 || x == 4);
                if (!passage && !bedCell) {
                    for (int y = 0; y < 3; y++) {
                        level.setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
            }
        }
        BlockState bedState = Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        level.setBlock(bedHead.west(), bedState.setValue(BlockStateProperties.BED_PART,
                net.minecraft.world.level.block.state.properties.BedPart.FOOT), 3);
        level.setBlock(bedHead, bedState.setValue(BlockStateProperties.BED_PART,
                net.minecraft.world.level.block.state.properties.BedPart.HEAD), 3);

        originalPathDistance = Config.getInstance().villagerPathfindingDistance;
        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().villagerPathfindingDistance = 160;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, bedHead, 0.5F, false, true);
        villager.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5D);
        BedApproachTarget approach = BedApproachTarget.create(level, bedHead).orElseThrow();
        helper.assertTrue(approach.getPathTargets(villager).contains(start.east(2)),
                "fixture has no reachable bedside approach at the far end of the corridor");

        long started = level.getGameTime();
        boolean[] passedTurn = {false};
        Vec3[] previous = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = level.getGameTime() - started;
            helper.assertTrue(villager.position().distanceTo(previous[0]) < 3.0D,
                    "bed approach teleported instead of walking");
            previous[0] = villager.position();
            passedTurn[0] |= villager.getZ() > start.getZ() + 55.5D;
            if (approach.isReached(villager, 0)) {
                helper.assertTrue(passedTurn[0] && elapsed > 250,
                        "bed approach bypassed its long physical corridor");
                helper.succeed();
            } else if (elapsed >= 1_000) {
                helper.fail("owned bedside journey stalled before reachable bed: pos=" + villager.blockPosition()
                        + ", walk=" + villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        + ", path=" + villager.getNavigation().getPath()
                        + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    private AutonomousPathfindingGameTests() {
    }

    @GameTest(batch = SHELF_HOME_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_500)
    public static void goHomeLeavesShelfBuildingForDistantBed(GameTestHelper helper) {
        assertShelfHomeJourney(helper, false, false);
    }

    @GameTest(batch = SHELF_FULL_BRAIN_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_500)
    public static void daytimeGoHomeDoesNotReturnInsideShelfBuilding(GameTestHelper helper) {
        assertShelfHomeJourney(helper, true, false);
    }

    @GameTest(batch = SHELF_NIGHT_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_500)
    public static void nighttimeGoHomeDoesNotReturnInsideShelfBuilding(GameTestHelper helper) {
        assertShelfHomeJourney(helper, true, true);
    }

    private static void assertShelfHomeJourney(GameTestHelper helper, boolean fullBrain, boolean night) {
        // The structure block is below the GameTest arena, so the fixture's
        // stone floor must start at relative Y=1 rather than outside its bounds.
        BlockPos start = helper.absolutePos(new BlockPos(21, 2, 56));
        BlockPos bed = start.east(70);
        BlockPos center = start.east(35);
        ServerLevel level = helper.getLevel();
        var bounds = helper.getBounds();
        helper.assertTrue(bounds.contains(Vec3.atCenterOf(center.offset(-54, -1, -54)))
                        && bounds.contains(Vec3.atCenterOf(center.offset(54, 2, 54))),
                "shelf HOME terrain extends outside its allocated GameTest arena");
        rememberArea(level, center, 54);
        prepareFlatArea(helper, center, 54, 3);
        for (int i = -6; i <= 6; i++) {
            for (int y = 0; y < 3; y++) {
                level.setBlock(start.offset(i, y, -6), Blocks.QUARTZ_BLOCK.defaultBlockState(), 3);
                level.setBlock(start.offset(i, y, 6), Blocks.QUARTZ_BLOCK.defaultBlockState(), 3);
                level.setBlock(start.offset(6, y, i), Blocks.QUARTZ_BLOCK.defaultBlockState(), 3);
                if (i != 0 || y == 2) {
                    level.setBlock(start.offset(-6, y, i), Blocks.QUARTZ_BLOCK.defaultBlockState(), 3);
                }
            }
        }
        if (fullBrain) {
            for (int x = -6; x <= 6; x++) {
                for (int z = -6; z <= 6; z++) {
                    level.setBlock(start.offset(x, 2, z), Blocks.QUARTZ_BLOCK.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(start.offset(5, 0, 0), NavigationPhysicalSafetyGameTests.westFacingShelfState(), 3);
        level.setBlock(start.offset(5, 1, 0), Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState(), 3);
        level.setBlock(bed, Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                .setValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD), 3);
        level.setBlock(bed.west(), Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                .setValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.FOOT), 3);

        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().allowVillagerTeleporting = false;
        if (night) {
            originalShelfDayTime = level.getOverworldClockTime();
            originalShelfDaylightCycle = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME);
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME, false, level.getServer());
            level.clockManager().setTotalTicks(level.dimensionType().defaultClock().orElseThrow(), 16000L);
            helper.assertTrue(level.getPoiManager().take(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME),
                    (type, pos) -> pos.equals(bed), bed, 1).isPresent(), "fixture bed has no available HOME POI");
        }
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, bed, 0.5F, false);
        helper.assertTrue(villager.getNavigation().getMaxPathLength() >= 48.0F,
                "ordinary navigation must retain the source branch's minimum search range");
        if (fullBrain) {
            villager.refreshBrain(level);
        }
        @SuppressWarnings("unchecked")
        Brain<VillagerEntityMCA> brain = (Brain<VillagerEntityMCA>) (Brain<?>) villager.getBrain();
        if (fullBrain) {
            brain.setSchedule(night ? net.conczin.mca.entity.ai.SchedulesMCA.DEFAULT
                    : GameTestBrain.fixedSchedule(Activity.IDLE));
            brain.setActiveActivityIfPossible(night ? Activity.REST : Activity.IDLE);
            brain.setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), bed));
            brain.setMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.FORCED_HOME, true);
        } else {
            brain.stopAll(level, villager);
            brain.removeAllBehaviors();
            GameTestBrain.addActivity(brain, Activity.CORE, 1, ImmutableList.of(new WanderOrTeleportToTargetTask()));
        }
        if (night) HOME_RESIDENTS.add(villager);
        villager.moveTowardsPersistent(bed, 0.5F, 1);
        boolean[] exited = {false};
        int[] returns = {0};
        boolean[] wasInside = {true};
        boolean[] partialFlank = {false};
        Vec3[] previous = {villager.position()};
        long started = level.getGameTime();
        helper.onEachTick(() -> {
            long elapsed = level.getGameTime() - started;
            Path current = villager.getNavigation().getPath();
            helper.assertTrue(level.isPositionEntityTicking(villager.blockPosition()),
                    "Shelf journey left the fixture's ticking chunks at " + villager.blockPosition());
            partialFlank[0] |= current != null && !current.canReach()
                    && ((MCAGroundPathNavigation) villager.getNavigation()).isTakingDetourTo(bed);
            helper.assertTrue(villager.position().distanceTo(previous[0]) < 3.0D, "villager teleported");
            previous[0] = villager.position();
            boolean inside = Math.abs(villager.getX() - (start.getX() + 0.5D)) < 5.5D
                    && Math.abs(villager.getZ() - (start.getZ() + 0.5D)) < 5.5D;
            if (Math.abs(villager.getX() - (start.getX() + 0.5D)) > 7.0D
                    || Math.abs(villager.getZ() - (start.getZ() + 0.5D)) > 7.0D) exited[0] = true;
            if (exited[0] && inside && !wasInside[0]) returns[0]++;
            wasInside[0] = inside;
            boolean arrived = night ? villager.isSleeping() && villager.getSleepingPos().filter(bed::equals).isPresent()
                    : villager.blockPosition().distManhattan(bed) <= 1;
            if (arrived) {
                helper.assertTrue(exited[0], "villager reached home without leaving the building");
                helper.assertTrue(fullBrain || partialFlank[0], "fixture did not exercise a partial flank route");
                helper.assertTrue(returns[0] == 0, "villager returned inside after exiting the building");
                helper.succeed();
            } else if (!night && elapsed > 2 && !brain.hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
                helper.fail("Go Home target disappeared before arrival: pos=" + villager.position()
                        + ", exited=" + exited[0] + ", returns=" + returns[0]
                        + ", failure=" + brain.getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                        + ", home=" + brain.getMemoryInternal(MemoryModuleType.HOME)
                        + ", activity=" + brain.getActiveNonCoreActivity()
                        + ", nearestHostile=" + brain.getMemoryInternal(MemoryModuleType.NEAREST_HOSTILE)
                        + ", hurtBy=" + brain.getMemoryInternal(MemoryModuleType.HURT_BY)
                        + ", hurtByEntity=" + brain.getMemoryInternal(MemoryModuleType.HURT_BY_ENTITY)
                        + ", path=" + villager.getNavigation().getPath());
            } else if (elapsed >= 1_400L) {
                helper.fail("Go Home did not reach the bed: pos=" + villager.position()
                        + ", exited=" + exited[0] + ", returns=" + returns[0]
                        + ", target=" + brain.getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        + ", activity=" + brain.getActiveNonCoreActivity()
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = FLOWING_WATER_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void brainTraversesFlowingWaterInsteadOfStayingAgainstBank(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(8, 1, 8));
        BlockPos target = start.south();
        rememberArea(level, start, 8);
        prepareFlatArea(helper, start, 8, 3);
        for (int distance = -1; distance <= 5; distance++) {
            BlockPos cell = start.south(distance);
            level.setBlock(cell.west(), Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(cell.east(), Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(cell, distance < 0 || distance > 4
                    ? Blocks.DIRT.defaultBlockState()
                    : Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, 4 - distance), 3);
        }
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.55F, false);
        villager.getBrain().eraseMemory(MemoryModuleType.HOME);
        @SuppressWarnings("unchecked")
        Brain<VillagerEntityMCA> brain = (Brain<VillagerEntityMCA>) (Brain<?>) villager.getBrain();
        GameTestBrain.addActivity(brain, Activity.CORE, 0,
                ImmutableList.of(new Swim<>(0.8F)));
        helper.runAfterDelay(20L, () -> {
            helper.assertTrue(villager.isInWater() && !villager.onGround()
                            && level.getBlockState(start).getValue(BlockStateProperties.LEVEL) == 4
                            && level.getFluidState(start).getFlow(level, start).z < -0.9D,
                    "The shallow LEVEL4 current and airborne bank pose must precede the movement request");
            villager.getBrain().setMemory(MemoryModuleType.HOME,
                    GlobalPos.of(level.dimension(), target));
        });
        Vec3[] previous = {villager.position()};
        helper.onEachTick(() -> {
            helper.assertTrue(villager.position().distanceTo(previous[0]) < 1.0D,
                    "The flowing-water journey must use native locomotion instead of teleporting");
            previous[0] = villager.position();
            if (helper.getTick() > 20 && villager.blockPosition().equals(target)) {
                helper.succeed();
            } else if (helper.getTick() >= 100) {
                helper.fail("Native movement could not cross one shallow-water cell against its current: pos="
                        + villager.position() + ",collision=" + villager.horizontalCollision
                        + ",path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = DEEP_WATER_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 440)
    public static void submergedVillagerSwimsToDryLand(GameTestHelper helper) {
        verifySubmergedVillagerReachesShore(helper, true, 420);
    }

    @GameTest(batch = HOMELESS_SWIMMING_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1220)
    public static void submergedHomelessVillagerFindsShore(GameTestHelper helper) {
        verifySubmergedVillagerReachesShore(helper, false, 1200);
    }

    private static void verifySubmergedVillagerReachesShore(GameTestHelper helper, boolean hasHome, int deadline) {
        ServerLevel level = helper.getLevel();
        BlockPos floor = helper.absolutePos(new BlockPos(42, 1, 55));
        BlockPos start = floor.offset(2, 1, 0);
        BlockPos beach = floor.offset(10, 4, 0);
        BlockPos bed = beach.east(3);
        int minX = hasHome ? -1 : -12;
        int halfWidth = hasHome ? 5 : 12;
        int wallHeight = hasHome ? 3 : 6;
        for (int y = 1; y <= wallHeight; y += 2) {
            rememberBlocks(level, floor.offset(minX, y, -halfWidth), floor.offset(15, y, halfWidth));
        }
        // A three-block-deep pool, eight blocks from the start to the dry beach,
        // with shallows rising by one block toward land. The homeless case has
        // distant, unclimbable sides so an idle stroll must discover the beach.
        for (int x = minX; x <= 15; x++) {
            for (int z = -halfWidth; z <= halfWidth; z++) {
                int height = x == minX || Math.abs(z) == halfWidth ? wallHeight : Math.clamp(x - 7, 0, 3);
                for (int y = 0; y <= wallHeight + (hasHome ? 2 : 1); y++) {
                    BlockState state = y <= height ? Blocks.STONE.defaultBlockState()
                            : y <= 3 ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    level.setBlockAndUpdate(floor.offset(x, y, z), state);
                }
            }
        }
        helper.assertTrue(level.isPositionEntityTicking(start) && level.isPositionEntityTicking(beach),
                "The deep-water fixture must be in entity-ticking chunks");
        if (hasHome) {
            level.setBlockAndUpdate(bed.west(), Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                    .setValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.FOOT));
            level.setBlockAndUpdate(bed, Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                    .setValue(BlockStateProperties.BED_PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD));
            helper.assertTrue(level.isPositionEntityTicking(bed)
                    && level.getPoiManager().take(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME),
                    (type, pos) -> pos.equals(bed), bed, 1).isPresent(), "The shore bed must have a HOME POI");
        }
        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withAge(0).withPosition(Vec3.atBottomCenterOf(start))
                .withName("Deep-water swimming probe").spawn(EntitySpawnReason.STRUCTURE);
        VILLAGERS.add(villager);
        villager.refreshBrain(level);
        var brain = villager.getBrain();
        Activity activity = hasHome ? Activity.REST : Activity.IDLE;
        brain.setSchedule(GameTestBrain.fixedSchedule(activity));
        if (hasHome) {
            HOME_RESIDENTS.add(villager);
            brain.setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), bed));
        } else {
            helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.HOME)
                    && !brain.hasMemoryValue(MemoryModuleType.WALK_TARGET), "Villager must start without a home or destination");
        }
        brain.setActiveActivityIfPossible(activity);
        helper.assertTrue(level.getFluidState(BlockPos.containing(villager.getEyePosition()))
                .is(net.minecraft.tags.FluidTags.WATER), "Villager must start fully submerged");
        float initialHealth = villager.getHealth();
        Vec3[] previous = {villager.position()};
        boolean[] submerged = {false};
        boolean[] surfaced = {false};
        int[] dryTicks = {0};
        helper.onEachTick(() -> {
            submerged[0] |= villager.isUnderWater();
            surfaced[0] |= submerged[0] && villager.isInWater() && !villager.isUnderWater();
            if (!hasHome) {
                helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.HOME), "Villager unexpectedly claimed a home");
            }
            helper.assertTrue(villager.isAlive() && villager.getHealth() >= initialHealth
                            && villager.getAirSupply() > 0, "Villager drowned or took damage while swimming");
            helper.assertTrue(villager.position().distanceTo(previous[0]) < 1.5D,
                    "Villager must swim and walk rather than teleport");
            previous[0] = villager.position();
            if (villager.onGround() && !villager.isInWater() && villager.getX() >= beach.getX()) {
                dryTicks[0]++;
            } else {
                dryTicks[0] = 0;
            }
            if (dryTicks[0] >= 5) {
                helper.assertTrue(submerged[0] && surfaced[0], "Villager must surface after starting underwater");
                helper.succeed();
            } else if (helper.getTick() >= deadline) {
                helper.fail("Villager did not swim to shore: pos=" + villager.position()
                        + ", surfaced=" + surfaced[0] + ", air=" + villager.getAirSupply() + ", activity=" + brain.getActiveNonCoreActivity()
                        + ", target=" + brain.getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = "mca_deep_queued_ascent", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 500)
    public static void deepWaterAscentKeepsQueuedSurfaceRoute(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos start = base.above(2);
        BlockPos bank = base.offset(3, 20, 0);
        for (int x = -1; x <= 4; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y <= 22; y++) {
                    BlockPos cell = base.offset(x, y, z);
                    ORIGINAL_BLOCKS.putIfAbsent(cell, level.getBlockState(cell));
                    boolean wall = x == -1 || x >= 3 || Math.abs(z) == 1;
                    level.setBlock(cell, y >= 20 ? Blocks.AIR.defaultBlockState()
                            : y == 0 || wall ? Blocks.STONE.defaultBlockState() : Blocks.WATER.defaultBlockState(), 2);
                }
            }
        }
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, bank, 0.55F, false);
        var brain = villager.getBrain();
        brain.stopAll(level, villager);
        brain.removeAllBehaviors();
        brain.eraseMemory(MemoryModuleType.HOME);
        GameTestBrain.addActivity(brain, Activity.CORE, 0, ImmutableList.of(new Swim<>(0.8F)));
        var navigation = villager.getNavigation();
        Path[] direct = {null};
        long[] installedAt = {-1L};
        boolean[] survivedDeepTick = {false};
        helper.onEachTick(() -> {
            if (direct[0] == null) {
                if (!villager.isInWater() || villager.onGround()) return;
                helper.assertTrue(bank.getY() - villager.getBlockY() > 16, "Ascent must begin beyond the surface-scan limit");
                Path route = navigation.createPath(bank, 0);
                helper.assertTrue(route != null && route.canReach(), "The surface bank must have a reachable route");
                BlockPos first = route.getNextNodePos();
                helper.assertTrue(first.getX() == villager.getBlockX() && first.getZ() == villager.getBlockZ()
                        && first.getY() > villager.getBlockY() + 16, "The first waypoint must be a real surface ascent");
                helper.assertTrue(navigation.moveTo(route, 0.55D), "Surface route must be admitted");
                direct[0] = route;
                installedAt[0] = helper.getTick();
                return;
            }
            if (!survivedDeepTick[0] && helper.getTick() > installedAt[0]) {
                helper.assertTrue(navigation.getPath() == direct[0], "A valid queued ascent was discarded in deep water");
                survivedDeepTick[0] = true;
            }
            if (survivedDeepTick[0] && villager.onGround() && !villager.isInWater()
                    && villager.blockPosition().equals(bank)) helper.succeed();
        });
    }

    @AfterBatch(batch = "mca_deep_queued_ascent")
    public static void cleanupDeepQueuedAscent(ServerLevel level) {
        cleanup(level);
    }

    @GameTest(batch = "mca_fixture_chunk_owner", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 20)
    public static void navigationFixturePreservesExternalChunkTicket(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos cell = helper.absolutePos(new BlockPos(8, 2, 8));
        ChunkPos chunk = ChunkPos.containing(cell);
        boolean wasForced = level.getForceLoadedChunks().contains(chunk.pack());
        try {
            level.setChunkForced(chunk.x(), chunk.z(), true);
            rememberBlocks(level, cell, cell);
            cleanup(level);
            helper.assertTrue(level.getForceLoadedChunks().contains(chunk.pack()),
                    "Restoring fixture blocks removed a force ticket the fixture did not acquire");
        } finally {
            level.setChunkForced(chunk.x(), chunk.z(), wasForced);
        }
        helper.succeed();
    }

    @GameTest(batch = WATER_FALL_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 240)
    public static void villagerResumesRouteAfterBridgeBlockBreaks(GameTestHelper helper) {
        verifyBridgeRouteAfterFall(helper, false);
    }

    @GameTest(batch = QUEUED_WATER_FALL_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 240)
    public static void villagerRecoversQueuedRouteAfterFallingIntoWater(GameTestHelper helper) {
        verifyBridgeRouteAfterFall(helper, true);
    }

    private static void verifyBridgeRouteAfterFall(GameTestHelper helper, boolean queued) {
        ServerLevel level = helper.getLevel();
        BlockPos water = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos bridge = water.above(3);
        BlockPos start = bridge.above();
        BlockPos bank = water.east(2).above();
        BlockPos destination = bank.east(2);
        helper.assertTrue(level.isPositionEntityTicking(start) && level.isPositionEntityTicking(destination),
                "The bridge and bank must be in entity-ticking chunks");
        rememberBlocks(level, water.west().north().below(), water.east(5).south());
        rememberBlocks(level, water.west().north().above(3), water.east(5).south());
        for (int x = -1; x <= 5; x++) {
            for (int y = -2; y <= 5; y++) {
                BlockPos cell = water.offset(x, y, 0);
                level.setBlockAndUpdate(cell.north(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(cell.south(), Blocks.STONE.defaultBlockState());
                BlockState state = Blocks.AIR.defaultBlockState();
                if (x == -1 || x == 5 || y <= -2 || (x >= 2 && y <= 0)) {
                    state = Blocks.STONE.defaultBlockState();
                } else if (x < 2 && y <= 0) {
                    state = Blocks.WATER.defaultBlockState();
                }
                level.setBlockAndUpdate(cell, state);
            }
        }
        level.setBlockAndUpdate(bridge, Blocks.OAK_PLANKS.defaultBlockState());
        level.setBlockAndUpdate(bridge.east(), Blocks.OAK_PLANKS.defaultBlockState());

        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, destination, 0.55F, false);
        @SuppressWarnings("unchecked")
        Brain<VillagerEntityMCA> brain = (Brain<VillagerEntityMCA>) (Brain<?>) villager.getBrain();
        GameTestBrain.addActivity(brain, Activity.CORE, 0, ImmutableList.of(new Swim<>(0.8F)));
        var navigation = villager.getNavigation();
        Path queuedPath;
        if (queued) {
            // Hold the path computed on the bridge until the villager is in the water.
            villager.getBrain().eraseMemory(MemoryModuleType.HOME);
            queuedPath = navigation.createPath(destination, 0);
            helper.assertTrue(queuedPath != null && queuedPath.canReach(), "The bridge must have a reachable route");
            helper.runAfterDelay(Math.max(2L, 21L - level.getGameTime()), () -> {
                helper.assertTrue(villager.onGround() && villager.blockPosition().equals(start),
                        "The villager must be standing on the bridge before it breaks");
                // Exercise the normal recomputation cooldown when the queued route is admitted.
                navigation.recomputePath();
                helper.assertTrue(navigation.getPath() != null && navigation.getPath() != queuedPath,
                        "The intact bridge must permit a fresh navigation recomputation");
                navigation.stop();
                Path distractor = navigation.createPath(bank, 2);
                helper.assertTrue(distractor != null && bank.equals(navigation.getTargetPos()),
                        "The intervening query must own the remembered target before A is admitted");
                level.destroyBlock(bridge, false);
            });
        } else {
            queuedPath = null;
        }
        boolean[] brokeBridge = {queued};
        boolean[] enteredWater = {false};
        long[] waterEntryTick = {-1L};
        Vec3[] previous = {villager.position()};
        StairSpinDiagnostics spin = new StairSpinDiagnostics();
        helper.onEachTick(() -> {
            Path path = navigation.getPath();
            if (!brokeBridge[0] && path != null && path.canReach()) {
                helper.assertTrue(villager.onGround() && villager.blockPosition().equals(start),
                        "The route must start while the villager is standing on the bridge");
                level.destroyBlock(bridge, false);
                brokeBridge[0] = true;
            }

            helper.assertTrue(villager.position().distanceTo(previous[0]) < 1.0D,
                    "The villager must reach the bank using native movement");
            previous[0] = villager.position();
            if (!enteredWater[0] && villager.isInWater()) {
                enteredWater[0] = true;
                waterEntryTick[0] = helper.getTick();
                if (queuedPath != null) {
                    helper.assertTrue(navigation.moveTo(queuedPath, 0.55D),
                            "The route planned from the intact bridge must be admitted after the fall");
                }
            }
            if (queuedPath != null && enteredWater[0] && helper.getTick() == waterEntryTick[0] + 4L) {
                helper.assertTrue(path != null && !path.isDone() && path.getNextNodePos().getY() <= bank.getY(),
                        "Swimming navigation is still steering toward the former bridge: next="
                                + (path == null || path.isDone() ? null : path.getNextNodePos())
                                + ", pos=" + villager.position() + ", yaw=" + villager.getYRot());
            }
            assertNoWaterSpin(helper, villager, spin);
            if (enteredWater[0] && villager.onGround() && !villager.isInWater()
                    && villager.blockPosition().equals(destination)) {
                helper.succeed();
            } else if (helper.getTick() >= 220) {
                helper.assertTrue(brokeBridge[0], "The intact bridge must have a reachable route to the bank");
                helper.assertTrue(enteredWater[0], "The broken bridge must drop the villager into water");
                helper.fail("Villager did not resume its route after falling into water: pos=" + villager.position()
                        + ", air=" + villager.getAirSupply() + ", next=" + (path == null || path.isDone()
                        ? null : path.getNextNodePos()) + ", target=" + navigation.getTargetPos());
            }
        });
    }

    private static void assertNoWaterSpin(GameTestHelper helper, VillagerEntityMCA villager,
                                          StairSpinDiagnostics diagnostics) {
        var spin = diagnostics.sample(helper.getTick(), villager.isInWater(), villager.getX(), villager.getZ(),
                villager.getYRot(), villager.yBodyRot);
        if (spin != null) {
            var path = villager.getNavigation().getPath();
            helper.fail("Villager spun after entering water: " + spin + ", pos=" + villager.position()
                    + ", velocity=" + villager.getDeltaMovement()
                    + ", next=" + (path == null || path.isDone() ? null : path.getNextNodePos()));
        }
    }

    @GameTest(batch = DETOUR_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 550)
    public static void brainReplansAroundNewWallAndWalksToHome(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos target = start.east(12);
        BlockPos wall = start.east(7);
        rememberArea(helper.getLevel(), start.east(6), 14);
        prepareFlatArea(helper, start.east(6), 14, 3);
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.8F, false);

        long started = helper.getLevel().getGameTime();
        boolean[] initialPath = {false};
        boolean[] wallPlaced = {false};
        boolean[] detoured = {false};
        int[] updatesBefore = {0};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            Path path = villager.getNavigation().getPath();
            if (path != null && path.getEndNode() != null && !path.isDone()) {
                initialPath[0] = true;
                helper.assertTrue(path.getTarget().equals(target),
                        "Brain navigation discarded HOME's actual destination");
            }
            if (!wallPlaced[0] && initialPath[0] && villager.getX() >= start.getX() + 1.5D) {
                helper.assertTrue(villager.getX() < wall.getX() - 2.0D,
                        "villager reached the obstruction before the dynamic update");
                updatesBefore[0] = PathRequestDiagnostics.recomputeSnapshot(villager).blockUpdates();
                // This completely blocks the original straight path. The
                // unblocked floor extends three cells around either end.
                for (int z = -2; z <= 2; z++) {
                    for (int y = 0; y < 3; y++) {
                        helper.getLevel().setBlock(wall.offset(0, y, z),
                                Blocks.STONE.defaultBlockState(), 3);
                    }
                }
                wallPlaced[0] = true;
            }
            if (wallPlaced[0] && Math.abs(villager.getZ() - start.getZ() - 0.5D) >= 1.7D) {
                detoured[0] = true;
            }
            if (wallPlaced[0] && villager.blockPosition().closerThan(target, 2.0D)) {
                var searches = PathRequestDiagnostics.snapshot(villager);
                var recomputes = PathRequestDiagnostics.recomputeSnapshot(villager);
                helper.assertTrue(detoured[0], "villager arrived without walking around the new wall");
                helper.assertTrue(recomputes.blockUpdates() > updatesBefore[0],
                        "world block updates never invalidated the old route: " + recomputes);
                helper.assertTrue(searches.sinkRequests() >= 1 && searches.ordinarySearches() >= 2,
                        "Brain did not autonomously plan and replan after obstruction: " + searches);
                helper.succeed();
            }
            if (elapsed >= 500L) {
                helper.fail("Brain did not recover from live obstacle; pos=" + villager.blockPosition()
                        + ", wallPlaced=" + wallPlaced[0] + ", detoured=" + detoured[0]
                        + ", path=" + path + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    @GameTest(batch = GATE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 430)
    public static void brainOpensClosedFenceGatesAndWalksThrough(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos target = start.east(10);
        BlockPos gate = start.east(5);
        rememberArea(helper.getLevel(), start.east(5), 12);
        prepareFlatArea(helper, start.east(5), 12, 3);
        originalGateConfig = Config.getInstance().villagersInteractWithFenceGates;
        Config.getInstance().villagersInteractWithFenceGates = true;

        for (int z = -3; z <= 3; z++) {
            for (int y = 0; y < 3; y++) {
                if (z == 0 && y < 2) {
                    helper.getLevel().setBlock(gate.above(y), Blocks.OAK_FENCE_GATE.defaultBlockState(), 3);
                } else {
                    helper.getLevel().setBlock(gate.offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }

        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.7F, true);
        long started = helper.getLevel().getGameTime();
        boolean[] openedLower = {false};
        boolean[] openedUpper = {false};
        boolean[] crossedGate = {false};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            openedLower[0] |= helper.getLevel().getBlockState(gate).getValue(BlockStateProperties.OPEN);
            openedUpper[0] |= helper.getLevel().getBlockState(gate.above()).getValue(BlockStateProperties.OPEN);
            crossedGate[0] |= villager.getX() > gate.getX() + 0.8D
                    && Math.abs(villager.getZ() - gate.getZ() - 0.5D) < 1.0D;
            if (villager.blockPosition().closerThan(target, 2.0D)) {
                helper.assertTrue(openedLower[0] && openedUpper[0] && crossedGate[0],
                        "villager bypassed closed gate or failed to open its body clearance");
                var searches = PathRequestDiagnostics.snapshot(villager);
                helper.assertTrue(searches.sinkRequests() >= 1,
                        "villager reached gate destination without a Brain sink search: " + searches);
                helper.succeed();
            }
            if (elapsed >= 380L) {
                helper.fail("Brain stalled at closed gates; pos=" + villager.blockPosition()
                        + ", opened=" + openedLower[0] + "/" + openedUpper[0]
                        + ", crossed=" + crossedGate[0]
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = ENCLOSED_GATE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 650)
    public static void villagerEscapesEnclosedYardThroughOnlyFenceGate(GameTestHelper helper) {
        testEnclosedGateExit(helper, false);
    }

    @GameTest(batch = ENCLOSED_RAISED_GATE_BATCH, templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 650)
    public static void villagerEscapesEnclosedYardThroughOnlyGateOnSlab(GameTestHelper helper) {
        testEnclosedGateExit(helper, true);
    }

    private static void testEnclosedGateExit(GameTestHelper helper, boolean gateOnSlab) {
        BlockPos start = helper.absolutePos(new BlockPos(7, 1, 7));
        BlockPos target = start.east(7);
        BlockPos entrance = start.east(3);
        BlockPos gate = gateOnSlab ? entrance.above() : entrance;
        rememberArea(helper.getLevel(), start.east(2), 9);
        prepareFlatArea(helper, start.east(2), 9, 5);

        // A three-block-high perimeter with a single one-block-wide doorway.
        // No diagonal gap, alternative path or teleport can bypass the gate.
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                if (Math.abs(x) != 3 && Math.abs(z) != 3) {
                    continue;
                }
                BlockPos wall = start.offset(x, 0, z);
                for (int y = 0; y < 3; y++) {
                    if (x == 3 && z == 0 && (gateOnSlab || y > 0)) {
                        continue;
                    }
                    helper.getLevel().setBlock(wall.above(y), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        if (gateOnSlab) {
            helper.getLevel().setBlock(entrance, Blocks.OAK_SLAB.defaultBlockState(), 3);
        }
        helper.getLevel().setBlock(gate, Blocks.OAK_FENCE_GATE.defaultBlockState()
                .setValue(FenceGateBlock.FACING, net.minecraft.core.Direction.EAST), 3);

        enableFenceGateMovementWithoutTeleporting();

        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.7F, true);
        long started = helper.getLevel().getGameTime();
        boolean[] lastOpen = {false};
        boolean[] sawOpen = {false};
        boolean[] crossedGate = {false};
        int[] gateTransitions = {0};
        Vec3[] lastPosition = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            Vec3 current = villager.position();
            helper.assertTrue(current.distanceTo(lastPosition[0]) < 2.0D,
                    "villager moved without walking through the enclosed yard");
            lastPosition[0] = current;

            boolean open = helper.getLevel().getBlockState(gate).getValue(BlockStateProperties.OPEN);
            if (open != lastOpen[0]) {
                gateTransitions[0]++;
                lastOpen[0] = open;
            }
            sawOpen[0] |= open;
            helper.assertTrue(gateTransitions[0] <= 4,
                    "gate repeatedly opened/closed without the villager exiting: "
                            + gateTransitions[0] + " transitions, pos=" + current);

            crossedGate[0] |= current.x > gate.getX() + 1.2D
                    && Math.abs(current.z - gate.getZ() - 0.5D) < 0.8D;
            if (villager.blockPosition().closerThan(target, 2.0D)) {
                helper.assertTrue(sawOpen[0] && crossedGate[0],
                        "villager bypassed the only gate instead of passing through it");
                helper.assertTrue(PathRequestDiagnostics.snapshot(villager).sinkRequests() > 0,
                        "the villager never used its Brain movement path");
                helper.succeed();
            }
            if (elapsed >= 600L) {
                helper.fail("villager never exited the enclosed yard through "
                        + (gateOnSlab ? "the raised gate on a slab" : "the normal gate")
                        + "; pos=" + current + ", gateOpened=" + sawOpen[0]
                        + ", toggles=" + gateTransitions[0]
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = ENCLOSED_HATCH_BATCH, templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 650)
    public static void villagerStuckOnTrapdoorOpensOnlySafeExitBelow(GameTestHelper helper) {
        BlockPos landing = helper.absolutePos(new BlockPos(7, 2, 7));
        BlockPos hatch = landing.above();
        BlockPos start = hatch.above();
        BlockPos target = landing.east(4);
        ServerLevel level = helper.getLevel();
        rememberArea(level, landing, 8);
        rememberArea(level, landing.above(2), 8);
        prepareFlatArea(helper, landing, 8, 5);

        // The villager stands on a closed top-half hatch. Walls rule out every
        // horizontal exit; the empty cell below the hatch leads to safe ground.
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                for (int y = 1; y <= 3; y++) {
                    level.setBlock(hatch.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(hatch, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.HALF, Half.TOP), 3);
        helper.assertTrue(level.getBlockState(landing).isAir()
                        && level.getBlockState(landing.below()).is(Blocks.STONE)
                        && level.getBlockState(target).isAir(),
                "hatch fixture must have an open, supported lower escape route");

        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.7F, true);
        // Start facing diagonally toward the panel so vertical movement must not steer sideways.
        villager.setYRot(45.0F);
        long started = level.getGameTime();
        boolean[] openedHatch = {false};
        boolean[] descended = {false};
        Vec3[] lastPosition = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = level.getGameTime() - started;
            Vec3 position = villager.position();
            helper.assertTrue(position.distanceTo(lastPosition[0]) < 2.0D,
                    "hatch escape was teleported rather than traversed");
            lastPosition[0] = position;
            openedHatch[0] |= level.getBlockState(hatch).getValue(TrapDoorBlock.OPEN);
            descended[0] |= position.y < start.getY() - 0.8D;

            if (villager.blockPosition().closerThan(target, 1.5D)) {
                helper.assertTrue(openedHatch[0] && descended[0],
                        "villager reached the lower exit without opening and descending through the hatch");
                helper.succeed();
            } else if (elapsed >= 600L) {
                helper.fail("villager did not traverse the sole safe exit hatch; pos=" + position
                        + ", hatchOpened=" + openedHatch[0]
                        + ", descended=" + descended[0]
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void shortVillagerClimbsThroughClosedLadderHatch(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 0.0F, null);
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void tallVillagerClimbsThroughClosedLadderHatch(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 1.0F, null);
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void shortVillagerClimbsThroughLadderHatchUnderLowCeiling(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 0.0F,
                Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF, Half.TOP));
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void tallVillagerRejectsLadderHatchUnderLowCeiling(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 1.0F,
                Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF, Half.TOP));
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void shortVillagerClimbsThroughLadderHatchUnderTopSlabs(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 0.0F,
                Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
    }

    @GameTest(batch = LADDER_HATCH_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 280)
    public static void tallVillagerRejectsLadderHatchUnderTopSlabs(GameTestHelper helper) {
        assertClimbsThroughClosedLadderHatch(helper, 1.0F,
                Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
    }

    private static void assertClimbsThroughClosedLadderHatch(GameTestHelper helper, float size, @Nullable BlockState ceiling) {
        BlockPos base = helper.absolutePos(new BlockPos(16, 2, 16));
        BlockPos hatch = base.above(3);
        BlockPos target = hatch.east(2);
        ServerLevel level = helper.getLevel();
        rememberArea(level, base, 4);
        rememberArea(level, hatch, 4);
        prepareFlatArea(helper, base, 4, 8);
        for (int y = 0; y <= 3; y++) {
            level.setBlock(base.above(y).south(), Blocks.STONE.defaultBlockState(), 3);
            if (y < 3) {
                level.setBlock(base.above(y), Blocks.LADDER.defaultBlockState()
                        .setValue(LadderBlock.FACING, Direction.NORTH), 3);
            }
        }
        level.setBlock(hatch.east().below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
        if (ceiling != null) {
            level.setBlock(hatch.east().above(), ceiling, 3);
            level.setBlock(target.above(), ceiling, 3);
        }
        BlockState panel = Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.FACING, Direction.SOUTH);
        level.setBlock(hatch, panel.setValue(TrapDoorBlock.OPEN, true), 3);
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, base, target, 0.7F, true);
        villager.getGenetics().setGene(Genetics.SIZE, size);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.refreshDimensions();
        float height = villager.getBbHeight();
        helper.assertTrue(size == 0.0F ? height < 1.6F : height > 1.85F,
                "fixture did not produce the requested adult height: " + height);
        helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox().move(0.0D, 3.0D, 0.0D)),
                "the open hatch obstructs the centered villager at height " + height);
        boolean fitsAtExit = ceiling == null || size == 0.0F;
        Vec3 exitOffset = Vec3.atBottomCenterOf(target).subtract(villager.position());
        helper.assertTrue(level.noBlockCollision(villager, villager.getBoundingBox().move(exitOffset)) == fitsAtExit,
                "fixture did not create the requested headroom at height " + height);
        Path openControl = MCAGroundPathNavigation.probePath(villager.getNavigation(), target, 0);
        helper.assertTrue((openControl != null && openControl.canReach()) == fitsAtExit,
                "open hatch path did not match the exit clearance at height " + height
                        + ", target=" + target + ", end=" + (openControl == null ? "none" : openControl.getEndNode())
                        + ", endType=" + (openControl == null ? "none" : openControl.getEndNode().type));
        level.setBlock(hatch, panel, 3);
        Path closedProbe = MCAGroundPathNavigation.probePath(villager.getNavigation(), target, 0);
        if (!fitsAtExit) {
            helper.assertTrue(closedProbe == null || !closedProbe.canReach(),
                    "closed hatch was treated as a route through a solid ceiling");
            helper.runAfterDelay(80, () -> {
                helper.assertTrue(!villager.blockPosition().equals(target),
                        "villager reached an exit without enough headroom");
                helper.succeed();
            });
            return;
        }

        boolean[] reachedHatch = {false};
        Vec3[] last = {villager.position()};
        helper.onEachTick(() -> {
            Vec3 pos = villager.position();
            boolean open = level.getBlockState(hatch).getValue(TrapDoorBlock.OPEN);
            helper.assertTrue(pos.distanceToSqr(last[0]) < 4.0D, "villager teleported past the hatch");
            last[0] = pos;
            reachedHatch[0] |= open && villager.getBlockX() == hatch.getX()
                    && villager.getBlockZ() == hatch.getZ() && pos.y > hatch.getY() - 0.15D;
            if (villager.blockPosition().equals(target) && villager.onGround()) {
                helper.assertTrue(reachedHatch[0], "villager reached the platform without climbing through the hatch");
                helper.succeed();
            } else if (helper.getTick() >= 260) {
                Path path = villager.getNavigation().getPath();
                helper.fail("villager did not reach the upper platform: height=" + height + ", pos=" + pos
                        + ", hatchOpen=" + open + ", crossed=" + reachedHatch[0]
                        + ", initialClosedEnd=" + (closedProbe == null ? "none" : closedProbe.getEndNode())
                        + ", initialClosedReachable=" + (closedProbe != null && closedProbe.canReach())
                        + ", pathTarget=" + (path == null ? "none" : path.getTarget())
                        + ", next=" + (path == null || path.isDone() ? "none" : path.getNextNode().asBlockPos()));
            }
        });
    }

    @GameTest(batch = UPRIGHT_TRAPDOOR_BATCH, templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 650)
    public static void villagerUsesUprightTrapdoorOnlyAtDoorwayPathNode(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(7, 2, 7));
        BlockPos doorway = start.east(3);
        BlockPos decoration = doorway.south().above();
        BlockPos target = start.east(7);
        ServerLevel level = helper.getLevel();
        rememberArea(level, start.east(2), 9);
        rememberArea(level, start.east(2).above(2), 9);
        prepareFlatArea(helper, start.east(2), 9, 5);

        // A walled yard has one path-node doorway. Its OPEN trapdoor stands
        // vertically across the passage, whereas the adjacent upright panel
        // is decorative and cannot serve as a traversal node.
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                if (Math.abs(x) != 3 && Math.abs(z) != 3) continue;
                if (x == 3 && z == 0) continue;
                for (int y = 0; y < 3; y++) {
                    level.setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(doorway, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.FACING, Direction.EAST)
                .setValue(TrapDoorBlock.OPEN, true), 3);
        level.setBlock(decoration, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.FACING, Direction.EAST)
                .setValue(TrapDoorBlock.OPEN, true), 3);

        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.7F, true);
        long started = level.getGameTime();
        boolean[] closedDoorway = {false};
        boolean[] crossedDoorway = {false};
        boolean[] reachedTarget = {false};
        Vec3[] lastPosition = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = level.getGameTime() - started;
            Vec3 position = villager.position();
            helper.assertTrue(position.distanceTo(lastPosition[0]) < 2.0D,
                    "upright trapdoor doorway was bypassed by teleporting");
            lastPosition[0] = position;
            helper.assertTrue(level.getBlockState(decoration).getValue(TrapDoorBlock.OPEN),
                    "villager toggled an upright decorative trapdoor outside its path node");
            boolean doorwayClosed = !level.getBlockState(doorway).getValue(TrapDoorBlock.OPEN);
            if (doorwayClosed && !closedDoorway[0]) {
                Path path = villager.getBrain().getMemory(MemoryModuleType.PATH).orElse(null);
                boolean inActiveTransition = path != null && !path.isDone()
                        && ((path.getPreviousNode() != null
                                && doorway.equals(path.getPreviousNode().asBlockPos()))
                            || doorway.equals(path.getNextNode().asBlockPos())
                            || (path.getNextNodeIndex() + 1 < path.getNodeCount()
                                && doorway.equals(path.getNode(path.getNextNodeIndex() + 1).asBlockPos())));
                helper.assertTrue(inActiveTransition,
                        "villager closed an upright trapdoor outside its current path nodes");
            }
            closedDoorway[0] |= doorwayClosed;
            crossedDoorway[0] |= position.x > doorway.getX() + 1.2D;
            reachedTarget[0] |= villager.blockPosition().closerThan(target, 1.5D);

            if (reachedTarget[0] && level.getBlockState(doorway).getValue(TrapDoorBlock.OPEN)) {
                helper.assertTrue(closedDoorway[0] && crossedDoorway[0],
                        "villager bypassed the upright doorway without operating its path node");
                helper.succeed();
            } else if (elapsed >= 600L) {
                helper.fail("villager failed to use its upright trapdoor doorway; pos=" + position
                        + ", doorwayClosed=" + closedDoorway[0]
                        + ", crossed=" + crossedDoorway[0]
                        + ", reached=" + reachedTarget[0]
                        + ", restored=" + level.getBlockState(doorway).getValue(TrapDoorBlock.OPEN)
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = DECORATIVE_GATE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 850)
    public static void villagerDoesNotSpamDecorativeGateOnUpsideDownStairAndLeaves(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(8, 1, 8));
        BlockPos wall = start.east(3);
        BlockPos target = start.east(7);
        BlockPos stair = wall.above();
        BlockPos gate = stair.above();
        rememberArea(helper.getLevel(), start.east(3), 12);
        prepareFlatArea(helper, start.east(3), 12, 5);

        // Keep the reported leaf, upside-down stair and raised gate arrangement.
        // Enclose the approach so the villager must exercise the gate to reach the target.
        for (int z = -4; z <= 4; z++) {
            BlockPos column = wall.offset(0, 0, z);
            helper.getLevel().setBlock(column, Blocks.ACACIA_PLANKS.defaultBlockState(), 3);
            helper.getLevel().setBlock(column.above(), Blocks.ACACIA_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.WEST)
                    .setValue(StairBlock.HALF, Half.TOP), 3);
            helper.getLevel().setBlock(column.above(2), z == 0
                    ? Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.WEST)
                    : Blocks.CHERRY_FENCE.defaultBlockState(), 3);
        }
        BlockPos leaf = stair.west().below();
        helper.getLevel().setBlock(leaf, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        for (int x = -2; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x != -2 && Math.abs(z) != 2) {
                    continue;
                }
                for (int y = 0; y < 4; y++) {
                    helper.getLevel().setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        helper.assertTrue(stair.equals(leaf.east().above()) && gate.equals(leaf.east().above(2)),
                "fixture must have leaf (x,y), upside-down stair (x+1,y+1), gate (x+1,y+2)");

        enableFenceGateMovementWithoutTeleporting();

        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.7F, true);
        long started = helper.getLevel().getGameTime();
        boolean[] lastOpen = {false};
        int[] gateTransitions = {0};
        boolean[] gateWasOpened = {false};
        boolean[] approachedGate = {false};
        Vec3[] lastPosition = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            Vec3 position = villager.position();
            helper.assertTrue(position.distanceTo(lastPosition[0]) < 2.0D,
                    "villager teleported rather than walking to its destination");
            lastPosition[0] = position;
            boolean open = helper.getLevel().getBlockState(gate).getValue(BlockStateProperties.OPEN);
            if (open != lastOpen[0]) {
                gateTransitions[0]++;
                lastOpen[0] = open;
                Path activePath = villager.getBrain().getMemory(MemoryModuleType.PATH).orElse(null);
                MCA.LOGGER.info("[MCA Decorative Gate GameTest] gateState={} transition={} villager={} previousNode={} nextNode={}",
                        open, gateTransitions[0], position,
                        activePath == null ? null : activePath.getPreviousNode(),
                        activePath == null || activePath.isDone() ? null : activePath.getNextNode());
            }
            gateWasOpened[0] |= open;
            approachedGate[0] |= Math.abs(position.x - gate.getX() - 0.5D) < 3.5D
                    && Math.abs(position.z - gate.getZ() - 0.5D) < 2.0D;
            helper.assertTrue(gateTransitions[0] <= 4,
                    "villager repeatedly toggled decorative gate without making progress: "
                            + gateTransitions[0] + " transitions at " + position
                            + ", path=" + villager.getNavigation().getPath());
            if (villager.blockPosition().closerThan(target, 2.0D)) {
                MCA.LOGGER.info("[MCA Decorative Gate GameTest] gateOpened={} transitions={} approached={} finalPos={}",
                        gateWasOpened[0], gateTransitions[0], approachedGate[0], position);
                helper.assertTrue(gateWasOpened[0], "villager reached target without exercising raised vanilla fence gate");
                helper.assertTrue(PathRequestDiagnostics.snapshot(villager).sinkRequests() > 0,
                        "villager reached destination without Brain pathfinding");
                helper.succeed();
            } else if (elapsed >= 800L) {
                helper.fail("villager stalled by decorative gate; pos=" + position
                        + ", approachedGate=" + approachedGate[0]
                        + ", toggles=" + gateTransitions[0]
                        + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = WALL_GATE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 4_000)
    public static void raisedGateBesideSandstoneWallsDoesNotSpamAcrossApproaches(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(10, 1, 10));
        BlockPos gate = base.above(2);
        rememberArea(level, base, 9);
        prepareFlatArea(helper, base, 9, 5);
        BlockState gateState = BuiltInRegistries.BLOCK.getOptional(
                Identifier.fromNamespaceAndPath("ecologics", "azalea_fence_gate"))
                .orElse(Blocks.OAK_FENCE_GATE).defaultBlockState()
                .setValue(FenceGateBlock.FACING, Direction.WEST);
        MCA.LOGGER.info("[MCA Wall Gate] testing block={}", BuiltInRegistries.BLOCK.getKey(gateState.getBlock()));
        for (int z = -4; z <= 4; z++) {
            for (int x = 0; x <= 5; x++) {
                level.setBlock(base.offset(x, 0, z), Blocks.ACACIA_PLANKS.defaultBlockState(), 3);
                level.setBlock(base.offset(x, 1, z), x == 0
                        ? Blocks.ACACIA_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST)
                                .setValue(StairBlock.HALF, Half.TOP)
                        : Blocks.ACACIA_PLANKS.defaultBlockState(), 3);
            }
            level.setBlock(base.west().offset(0, 0, z), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.PERSISTENT, true), 3);
            level.setBlock(gate.offset(0, 0, z), Math.abs(z) <= 1 ? gateState
                    : Blocks.RED_SANDSTONE_WALL.defaultBlockState(), 3);
        }
        enableFenceGateMovementWithoutTeleporting();

        int[] attempt = {0};
        int[] events = {0};
        int[] jumps = {0};
        long[] started = {0};
        boolean[] grounded = {true};
        VillagerEntityMCA[] current = {null};
        BlockPos[] destination = {base};
        double[] lateralOffsets = {-1.3D, -0.7D, 0.7D, 1.3D};
        DynamicGameEventListener<GameEventListener> listener = new DynamicGameEventListener<>(new GameEventListener() {
            public PositionSource getListenerSource() { return new BlockPositionSource(gate); }
            public int getListenerRadius() { return 16; }
            public boolean handleGameEvent(ServerLevel world, Holder<GameEvent> event, GameEvent.Context context, Vec3 source) {
                BlockPos pos = BlockPos.containing(source);
                if (current[0] != null && pos.getX() == gate.getX() && pos.getY() == gate.getY()
                        && Math.abs(pos.getZ() - gate.getZ()) <= 1
                        && (event == GameEvent.BLOCK_OPEN || event == GameEvent.BLOCK_CLOSE)) {
                    events[0]++;
                    MCA.LOGGER.info("[MCA Wall Gate] attempt={} event={} pos={} villager={} collision={} path={} states={} / {} / {}",
                            attempt[0], event.getRegisteredName(), pos, current[0].position(),
                            current[0].horizontalCollision, current[0].getNavigation().getPath(),
                            world.getBlockState(gate.north()), world.getBlockState(gate), world.getBlockState(gate.south()));
                }
                return false;
            }
        });
        listener.add(level);
        GATE_LISTENERS.add(listener);
        helper.onEachTick(() -> {
            if (current[0] == null) {
                if (attempt[0] == 8) {
                    helper.succeed();
                    return;
                }
                for (int z = -1; z <= 1; z++) {
                    level.setBlock(gate.offset(0, 0, z), gateState
                            .setValue(FenceGateBlock.IN_WALL, Math.abs(z) == 1), 3);
                }
                boolean fromPorch = attempt[0] >= 4;
                BlockPos start = fromPorch ? base.east(3).above(2) : base.west(3);
                destination[0] = fromPorch ? base.west(4) : base.east(4).above(2);
                events[0] = 0;
                jumps[0] = 0;
                grounded[0] = true;
                started[0] = level.getGameTime();
                current[0] = spawnAutonomousVillager(helper, start, destination[0], 0.7F, true);
                // Set the initial fixture position once, then leave all movement to the Brain.
                current[0].setPos(Vec3.atBottomCenterOf(start).add(0, 0, lateralOffsets[attempt[0] % 4]));
                return;
            }
            VillagerEntityMCA villager = current[0];
            if (grounded[0] && !villager.onGround() && villager.getDeltaMovement().y > 0) {
                jumps[0]++;
            }
            grounded[0] = villager.onGround();
            helper.assertTrue(events[0] <= 6, "repeated gate opening/closing; attempt=" + attempt[0]
                    + ", events=" + events[0] + ", jumps=" + jumps[0] + ", pos=" + villager.position());
            if (villager.position().distanceToSqr(Vec3.atBottomCenterOf(destination[0])) < 2.25D) {
                MCA.LOGGER.info("[MCA Wall Gate] reached attempt={} events={} jumps={} pos={}",
                        attempt[0], events[0], jumps[0], villager.position());
                villager.discard();
                VILLAGERS.remove(villager);
                current[0] = null;
                attempt[0]++;
            } else if (level.getGameTime() - started[0] >= 450) {
                helper.fail("wall/gate approach stalled; attempt=" + attempt[0] + ", events=" + events[0]
                        + ", jumps=" + jumps[0] + ", collision=" + villager.horizontalCollision
                        + ", pos=" + villager.position() + ", path=" + villager.getNavigation().getPath());
            }
        });
    }

    @GameTest(batch = SLOW_HEAD_GATE_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_200)
    public static void slowedVillagerKeepsHeadHeightGateOpenUntilItPasses(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(13, 1, 13));
        BlockPos feetAtGate = start.east(4);
        BlockPos gate = feetAtGate.above();
        BlockPos destination = start.east(9);
        rememberArea(level, start.east(4), 8);
        prepareFlatArea(helper, start.east(4), 8, 4);
        for (int z = -8; z <= 8; z++) {
            for (int y = 0; y < 3; y++) {
                BlockPos pos = feetAtGate.offset(0, y, z);
                if (z == 0 && y == 0) {
                    continue;
                }
                level.setBlock(pos, z == 0 && y == 1
                        ? Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.EAST)
                        : Blocks.STONE.defaultBlockState(), 3);
            }
        }
        level.setBlock(feetAtGate.west().below(), Blocks.HONEY_BLOCK.defaultBlockState(), 3);
        level.setBlock(feetAtGate.west(), Blocks.COBWEB.defaultBlockState(), 3);
        // Keep the web's path cost from sending the villager around the gate.
        // This is an ordinary walkable corridor, not an injected or held path.
        for (int x = -1; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x != -1 && x != 10 && z == 0) {
                    continue;
                }
                for (int y = 0; y < 3; y++) {
                    level.setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        enableFenceGateMovementWithoutTeleporting();
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, destination, 0.7F, true);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getTraits().removeTrait(Traits.TOUGH);
        villager.getTraits().removeTrait(Traits.WEAK);
        villager.getTraits().addTrait(Traits.ATHLETIC);
        villager.refreshDimensions();
        villager.updateAttributes();
        villager.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 1_200, 3));
        int[] opens = {0};
        int[] closesBeforeCrossing = {0};
        int[] headNodeTicks = {0};
        boolean[] passed = {false};
        boolean[] loggedPath = {false};
        String[] prematureCloseState = {null};
        DynamicGameEventListener<GameEventListener> listener = new DynamicGameEventListener<>(new GameEventListener() {
            public PositionSource getListenerSource() { return new BlockPositionSource(gate); }
            public int getListenerRadius() { return 16; }
            public boolean handleGameEvent(ServerLevel world, Holder<GameEvent> event, GameEvent.Context context, Vec3 source) {
                if (BlockPos.containing(source).equals(gate)) {
                    if (event == GameEvent.BLOCK_OPEN) {
                        opens[0]++;
                    } else if (event == GameEvent.BLOCK_CLOSE && villager.getX() < gate.getX()) {
                        closesBeforeCrossing[0]++;
                        if (prematureCloseState[0] == null) {
                            Path navigationPath = villager.getNavigation().getPath();
                            Path memoryPath = villager.getBrain().getMemory(MemoryModuleType.PATH).orElse(null);
                            prematureCloseState[0] = "time=" + world.getGameTime()
                                    + ", closingEntity=" + context.sourceEntity()
                                    + ", closingEntityId=" + (context.sourceEntity() == null ? null : context.sourceEntity().getUUID())
                                    + ", body=" + villager.getBoundingBox()
                                    + ", motion=" + villager.getDeltaMovement()
                                    + ", navPath=" + navigationPath
                                    + ", navPrevious=" + (navigationPath == null ? null : navigationPath.getPreviousNode())
                                    + ", navNext=" + (navigationPath == null || navigationPath.isDone() ? null : navigationPath.getNextNode())
                                    + ", memoryPath=" + memoryPath
                                    + ", memoryPrevious=" + (memoryPath == null ? null : memoryPath.getPreviousNode())
                                    + ", memoryNext=" + (memoryPath == null || memoryPath.isDone() ? null : memoryPath.getNextNode())
                                    + ", walkTarget=" + villager.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null)
                                    + ", doorsToClose=" + villager.getBrain().getMemory(MemoryModuleType.DOORS_TO_CLOSE).orElse(null);
                        }
                    }
                    if (event == GameEvent.BLOCK_OPEN || event == GameEvent.BLOCK_CLOSE) {
                        Path path = villager.getNavigation().getPath();
                        MCA.LOGGER.info("[MCA Slow Head Gate] event={} pos={} opens={} prematureCloses={} next={}",
                                event.getRegisteredName(), villager.position(), opens[0], closesBeforeCrossing[0],
                                path == null || path.isDone() ? null : path.getNextNode());
                    }
                }
                return false;
            }
        });
        listener.add(level);
        GATE_LISTENERS.add(listener);
        helper.onEachTick(() -> {
            Path path = villager.getNavigation().getPath();
            if (path != null && !loggedPath[0]) {
                loggedPath[0] = true;
                MCA.LOGGER.info("[MCA Slow Head Gate] natural path={}",
                        java.util.stream.IntStream.range(0, path.getNodeCount())
                                .mapToObj(i -> path.getNode(i).toString()).toList());
            }
            if (path != null && !path.isDone() && path.getNextNode().asBlockPos().equals(feetAtGate)) {
                headNodeTicks[0]++;
            }
            passed[0] |= villager.getX() > gate.getX() + 1.3D;
            helper.assertTrue(closesBeforeCrossing[0] == 0,
                    "head-height gate closed before the approaching villager reached it; opens=" + opens[0]
                            + ", closes=" + closesBeforeCrossing[0] + ", headNodeTicks=" + headNodeTicks[0]
                            + ", pos=" + villager.position() + ", firstClose=" + prematureCloseState[0]);
            if (opens[0] > 0 && !passed[0]) {
                helper.assertTrue(!villager.getNavigation().isStuck(),
                        "villager was incorrectly flagged as stuck while walking through the open head-height gate; pos="
                                + villager.position());
            }
            if (villager.position().distanceToSqr(Vec3.atBottomCenterOf(destination)) < 2.25D) {
                helper.assertTrue(passed[0] && opens[0] > 0 && headNodeTicks[0] > 0,
                        "fixture did not exercise an autonomous path beneath the gate; opens=" + opens[0]
                                + ", passed=" + passed[0] + ", headNodeTicks=" + headNodeTicks[0]);
                MCA.LOGGER.info("[MCA Slow Head Gate] arrived opens={} prematureCloses={} headNodeTicks={}",
                        opens[0], closesBeforeCrossing[0], headNodeTicks[0]);
                helper.succeed();
            }
        });
    }

    @GameTest(batch = SEGMENT_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_600)
    public static void brainWalksMultiplePartialSegmentsWithoutManualPathStart(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos target = start.east(100);
        rememberPath(helper.getLevel(), start, target);
        prepareFlatPath(helper, start, target);
        originalPathDistance = Config.getInstance().villagerPathfindingDistance;
        Config.getInstance().villagerPathfindingDistance = 48;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 1.0F, false);
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(8.0D);

        long started = helper.getLevel().getGameTime();
        boolean[] sawPartial = {false};
        boolean[] madePhysicalProgress = {false};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            Path path = villager.getNavigation().getPath();
            if (path != null && path.getEndNode() != null) {
                helper.assertTrue(path.getTarget().equals(target),
                        "partial segment changed the real HOME destination");
                sawPartial[0] |= !path.canReach();
            }
            madePhysicalProgress[0] |= villager.getX() > start.getX() + 30.0D;
            if (villager.blockPosition().closerThan(target, 2.0D)) {
                var searches = PathRequestDiagnostics.snapshot(villager);
                helper.assertTrue(sawPartial[0] && madePhysicalProgress[0],
                        "the test did not exercise real physical partial-segment continuation");
                helper.assertTrue(searches.sinkRequests() > 0 && searches.ordinarySearches() >= 2,
                        "Brain did not start the first path and chain later segments: " + searches);
                helper.succeed();
            }
            if (elapsed >= 1_500L) {
                helper.fail("Brain stopped between partial segments; pos=" + villager.blockPosition()
                        + ", path=" + path + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    @GameTest(batch = BOUNDED_DETOUR_BATCH, templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 1_100)
    public static void brainCompletesBoundedDetourAfterNearTargetPartial(GameTestHelper helper) {
        BlockPos center = helper.absolutePos(new BlockPos(40, 1, 40));
        BlockPos start = center.offset(-9, 0, 6);
        BlockPos target = center.offset(6, 0, -2);
        rememberArea(helper.getLevel(), center, 29);
        prepareFlatArea(helper, center, 29, 3);
        for (int z = -9; z <= 9; z++) {
            for (int y = 0; y < 3; y++) {
                helper.getLevel().setBlock(center.offset(1, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        BlockPos trapped = center.offset(10, 0, 0);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int y = 0; y < 3; y++) {
                    helper.getLevel().setBlock(trapped.offset(dx, y, dz), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }

        originalPathDistance = Config.getInstance().villagerPathfindingDistance;
        Config.getInstance().villagerPathfindingDistance = 48;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.9F, false);
        var followRange = villager.getAttribute(Attributes.FOLLOW_RANGE);
        followRange.removeModifier(Identifier.withDefaultNamespace("random_spawn_bonus"));
        followRange.setBaseValue(48.0D);
        helper.assertTrue(Math.abs(villager.getAttributeValue(Attributes.FOLLOW_RANGE) - 48.0D) < 1.0E-6D,
                "bounded-detour villager must have deterministic follow range");

        long started = helper.getLevel().getGameTime();
        boolean[] sawPartial = {false};
        boolean[] passedWallEnd = {false};
        Vec3[] previous = {villager.position()};
        helper.onEachTick(() -> {
            long elapsed = helper.getLevel().getGameTime() - started;
            Vec3 position = villager.position();
            helper.assertTrue(position.distanceTo(previous[0]) < 3.0D,
                    "bounded detour teleported instead of walking");
            previous[0] = position;
            Path path = villager.getNavigation().getPath();
            if (path != null && path.getEndNode() != null) {
                helper.assertTrue(path.getTarget().equals(target),
                        "bounded detour replaced the original HOME destination");
                sawPartial[0] |= !path.canReach();
            }
            passedWallEnd[0] |= Math.abs(position.z - center.getZ() - 0.5D) > 9.5D;
            if (villager.blockPosition().equals(target)) {
                var searches = PathRequestDiagnostics.snapshot(villager);
                helper.assertTrue(sawPartial[0] && passedWallEnd[0],
                        "test did not exercise physical progress through a bounded partial detour");
                helper.assertTrue(searches.sinkRequests() >= 1 && searches.ordinarySearches() >= 2,
                        "Brain did not autonomously continue the partial detour: " + searches);
                helper.succeed();
            }
            if (elapsed >= 1_000L) {
                helper.fail("bounded detour never reached HOME; position=" + villager.blockPosition()
                        + ", partial=" + sawPartial[0] + ", passedWallEnd=" + passedWallEnd[0]
                        + ", path=" + path + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    @GameTest(batch = FLANK_CROSSING_BATCH, templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 1_600)
    public static void brainCrossesLongWallAfterRejectingReturnToBlockedOrigin(GameTestHelper helper) {
        BlockPos start = helper.absolutePos(new BlockPos(65, 1, 65));
        BlockPos target = start.east(2);
        ServerLevel level = helper.getLevel();
        rememberArea(level, start, 61);
        prepareFlatArea(helper, start, 61, 3);
        for (int z = -55; z <= 55; z++) {
            for (int y = 0; y < 3; y++) {
                level.setBlock(start.offset(1, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        originalPathDistance = Config.getInstance().villagerPathfindingDistance;
        originalTeleportConfig = Config.getInstance().allowVillagerTeleporting;
        Config.getInstance().villagerPathfindingDistance = 32;
        Config.getInstance().allowVillagerTeleporting = false;
        VillagerEntityMCA villager = spawnAutonomousVillager(helper, start, target, 0.8F, false);
        var followRange = villager.getAttribute(Attributes.FOLLOW_RANGE);
        followRange.removeModifier(Identifier.withDefaultNamespace("random_spawn_bonus"));
        followRange.setBaseValue(48.0D);
        villager.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5D);
        MCAGroundPathNavigation navigation = (MCAGroundPathNavigation) villager.getNavigation();
        long began = level.getGameTime();
        boolean[] sawReturnPartial = {false};
        boolean[] sawCrossing = {false};
        Vec3[] previous = {villager.position()};
        helper.onEachTick(() -> {
            Vec3 position = villager.position();
            helper.assertTrue(position.distanceTo(previous[0]) < 3.0D, "long-wall journey teleported");
            previous[0] = position;
            double sideways = Math.abs(position.z - start.getZ() - 0.5D);
            Path path = navigation.getPath();
            if (!sawReturnPartial[0] && sideways >= 20.0D && position.x < start.getX() + 1.0D) {
                Path destinationProbe = navigation.probePath(target, 0);
                helper.assertTrue(MCAGroundPathNavigation.isUsefulPartialPath(destinationProbe, target)
                                && !MCAGroundPathNavigation.isUsefulPartialBeyondDetourOrigin(
                                        destinationProbe, start, target),
                        "long-wall fixture did not produce a useful partial returning toward its blocked origin");
                sawReturnPartial[0] = true;
            }
            if (path != null && !path.getTarget().equals(target)
                    && path.getTarget().getX() > start.getX() + 1 && sideways >= 40.0D) {
                sawCrossing[0] = true;
            }
            if (sawReturnPartial[0] && !sawCrossing[0]) {
                helper.assertTrue(sideways >= 12.0D,
                        "destination partial returned toward the blocked origin before crossing the wall");
            }
            if (villager.blockPosition().equals(target)) {
                helper.assertTrue(sawReturnPartial[0] && sawCrossing[0],
                        "journey did not exercise both the rejected partial and the bounded crossing");
                helper.succeed();
            }
            if (level.getGameTime() - began >= 1_500L) {
                helper.fail("long-wall crossing did not reach HOME; pos=" + position
                        + ", rejectedReturn=" + sawReturnPartial[0] + ", crossing=" + sawCrossing[0]
                        + ", path=" + path + ", searches=" + PathRequestDiagnostics.snapshot(villager));
            }
        });
    }

    private static VillagerEntityMCA spawnAutonomousVillager(GameTestHelper helper, BlockPos start,
                                                            BlockPos destination, float speed, boolean doors) {
        return spawnAutonomousVillager(helper, start, destination, speed, doors, false);
    }

    private static VillagerEntityMCA spawnAutonomousVillager(GameTestHelper helper, BlockPos start,
                                                             BlockPos destination, float speed, boolean doors,
                                                             boolean semanticBed) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0).withPosition(Vec3.atBottomCenterOf(start))
                .withName("Autonomous pathfinding probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        VILLAGERS.add(villager);
        villager.refreshBrain(helper.getLevel());
        villager.setOnGround(true);
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(24.0D);

        @SuppressWarnings("unchecked")
        Brain<VillagerEntityMCA> brain = (Brain<VillagerEntityMCA>) (Brain<?>) villager.getBrain();
        brain.stopAll(helper.getLevel(), villager);
        brain.removeAllBehaviors();
        if (doors) {
            GameTestBrain.addActivity(brain, Activity.CORE, 0, ImmutableList.of(new SmarterOpenDoorsTask()));
        }
        GameTestBrain.addActivity(brain, Activity.CORE, 1, ImmutableList.of(new WanderOrTeleportToTargetTask()));
        GameTestBrain.addActivity(brain, Activity.CORE, 2, ImmutableList.of(semanticBed
                ? ExtendedWalkTowardsTask.createWithFinalTarget(MemoryModuleType.HOME, speed, 0,
                    1_400, ignored -> false, ignored -> { },
                    (world, entity, pos) -> BedApproachTarget.create(world, pos.pos()))
                : ExtendedWalkTowardsTask.createWithoutPoiRelease(
                    MemoryModuleType.HOME, speed, 0, 1_400, ignored -> false, ignored -> { })));
        GameTestBrain.addActivity(brain, Activity.IDLE, 0, ImmutableList.of(new DoNothing(100, 100)));
        brain.setCoreActivities(ImmutableSet.of(Activity.CORE));
        brain.setDefaultActivity(Activity.IDLE);
        brain.setSchedule(GameTestBrain.fixedSchedule(Activity.IDLE));
        brain.setActiveActivityIfPossible(Activity.IDLE);
        brain.eraseMemory(MemoryModuleType.PATH);
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        brain.eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        brain.setMemory(MemoryModuleType.HOME,
                GlobalPos.of(helper.getLevel().dimension(), destination));
        return villager;
    }

    private static void rememberArea(ServerLevel level, BlockPos center, int radius) {
        BlockPos start = center.offset(-radius, 0, -radius);
        BlockPos end = center.offset(radius, 0, radius);
        rememberBlocks(level, start, end);
    }

    private static void rememberPath(ServerLevel level, BlockPos start, BlockPos destination) {
        rememberBlocks(level,
                new BlockPos(Math.min(start.getX(), destination.getX()) - 1, start.getY(), start.getZ() - 1),
                new BlockPos(Math.max(start.getX(), destination.getX()) + 1, start.getY(), start.getZ() + 1));
    }

    private static void rememberBlocks(ServerLevel level, BlockPos start, BlockPos end) {
        for (int x = start.getX(); x <= end.getX(); x++) {
            for (int z = start.getZ(); z <= end.getZ(); z++) {
                BlockPos foot = new BlockPos(x, start.getY(), z);
                for (int y = -1; y < 3; y++) {
                    BlockPos pos = foot.above(y);
                    ORIGINAL_BLOCKS.putIfAbsent(pos, level.getBlockState(pos));
                }
            }
        }
    }

    @AfterBatch(batch = BERRY_BRIDGE_BATCH)
    public static void cleanupBerryBridge(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = DETOUR_BATCH)
    public static void cleanupDetour(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = GATE_BATCH)
    public static void cleanupGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = ENCLOSED_GATE_BATCH)
    public static void cleanupEnclosedGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = ENCLOSED_RAISED_GATE_BATCH)
    public static void cleanupEnclosedRaisedGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = ENCLOSED_HATCH_BATCH)
    public static void cleanupEnclosedHatch(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = LADDER_HATCH_BATCH)
    public static void cleanupLadderHatch(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = UPRIGHT_TRAPDOOR_BATCH)
    public static void cleanupUprightTrapdoor(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = DECORATIVE_GATE_BATCH)
    public static void cleanupDecorativeGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = WALL_GATE_BATCH)
    public static void cleanupWallGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = SLOW_HEAD_GATE_BATCH)
    public static void cleanupSlowHeadGate(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = SEGMENT_BATCH)
    public static void cleanupSegments(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = BOUNDED_DETOUR_BATCH)
    public static void cleanupBoundedDetour(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = FLANK_CROSSING_BATCH)
    public static void cleanupFlankCrossing(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = LONG_CORRIDOR_BATCH)
    public static void cleanupLongCorridor(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = BED_CORRIDOR_BATCH)
    public static void cleanupBedCorridor(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = FLOWING_WATER_BATCH)
    public static void cleanupFlowingWater(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = DEEP_WATER_BATCH)
    public static void cleanupDeepWater(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = HOMELESS_SWIMMING_BATCH)
    public static void cleanupHomelessSwimming(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = WATER_FALL_BATCH)
    public static void cleanupWaterFall(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = QUEUED_WATER_FALL_BATCH)
    public static void cleanupQueuedBridgeRoute(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = SHELF_HOME_BATCH)
    public static void cleanupShelfHome(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = SHELF_FULL_BRAIN_BATCH)
    public static void cleanupShelfFullBrain(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = SHELF_NIGHT_BATCH)
    public static void cleanupShelfNight(ServerLevel level) {
        cleanup(level);
    }

    private static void enableFenceGateMovementWithoutTeleporting() {
        Config config = Config.getInstance();
        if (originalGateConfig == null) {
            originalGateConfig = config.villagersInteractWithFenceGates;
        }
        if (originalTeleportConfig == null) {
            originalTeleportConfig = config.allowVillagerTeleporting;
        }
        config.villagersInteractWithFenceGates = true;
        config.allowVillagerTeleporting = false;
    }

    private static void cleanup(ServerLevel level) {
        HOME_RESIDENTS.forEach(villager -> {
            if (villager.isSleeping()) villager.stopSleeping();
            villager.releasePoi(MemoryModuleType.HOME);
        });
        HOME_RESIDENTS.clear();
        if (originalShelfDayTime != null) {
            level.clockManager().setTotalTicks(level.dimensionType().defaultClock().orElseThrow(), originalShelfDayTime);
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME,
                    originalShelfDaylightCycle, level.getServer());
            originalShelfDayTime = null;
            originalShelfDaylightCycle = null;
        }
        GATE_LISTENERS.forEach(listener -> listener.remove(level));
        GATE_LISTENERS.clear();
        VILLAGERS.forEach(VillagerEntityMCA::discard);
        VILLAGERS.clear();
        ORIGINAL_BLOCKS.forEach((pos, state) -> level.setBlock(pos, state, 3));
        ORIGINAL_BLOCKS.clear();
        if (originalGateConfig != null) {
            Config.getInstance().villagersInteractWithFenceGates = originalGateConfig;
            originalGateConfig = null;
        }
        if (originalPathDistance != null) {
            Config.getInstance().villagerPathfindingDistance = originalPathDistance;
            originalPathDistance = null;
        }
        if (originalTeleportConfig != null) {
            Config.getInstance().allowVillagerTeleporting = originalTeleportConfig;
            originalTeleportConfig = null;
        }
    }
}
