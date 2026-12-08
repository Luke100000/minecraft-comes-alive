package net.conczin.mca.entity.ai.brain.tasks;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.EquipmentSet;
import net.conczin.mca.entity.ai.MCAMoveControl;
import net.conczin.mca.entity.ai.MCABodyRotationControl;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.RangedWeaponHelper;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.navigation.CombatEscapePositionTracker;
import net.conczin.mca.entity.ai.navigation.MultiTargetPositionTracker;
import net.conczin.mca.registry.ProfessionsMCA;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static net.conczin.mca.gametest.GameTestTerrain.prepareFlatArea;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class ArcherCombatMovementGameTests {
    private static final List<Entity> TEST_ENTITIES = new ArrayList<>();

    private ArcherCombatMovementGameTests() {
    }

    @GameTest(batch = "mca_archer_active_ranged_evasion", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void archerEvadesActiveSkeletonBeforeSkeletonReachesMeleeRange(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Skeleton skeleton = spawnSkeleton(helper, start.east(7), archer);
        archer.setNoAi(true);
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, skeleton);
        seedNearbyEnemies(archer, List.of(skeleton));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "active ranged skeleton inside evasion distance kept archer stationary");
        WalkTarget retreat = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(retreat != null && retreat.getTarget() instanceof CombatEscapePositionTracker,
                "ranged-threat evasion did not publish a navigable retreat");
        helper.assertTrue(retreat.getTarget().currentPosition().distanceToSqr(skeleton.position())
                        > archer.distanceToSqr(skeleton),
                "ranged-threat evasion route did not open distance from skeleton");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_passive_ranged_hold", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void archerDoesNotRetreatFromSkeletonThatIsNotAttacking(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Skeleton skeleton = spawnSkeleton(helper, start.east(12), archer);
        skeleton.setTarget(null);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, skeleton);
        seedNearbyEnemies(archer, List.of(skeleton));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "passive skeleton provoked unnecessary retreat instead of a stable firing position");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_active_ranged_navigation", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 180)
    public static void archerNavigationActuallyOpensDistanceFromActiveSkeleton(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 18);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Skeleton skeleton = spawnSkeleton(helper, start.east(7), archer);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, skeleton);
        seedNearbyEnemies(archer, List.of(skeleton));
        double startingDistance = archer.distanceTo(skeleton);
        Vec3 origin = archer.position();
        int[] ticks = {0};
        boolean[] sawRetreat = {false};
        helper.onEachTick(() -> {
            ticks[0]++;
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE) {
                sawRetreat[0] = true;
            }
            if (sawRetreat[0] && archer.position().distanceToSqr(origin) > 2.25D
                    && archer.distanceTo(skeleton) > startingDistance + 1.5D) {
                helper.succeed();
            } else if (ticks[0] >= 150) {
                helper.fail("ranged evasion published intent but never navigated away from the skeleton; state="
                        + RangedCombatState.current(archer).orElse(null)
                        + ", distance=" + archer.distanceTo(skeleton)
                        + ", navigationDone=" + archer.getNavigation().isDone());
            }
        });
    }

    @GameTest(batch = "mca_archer_explicit_threats", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void explicitPlayerTargetIsEscapeThreatWithoutGuardEnemyPriority(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        Player attacker = helper.makeMockPlayer(GameType.SURVIVAL);
        attacker.snapTo(start.getX() + 2.5D, start.getY(), start.getZ() + 0.5D);
        Player bystander = helper.makeMockPlayer(GameType.SURVIVAL);
        bystander.snapTo(start.getX() + 3.5D, start.getY(), start.getZ() + 0.5D);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, attacker);
        seedNearbyEnemies(archer, List.of(attacker, bystander));

        var context = RangedCombatPositioning.collectThreatContext(archer, attacker);
        helper.assertTrue(context.escapeThreats().contains(attacker),
                "explicit survival player ATTACK_TARGET was filtered by guard acquisition policy");
        helper.assertTrue(!context.escapeThreats().contains(bystander) && !context.hazards().contains(bystander),
                "unrelated player was admitted as a movement threat");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_real_player_retaliation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 260)
    public static void playerRetaliationDamageDrivesActualEmergencyEscape(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Player attacker = helper.makeMockPlayer(GameType.SURVIVAL);
        attacker.snapTo(start.getX() + 2.5D, start.getY(), start.getZ() + 0.5D);

        // The prior warnings are an input to the real hurt/retaliation path; do not
        // directly seed ATTACK_TARGET, which would bypass the behavior under test.
        archer.getBrain().setMemory(MemoryModuleTypeMCA.SMALL_BOUNTY, 1000);
        float healthBeforeAttack = archer.getHealth();
        archer.hurt(helper.getLevel().damageSources().playerAttack(attacker), 1.0F);
        helper.assertTrue(archer.getHealth() < healthBeforeAttack,
                "player retaliation fixture could not damage the guard");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == attacker,
                "the real warning/bounty retaliation path did not authorize the attacker");
        helper.assertTrue(RangedCombatPositioning.collectThreatContext(archer, attacker).escapeThreats().contains(attacker),
                "authorized player was not included in close escape threats");

        Vec3 origin = archer.position();
        double initialSpacing = archer.distanceTo(attacker);
        int[] ticks = {0};
        double[] maximumSpacing = {initialSpacing};
        double[] furthestProgressSquared = {0.0D};
        boolean[] sawEmergency = {false};
        helper.onEachTick(() -> {
            ticks[0]++;
            maximumSpacing[0] = Math.max(maximumSpacing[0], archer.distanceTo(attacker));
            furthestProgressSquared[0] = Math.max(furthestProgressSquared[0], archer.position().distanceToSqr(origin));
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE) {
                sawEmergency[0] = true;
                helper.assertTrue(!archer.isUsingItem(), "archer fired or drew its weapon during emergency retreat");
            }
            if (sawEmergency[0] && furthestProgressSquared[0] >= 9.0D
                    && maximumSpacing[0] >= initialSpacing + 3.0D) {
                helper.succeed();
            } else if (ticks[0] >= 230) {
                helper.fail("real player retaliation never produced sustained escape; state="
                        + RangedCombatState.current(archer) + ", distance=" + maximumSpacing[0]
                        + ", movementSqr=" + furthestProgressSquared[0]);
            }
        });
    }

    @GameTest(batch = "mca_archer_active_secondary_threats", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void secondaryMobOnlyHazardWhenActuallyTargetingArcher(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        Zombie target = spawnTarget(helper, start.east(5));
        Skeleton neutral = spawnSkeleton(helper, start.west(2), archer);
        neutral.setTarget(null);
        seedNearbyEnemies(archer, List.of(target, neutral));

        var context = RangedCombatPositioning.collectThreatContext(archer, target);
        helper.assertTrue(!context.hazards().contains(neutral) && !context.escapeThreats().contains(neutral),
                "a secondary mob without aggression toward the archer was treated as route hazard");

        neutral.setTarget(archer);
        context = RangedCombatPositioning.collectThreatContext(archer, target);
        helper.assertTrue(context.hazards().contains(neutral) && context.escapeThreats().contains(neutral),
                "secondary mob targeting the archer was excluded from route hazards");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_raised_route_preference", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void openRaisedLaneBeatsComparableFlatLane(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(14, 2, 14));
        prepareFlatArea(helper, start, 12);
        // A wide natural flat lane remains accessible while the northern lane climbs
        // ordinary one-block terrain; both have continuation beyond candidate radius.
        for (int z = -2; z >= -12; z--) {
            for (int x = -1; x <= 1; x++) {
                helper.getLevel().setBlock(start.offset(x, 0, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie threat = spawnTarget(helper, start.east(2));
        archer.setNoAi(true);
        var escape = RangedCombatPositioning.findGroupEscapeTarget(
                archer, List.of(threat), List.of(threat), 6.0D
        ).orElseThrow(() -> new AssertionError("no escape route in paired open lanes"));
        helper.assertTrue(escape.currentBlockPosition().getY() > start.getY(),
                "raised open lane lost to comparable flat lane; preferred=" + escape.currentBlockPosition());
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_raised_dead_end", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void raisedDeadEndLosesToContinuingFlatGround(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(14, 2, 14));
        prepareFlatArea(helper, start, 12);
        // Raised north corridor has exactly one entrance, while west remains open.
        for (int z = -2; z >= -5; z--) {
            for (int x = -1; x <= 1; x++) {
                helper.getLevel().setBlock(start.offset(x, 0, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int z = -1; z >= -6; z--) {
            for (int y = 0; y < 3; y++) {
                helper.getLevel().setBlock(start.offset(-2, y, z), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(2, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = -2; x <= 2; x++) {
            for (int y = 0; y < 3; y++) {
                helper.getLevel().setBlock(start.offset(x, y, -6), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie attacker = spawnTarget(helper, start.east(2));
        var escape = RangedCombatPositioning.findGroupEscapeTarget(
                archer, List.of(attacker), List.of(attacker), 6.0D
        ).orElseThrow(() -> new AssertionError("no flat escape found outside raised pocket"));
        helper.assertTrue(escape.currentBlockPosition().getY() <= start.getY(),
                "planner chose elevated dead end instead of continuing flat ground: " + escape.currentBlockPosition());
        helper.assertTrue(escape.currentBlockPosition().getX() < start.getX(),
                "planner chose sealed northern pocket rather than escaping west: " + escape.currentBlockPosition());
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_motion_axis", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void strafeClearanceMatchesActualLateralMotion(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 6);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.setUUID(new java.util.UUID(0L, 0L));
        Zombie target = spawnTarget(helper, start.south(5));

        for (float yaw : new float[]{0.0F, 90.0F, 180.0F, -90.0F}) {
            archer.setYRot(yaw);
            Vec3 targetPosition = archer.position().add(Vec3.directionFromRotation(0.0F, yaw).scale(5.0D));
            target.snapTo(targetPosition.x, targetPosition.y, targetPosition.z);
            archer.setDeltaMovement(Vec3.ZERO);
            ((MCAMoveControl) archer.getMoveControl()).strafe(0.0F, 1.0F, 0.5D);
            archer.getMoveControl().tick();
            archer.moveRelative(1.0F, new Vec3(archer.xxa, 0.0D, archer.zza));
            Vec3 lateralMotion = archer.getDeltaMovement().normalize();
            BlockPos blockedSide = BlockPos.containing(archer.position().add(lateralMotion.scale(2.0D)));
            setWallColumn(helper, blockedSide);

            helper.assertTrue(
                    RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of()) == -1.0F,
                    "strafe probe did not reject the actual positive lateral direction at yaw=" + yaw
                            + ", motion=" + lateralMotion
            );
            helper.getLevel().setBlock(blockedSide, Blocks.AIR.defaultBlockState(), 3);
            helper.getLevel().setBlock(blockedSide.above(), Blocks.AIR.defaultBlockState(), 3);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_firing_slit", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 260)
    public static void narrowFiringSlitKeepsVisibleTargetWhileShooting(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start.east(5), 14);
        for (int z = -8; z <= 8; z++) {
            if (z != 0) {
                setWallColumn(helper, start.offset(5, 0, z));
            }
        }
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        helper.assertTrue(archer.hasLineOfSight(target), "firing slit fixture must start with LOS");
        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            helper.assertTrue(archer.hasLineOfSight(target),
                    "archer voluntarily left the only firing lane; state=" + RangedCombatState.current(archer)
                            + ", pos=" + archer.position());
            if (ticks[0] >= 180) {
                helper.assertTrue(target.getHealth() < 200.0F, "holding the firing slit never produced a hit");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_sealed_corridor", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 300)
    public static void sealedCorridorHoldsPositionWhenNoFiringLaneExists(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16, 4);
        for (int x = -14; x <= 14; x++) {
            for (int y = 0; y < 4; y++) {
                helper.getLevel().setBlock(start.offset(x, y, -1), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, y, 1), Blocks.STONE.defaultBlockState(), 3);
            }
            helper.getLevel().setBlock(start.offset(x, 3, 0), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int y = 0; y < 3; y++) {
            helper.getLevel().setBlock(start.offset(8, y, 0), Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(start.offset(11, y, 0), Blocks.STONE.defaultBlockState(), 3);
        }
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            helper.assertTrue(state != RangedCombatState.KITE && state != RangedCombatState.EMERGENCY_FLEE,
                    "blind pursuit created its own retreat trigger in an unchanged corridor; pos=" + archer.position());
            helper.assertTrue(archer.position().distanceToSqr(Vec3.atBottomCenterOf(start)) <= 1.0D,
                    "no firing lane exists, but blind reposition pursuit moved the archer; pos=" + archer.position());
            if (ticks[0] >= 220) {
                helper.assertTrue(archer.distanceTo(target) >= 6.0D, "reposition entered the close retreat band");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_strafe_target_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void changingAttackTargetReleasesPreviousStrafeInput(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        prepareFlatArea(helper, start, 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.setOnGround(true);
        Zombie firstTarget = spawnTarget(helper, start.south(10));
        Zombie nextTarget = spawnTarget(helper, start.north(10));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, firstTarget);
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long time = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, time);
        for (int tick = 1; tick <= 22 && archer.xxa == 0.0F; tick++) {
            movement.tick(helper.getLevel(), archer, time + tick);
            archer.getMoveControl().tick();
        }
        helper.assertTrue(archer.xxa != 0.0F, "fixture did not start a strafe");

        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, nextTarget);
        movement.tick(helper.getLevel(), archer, time + 23);
        helper.assertTrue(archer.xxa == 0.0F, "target handoff left the old strafe input applied");
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "target handoff did not restart in HOLD");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_idle_combat_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void idleMovementDoesNotConvertCombatLookTargetIntoPursuit(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(
                MemoryModuleType.LOOK_TARGET,
                new net.minecraft.world.entity.ai.behavior.EntityTracker(target, true)
        );

        var idleMovement = VillagerTasksMCA.getIdlePackage(0.5F).stream()
                .map(com.mojang.datafixers.util.Pair::getSecond)
                .filter(task -> task instanceof net.minecraft.world.entity.ai.behavior.RunOne<?>)
                .findFirst()
                .orElseThrow();
        long time = helper.getLevel().getGameTime();

        helper.assertTrue(
                !idleMovement.tryStart(helper.getLevel(), archer, time),
                "idle movement started while combat owns LOOK_TARGET"
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isEmpty(),
                "idle movement converted combat LOOK_TARGET into pursuit"
        );

        archer.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        helper.assertTrue(
                idleMovement.tryStart(helper.getLevel(), archer, time + 1),
                "ordinary idle movement did not resume after combat ended"
        );
        idleMovement.doStop(helper.getLevel(), archer, time + 1);
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_rest_combat_ownership", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 60)
    public static void restWanderingCannotPreemptCombatMovement(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 6);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().eraseMemory(MemoryModuleType.HOME);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        var restMovement = VillagerTasksMCA.getRestPackage(0.5F).stream()
                .filter(entry -> entry.getFirst() == 5)
                .map(com.mojang.datafixers.util.Pair::getSecond)
                .findFirst()
                .orElseThrow();
        long time = helper.getLevel().getGameTime();
        restMovement.tryStart(helper.getLevel(), archer, time);
        helper.assertTrue(archer.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "rest movement issued an unrelated WALK_TARGET while the archer had an attack target");
        restMovement.doStop(helper.getLevel(), archer, time);

        archer.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        helper.assertTrue(restMovement.tryStart(helper.getLevel(), archer, time + 1),
                "normal rest movement did not resume after the attack target was removed");
        restMovement.doStop(helper.getLevel(), archer, time + 1);
        cleanupTestEntities();
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_sloped_alcove", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void slopedAlcoveRetreatDoesNotReturnIntoCloseRange(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos upperFloor = helper.absolutePos(new BlockPos(12, 6, 12));
        prepareFlatArea(helper, upperFloor.below(3), 18, 8);
        for (int x = -1; x <= 16; x++) {
            int floorHeight = Math.min(3, x + 2);
            for (int z = -16; z <= 16; z++) {
                for (int y = 0; y < floorHeight; y++) {
                    helper.getLevel().setBlock(upperFloor.offset(x, y - 3, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        BlockPos targetPos = upperFloor.east(5);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y <= 3; y++) {
                    if (x != 0 || z != 0 || y == 3) {
                        helper.getLevel().setBlock(targetPos.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
            }
        }
        VillagerEntityMCA archer = spawnArcher(helper, upperFloor.below());
        Zombie target = spawnTarget(helper, targetPos);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        boolean[] gainedSeparation = {false};
        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            double distance = archer.distanceTo(target);
            if (distance >= 7.0D) {
                gainedSeparation[0] = true;
            }
            helper.assertTrue(!gainedSeparation[0] || distance >= 6.0D,
                    "archer returned into close range after escaping the sloped alcove; state="
                            + RangedCombatState.current(archer) + ", pos=" + archer.position());
            if (ticks[0] >= 280) {
                helper.assertTrue(gainedSeparation[0], "sloped alcove escape never opened separation");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_multi_target_sink_completion", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void multiTargetSinkStopsAfterAlternateEndpointReached(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.setOnGround(true);

        BlockPos preferred = start.east(6);
        BlockPos alternate = start.north(4);
        for (int z = -10; z <= 10; z++) {
            setWallColumn(helper, start.offset(2, 0, z));
        }

        MultiTargetPositionTracker target = new MultiTargetPositionTracker() {
            private final Set<BlockPos> targets = Set.of(preferred, alternate);

            @Override
            public Set<BlockPos> getPathTargets(net.minecraft.world.entity.Mob mob) {
                return targets;
            }

            @Override
            public boolean isReached(net.minecraft.world.entity.Mob mob, int closeEnoughDistance) {
                return targets.stream().anyMatch(pos ->
                        pos.distManhattan(mob.blockPosition()) <= closeEnoughDistance);
            }

            @Override
            public Vec3 currentPosition() {
                return Vec3.atBottomCenterOf(preferred);
            }

            @Override
            public BlockPos currentBlockPosition() {
                return preferred;
            }

            @Override
            public boolean isVisibleBy(LivingEntity livingEntity) {
                return true;
            }
        };

        archer.getBrain().eraseMemory(MemoryModuleType.PATH);
        archer.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        var directPath = archer.getNavigation().createPath(target.getPathTargets(archer), 0);
        helper.assertTrue(directPath != null && directPath.canReach(),
                "fixture alternate endpoint was not vanilla-reachable");
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.5F, 0));
        WanderOrTeleportToTargetTask sink = new WanderOrTeleportToTargetTask();
        long gameTime = helper.getLevel().getGameTime();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, gameTime),
                "multi-target movement sink did not start");

        var path = archer.getNavigation().getPath();
        helper.assertTrue(path != null && path.canReach(), "multi-target sink did not create a reachable path");
        helper.assertTrue(!path.getTarget().equals(preferred),
                "fixture did not force vanilla to choose the alternate endpoint");

        archer.teleportTo(
                path.getTarget().getX() + 0.5D,
                path.getTarget().getY(),
                path.getTarget().getZ() + 0.5D
        );
        while (!path.isDone()) {
            path.advance();
        }
        sink.tickOrStop(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                !archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                "multi-target sink kept a completed alternate endpoint alive because preferred endpoint differed"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_blocked_side", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void blockedSideIsRejectedBeforeStrafe(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start, 4);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(0.0F);
        Zombie target = spawnTarget(helper, start.south(3));

        helper.getLevel().setBlock(start.east(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(start.east().above(), Blocks.STONE.defaultBlockState(), 3);

        helper.assertTrue(
                RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of()) == -1.0F,
                "strafe selection did not reject the blocked right side"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_move_control", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void sharedMoveControlOwnsVillagerMovement(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start, 3);
        VillagerEntityMCA archer = spawnArcher(helper, start);

        helper.assertTrue(
                archer.getMoveControl() instanceof MCAMoveControl,
                "MCA villager still uses a specialised archer move controller: " + archer.getMoveControl().getClass().getName()
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_brain_refresh_memories", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void refreshBrainPreservesLiveTransientMemories(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(6));
        WalkTarget walkTarget = new WalkTarget(new EntityTracker(target, false), 0.75F, 0);

        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.HIT_BY_PLAYER, target);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY, target);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE, RangedCombatState.REPOSITION);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, new EntityTracker(target, true));
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, walkTarget);

        archer.refreshBrain(helper.getLevel());

        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleTypeMCA.HIT_BY_PLAYER).orElse(null) == target,
                "refreshBrain dropped HIT_BY_PLAYER");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null) == target,
                "refreshBrain dropped NEAREST_GUARD_ENEMY");
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.REPOSITION,
                "refreshBrain dropped RANGED_COMBAT_STATE");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == target,
                "refreshBrain dropped ATTACK_TARGET");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).isPresent(),
                "refreshBrain dropped LOOK_TARGET");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isPresent(),
                "refreshBrain dropped WALK_TARGET");
        helper.succeed();
    }

    @GameTest(batch = "mca_guard_follow_combat", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void guardFollowPreservesActiveCombatTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(6));
        Player leader = helper.makeMockPlayer(GameType.SURVIVAL);
        leader.snapTo(start.getX() + 0.5D, start.getY(), start.getZ() + 2.5D);

        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, new EntityTracker(target, true));
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                new WalkTarget(new EntityTracker(target, false), 0.75F, 0));

        archer.getVillagerBrain().setMoveState(MoveState.FOLLOW, leader);

        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) == target,
                "FOLLOW dropped the active guard ATTACK_TARGET");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).isPresent(),
                "FOLLOW dropped the active guard LOOK_TARGET");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isPresent(),
                "FOLLOW dropped the active guard WALK_TARGET");
        helper.assertTrue(archer.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING).orElse(null) == leader,
                "FOLLOW did not retain PLAYER_FOLLOWING");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_bow_facing_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void bowDrawDoesNotOverrideNavigationFacing(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        BowTask<VillagerEntityMCA> bow = new BowTask<>(20, 24);
        long gameTime = helper.getLevel().getGameTime();
        bow.start(helper.getLevel(), archer, gameTime);
        bow.tick(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(archer.isUsingItem(), "bow fixture did not begin drawing");

        archer.setYRot(45.0F);
        bow.tick(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(
                Math.abs(Mth.wrapDegrees(archer.getYRot() - 45.0F)) < 1.0E-3F,
                "BowTask overrode locomotion yaw while drawing; actual=" + archer.getYRot()
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_speed", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void directStrafeUsesNormalCombatSpeedModifier(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        for (int tick = 1; tick <= 20; tick++) {
            movement.tick(helper.getLevel(), archer, gameTime + tick);
        }

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.STRAFE,
                "stable target did not enter STRAFE; state=" + RangedCombatState.current(archer).orElse(null)
        );
        helper.assertTrue(
                Math.abs(archer.getMoveControl().getSpeedModifier() - 0.5D) < 1.0E-6D,
                "direct STRAFE inherited vanilla's 0.25 speed modifier; actual=" + archer.getMoveControl().getSpeedModifier()
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_approach", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 180)
    public static void approachPublishesWalkAndRetainsLookTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos targetPos = start.east(18);
        prepareFlatArea(helper, start.east(9), 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH) {
                helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent(), "APPROACH did not publish WALK_TARGET");
                helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.LOOK_TARGET).isPresent(), "APPROACH lost LOOK_TARGET while pathing");
                helper.succeed();
                return;
            }
            if (ticks[0] >= 160) {
                helper.fail("archer never entered APPROACH; state=" + RangedCombatState.current(archer).orElse(null));
            }
        });
    }

    @GameTest(batch = "mca_archer_emergency", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void closeThreatPublishesAwayWalkTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(2, 2, 2));
        prepareFlatArea(helper, start, 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);
        double initialDistanceSquared = archer.distanceToSqr(target);

        helper.onEachTick(() -> {
            if (RangedCombatState.current(archer).orElse(null) != RangedCombatState.EMERGENCY_FLEE) {
                return;
            }
            net.minecraft.world.entity.ai.memory.WalkTarget walkTarget = archer.getBrain()
                    .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET)
                    .orElse(null);
            if (walkTarget == null) {
                return;
            }
            helper.assertTrue(
                    walkTarget.getTarget().currentPosition().distanceToSqr(target.position()) > initialDistanceSquared,
                    "EMERGENCY_FLEE did not publish a position farther from the close threat"
            );
            helper.assertTrue(
                    walkTarget.getTarget().currentPosition().distanceToSqr(target.position()) >= 36.0D,
                    "EMERGENCY_FLEE ignored its 6-block desired retreat distance"
            );
            helper.assertTrue(
                    Math.abs(walkTarget.getSpeedModifier() - 0.9F) < 1.0E-6F,
                    "EMERGENCY_FLEE did not use the shared retreat speed; actual=" + walkTarget.getSpeedModifier()
            );
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_emergency_group", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyEscapeCandidateOpensDistanceFromNearbyThreatGroup(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie eastThreat = spawnTarget(helper, start.east(2));
        Zombie westThreat = spawnTarget(helper, start.west(4));
        archer.setOnGround(true);

        double eastInitial = archer.distanceToSqr(eastThreat);
        double westInitial = archer.distanceToSqr(westThreat);
        var escapeTarget = RangedCombatPositioning.findEmergencyEscapeTarget(
                archer,
                List.of(eastThreat, westThreat),
                List.of(eastThreat, westThreat),
                6.0D
        ).orElseThrow(() -> new AssertionError("no emergency escape candidate found on an open flat area"));
        var path = archer.getNavigation().createPath(escapeTarget.getPathTargets(archer), 0);
        helper.assertTrue(path != null && path.canReach(), "vanilla navigation could not reach any emergency escape target");
        Vec3 destination = Vec3.atBottomCenterOf(path.getTarget());

        helper.assertTrue(destination.distanceToSqr(eastThreat.position()) > eastInitial,
                "emergency escape candidate moved closer to the east threat");
        helper.assertTrue(destination.distanceToSqr(westThreat.position()) > westInitial,
                "emergency escape candidate moved closer to the west threat");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_gate", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyEscapeCanRouteThroughClosedHandOperableGate(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie threat = spawnTarget(helper, start.east(3));
        archer.setOnGround(true);

        setWallColumn(helper, start.north());
        setWallColumn(helper, start.south());
        setWallColumn(helper, start.east());
        helper.getLevel().setBlock(start.west(), Blocks.OAK_FENCE_GATE.defaultBlockState(), 3);
        for (int offset = 1; offset <= 6; offset++) {
            setWallColumn(helper, start.west(offset).north());
            setWallColumn(helper, start.west(offset).south());
        }

        var escapeTarget = RangedCombatPositioning.findEmergencyEscapeTarget(
                archer, List.of(threat), List.of(threat), 6.0D
        ).orElseThrow(() -> new AssertionError("closed hand-operable gate hid the only escape lane"));
        var path = archer.getNavigation().createPath(escapeTarget.getPathTargets(archer), 0);

        helper.assertTrue(path != null && path.canReach(),
                "MCA navigation could not reach the escape lane through the closed gate");
        boolean routesPastGate = false;
        for (int index = 0; index < path.getNodeCount(); index++) {
            if (path.getNodePos(index).getX() < start.getX() - 1) {
                routesPastGate = true;
                break;
            }
        }
        helper.assertTrue(routesPastGate,
                "escape path stopped at the closed gate instead of routing through it: target=" + path.getTarget());
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_topology", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void escapeTargetSetRejectsDeadEndPocketForUpwardOnwardRoute(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 12, 4);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                helper.getLevel().setBlock(start.offset(x, -2, z), Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, 0, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        helper.getLevel().setBlock(start.below(), Blocks.STONE.defaultBlockState(), 3);

        // Ground-level west branch: a locally roomy 3x3 pocket whose only exit heads back toward the origin.
        for (int x = -1; x >= -5; x--) {
            helper.getLevel().setBlock(start.offset(x, -1, 0), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int x = -3; x >= -5; x--) {
            for (int z = -1; z <= 1; z++) {
                helper.getLevel().setBlock(start.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        BlockPos deadEnd = start.west(4);

        // North branch climbs one block, then opens only after the sampled escape point.
        for (int z = -1; z >= -3; z--) {
            helper.getLevel().setBlock(start.offset(0, -1, z), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int x = 0; x >= -8; x--) {
            helper.getLevel().setBlock(start.offset(x, 0, -4), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int z = -5; z >= -8; z--) {
            helper.getLevel().setBlock(start.offset(-5, 0, z), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int z = -3; z >= -1; z--) {
            helper.getLevel().setBlock(start.offset(-5, 0, z), Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(start.offset(-6, 0, z), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie threat = spawnTarget(helper, start.east(2));
        archer.setOnGround(true);

        helper.assertTrue(helper.getLevel().noCollision(archer,
                        archer.getBoundingBox().move(0.0D, 1.0D, -4.0D)),
                "topology fixture's raised route has leftover collision above its floor: "
                        + helper.getLevel().getBlockState(start.offset(0, 2, -4)));

        var escapeTarget = RangedCombatPositioning.findGroupEscapeTarget(
                archer,
                List.of(threat),
                List.of(threat),
                6.0D
        ).orElseThrow(() -> new AssertionError("no escape target found for topology fixture"));

        helper.assertTrue(
                !escapeTarget.getPathTargets(archer).contains(deadEnd),
                "escape target set retained the locally-open dead-end pocket instead of preferring onward space"
        );
        helper.assertTrue(
                escapeTarget.getPathTargets(archer).stream().anyMatch(pos -> pos.getY() > start.getY()),
                "escape target set did not retain the raised route with useful onward space"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_emergency_group_integration", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyFleePublishesEscapeFromNearbyThreatGroup(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie eastThreat = spawnTarget(helper, start.east(2));
        Zombie westThreat = spawnTarget(helper, start.west(4));
        westThreat.setTarget(archer);
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, eastThreat);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(eastThreat, westThreat));
        archer.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities(helper.getLevel(), archer, List.of(eastThreat, westThreat))
        );

        double eastInitial = archer.distanceToSqr(eastThreat);
        double westInitial = archer.distanceToSqr(westThreat);
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        helper.assertTrue(movement.tryStart(helper.getLevel(), archer, gameTime), "emergency group fixture could not start archer movement");
        movement.tickOrStop(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "close threat did not enter EMERGENCY_FLEE");
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "EMERGENCY_FLEE did not publish a group escape WALK_TARGET");
        Vec3 destination = walkTarget.getTarget().currentPosition();
        helper.assertTrue(destination.distanceToSqr(eastThreat.position()) > eastInitial,
                "EMERGENCY_FLEE group target moved closer to the east threat");
        helper.assertTrue(destination.distanceToSqr(westThreat.position()) > westInitial,
                "EMERGENCY_FLEE group target moved closer to the west threat");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_sweep", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void strafeRejectsSideBlockedJustBeyondOldEndpointProbe(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 6);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(0.0F);
        Zombie target = spawnTarget(helper, start.south(5));
        setWallColumn(helper, start.east(2));

        helper.assertTrue(
                RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of()) == -1.0F,
                "strafe selection accepted the side with less than 1.5 blocks of body clearance"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_combat_escape_no_random_fallback", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void combatEscapeDoesNotFallBackToRandomVanillaWaypoint(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.setOnGround(true);
        archer.getRandom().setSeed(0L);

        BlockPos preferred = start.west(8);
        CombatEscapePositionTracker target = new CombatEscapePositionTracker() {
            @Override
            public Set<BlockPos> getPathTargets(net.minecraft.world.entity.Mob mob) {
                return Set.of();
            }

            @Override
            public boolean isReached(net.minecraft.world.entity.Mob mob, int closeEnoughDistance) {
                return false;
            }

            @Override
            public Vec3 currentPosition() {
                return Vec3.atBottomCenterOf(preferred);
            }

            @Override
            public BlockPos currentBlockPosition() {
                return preferred;
            }

            @Override
            public boolean isVisibleBy(LivingEntity livingEntity) {
                return true;
            }
        };

        archer.getBrain().eraseMemory(MemoryModuleType.PATH);
        archer.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.9F, 0));
        WanderOrTeleportToTargetTask sink = new WanderOrTeleportToTargetTask();
        boolean started = sink.tryStart(helper.getLevel(), archer, helper.getLevel().getGameTime());

        helper.assertTrue(
                !started,
                "combat escape with no valid path targets started a random vanilla fallback path: "
                        + archer.getNavigation().getPath()
        );
        helper.assertTrue(
                !archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                "failed combat escape retained WALK_TARGET instead of yielding for a tactical retry"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_route_rejection", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void escapeNativePathRejectedWhenTacticalTrackerFindsHazard(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setOnGround(true);
        BlockPos destination = start.west(6);
        var baselinePath = archer.getNavigation().createPath(destination, 0);
        helper.assertTrue(baselinePath != null && baselinePath.canReach(),
                "route-rejection fixture has no native walkable path");

        CombatEscapePositionTracker target = new CombatEscapePositionTracker() {
            @Override
            public Set<BlockPos> getPathTargets(net.minecraft.world.entity.Mob mob) {
                return Set.of(destination);
            }

            @Override
            public boolean isPathSafe(net.minecraft.world.entity.Mob mob, net.minecraft.world.level.pathfinder.Path path) {
                return false;
            }

            @Override
            public boolean isReached(net.minecraft.world.entity.Mob mob, int closeEnoughDistance) {
                return false;
            }

            @Override
            public Vec3 currentPosition() {
                return Vec3.atBottomCenterOf(destination);
            }

            @Override
            public BlockPos currentBlockPosition() {
                return destination;
            }

            @Override
            public boolean isVisibleBy(LivingEntity entity) {
                return true;
            }
        };
        archer.getBrain().eraseMemory(MemoryModuleType.PATH);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.9F, 0));
        var sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(!sink.tryStart(helper.getLevel(), archer, helper.getLevel().getGameTime()),
                "sink started a native escape route rejected by its combat-owned tracker");
        helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                "failed escape route left a stale WALK_TARGET");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_ranked_path", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void escapeNativePathHonorsTacticalTierBeforeShortestPath(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setOnGround(true);
        BlockPos tactical = start.west(7);
        BlockPos shortPath = start.west(3);
        CombatEscapePositionTracker target = new CombatEscapePositionTracker() {
            @Override
            public Set<BlockPos> getPathTargets(net.minecraft.world.entity.Mob mob) {
                return Set.of(tactical, shortPath);
            }

            @Override
            public List<Set<BlockPos>> getRankedPathTargets(net.minecraft.world.entity.Mob mob) {
                return List.of(Set.of(tactical), Set.of(shortPath));
            }

            @Override
            public boolean isReached(net.minecraft.world.entity.Mob mob, int closeEnoughDistance) {
                return false;
            }

            @Override
            public Vec3 currentPosition() {
                return Vec3.atBottomCenterOf(tactical);
            }

            @Override
            public BlockPos currentBlockPosition() {
                return tactical;
            }

            @Override
            public boolean isVisibleBy(LivingEntity entity) {
                return true;
            }
        };
        archer.getBrain().eraseMemory(MemoryModuleType.PATH);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.9F, 0));
        var sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, helper.getLevel().getGameTime()),
                "ranked escape fixture could not acquire a native path");
        var path = archer.getNavigation().getPath();
        helper.assertTrue(path != null && path.getTarget().equals(tactical),
                "native shortest-path selection overrode tactical ranking: path=" + path);
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_route_revalidation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void pursuingAttackerDoesNotCancelStillUsefulEmergencyPath(GameTestHelper helper) {
        pursuingEmergencyPath(helper, true);
    }

    @GameTest(batch = "mca_archer_escape_route_revalidation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void pursuitBeforeFirstValidationKeepsUsefulEmergencyPath(GameTestHelper helper) {
        pursuingEmergencyPath(helper, false);
    }

    private static void pursuingEmergencyPath(GameTestHelper helper, boolean validateBeforePursuit) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie pursuer = spawnTarget(helper, start.east(2));
        archer.setNoAi(true);
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, pursuer);
        seedNearbyEnemies(archer, List.of(pursuer));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long time = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, time);
        movement.tick(helper.getLevel(), archer, time + 1);
        WalkTarget owned = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(owned.getTarget() instanceof CombatEscapePositionTracker,
                "fixture never published an emergency escape target");
        CombatEscapePositionTracker escape = (CombatEscapePositionTracker) owned.getTarget();
        var sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, time + 2),
                "fixture could not start the emergency escape route");
        var path = archer.getNavigation().getPath();
        helper.assertTrue(path != null && path.getNodeCount() >= 5
                        && archer.getBrain().getMemory(MemoryModuleType.PATH).orElse(null) == path,
                "fixture has no combat-owned native escape path with remaining nodes");
        helper.assertTrue(escape.isPathSafe(archer, path),
                "fixture's emergency route was not initially strictly safe");

        // Record the original threat set while the path is safe, then let that same
        // pursuer enter the escape corridor without introducing another attacker.
        if (validateBeforePursuit) {
            movement.tick(helper.getLevel(), archer, time + 3);
            helper.assertTrue(archer.getNavigation().getPath() == path,
                    "fixture lost its escape path before the pursuer moved");
        }
        Vec3 onRoute = path.getEntityPosAtNode(archer, Math.min(3, path.getNodeCount() - 2));
        pursuer.teleportTo(onRoute.x, onRoute.y, onRoute.z);
        helper.assertTrue(archer.distanceToSqr(pursuer) < 25.0D,
                "pursuer moved outside the emergency-retreat hysteresis band");
        helper.assertTrue(!escape.isPathSafe(archer, path),
                "moving pursuer did not invalidate strict corridor clearance");
        helper.assertTrue(escape.isDegradedEmergencyPathSafe(archer, path),
                "route no longer opens useful distance from the moving pursuer");

        movement.tick(helper.getLevel(), archer, time + 8);
        helper.assertTrue(archer.getNavigation().getPath() == path
                        && archer.getBrain().getMemory(MemoryModuleType.PATH).orElse(null) == path
                        && archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == owned,
                "unchanged pursuer caused the archer to discard a useful emergency escape route");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_route_revalidation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void movingAttackerInvalidatesOwnedEscapeWithoutRetainingUnsafePath(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setNoAi(true);
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long time = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, time);
        movement.tick(helper.getLevel(), archer, time + 1);
        WalkTarget owned = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(owned.getTarget() instanceof CombatEscapePositionTracker,
                "fixture never published a combat escape target");
        var sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, time + 2),
                "fixture could not start an initially safe native escape route");
        var path = archer.getNavigation().getPath();
        helper.assertTrue(path != null && path.getNodeCount() > 2,
                "fixture did not produce a usable route with remaining nodes");
        CombatEscapePositionTracker escape = (CombatEscapePositionTracker) owned.getTarget();

        Skeleton attacker = spawnSkeleton(helper, start.south(20), archer);
        Vec3 unsafe = path.getEntityPosAtNode(archer, Math.max(1, path.getNodeCount() / 2));
        attacker.teleportTo(unsafe.x, unsafe.y, unsafe.z);
        seedNearbyEnemies(archer, List.of(target, attacker));
        helper.assertTrue(RangedCombatPositioning.collectThreatContext(archer, target).escapeThreats().contains(attacker),
                "fixture attacker did not enter active escape-threat context");
        helper.assertTrue(!escape.isPathSafe(archer, path),
                "newly active attacker did not invalidate strict route clearance");
        helper.assertTrue(RangedCombatPositioning.isEscapePathSafe(archer, path,
                        RangedCombatPositioning.collectThreatContext(archer, target), true),
                "fixture did not exercise useful geometry despite the newly active attacker");
        helper.assertTrue(!escape.isDegradedEmergencyPathSafe(archer, path),
                "escape owner relaxed clearance for an attacker absent at route admission");

        for (int tick = 3; tick <= 9; tick++) {
            movement.tick(helper.getLevel(), archer, time + tick);
        }
        helper.assertTrue(archer.getNavigation().getPath() != path,
                "owned route continued through a newly active attacker without cancellation");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_nonattacker_route", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void nonAttackingMobOnEscapePathDoesNotCancelOwnedMovement(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setNoAi(true);
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long time = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, time);
        movement.tick(helper.getLevel(), archer, time + 1);
        WalkTarget owned = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(owned.getTarget() instanceof CombatEscapePositionTracker,
                "fixture did not publish an owned escape route");
        var sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, time + 2),
                "fixture did not start a native escape route");
        var path = archer.getNavigation().getPath();
        helper.assertTrue(path != null && path.getNodeCount() > 2,
                "fixture did not obtain usable native path nodes");

        Zombie bystander = spawnTarget(helper, start.south(10));
        Vec3 onRoute = path.getEntityPosAtNode(archer, Math.max(1, path.getNodeCount() / 2));
        bystander.teleportTo(onRoute.x, onRoute.y, onRoute.z);
        seedNearbyEnemies(archer, List.of(target, bystander));
        helper.assertTrue(!RangedCombatPositioning.collectThreatContext(archer, target).hazards().contains(bystander),
                "nonattacking mob was classified as an active hazard");

        for (int tick = 3; tick <= 10; tick++) {
            movement.tick(helper.getLevel(), archer, time + tick);
        }
        helper.assertTrue(archer.getNavigation().getPath() == path,
                "a nonattacking bystander caused an owned escape route to be cancelled");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_short_lane", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 160)
    public static void shortButImmediatelySafeStrafeLaneIsUsable(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 6);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(0.0F);
        Zombie target = spawnTarget(helper, start.south(10));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        setWallColumn(helper, start.east(2));
        setWallColumn(helper, start.west(2));

        helper.assertTrue(
                RangedCombatPositioning.findSafeStrafeLanding(archer, -1.0F, List.of()) != null
                        && RangedCombatPositioning.findSafeStrafeLanding(archer, 1.0F, List.of()) != null,
                "short-lane fixture must leave the immediate strafe step safe on both sides"
        );
        helper.assertTrue(
                RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of()) != 0.0F,
                "strafe selection rejected both immediately safe sides solely because neither had 1.5 blocks of clearance"
        );

        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        Vec3 origin = archer.position();
        int[] ticks = {0};
        int[] strafeTicks = {0};
        int[] cancellationTick = {-1};
        int[] firstDirection = {0};
        boolean[] sawStrafe = {false};
        boolean[] sawCancellation = {false};
        double[] maximumLateralTravel = {0.0D};

        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            maximumLateralTravel[0] = Math.max(
                    maximumLateralTravel[0],
                    Math.abs(archer.getX() - origin.x)
            );

            if (!sawStrafe[0]) {
                if (state == RangedCombatState.STRAFE) {
                    sawStrafe[0] = true;
                    strafeTicks[0] = 1;
                    firstDirection[0] = archer.xxa > 0.0F ? 1 : -1;
                } else if (ticks[0] >= 80) {
                    helper.fail("short but immediately safe lane never entered STRAFE; state=" + state);
                }
                return;
            }

            if (!sawCancellation[0]) {
                if (state == RangedCombatState.STRAFE) {
                    strafeTicks[0]++;
                    int direction = Math.abs(archer.xxa) < 1.0E-3F ? firstDirection[0] : archer.xxa > 0.0F ? 1 : -1;
                    helper.assertTrue(direction == firstDirection[0],
                            "short-lane STRAFE reversed direction inside one burst");
                    return;
                }

                helper.assertTrue(state == RangedCombatState.HOLD,
                        "short-lane STRAFE left the burst through an unexpected state: " + state);
                helper.assertTrue(maximumLateralTravel[0] > 0.1D,
                        "short-lane STRAFE selected a side but never produced lateral movement");
                helper.assertTrue(maximumLateralTravel[0] < 1.7D,
                        "short-lane STRAFE crossed into the blocking wall; lateralTravel="
                                + maximumLateralTravel[0]);
                sawCancellation[0] = true;
                cancellationTick[0] = ticks[0];
                return;
            }

            int sinceCancellation = ticks[0] - cancellationTick[0];
            if (sinceCancellation < 20) {
                helper.assertTrue(state != RangedCombatState.STRAFE,
                        "short-lane STRAFE restarted before the minimum cooldown at +"
                                + sinceCancellation + " ticks");
            } else {
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_strafe_hazard_side", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void strafePrefersSideFartherFromPassiveHazard(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(0.0F);
        Zombie target = spawnTarget(helper, start.south(9));
        Zombie eastHazard = spawnTarget(helper, start.east(7));

        float direction = RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of(eastHazard));
        helper.assertTrue(
                direction == -1.0F,
                "strafe did not prefer the side farther from the hazard: " + direction
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_stable_tie", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void equalStrafeSidesUseStableTieBreak(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(0.0F);
        Zombie target = spawnTarget(helper, start.south(9));

        float first = RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of());
        float second = RangedCombatPositioning.findBestStrafeDirection(archer, target, List.of());
        helper.assertTrue(
                first != 0.0F && first == second,
                "equal strafe sides did not produce a stable direction"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_passive_secondary", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void passiveSecondaryOutsideEmergencyDoesNotDriveRetreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie passive = spawnTarget(helper, start.north(5));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target, passive));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "passive secondary hostile incorrectly drove retreat"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_engaging_secondary", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void engagingSecondaryDoesDriveRetreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie engaging = spawnTarget(helper, start.north(5));
        engaging.setTarget(archer);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target, engaging));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "engaging secondary hostile did not drive kite spacing"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_vertical_threat_filter", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void elevatedAttackTargetDoesNotMaskSameLevelEscapeDriver(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie elevatedTarget = spawnTarget(helper, start.above(3));
        Zombie engaging = spawnTarget(helper, start.north(4));
        engaging.setTarget(archer);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, elevatedTarget);
        seedNearbyEnemies(archer, List.of(elevatedTarget, engaging));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "vertically irrelevant ATTACK_TARGET masked the same-level engaging threat"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_very_close_secondary", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void veryClosePassiveSecondaryDoesNotTriggerEmergency(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie passive = spawnTarget(helper, start.north(3));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target, passive));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "passive secondary inside emergency range incorrectly interrupted approach"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_occluded_attack_threat", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void occludedAttackTargetStillDrivesCloseRetreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        setWallColumn(helper, start.east());
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));
        seedVisibleEnemies(archer, List.of());

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "occluded ATTACK_TARGET stopped being a close escape driver"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_combat_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyFleeTakesOverAfterPreCombatMovementOwnerYields(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));

        var preCombatTarget = new net.minecraft.world.entity.ai.memory.WalkTarget(
                Vec3.atBottomCenterOf(start.east(10)),
                0.5F,
                0
        );
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, preCombatTarget);

        WanderOrTeleportToTargetTask sink = new WanderOrTeleportToTargetTask();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, helper.getLevel().getGameTime()),
                "fixture pre-combat movement owner did not start");
        var preCombatPath = archer.getBrain().getMemory(MemoryModuleType.PATH).orElse(null);
        helper.assertTrue(preCombatPath != null && preCombatPath.canReach(),
                "fixture pre-combat movement owner did not create a reachable path");

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "close threat did not enter EMERGENCY_FLEE"
        );
        var currentTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(
                currentTarget == null && archer.getBrain().getMemory(MemoryModuleType.PATH).orElse(null) == preCombatPath,
                "combat acquisition did not release the ordinary stroll intent while leaving its PATH to the sink"
        );

        sink.tickOrStop(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                "pre-combat movement owner did not yield its WALK_TARGET to EMERGENCY_FLEE");
        helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.PATH),
                "pre-combat movement owner did not release its PATH to EMERGENCY_FLEE");

        movement.tick(helper.getLevel(), archer, gameTime + 3);
        var emergencyTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(emergencyTarget != null && emergencyTarget != preCombatTarget,
                "EMERGENCY_FLEE did not publish an escape target after the previous owner yielded");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hold_active_sink", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void combatHoldReleasesActiveOrdinaryStrollAfterSinkYields(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        WalkTarget stroll = new WalkTarget(Vec3.atBottomCenterOf(start.west(8)), 0.5F, 0);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, stroll);
        WanderOrTeleportToTargetTask sink = new WanderOrTeleportToTargetTask();
        long gameTime = helper.getLevel().getGameTime();
        helper.assertTrue(sink.tryStart(helper.getLevel(), archer, gameTime), "ordinary stroll did not start");
        helper.assertTrue(archer.getBrain().hasMemoryValue(MemoryModuleType.PATH), "ordinary stroll has no owned PATH");

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "visible in-range target should enter HOLD");
        helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)
                        && archer.getBrain().hasMemoryValue(MemoryModuleType.PATH),
                "combat did not release the stroll intent while leaving its PATH for the active sink to stop");

        sink.tickOrStop(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)
                        && !archer.getBrain().hasMemoryValue(MemoryModuleType.PATH),
                "ordinary stroll continued navigating after combat HOLD requested its release");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_foreign_walk_target", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void holdTransitionPreservesForeignWalkTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "fixture did not enter APPROACH before ownership handoff"
        );

        target.snapTo(start.getX() + 10.5D, start.getY(), start.getZ() + 0.5D);
        WalkTarget foreignWalkTarget = new WalkTarget(Vec3.atBottomCenterOf(start.north(6)), 0.4F, 0);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, foreignWalkTarget);

        movement.tick(helper.getLevel(), archer, gameTime + 2);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "in-range target did not transition combat movement to HOLD"
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == foreignWalkTarget,
                "HOLD transition erased a WALK_TARGET owned by another behavior"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_emergency_occluded_target", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyFleeStillEscapesOccludedAttackTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        for (int y = 0; y <= 3; y++) {
            helper.getLevel().setBlock(start.east().above(y), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(target));

        double initialDistanceSquared = archer.distanceToSqr(target);
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "occluded close attack target did not enter EMERGENCY_FLEE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "occluded close attack target left EMERGENCY_FLEE without an escape WALK_TARGET");
        helper.assertTrue(
                walkTarget.getTarget().currentPosition().distanceToSqr(target.position()) > initialDistanceSquared,
                "occluded close attack target produced an escape target that did not open distance"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_crowd_escape", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 220)
    public static void emergencyFleeChoosesOpenSideAgainstLargeThreatGroup(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 18);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        List<Zombie> threats = List.of(
                spawnTarget(helper, start.west(2)),
                spawnTarget(helper, start.west(4).north(2)),
                spawnTarget(helper, start.west(4).south(2)),
                spawnTarget(helper, start.north(3)),
                spawnTarget(helper, start.south(3)),
                spawnTarget(helper, start.west(6).north(5)),
                spawnTarget(helper, start.west(6).south(5)),
                spawnTarget(helper, start.north(6).west(2)),
                spawnTarget(helper, start.south(6).west(2)),
                spawnTarget(helper, start.west(8))
        );
        Zombie attackTarget = threats.getFirst();
        threats.forEach(threat -> threat.setTarget(archer));
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, attackTarget);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(threats));
        archer.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities(helper.getLevel(), archer, List.copyOf(threats))
        );
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        Vec3 origin = archer.position();
        double initialMinimumDistanceSquared = minimumDistanceSquared(origin, threats);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "large threat group did not trigger EMERGENCY_FLEE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "large threat group did not produce a group-aware escape target");
        Vec3 destination = walkTarget.getTarget().currentPosition();
        helper.assertTrue(
                destination.x > origin.x + 0.5D,
                "crowded EMERGENCY_FLEE target did not choose the open east side: destination=" + destination
        );
        helper.assertTrue(
                minimumDistanceSquared(destination, threats) > initialMinimumDistanceSquared,
                "crowded EMERGENCY_FLEE target did not improve minimum group spacing"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_crowd_natural_movement", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 260)
    public static void crowdedRetreatDoesNotThrashOrReverseRepeatedly(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 18);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        List<Zombie> threats = List.of(
                spawnTarget(helper, start.west(2)),
                spawnTarget(helper, start.west(4).north(2)),
                spawnTarget(helper, start.west(4).south(2)),
                spawnTarget(helper, start.north(3)),
                spawnTarget(helper, start.south(3)),
                spawnTarget(helper, start.west(6).north(5)),
                spawnTarget(helper, start.west(6).south(5)),
                spawnTarget(helper, start.north(6).west(2)),
                spawnTarget(helper, start.south(6).west(2)),
                spawnTarget(helper, start.west(8)),
                spawnTarget(helper, start.north(8).west(4)),
                spawnTarget(helper, start.south(8).west(4))
        );
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, threats.getFirst());

        Vec3 origin = archer.position();
        double initialMinimumDistanceSquared = minimumDistanceSquared(origin, threats);
        Vec3[] lastPosition = {origin};
        Vec3[] lastMeaningfulDirection = {null};
        Vec3[] lastPublishedDestination = {null};
        RangedCombatState[] previousState = {null};
        int[] ticks = {0};
        int[] meaningfulMotionSamples = {0};
        int[] majorMotionReversals = {0};
        int[] destinationChanges = {0};
        int[] emergencyTicks = {0};
        int[] emergencyDrawStarts = {0};
        double[] emergencyEpisodeStartMinimumDistanceSquared = {Double.NaN};
        double[] bestCompletedEmergencySpacingGain = {Double.NEGATIVE_INFINITY};

        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (state == RangedCombatState.EMERGENCY_FLEE) {
                if (previousState[0] != RangedCombatState.EMERGENCY_FLEE) {
                    emergencyEpisodeStartMinimumDistanceSquared[0] = minimumDistanceSquared(archer.position(), threats);
                }
                emergencyTicks[0]++;
                if (archer.isUsingItem() && archer.getTicksUsingItem() <= 1) {
                    emergencyDrawStarts[0]++;
                }

                var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
                if (walkTarget != null) {
                    Vec3 destination = walkTarget.getTarget().currentPosition();
                    if (lastPublishedDestination[0] != null
                            && destination.distanceToSqr(lastPublishedDestination[0]) > 1.0D) {
                        destinationChanges[0]++;
                    }
                    lastPublishedDestination[0] = destination;
                }
            } else if (previousState[0] == RangedCombatState.EMERGENCY_FLEE
                    && !Double.isNaN(emergencyEpisodeStartMinimumDistanceSquared[0])) {
                double completedEpisodeGain = minimumDistanceSquared(archer.position(), threats)
                        - emergencyEpisodeStartMinimumDistanceSquared[0];
                bestCompletedEmergencySpacingGain[0] = Math.max(
                        bestCompletedEmergencySpacingGain[0],
                        completedEpisodeGain
                );
                emergencyEpisodeStartMinimumDistanceSquared[0] = Double.NaN;
            }
            previousState[0] = state;

            Vec3 position = archer.position();
            Vec3 motion = position.subtract(lastPosition[0]).multiply(1.0D, 0.0D, 1.0D);
            lastPosition[0] = position;
            if (motion.lengthSqr() > 0.0025D) {
                Vec3 direction = motion.normalize();
                meaningfulMotionSamples[0]++;
                if (lastMeaningfulDirection[0] != null && direction.dot(lastMeaningfulDirection[0]) < -0.5D) {
                    majorMotionReversals[0]++;
                }
                lastMeaningfulDirection[0] = direction;
            }

            if (ticks[0] >= 140) {
                helper.assertTrue(emergencyTicks[0] >= 10,
                        "crowd fixture produced too little EMERGENCY_FLEE time: " + emergencyTicks[0]);
                helper.assertTrue(meaningfulMotionSamples[0] >= 10,
                        "crowd fixture produced too little physical movement: " + meaningfulMotionSamples[0]);
                helper.assertTrue(majorMotionReversals[0] <= 2,
                        "crowded retreat repeatedly reversed direction: " + majorMotionReversals[0]);
                helper.assertTrue(destinationChanges[0] <= 4,
                        "crowded retreat thrashed WALK_TARGET destinations: " + destinationChanges[0]);
                helper.assertTrue(emergencyDrawStarts[0] == 0,
                        "archer started a new draw during EMERGENCY_FLEE " + emergencyDrawStarts[0] + " times");
                helper.assertTrue(archer.position().distanceToSqr(origin) > 4.0D,
                        "crowded retreat did not make sustained physical progress: origin=" + origin + ", pos=" + archer.position());
                helper.assertTrue(bestCompletedEmergencySpacingGain[0] > 1.0D,
                        "no completed EMERGENCY_FLEE episode improved minimum crowd spacing: bestGain="
                                + bestCompletedEmergencySpacingGain[0]);
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_nearest_threat", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void nearestVisibleThreatControlsRetreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(5, 2, 5));
        prepareFlatArea(helper, start.east(5), 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie attackTarget = spawnTarget(helper, start.east(10));
        Zombie closeThreat = spawnTarget(helper, start.north(4));
        closeThreat.setTarget(archer);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, attackTarget);
        seedNearbyEnemies(archer, List.of(closeThreat, attackTarget));
        double initialCloseDistanceSquared = archer.distanceToSqr(closeThreat);

        helper.onEachTick(() -> {
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (state != RangedCombatState.KITE && state != RangedCombatState.EMERGENCY_FLEE) {
                return;
            }
            net.minecraft.world.entity.ai.memory.WalkTarget walkTarget = archer.getBrain()
                    .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET)
                    .orElse(null);
            if (walkTarget == null) {
                return;
            }
            double destinationDistanceSquared = walkTarget.getTarget().currentPosition().distanceToSqr(closeThreat.position());
            helper.assertTrue(
                    destinationDistanceSquared > initialCloseDistanceSquared,
                    "retreat destination did not open distance from physically nearest threat: initial="
                            + initialCloseDistanceSquared + ", destination=" + destinationDistanceSquared
            );
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_kite_group_escape", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void kiteRetreatDoesNotCloseOnNearbyThreatGroup(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie attackTarget = spawnTarget(helper, start.east(10));
        Zombie eastThreat = spawnTarget(helper, start.east(5));
        Zombie westThreat = spawnTarget(helper, start.west(5));
        archer.setOnGround(true);
        eastThreat.setTarget(archer);
        westThreat.setTarget(archer);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, attackTarget);
        archer.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities(
                        helper.getLevel(), archer,
                        List.of(eastThreat, westThreat, attackTarget)
                )
        );
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(eastThreat, westThreat, attackTarget));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "two-sided threat fixture did not enter KITE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "KITE did not publish a retreat WALK_TARGET");
        Vec3 destination = walkTarget.getTarget().currentPosition();
        helper.assertTrue(
                destination.distanceToSqr(eastThreat.position()) > archer.distanceToSqr(eastThreat),
                "KITE retreat closed on east threat: destination=" + destination
        );
        helper.assertTrue(
                destination.distanceToSqr(westThreat.position()) > archer.distanceToSqr(westThreat),
                "KITE retreat closed on west threat: destination=" + destination
        );
        helper.succeed();
    }

    @AfterBatch(batch = "mca_archer_kite_group_escape")
    public static void cleanupKiteGroupEscapeBatch(ServerLevel level) {
        cleanupTestEntities();
    }

    @GameTest(batch = "mca_archer_kite_group_fallback", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void kiteDoesNotUseEmergencyFallbackThatClosesOnAnotherThreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie eastThreat = spawnTarget(helper, start.east(5));
        Zombie westThreat = spawnTarget(helper, start.west(10));
        Zombie northThreat = spawnTarget(helper, start.north(10));
        Zombie southThreat = spawnTarget(helper, start.south(10));
        List<Zombie> threats = List.of(eastThreat, westThreat, northThreat, southThreat);
        for (Zombie threat : threats) {
            threat.setTarget(archer);
        }
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, eastThreat);
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(threats));
        archer.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities(helper.getLevel(), archer, List.copyOf(threats))
        );

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "surrounded fallback fixture did not enter KITE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walkTarget != null) {
            Vec3 origin = archer.position();
            Vec3 destination = walkTarget.getTarget().currentPosition();
            for (Zombie threat : threats) {
                double requiredDistance = Math.min(origin.distanceTo(threat.position()), 6.0D);
                helper.assertTrue(
                        destination.distanceTo(threat.position()) + 1.0E-6D >= requiredDistance,
                        "KITE violated active-attacker clearance: threat=" + threat.position()
                                + ", required=" + requiredDistance + ", destination=" + destination
                );
            }
            helper.assertTrue(
                    destination.distanceToSqr(eastThreat.position()) > origin.distanceToSqr(eastThreat.position()),
                    "KITE did not open distance from its active attack target: destination=" + destination
            );
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_passive_hazard_escape", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void retreatOpensFromDriverWithoutCuttingTowardPassiveHazard(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie driver = spawnTarget(helper, start.east(2));
        Zombie passive = spawnTarget(helper, start.west(6));
        archer.setOnGround(true);
        double passiveStart = archer.distanceTo(passive);

        var escapeTarget = RangedCombatPositioning.findEmergencyEscapeTarget(
                archer,
                List.of(driver),
                List.of(driver, passive),
                6.0D
        ).orElseThrow();
        var path = archer.getNavigation().createPath(escapeTarget.getPathTargets(archer), 0);
        helper.assertTrue(path != null && path.canReach(), "escape target set was not reachable by vanilla navigation");
        Vec3 destination = Vec3.atBottomCenterOf(path.getTarget());

        helper.assertTrue(
                destination.distanceTo(driver.position()) > archer.distanceTo(driver),
                "escape did not open distance from the driver"
        );
        helper.assertTrue(
                destination.distanceTo(passive.position()) >= Math.min(passiveStart, 6.0D),
                "escape cut into passive hazard clearance"
        );
        for (int index = 0; index < path.getNodeCount(); index++) {
            Vec3 nodePosition = path.getEntityPosAtNode(archer, index);
            helper.assertTrue(
                    nodePosition.distanceTo(passive.position()) + 1.0E-6D >= Math.min(passiveStart, 6.0D),
                    "vanilla escape path cut through passive hazard clearance at " + nodePosition
            );
            helper.assertTrue(
                    nodePosition.distanceTo(driver.position()) + 1.0E-6D >= archer.distanceTo(driver),
                    "vanilla escape path initially closed on the escape driver at " + nodePosition
            );
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hazard_approach", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void approachCandidateRoutesAroundSecondaryHazard(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie passive = spawnTarget(helper, start.east(6));
        archer.setOnGround(true);

        Vec3 destination = RangedCombatPositioning.findApproachPosition(
                archer,
                target,
                List.of(passive)
        ).orElseThrow(() -> new AssertionError("no detour waypoint found on open terrain"));

        helper.assertTrue(
                destination.distanceTo(passive.position()) >= archer.distanceTo(passive),
                "approach waypoint entered the secondary hostile's safety bubble"
        );
        helper.assertTrue(
                Math.abs(destination.z - archer.getZ()) >= 1.0D,
                "approach waypoint did not route laterally around the hostile"
        );
        var path = archer.getNavigation().createPath(BlockPos.containing(destination), 0);
        helper.assertTrue(path != null && path.canReach(), "approach waypoint was not reachable by vanilla navigation");
        double requiredClearance = archer.distanceTo(passive);
        for (int index = 0; index < path.getNodeCount(); index++) {
            Vec3 nodePosition = path.getEntityPosAtNode(archer, index);
            helper.assertTrue(
                    nodePosition.distanceTo(passive.position()) + 1.0E-6D >= requiredClearance,
                    "vanilla approach path cut through secondary-hazard clearance at " + nodePosition
            );
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_inside_hazard", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void approachCandidateInsideHazardBubbleDoesNotMoveCloser(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie passive = spawnTarget(helper, start.north(4));
        archer.setOnGround(true);
        double current = archer.distanceTo(passive);

        Vec3 destination = RangedCombatPositioning.findApproachPosition(
                archer,
                target,
                List.of(passive)
        ).orElseThrow();

        helper.assertTrue(
                destination.distanceTo(passive.position()) >= current,
                "approach moved closer while already inside a passive hazard bubble"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hazard_ring", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void blockedByHazardRingDoesNotFallBackToDirectApproach(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(14, 2, 14));
        prepareFlatArea(helper, start, 22);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        List<Zombie> hazards = List.of(
                spawnTarget(helper, start.north(6)),
                spawnTarget(helper, start.south(6)),
                spawnTarget(helper, start.east(6)),
                spawnTarget(helper, start.west(6))
        );
        hazards.forEach(hazard -> hazard.setTarget(archer));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        List<LivingEntity> all = new ArrayList<>(hazards);
        all.add(target);
        seedNearbyEnemies(archer, all);

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "hazard ring unexpectedly changed tactical state"
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isEmpty(),
                "no-safe-waypoint case fell back to a direct target WALK_TARGET"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hazard_removed", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 160)
    public static void removedSecondaryHazardReturnsToDirectApproach(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        Zombie passive = spawnTarget(helper, start.east(6));
        passive.setTarget(archer);
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target, passive));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);

        WalkTarget detour = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(
                detour.getTarget().currentPosition().distanceToSqr(target.position()) > 0.01D,
                "secondary hazard did not produce a positional detour waypoint"
        );

        passive.discard();
        seedNearbyEnemies(archer, List.of(target));
        archer.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);

        for (int tick = 2; tick <= 25; tick++) {
            movement.tick(helper.getLevel(), archer, now + tick);
        }

        WalkTarget direct = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(
                direct.getTarget().currentPosition().distanceToSqr(target.position()) < 0.01D,
                "archer did not resume direct approach after the secondary hazard disappeared"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_kite_step_candidate", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void groupEscapeCanChooseOneBlockHigherGround(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 12, 4);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                helper.getLevel().setBlock(start.offset(x, -2, z), Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        helper.getLevel().setBlock(start.below(), Blocks.STONE.defaultBlockState(), 3);
        for (int x = -1; x >= -10; x--) {
            helper.getLevel().setBlock(start.offset(x, 0, 0), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie threat = spawnTarget(helper, start.east(5));
        helper.getLevel().setBlock(threat.blockPosition().below(), Blocks.STONE.defaultBlockState(), 3);
        archer.setOnGround(true);

        helper.assertTrue(helper.getLevel().noCollision(archer,
                        archer.getBoundingBox().move(-1.0D, 1.0D, 0.0D)),
                "raised-lane fixture has leftover collision above its first step: "
                        + helper.getLevel().getBlockState(start.offset(-1, 2, 0)));

        var escapeTarget = RangedCombatPositioning.findGroupEscapeTarget(
                        archer,
                        List.of(threat),
                        List.of(threat),
                        9.0D
                )
                .orElseThrow(() -> new AssertionError("group escape rejected the only safe one-block-higher lane"));
        var path = archer.getNavigation().createPath(escapeTarget.getPathTargets(archer), 0);
        helper.assertTrue(path != null && path.canReach(), "vanilla navigation could not reach the raised escape lane");
        Vec3 destination = Vec3.atBottomCenterOf(path.getTarget());
        helper.assertTrue(
                destination.y > archer.getY() + 0.5D,
                "group escape did not resolve the raised lane onto its walkable surface: destination=" + destination
        );
        helper.assertTrue(
                destination.distanceToSqr(threat.position()) > archer.distanceToSqr(threat),
                "raised escape candidate did not open distance from the threat"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_cave_lip_escape", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 300)
    public static void archerClimbsOutOfShallowCaveHoleDuringRetreat(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(12, 2, 12));
        prepareFlatArea(helper, start, 12, 5);

        // The archer starts one block below the eastern passage. Its only exit
        // is a normal jumpable lip, not an impossible two-block vertical wall.
        for (int x = 1; x <= 9; x++) {
            helper.getLevel().setBlock(start.offset(x, 0, 0), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int x = -4; x <= 9; x++) {
            for (int y = 0; y <= 3; y++) {
                helper.getLevel().setBlock(start.offset(x, y, -1), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, y, 1), Blocks.STONE.defaultBlockState(), 3);
            }
            helper.getLevel().setBlock(start.offset(x, 4, 0), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie attacker = spawnTarget(helper, start.west(2));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, attacker);

        double initialDistance = archer.distanceTo(attacker);
        int[] ticks = {0};
        boolean[] sawRetreat = {false};
        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            sawRetreat[0] |= state == RangedCombatState.EMERGENCY_FLEE || state == RangedCombatState.KITE;

            if (archer.getX() > start.getX() + 2.0D && archer.getY() >= start.getY() + 0.85D) {
                helper.assertTrue(sawRetreat[0], "archer escaped without entering retreat behavior");
                helper.assertTrue(archer.distanceTo(attacker) > initialDistance + 1.0D,
                        "archer climbed the lip without opening distance from attacker");
                helper.succeed();
            } else if (ticks[0] >= 230) {
                helper.fail("archer did not climb a jumpable cave lip; pos=" + archer.position()
                        + ", state=" + state
                        + ", walk=" + archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                        + ", path=" + archer.getNavigation().getPath()
                        + ", navDone=" + archer.getNavigation().isDone());
            }
        });
    }

    @GameTest(batch = "mca_archer_reposition_retry", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 320)
    public static void unreachableRepositionDoesNotPathSpam(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start.east(5), 12);
        for (int z = -2; z <= 2; z++) {
            for (int y = 0; y <= 3; y++) {
                helper.getLevel().setBlock(start.east(5).offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (BlockPos side : List.of(start.north(), start.south(), start.east(), start.west())) {
            helper.getLevel().setBlock(side, Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(side.above(), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        boolean[] sawReposition = {false};
        helper.onEachTick(() -> {
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.REPOSITION) {
                sawReposition[0] = true;
                helper.assertTrue(!archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)
                                && !archer.getBrain().hasMemoryValue(MemoryModuleType.PATH)
                                && archer.getNavigation().isDone(),
                        "sealed archer published an unreachable firing route");
            }
            if (helper.getTick() >= 120) {
                helper.assertTrue(sawReposition[0], "sealed archer never attempted shot repositioning");
                helper.assertTrue(archer.position().distanceToSqr(Vec3.atBottomCenterOf(start)) < 1,
                        "sealed archer left its fixture instead of rejecting unreachable endpoints");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_cleanup", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 300)
    public static void targetLossAndWeaponRemovalClearCombatState(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start.east(9), 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();

        Zombie firstTarget = spawnTarget(helper, start.east(18));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, firstTarget);
        helper.assertTrue(movement.tryStart(helper.getLevel(), archer, gameTime), "target-loss fixture could not start archer movement");
        movement.tickOrStop(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(RangedCombatState.current(archer).isPresent(), "target-loss fixture never produced ranged state");
        helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent(),
                "target-loss fixture never produced combat WALK_TARGET");

        archer.getBrain().eraseMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET);
        firstTarget.discard();
        movement.tickOrStop(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(RangedCombatState.current(archer).isEmpty(), "target loss did not clear ranged state");
        helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isEmpty(),
                "target loss retained stale combat WALK_TARGET");

        Zombie secondTarget = spawnTarget(helper, start.east(18));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, secondTarget);
        helper.assertTrue(movement.tryStart(helper.getLevel(), archer, gameTime + 3), "weapon-removal fixture could not restart archer movement");
        movement.tickOrStop(helper.getLevel(), archer, gameTime + 4);
        helper.assertTrue(RangedCombatState.current(archer).isPresent(), "weapon-removal fixture never produced ranged state");
        helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent(),
                "weapon-removal fixture never produced combat WALK_TARGET");

        archer.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        helper.assertTrue(!RangedWeaponHelper.isHoldingSupportedWeapon(archer), "weapon-removal fixture still had a supported ranged weapon");
        movement.tickOrStop(helper.getLevel(), archer, gameTime + 5);
        helper.assertTrue(RangedCombatState.current(archer).isEmpty(), "weapon removal did not clear ranged state");
        helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isEmpty(),
                "weapon removal retained stale combat WALK_TARGET");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_equipment_live_duty", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void liveCombatDutyPreventsCachedOffDutyUnequip(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(6));
        archer.setNoAi(true);
        archer.getBrain().setSchedule(net.conczin.mca.gametest.GameTestBrain.fixedSchedule(Activity.IDLE));
        archer.getVillagerBrain().setArmorWear(false);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.WEARS_ARMOR, true);

        EquipmentTask equipment = new EquipmentTask(VillagerTasksMCA::isOnDuty, ignored -> EquipmentSet.ARCHER_0);
        long gameTime = helper.getLevel().getGameTime();

        archer.tickCount = 0;
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        helper.assertTrue(!equipment.tryStart(helper.getLevel(), archer, gameTime),
                "equipment fixture unexpectedly refreshed an already-equipped bow");

        archer.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        for (int tick = 20; tick <= 100; tick += 20) {
            archer.tickCount = tick;
            helper.assertTrue(!equipment.tryStart(helper.getLevel(), archer, gameTime + tick),
                    "equipment fixture unequipped before the 100-tick grace period elapsed at tick " + tick);
        }

        archer.tickCount = 101;
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        equipment.tryStart(helper.getLevel(), archer, gameTime + 101);

        helper.assertTrue(archer.getMainHandItem().is(Items.BOW),
                "EquipmentTask cleared the archer bow from a stale off-duty cache after combat resumed");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_equipment_supplier", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void successfulEquipmentStartResolvesSupplierOnce(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.getVillagerBrain().setArmorWear(false);
        archer.getBrain().eraseMemory(MemoryModuleTypeMCA.WEARS_ARMOR);
        archer.setItemSlot(archer.getDominantSlot(), ItemStack.EMPTY);

        AtomicInteger conditionCalls = new AtomicInteger();
        AtomicInteger supplierCalls = new AtomicInteger();
        EquipmentTask equipment = new EquipmentTask(ignored -> {
            conditionCalls.incrementAndGet();
            return true;
        }, ignored -> {
            supplierCalls.incrementAndGet();
            return EquipmentSet.ARCHER_0;
        });
        long gameTime = helper.getLevel().getGameTime();

        archer.tickCount = 0;
        helper.assertTrue(equipment.tryStart(helper.getLevel(), archer, gameTime),
                "equipment fixture did not start while missing its bow");
        helper.assertTrue(conditionCalls.get() == 1,
                "successful start evaluated the live duty predicate more than once: " + conditionCalls.get());
        helper.assertTrue(supplierCalls.get() == 1,
                "successful start looked up equipment more than once after a fresh start-condition lookup: "
                        + supplierCalls.get());
        helper.assertTrue(archer.getItemBySlot(archer.getDominantSlot()).is(Items.BOW),
                "equipment fixture did not equip the requested bow");

        equipment.tickOrStop(helper.getLevel(), archer, gameTime + 1);
        archer.tickCount = 1;
        archer.setItemSlot(archer.getDominantSlot(), ItemStack.EMPTY);
        helper.assertTrue(equipment.tryStart(helper.getLevel(), archer, gameTime + 2),
                "equipment fixture did not restart when the bow was removed");
        helper.assertTrue(conditionCalls.get() == 2,
                "later successful start evaluated the live duty predicate more than once: " + conditionCalls.get());
        helper.assertTrue(supplierCalls.get() == 2,
                "a later successful start reused an older cached selection instead of refreshing it");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_equipment_visibility", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void armorVisibilityBypassResolvesCurrentEquipment(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.getVillagerBrain().setArmorWear(false);
        archer.setItemSlot(archer.getDominantSlot(), Items.BOW.getDefaultInstance());
        archer.getBrain().setMemory(MemoryModuleTypeMCA.WEARS_ARMOR, true);

        AtomicBoolean onDuty = new AtomicBoolean(true);
        AtomicInteger supplierCalls = new AtomicInteger();
        EquipmentTask equipment = new EquipmentTask(ignored -> onDuty.get(), ignored ->
                supplierCalls.incrementAndGet() == 1 ? EquipmentSet.ARCHER_0 : EquipmentSet.ARCHER_2);
        long gameTime = helper.getLevel().getGameTime();

        archer.tickCount = 0;
        helper.assertTrue(!equipment.tryStart(helper.getLevel(), archer, gameTime),
                "equipment fixture unexpectedly started while its bow was already equipped");
        helper.assertTrue(supplierCalls.get() == 1, "equipment fixture did not populate its cached set");

        onDuty.set(false);
        archer.getVillagerBrain().setArmorWear(true);
        archer.tickCount = 1;
        helper.assertTrue(equipment.tryStart(helper.getLevel(), archer, gameTime + 1),
                "armor visibility change did not start equipment handling");
        helper.assertTrue(supplierCalls.get() == 2,
                "armor visibility bypass reused stale equipment or evaluated the supplier more than once");
        helper.assertTrue(archer.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE),
                "armor visibility change did not apply the newly selected armor");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_panic", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void panicPreemptsCombatMovement(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        prepareFlatArea(helper, start.east(9), 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        boolean[] hurt = {false};
        int[] panicTicks = {0};

        helper.onEachTick(() -> {
            if (!hurt[0]) {
                if (RangedCombatState.current(archer).isPresent()
                        && archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent()) {
                    archer.setHealth(archer.getMaxHealth() * 0.2F);
                    helper.assertTrue(
                            archer.hurtServer(helper.getLevel(), helper.getLevel().damageSources().mobAttack(target), 1.0F),
                            "panic fixture damage was rejected"
                    );
                    hurt[0] = true;
                }
                return;
            }

            if (!archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC)) {
                return;
            }

            panicTicks[0]++;
            helper.assertTrue(RangedCombatState.current(archer).isEmpty(), "ranged combat state survived PANIC preemption");
            if (panicTicks[0] >= 8) {
                helper.assertTrue(
                        archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET)
                                .map(walk -> walk.getTarget().currentPosition().distanceToSqr(target.position()) > 4.0D)
                                .orElse(true),
                        "old combat WALK_TARGET was republished while PANIC owned movement"
                );
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_guard_panic_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 220)
    public static void recoveredGuardLeavesPanicEvenWhileHostileRemainsNearby(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie hostile = spawnTarget(helper, start.east(4));
        hostile.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        hostile.setHealth(200.0F);

        boolean[] damaged = {false};
        boolean[] recovered = {false};
        int[] ticksAfterRecovery = {0};

        helper.onEachTick(() -> {
            if (!damaged[0]) {
                if (archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty()) {
                    return;
                }
                archer.setHealth(archer.getMaxHealth() * 0.2F);
                float healthBeforeDamage = archer.getHealth();
                archer.hurt(helper.getLevel().damageSources().mobAttack(hostile), 1.0F);
                helper.assertTrue(archer.getHealth() < healthBeforeDamage,
                        "guard panic recovery fixture damage was rejected");
                damaged[0] = true;
                return;
            }

            if (!recovered[0]) {
                if (!archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC)) {
                    return;
                }
                archer.setHealth(archer.getMaxHealth());
                recovered[0] = true;
                return;
            }

            ticksAfterRecovery[0]++;
            helper.assertTrue(hostile.isAlive(), "panic recovery fixture lost the nearby hostile");
            if (!archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC)) {
                helper.succeed();
                return;
            }

            if (ticksAfterRecovery[0] >= 25) {
                helper.fail("guard stayed in PANIC beyond vanilla's schedule-update cadence after recovering above the low-health threshold while hostile remained nearby");
            }
        });
    }

    @GameTest(batch = "mca_archer_kite_hysteresis", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 280)
    public static void kiteBandDoesNotPingPong(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(5, 2, 5));
        prepareFlatArea(helper, start, 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(5));
        archer.setNoAi(true);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);

        target.snapTo(archer.getX() + 5.5D, archer.getY(), archer.getZ());
        task.tick(helper.getLevel(), archer, gameTime);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "KITE did not enter below the 6-block threshold"
        );

        for (int i = 1; i <= 12; i++) {
            target.snapTo(archer.getX() + 7.0D, archer.getY(), archer.getZ());
            task.tick(helper.getLevel(), archer, gameTime + i);
            helper.assertTrue(
                    RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                    "KITE exited inside 6/9 hysteresis band at 7 blocks"
            );
        }

        for (int i = 13; i <= 24; i++) {
            target.snapTo(archer.getX() + 8.9D, archer.getY(), archer.getZ());
            task.tick(helper.getLevel(), archer, gameTime + i);
            helper.assertTrue(
                    RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                    "KITE exited before the 9-block threshold"
            );
        }

        target.snapTo(archer.getX() + 9.0D, archer.getY(), archer.getZ());
        // This fixture disables navigation. Model the sink completing the escape;
        // threshold crossing alone now correctly retains an unfinished safe route.
        archer.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        task.tick(helper.getLevel(), archer, gameTime + 25);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "KITE did not exit at the 9-block threshold"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_range_hysteresis", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void attackRangeBoundaryDoesNotPingPongApproachAndHold(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start.east(8), 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(16));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);

        target.snapTo(archer.getX() + 15.05D, archer.getY(), archer.getZ());
        task.tick(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "range-boundary fixture did not enter APPROACH just outside attack range"
        );

        target.snapTo(archer.getX() + 14.95D, archer.getY(), archer.getZ());
        task.tick(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH,
                "tiny range-boundary crossing caused APPROACH -> "
                        + RangedCombatState.current(archer).orElse(null)
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_navigation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 600)
    public static void approachUsesExistingNavigationThroughObstacle(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos wall = start.east(8);
        prepareFlatArea(helper, start.east(15), 22);
        for (int z = -8; z <= 8; z++) {
            if (z == 2 || z == 3) {
                continue;
            }
            helper.getLevel().setBlock(wall.offset(0, 0, z), Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(wall.offset(0, 1, z), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(30));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);
        boolean[] sawApproachIntent = {false};
        boolean[] sawPathMemory = {false};

        helper.onEachTick(() -> {
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH
                    && archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent()) {
                sawApproachIntent[0] = true;
            }
            if (archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.PATH).isPresent()) {
                sawPathMemory[0] = true;
            }

            if (archer.getX() > wall.getX() + 1.0D) {
                helper.assertTrue(sawApproachIntent[0], "archer crossed obstacle without publishing APPROACH WALK_TARGET");
                helper.assertTrue(sawPathMemory[0], "archer crossed obstacle without Brain-owned PATH memory");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_look_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void normalRangedPathingKeepsLookOwnership(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(5, 2, 5));
        prepareFlatArea(helper, start.east(9), 14);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);
        boolean[] sawApproach = {false};
        BlockPos[] wallCenter = {null};

        helper.onEachTick(() -> {
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (!sawApproach[0] && state == RangedCombatState.APPROACH) {
                net.minecraft.world.entity.ai.behavior.PositionTracker look = archer.getBrain()
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.LOOK_TARGET)
                        .orElse(null);
                helper.assertTrue(look != null && look.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                        "APPROACH LOOK_TARGET did not track attack target");
                helper.assertTrue(archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).isPresent(),
                        "APPROACH missing independent WALK_TARGET");
                sawApproach[0] = true;

                BlockPos archerPos = archer.blockPosition();
                target.snapTo(archer.getX() + 10.0D, archer.getY(), archer.getZ());
                wallCenter[0] = archerPos.east(5);
                for (int z = -2; z <= 2; z++) {
                    for (int y = 0; y <= 3; y++) {
                        helper.getLevel().setBlock(wallCenter[0].offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
                return;
            }

            if (sawApproach[0] && state == RangedCombatState.REPOSITION) {
                net.minecraft.world.entity.ai.behavior.PositionTracker look = archer.getBrain()
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.LOOK_TARGET)
                        .orElse(null);
                helper.assertTrue(look != null && look.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                        "REPOSITION LOOK_TARGET did not track attack target");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_kite_look_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void kiteKeepsAttackTargetLookOwnership(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(5));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(archer.getX(), archer.getY(), archer.getZ() + 2.0D);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        helper.onEachTick(() -> {
            if (RangedCombatState.current(archer).orElse(null) != RangedCombatState.KITE) {
                return;
            }

            var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
            helper.assertTrue(lookTarget != null, "KITE left LOOK_TARGET vacant");
            helper.assertTrue(
                    lookTarget.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                    "KITE surrendered LOOK_TARGET to a nearby player"
            );
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_kite_corner_escape", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void kiteUsesOpenLateralEscapeInsteadOfHoldingInCorner(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 14);

        for (int x = -14; x <= 14; x++) {
            for (int z = -14; z <= 14; z++) {
                helper.getLevel().setBlock(start.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        helper.getLevel().setBlock(start.below(), Blocks.STONE.defaultBlockState(), 3);
        for (int z = -1; z >= -10; z--) {
            helper.getLevel().setBlock(start.offset(0, -1, z), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(5));
        helper.getLevel().setBlock(target.blockPosition().below(), Blocks.STONE.defaultBlockState(), 3);
        archer.setOnGround(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        archer.getRandom().setSeed(12L);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);
        task.tick(helper.getLevel(), archer, gameTime);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "corner fixture did not enter KITE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "KITE held still even though the lateral escape lane is open");
        helper.assertTrue(
                walkTarget.getTarget().currentPosition().distanceToSqr(target.position()) > archer.distanceToSqr(target),
                "KITE corner escape did not open distance from the threat"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_kite_body_facing", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 260)
    public static void movingBowDrawStartedDuringKiteKeepsBodyFacingTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(7));
        Zombie closeThreat = spawnTarget(helper, start.north(4));
        closeThreat.setTarget(archer);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(closeThreat, target));
        int[] ticks = {0};
        boolean[] movingDrawStarted = {false};

        helper.onEachTick(() -> {
            ticks[0]++;
            boolean moving = archer.getDeltaMovement().horizontalDistanceSqr() > 1.0E-4D;
            boolean kiting = RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE;
            if (!movingDrawStarted[0] && kiting && moving) {
                if (!archer.isUsingItem()) {
                    archer.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
                }
                movingDrawStarted[0] = true;
            }

            if (movingDrawStarted[0]
                    && archer.isUsingItem()
                    && archer.getTicksUsingItem() >= 4
                    && moving) {
                var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
                LivingEntity activeTarget = archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
                helper.assertTrue(activeTarget == target || activeTarget == closeThreat,
                        "moving draw lost both eligible fixture targets");
                helper.assertTrue(
                        lookTarget != null && lookTarget.currentPosition().distanceToSqr(activeTarget.getEyePosition()) < 0.01D,
                        "moving KITE bow draw lost attack-target look ownership"
                );
                float targetYaw = (float) Math.toDegrees(Math.atan2(activeTarget.getZ() - archer.getZ(),
                        activeTarget.getX() - archer.getX())) - 90;
                // Observe a settled moving draw, not the initial bounded turn.
                if (Math.abs(Mth.wrapDegrees(archer.yBodyRot - targetYaw)) > archer.getMaxHeadYRot()) return;
                helper.succeed();
                return;
            }

            if (ticks[0] >= 220) {
                helper.fail("fixture never observed a target-aligned draw after KITE movement began");
            }
        });
    }

    @GameTest(batch = "mca_archer_kite_speed", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void activeKiteRangedUsePreservesNavigationSpeed(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(7));
        Zombie closeThreat = spawnTarget(helper, start.north(4));
        closeThreat.setTarget(archer);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(closeThreat, target));
        archer.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        double moveControlSpeedBeforeTick = archer.getMoveControl().getSpeedModifier();
        task.start(helper.getLevel(), archer, gameTime);
        task.tick(helper.getLevel(), archer, gameTime);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "active ranged-use fixture did not enter KITE"
        );
        helper.assertTrue(
                Math.abs(archer.getMoveControl().getSpeedModifier() - moveControlSpeedBeforeTick) < 1.0E-6D,
                "active KITE ranged use bypassed Brain navigation with a direct MoveControl command; before="
                        + moveControlSpeedBeforeTick + ", actual=" + archer.getMoveControl().getSpeedModifier()
        );
        helper.succeed();
    }

    @AfterBatch(batch = "mca_archer_kite_speed")
    public static void cleanupKiteSpeedBatch(ServerLevel level) {
        cleanupTestEntities();
    }

    @GameTest(batch = "mca_archer_kite_path_speed", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void kitePathUsesRetreatSpeed(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        Zombie closeThreat = spawnTarget(helper, start.north(4));
        archer.setOnGround(true);
        closeThreat.setTarget(archer);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(closeThreat, target));

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);
        task.tick(helper.getLevel(), archer, gameTime);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "path-speed fixture did not enter KITE"
        );
        var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walkTarget != null, "KITE did not publish a WALK_TARGET");
        helper.assertTrue(
                Math.abs(walkTarget.getSpeedModifier() - 0.75F) < 1.0E-6F,
                "KITE path did not use the controlled retreat speed; actual=" + walkTarget.getSpeedModifier()
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_baby_zombie_retreat_speed", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void babyZombiePursuitUsesControlledRetreatSpeed(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie babyZombie = spawnTarget(helper, start.east(5));
        babyZombie.setBaby(true);
        babyZombie.setTarget(archer);
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, babyZombie);
        seedNearbyEnemies(archer, List.of(babyZombie));
        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long time = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, time);
        task.tick(helper.getLevel(), archer, time);

        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "baby-zombie pursuit did not enter ranged KITE");
        var walk = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(walk != null, "baby-zombie KITE had no escape walk target");
        double effectiveSpeed = walk.getSpeedModifier() * archer.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double pursuerSpeed = babyZombie.getAttributeValue(Attributes.MOVEMENT_SPEED);
        helper.assertTrue(effectiveSpeed >= pursuerSpeed && effectiveSpeed <= pursuerSpeed * 1.15D,
                "baby-zombie retreat speed was outside the controlled escape margin: "
                        + effectiveSpeed + " versus pursuer " + pursuerSpeed);
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_escape_body_rotation", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void emergencyBowArcherFacesTravelDirectionWithoutSpinning(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        helper.assertTrue(archer.isUsingItem(), "fixture could not begin a bow draw");
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        BowTask<VillagerEntityMCA> bow = new BowTask<>(20, 15);
        bow.start(helper.getLevel(), archer, helper.getLevel().getGameTime());
        bow.tick(helper.getLevel(), archer, helper.getLevel().getGameTime() + 1);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE, RangedCombatState.EMERGENCY_FLEE);
        bow.tick(helper.getLevel(), archer, helper.getLevel().getGameTime() + 2);
        helper.assertTrue(archer.isUsingItem() && !archer.isAggressive(),
                "emergency escape discarded its draw or retained combat-facing presentation");

        archer.setYRot(180.0F);
        archer.yBodyRot = 0.0F;
        archer.yHeadRot = 0.0F;
        archer.xo = archer.getX() - 0.2D;
        MCABodyRotationControl control = new MCABodyRotationControl(archer, archer::isAggressive);
        for (int tick = 0; tick < 6; tick++) {
            float previous = archer.yBodyRot;
            control.clientTick();
            helper.assertTrue(Math.abs(Mth.wrapDegrees(archer.yBodyRot - previous)) <= 30.01F,
                    "emergency travel snapped the body during its facing handoff");
        }
        helper.assertTrue(Math.abs(Mth.wrapDegrees(archer.yBodyRot - archer.getYRot())) <= 5.0F,
                "moving bow archer rotated its body backwards toward the pursuer instead of locomotion");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_kite_crossbow_facing", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 300)
    public static void kiteCrossbowChargeKeepsTargetLookOwnership(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 16);
        VillagerEntityMCA archer = spawnArcher(helper, start, Items.CROSSBOW.getDefaultInstance());
        Zombie target = spawnTarget(helper, start.east(7));
        Zombie closeThreat = spawnTarget(helper, start.north(4));
        closeThreat.setTarget(archer);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(closeThreat, target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        ExtendedCrossbowAttackTask<VillagerEntityMCA, Zombie> crossbow = new ExtendedCrossbowAttackTask<>();
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        helper.assertTrue(
                crossbow.tryStart(helper.getLevel(), archer, gameTime),
                "crossbow behavior did not start for visible in-range target"
        );
        int[] ticks = {0};

        helper.onEachTick(() -> {
            ticks[0]++;
            movement.tick(helper.getLevel(), archer, gameTime + ticks[0]);
            crossbow.tickOrStop(helper.getLevel(), archer, gameTime + ticks[0]);
            // This manual NoAI fixture must advance the look controller itself.
            archer.getLookControl().tick();
            if (RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE
                    && archer.isUsingItem()
                    && archer.getTicksUsingItem() >= 4) {
                var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
                helper.assertTrue(
                        lookTarget != null && lookTarget.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                        "KITE crossbow charge lost attack-target look ownership"
                );
                float targetYaw = (float) Math.toDegrees(Math.atan2(target.getZ() - archer.getZ(),
                        target.getX() - archer.getX())) - 90;
                if (Math.abs(Mth.wrapDegrees(archer.yBodyRot - targetYaw)) > archer.getMaxHeadYRot()) return;
                helper.assertTrue(Math.abs(Mth.wrapDegrees(archer.yHeadRot - targetYaw)) <= 15,
                        "crossbow look controller did not track its actual target");
                helper.succeed();
                return;
            }

            if (ticks[0] >= 260) {
                helper.fail("fixture never observed a target-aligned KITE crossbow charge");
            }
        });
    }

    @GameTest(batch = "mca_archer_follow_guard_target_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 180)
    public static void followingArcherReacquiresAnotherSkeletonBeforeFollowingPlayer(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 18);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(archer.getX(), archer.getY(), archer.getZ() + 2.0D);
        archer.getVillagerBrain().setMoveState(MoveState.FOLLOW, player);

        Skeleton first = spawnSkeleton(helper, start.east(5), archer);
        Skeleton second = spawnSkeleton(helper, start.west(6), archer);
        boolean[] removedFirstTarget = {false};
        int[] ticksSinceRemoval = {0};
        int[] fixtureTicks = {0};

        helper.onEachTick(() -> {
            fixtureTicks[0]++;
            if (fixtureTicks[0] == 20 && archer.tickCount == 0) {
                helper.fail("follow target-handoff fixture archer never ticked; pos=" + archer.blockPosition()
                        + ", chunk=" + archer.chunkPosition()
                        + ", entityTicking=" + helper.getLevel().isPositionEntityTicking(archer.blockPosition())
                        + ", entitiesLoaded=" + helper.getLevel().areEntitiesLoaded(archer.chunkPosition().pack())
                        + ", removed=" + archer.isRemoved()
                        + ", alive=" + archer.isAlive());
                return;
            }
            var attackTarget = archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            if (!removedFirstTarget[0]) {
                if (attackTarget == null) {
                    if (fixtureTicks[0] >= 120) {
                        helper.fail("following archer never acquired the initial skeleton; entityTicks=" + archer.tickCount
                                + ", entityTicking=" + helper.getLevel().isPositionEntityTicking(archer.blockPosition())
                                + ", firstAlive=" + first.isAlive()
                                + ", secondAlive=" + second.isAlive()
                                + ", nearestEnemy=" + archer.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null)
                                + ", activity=" + archer.getBrain().getActiveNonCoreActivity().orElse(null)
                                + ", panicking=" + archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC));
                    }
                    return;
                }

                LivingEntity survivingTarget = attackTarget == first ? second : first;
                attackTarget.discard();
                removedFirstTarget[0] = true;
                helper.assertTrue(survivingTarget.isAlive(), "target-handoff fixture lost the surviving skeleton");
                return;
            }

            ticksSinceRemoval[0]++;
            LivingEntity nearestEnemy = archer.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null);
            LivingEntity currentTarget = archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            boolean hasLiveGuardEnemy = nearestEnemy != null
                    && nearestEnemy.isAlive()
                    && !nearestEnemy.isRemoved()
                    && nearestEnemy.level() == archer.level()
                    && archer.canAttack(nearestEnemy);
            if (hasLiveGuardEnemy && currentTarget == null) {
                var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
                helper.assertTrue(
                        lookTarget == null || lookTarget.currentPosition().distanceToSqr(player.getEyePosition()) >= 0.01D,
                        "FollowTask reclaimed the player during guard target handoff; nearestEnemy="
                                + nearestEnemy.getStringUUID()
                );
            }

            if (currentTarget != null) {
                helper.assertTrue(currentTarget.isAlive(), "archer reacquired a dead target");
                helper.assertTrue(currentTarget != player, "archer converted follow player into attack target");
                helper.succeed();
                return;
            }

            if (ticksSinceRemoval[0] >= 30) {
                helper.fail("following archer did not reacquire another skeleton after the guard sensor refresh window; nearestEnemy="
                        + nearestEnemy + ", lookTarget="
                        + archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null));
            }
        });
    }

    @GameTest(batch = "mca_archer_fresh_profession_change", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 180)
    public static void freshlyConvertedArcherEngagesNearbySkeletonsDespitePlayerLookTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 18);
        for (int offset = -8; offset <= 8; offset++) {
            for (int y = 0; y < 3; y++) {
                helper.getLevel().setBlock(start.offset(offset, y, -8), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(offset, y, 8), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(-8, y, offset), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(8, y, offset), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA archer = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start))
                .withName("Fresh Archer Profession Change Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        TEST_ENTITIES.add(archer);

        helper.assertTrue(archer.getProfession() != ProfessionsMCA.ARCHER,
                "fresh profession-change fixture unexpectedly spawned as an archer");
        helper.assertTrue(!archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC),
                "fresh profession-change fixture started in PANIC before conversion");

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(archer.getX(), archer.getY(), archer.getZ() + 2.0D);
        archer.getVillagerBrain().setMoveState(MoveState.FOLLOW, player);
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING).orElse(null) == player,
                "fresh villager did not enter FOLLOW before profession conversion"
        );

        // Match the editor's server-side profession path: setProfession changes the
        // VillagerData and immediately refreshes the brain for the new profession.
        archer.setProfession(ProfessionsMCA.ARCHER);
        helper.assertTrue(archer.isGuard(), "profession change did not classify the villager as a guard");
        helper.assertTrue(!archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC),
                "freshly converted archer entered PANIC during profession refresh");

        List<Skeleton> threats = List.of(
                spawnSkeleton(helper, start.east(4), archer),
                spawnSkeleton(helper, start.west(5), archer),
                spawnSkeleton(helper, start.north(4), archer)
        );
        threats.forEach(skeleton -> skeleton.setTarget(null));

        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            LivingEntity nearestEnemy = archer.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null);
            LivingEntity attackTarget = archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            RangedCombatState rangedState = RangedCombatState.current(archer).orElse(null);

            boolean targetingSkeleton = attackTarget != null && threats.stream().anyMatch(skeleton -> skeleton == attackTarget);
            if (targetingSkeleton && rangedState != null && RangedWeaponHelper.isHoldingSupportedWeapon(archer)) {
                var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
                helper.assertTrue(
                        lookTarget == null || lookTarget.currentPosition().distanceToSqr(player.getEyePosition()) >= 0.01D,
                        "freshly converted archer kept staring at the player after ranged combat started"
                );
                helper.succeed();
                return;
            }

            if (ticks[0] >= 100) {
                helper.fail("fresh villager changed to ARCHER did not begin ranged combat against nearby passive skeletons; "
                        + "panicking=" + archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC)
                        + ", nearestEnemy=" + nearestEnemy
                        + ", attackTarget=" + attackTarget
                        + ", rangedState=" + rangedState
                        + ", mainHand=" + archer.getMainHandItem()
                        + ", offHand=" + archer.getOffhandItem()
                        + ", wearsArmor=" + archer.getBrain().getMemory(MemoryModuleTypeMCA.WEARS_ARMOR).orElse(null)
                        + ", lookTarget=" + archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null));
            }
        });
    }

    @GameTest(batch = "mca_archer_retreat_airborne_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void airborneEmergencyToKiteKeepsExistingEscapeRoute(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "close target did not enter EMERGENCY_FLEE"
        );
        WalkTarget emergencyTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();

        target.snapTo(start.getX() + 6.5D, start.getY(), start.getZ() + 0.5D);
        archer.setOnGround(false);
        movement.tick(helper.getLevel(), archer, gameTime + 2);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "EMERGENCY_FLEE did not transition to KITE inside the retreat hysteresis band"
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                        .filter(walk -> walk.getTarget() == emergencyTarget.getTarget()
                                && walk.getCloseEnoughDist() == emergencyTarget.getCloseEnoughDist()
                                && walk.getSpeedModifier() <= 0.75F).isPresent(),
                "airborne retreat transition discarded the existing safe escape route"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_kite_step_navigation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void kiteNavigationClimbsOneBlockRaisedEscapeLane(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(10, 2, 10));
        prepareFlatArea(helper, start, 12);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                helper.getLevel().setBlock(start.offset(x, -2, z), Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(start.offset(x, -1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        helper.getLevel().setBlock(start.below(), Blocks.STONE.defaultBlockState(), 3);
        for (int x = -1; x >= -10; x--) {
            helper.getLevel().setBlock(start.offset(x, 0, 0), Blocks.STONE.defaultBlockState(), 3);
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setYRot(-90.0F);
        Zombie target = spawnTarget(helper, start.east(5));
        helper.getLevel().setBlock(target.blockPosition().below(), Blocks.STONE.defaultBlockState(), 3);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        double startY = archer.getY();
        int[] ticks = {0};
        helper.onEachTick(() -> {
            ticks[0]++;
            if (archer.getY() > startY + 0.75D && archer.getX() < start.getX()) {
                helper.succeed();
                return;
            }

            if (ticks[0] >= 300) {
                helper.fail("KITE navigation never climbed the one-block escape lane; state="
                        + RangedCombatState.current(archer).orElse(null)
                        + ", pos=" + archer.position()
                        + ", navDone=" + archer.getNavigation().isDone());
            }
        });
    }

    @GameTest(batch = "mca_archer_flee_look_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void emergencyFleeNeverLeavesLookTargetVacant(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(2));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(archer.getX(), archer.getY(), archer.getZ() + 2.0D);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        helper.onEachTick(() -> {
            if (RangedCombatState.current(archer).orElse(null) != RangedCombatState.EMERGENCY_FLEE) {
                return;
            }

            helper.assertTrue(
                    archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).isPresent(),
                    "EMERGENCY_FLEE left LOOK_TARGET vacant for generic player-look behavior"
            );
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_reposition_fallback", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 300)
    public static void blockedLosWithoutFiringPositionHoldsAndTracksAttackTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(56, 2, 56));
        BlockPos targetPos = start.east(10);
        prepareFlatArea(helper, start.east(5), 12);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                if (x == 0 && z == 0) {
                    continue;
                }
                for (int y = 0; y <= 5; y++) {
                    helper.getLevel().setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        int[] ticks = {0};

        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (state == RangedCombatState.REPOSITION) {
                var walkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
                helper.assertTrue(
                        !tracksEntity(walkTarget, target),
                        "REPOSITION pursued the target despite having no safe firing position"
                );
                var lookTarget = archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null);
                helper.assertTrue(
                        lookTarget != null && lookTarget.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                        "REPOSITION did not keep tracking the attack target"
                );
                helper.succeed();
                return;
            }

            if (ticks[0] >= 200) {
                helper.fail("blocked LOS never produced REPOSITION; state=" + state);
            }
        });
    }

    @GameTest(batch = "mca_archer_blocked_close_los", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void sustainedBlockedCloseTargetKeepsKiteSafety(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos targetPos = start.east(5);
        prepareFlatArea(helper, start.east(2), 8);
        for (int z = -1; z <= 1; z++) {
            for (int y = 0; y <= 3; y++) {
                helper.getLevel().setBlock(start.east(2).offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);
        int[] ticks = {0};

        helper.onEachTick(() -> {
            ticks[0]++;
            task.tick(helper.getLevel(), archer, gameTime + ticks[0]);
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (ticks[0] >= 11) {
                helper.assertTrue(
                        state == RangedCombatState.KITE,
                        "sustained blocked close target left close-threat safety for " + state
                );
            }
            if (ticks[0] >= 40) {
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_bow_emergency", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void emergencyFleeCarriesExistingBowDraw(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(2, 2, 2));
        prepareFlatArea(helper, start.east(5), 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);
        boolean[] drawStarted = {false};

        helper.onEachTick(() -> {
            if (!drawStarted[0] && archer.isUsingItem()) {
                drawStarted[0] = true;
                target.snapTo(archer.getX() + 2.0D, archer.getY(), archer.getZ());
                return;
            }
            if (drawStarted[0] && RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE) {
                helper.assertTrue(archer.isUsingItem() && !archer.isAggressive(),
                        "emergency discarded the existing draw or kept combat-facing presentation");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_crossbow_emergency", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void emergencyFleeCancelsCrossbowCharge(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(2, 2, 2));
        prepareFlatArea(helper, start.east(5), 10);
        VillagerEntityMCA archer = spawnArcher(helper, start, Items.CROSSBOW.getDefaultInstance());
        Zombie target = spawnTarget(helper, start.east(7));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));
        ExtendedCrossbowAttackTask<VillagerEntityMCA, Zombie> task = new ExtendedCrossbowAttackTask<>();
        long gameTime = helper.getLevel().getGameTime();
        helper.assertTrue(
                task.tryStart(helper.getLevel(), archer, gameTime),
                "crossbow behavior did not start before emergency transition"
        );
        task.tickOrStop(helper.getLevel(), archer, gameTime + 1);
        helper.assertTrue(archer.isUsingItem(), "crossbow fixture did not begin charging");
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.LOOK_TARGET)
                        .map(tracker -> tracker.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D)
                        .orElse(false),
                "crossbow behavior did not claim attack-target LOOK_TARGET while charging"
        );

        archer.getBrain().setMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE, RangedCombatState.EMERGENCY_FLEE);
        task.tickOrStop(helper.getLevel(), archer, gameTime + 2);
        helper.assertTrue(!archer.isUsingItem(), "crossbow charge continued during EMERGENCY_FLEE");
        helper.assertTrue(
                task.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.STOPPED,
                "crossbow behavior remained running during EMERGENCY_FLEE"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_crossbow_charge_resume", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void interruptedCrossbowChargeRestartsUsingSelectedHand(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start, Items.CROSSBOW.getDefaultInstance());
        Zombie target = spawnTarget(helper, start.east(7));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));
        ExtendedCrossbowAttackTask<VillagerEntityMCA, Zombie> crossbow = new ExtendedCrossbowAttackTask<>();
        long now = helper.getLevel().getGameTime();
        helper.assertTrue(crossbow.tryStart(helper.getLevel(), archer, now),
                "crossbow recovery fixture could not start combat");
        crossbow.tickOrStop(helper.getLevel(), archer, now + 1);
        helper.assertTrue(archer.isUsingItem(), "fixture did not begin an interrupted partial charge");

        archer.getBrain().setMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE, RangedCombatState.EMERGENCY_FLEE);
        crossbow.tickOrStop(helper.getLevel(), archer, now + 2);
        helper.assertTrue(!archer.isUsingItem(), "crossbow remained in use during emergency retreat");
        archer.getBrain().eraseMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE);
        helper.assertTrue(crossbow.tryStart(helper.getLevel(), archer, now + 3),
                "crossbow could not restart after emergency retreat");
        crossbow.tickOrStop(helper.getLevel(), archer, now + 4);
        // Vanilla CrossbowAttack.stop retains CHARGING; the first resumed tick
        // clears that inherited phase, and the following tick starts using again.
        crossbow.tickOrStop(helper.getLevel(), archer, now + 5);
        helper.assertTrue(archer.isUsingItem(),
                "resumed crossbow did not restart charging after the inherited phase cleared");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_crossbow_offhand_resume", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void interruptedOffhandCrossbowResumesInSameHand(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 10);
        VillagerEntityMCA archer = spawnArcher(helper, start, Items.STICK.getDefaultInstance());
        archer.setItemSlot(EquipmentSlot.OFFHAND, Items.CROSSBOW.getDefaultInstance());
        Zombie target = spawnTarget(helper, start.east(7));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ExtendedCrossbowAttackTask<VillagerEntityMCA, Zombie> task = new ExtendedCrossbowAttackTask<>();
        long time = helper.getLevel().getGameTime();
        helper.assertTrue(task.tryStart(helper.getLevel(), archer, time),
                "offhand crossbow could not start combat");
        task.tickOrStop(helper.getLevel(), archer, time + 1);
        helper.assertTrue(archer.isUsingItem()
                        && archer.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND,
                "initial crossbow charge did not use the selected offhand");

        archer.getBrain().setMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE, RangedCombatState.EMERGENCY_FLEE);
        task.tickOrStop(helper.getLevel(), archer, time + 2);
        helper.assertTrue(!archer.isUsingItem() && task.getStatus() == net.minecraft.world.entity.ai.behavior.Behavior.Status.STOPPED,
                "emergency escape did not stop offhand crossbow charge");
        archer.getBrain().eraseMemory(MemoryModuleTypeMCA.RANGED_COMBAT_STATE);
        helper.assertTrue(task.tryStart(helper.getLevel(), archer, time + 3),
                "offhand crossbow could not restart after retreat");
        task.tickOrStop(helper.getLevel(), archer, time + 4);
        task.tickOrStop(helper.getLevel(), archer, time + 5);
        helper.assertTrue(archer.isUsingItem()
                        && archer.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND,
                "crossbow resumed in the wrong hand or failed to resume after interruption");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_planning_benchmark", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 260)
    public static void measureBoundedEscapePlanningAtOneEightThirtyTwoArchers(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos center = helper.absolutePos(new BlockPos(56, 2, 56));
        prepareFlatArea(helper, center, 40);
        List<VillagerEntityMCA> archers = new ArrayList<>();
        List<Zombie> targets = new ArrayList<>();
        List<BlockPos> starts = new ArrayList<>();
        for (int index = 0; index < 32; index++) {
            BlockPos position = center.offset(index % 8 * 6 - 21, 0, index / 8 * 12 - 18);
            starts.add(position);
            VillagerEntityMCA archer = spawnArcher(helper, position);
            archer.setNoAi(true);
            archer.setOnGround(true);
            archers.add(archer);
            targets.add(spawnTarget(helper, position.east(2)));
        }

        // No production timing probes: three warmed samples for each workload are
        // collected inside the existing GameTest arena. The server tick history is
        // reported separately and includes other fixture activity.
        long[][][] planning = new long[3][3][3];
        long[][][] nativeRouting = new long[3][3][3];
        int[][][] reachable = new int[3][3][3];
        int[] tick = {0};
        helper.onEachTick(() -> {
            int sample = tick[0]++;
            if (sample >= 45) {
                long[] serverTicks = helper.getLevel().getServer().getTickTimesNanos().clone();
                java.util.Arrays.sort(serverTicks);
                for (int terrain = 0; terrain < 3; terrain++) {
                    for (int group = 0; group < 3; group++) {
                        long[] plan = planning[terrain][group].clone();
                        long[] route = nativeRouting[terrain][group].clone();
                        java.util.Arrays.sort(plan);
                        java.util.Arrays.sort(route);
                        net.conczin.mca.MCA.LOGGER.info(
                                "[MCA Archer Planning Perf] terrain={} archers={} warmup=2 samples=3 "
                                        + "planningMedianMs={} planningMaxMs={} nativeMedianMs={} nativeMaxMs={} "
                                        + "reachable={}",
                                new String[]{"flat", "raised", "cave"}[terrain],
                                new int[]{1, 8, 32}[group],
                                plan[1] / 1.0E6D, plan[2] / 1.0E6D,
                                route[1] / 1.0E6D, route[2] / 1.0E6D,
                                java.util.Arrays.toString(reachable[terrain][group]));
                    }
                }
                net.conczin.mca.MCA.LOGGER.info(
                        "[MCA Archer Planning Perf] last100ServerTicksMedianMs={} last100ServerTicksP95Ms={} "
                                + "(includes fixture/setup and unrelated server work)",
                        serverTicks[50] / 1.0E6D, serverTicks[94] / 1.0E6D);
                helper.succeed();
                return;
            }
            int terrain = sample / 15;
            int group = sample % 15 / 5;
            int repetition = sample % 5;
            if (sample % 15 == 0) {
                for (BlockPos start : starts) {
                    for (int distance = 2; distance <= 6; distance++) {
                        for (int wall = -2; wall <= 2; wall++) {
                            BlockPos position = start.offset(wall, 0, -distance);
                            helper.getLevel().setBlock(position,
                                    (terrain == 1 && Math.abs(wall) <= 1
                                            || terrain == 2 && Math.abs(wall) == 2)
                                            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                            helper.getLevel().setBlock(position.above(),
                                    terrain == 2 && Math.abs(wall) == 2
                                            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                        }
                    }
                }
            }

            int count = new int[]{1, 8, 32}[group];
            long planNs = 0;
            long nativeNs = 0;
            int found = 0;
            for (int index = 0; index < count; index++) {
                VillagerEntityMCA archer = archers.get(index);
                Zombie threat = targets.get(index);
                long start = System.nanoTime();
                var candidate = RangedCombatPositioning.findGroupEscapeTarget(
                        archer, List.of(threat), List.of(threat), 6.0D);
                planNs += System.nanoTime() - start;
                if (candidate.isEmpty()) {
                    continue;
                }
                start = System.nanoTime();
                var path = archer.getNavigation().createPath(candidate.orElseThrow().getPathTargets(archer), 0);
                nativeNs += System.nanoTime() - start;
                if (path != null && path.canReach()) {
                    found++;
                }
            }
            if (repetition >= 2) {
                planning[terrain][group][repetition - 2] = planNs;
                nativeRouting[terrain][group][repetition - 2] = nativeNs;
                reachable[terrain][group][repetition - 2] = found;
            }
        });
    }

    @GameTest(batch = "mca_archer_reposition", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 240)
    public static void sustainedBlockedLosKeepsLookAndPublishesRepositionIntent(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos targetPos = start.east(10);
        prepareFlatArea(helper, start.east(5), 12);
        for (int z = -2; z <= 2; z++) {
            for (int y = 0; y <= 3; y++) {
                helper.getLevel().setBlock(start.east(5).offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);
        double minimumAllowedDistance = archer.distanceTo(target) - 0.5D;
        int[] fixtureTicks = {0};

        helper.onEachTick(() -> {
            fixtureTicks[0]++;
            if (fixtureTicks[0] == 20 && archer.tickCount == 0) {
                helper.fail("blocked-LOS fixture archer never ticked; pos=" + archer.blockPosition()
                        + ", chunk=" + archer.chunkPosition()
                        + ", entityTicking=" + helper.getLevel().isPositionEntityTicking(archer.blockPosition())
                        + ", entitiesLoaded=" + helper.getLevel().areEntitiesLoaded(archer.chunkPosition().pack())
                        + ", removed=" + archer.isRemoved()
                        + ", alive=" + archer.isAlive());
                return;
            }
            if (RangedCombatState.current(archer).orElse(null) != RangedCombatState.REPOSITION) {
                if (fixtureTicks[0] >= 220) {
                    helper.fail("blocked LOS never reached REPOSITION; entityTicks=" + archer.tickCount
                            + ", state=" + RangedCombatState.current(archer).orElse(null)
                            + ", los=" + archer.getSensing().hasLineOfSight(target)
                            + ", attackTarget=" + archer.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null)
                            + ", guardEnemy=" + archer.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null)
                            + ", activity=" + archer.getBrain().getActiveNonCoreActivity().orElse(null)
                            + ", panicking=" + archer.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.PANIC));
                }
                return;
            }
            var lookTarget = archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.LOOK_TARGET).orElse(null);
            helper.assertTrue(lookTarget != null && lookTarget.currentPosition().distanceToSqr(target.getEyePosition()) < 0.01D,
                    "REPOSITION lost attack-target LOOK_TARGET ownership");
            var walkTarget = archer.getBrain().getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET).orElse(null);
            helper.assertTrue(walkTarget != null, "REPOSITION did not publish a firing candidate or approach fallback");
            Vec3 destination = walkTarget.getTarget().currentPosition();
            if (destination.distanceToSqr(target.position()) >= 0.01D) {
                    helper.assertTrue(
                            destination.distanceTo(target.position()) >= minimumAllowedDistance,
                            "REPOSITION published a firing destination that closes on the attack target"
                    );
            }
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_reposition_stability", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void unchangedBlockedLosKeepsSamePreferredFiringLane(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        BlockPos targetPos = start.east(10);
        prepareFlatArea(helper, start.east(5), 12);
        for (int z = -2; z <= 2; z++) {
            for (int y = 0; y <= 3; y++) {
                helper.getLevel().setBlock(start.east(5).offset(0, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        archer.setNoAi(true);
        archer.setOnGround(true);

        Vec3 first = RangedCombatPositioning.findFiringTarget(archer, target, List.of(target), 225.0D)
                .map(MultiTargetPositionTracker::currentPosition)
                .orElseThrow(() -> new AssertionError("blocked-LOS fixture did not produce a firing lane"));
        for (int attempt = 0; attempt < 4; attempt++) {
            Vec3 repeated = RangedCombatPositioning.findFiringTarget(archer, target, List.of(target), 225.0D)
                    .map(MultiTargetPositionTracker::currentPosition)
                    .orElseThrow(() -> new AssertionError("unchanged blocked-LOS fixture lost its firing lane"));
            helper.assertTrue(
                    repeated.distanceToSqr(first) < 1.0E-6D,
                    "unchanged blocked LOS changed firing lane from " + first + " to " + repeated
            );
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hold", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 300)
    public static void holdClearsCombatWalkTarget(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(56, 2, 56));
        prepareFlatArea(helper, start.east(8), 18);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(18));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        WalkTarget approachWalkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.APPROACH
                        && tracksEntity(approachWalkTarget, target),
                "APPROACH did not publish its combat-owned target tracker"
        );

        target.snapTo(archer.getX() + 10.0D, archer.getY(), archer.getZ());
        movement.tick(helper.getLevel(), archer, gameTime + 2);

        WalkTarget currentWalkTarget = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "in-range target did not transition APPROACH to HOLD"
        );
        helper.assertTrue(
                currentWalkTarget != approachWalkTarget && !tracksEntity(currentWalkTarget, target),
                "HOLD retained the combat-owned WALK_TARGET"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_reaction_time", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void stableVisibleTargetBeginsStrafeAfterActiveHoldDelay(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> task = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        task.start(helper.getLevel(), archer, gameTime);

        for (int tick = 1; tick < 20; tick++) {
            task.tick(helper.getLevel(), archer, gameTime + tick);
        }

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "stable visible target strafed before the active 20-tick hold delay; state="
                        + RangedCombatState.current(archer).orElse(null)
        );

        task.tick(helper.getLevel(), archer, gameTime + 20);
        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.STRAFE,
                "stable visible target did not strafe after the active 20-tick hold delay; state="
                        + RangedCombatState.current(archer).orElse(null)
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hold_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void combatPausesFollowingNavigation(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        WalkTarget preCombatWalkTarget = new WalkTarget(Vec3.atBottomCenterOf(start.north(8)), 0.5F, 0);
        archer.getBrain().setMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING,
                helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL));
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, preCombatWalkTarget);
        archer.setOnGround(true);
        helper.assertTrue(
                archer.getNavigation().moveTo(start.getX() + 0.5D, start.getY(), start.getZ() - 8.5D, 0.5D),
                "pre-combat navigation fixture could not start a path"
        );
        helper.assertTrue(!archer.getNavigation().isDone(), "pre-combat navigation fixture started already done");

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "stable target did not enter HOLD; state=" + RangedCombatState.current(archer).orElse(null)
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) != preCombatWalkTarget,
                "combat retained a pre-combat follow route"
        );
        helper.assertTrue(archer.getNavigation().isDone(), "combat failed to pause pre-combat follow navigation");
        helper.assertTrue(archer.getBrain().hasMemoryValue(MemoryModuleTypeMCA.PLAYER_FOLLOWING),
                "combat discarded the follow instruction instead of pausing its route");
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_hold_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void holdDoesNotContinuouslyEraseLaterMovementIntent(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.HOLD,
                "stable target did not enter HOLD before handoff; state=" + RangedCombatState.current(archer).orElse(null)
        );

        WalkTarget laterMovementIntent = new WalkTarget(Vec3.atBottomCenterOf(start.north(6)), 0.5F, 0);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, laterMovementIntent);
        movement.tick(helper.getLevel(), archer, gameTime + 2);

        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == laterMovementIntent,
                "stable HOLD repeatedly erased movement intent published after direct movement was claimed"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_kite_handoff", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void kiteDoesNotOverwriteLaterMovementIntent(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(5));
        archer.setOnGround(true);
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(24);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);
        movement.tick(helper.getLevel(), archer, gameTime + 1);

        helper.assertTrue(
                RangedCombatState.current(archer).orElse(null) == RangedCombatState.KITE,
                "close target did not enter KITE before handoff; state=" + RangedCombatState.current(archer).orElse(null)
        );
        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isPresent(),
                "KITE did not publish its initial combat WALK_TARGET"
        );

        WalkTarget laterMovementIntent = new WalkTarget(Vec3.atBottomCenterOf(start.north(6)), 0.5F, 0);
        archer.getBrain().setMemory(MemoryModuleType.WALK_TARGET, laterMovementIntent);
        movement.tick(helper.getLevel(), archer, gameTime + 2);

        helper.assertTrue(
                archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == laterMovementIntent,
                "stable KITE overwrote movement intent published by another owner"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_blocked_input", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void blockedStrafeDoesNotLungeForward(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(8, 2, 8));
        prepareFlatArea(helper, start, 8);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        // This synchronous probe calls native travel, which NoAI would disable.
        archer.setNoAi(false);
        MCAMoveControl control = (MCAMoveControl) archer.getMoveControl();

        for (float yaw : new float[]{0.0F, 90.0F, 180.0F, -90.0F}) {
            Vec3 lateral = Vec3.directionFromRotation(0.0F, yaw - 90.0F);
            Vec3 center = Vec3.atBottomCenterOf(start);
            double edgeOffset = 0.5D - archer.getBbWidth() / 2.0D - 0.01D;
            Vec3 origin = center.add(lateral.scale(edgeOffset));
            BlockPos wall = BlockPos.containing(center.add(lateral));
            setWallColumn(helper, wall);
            helper.getLevel().setBlock(wall.above(2), Blocks.STONE.defaultBlockState(), 3);
            archer.snapTo(origin.x, origin.y, origin.z);
            archer.setYRot(yaw);
            archer.setOnGround(true);
            archer.setDeltaMovement(Vec3.ZERO);
            control.strafe(0.0F, 0.35F, 0.5D);
            helper.assertTrue(!control.isWalkable(0.1F, 0.0F), "fixture did not block the immediate strafe at yaw=" + yaw);
            control.tick();
            archer.travel(new Vec3(archer.xxa, 0.0D, archer.zza));
            helper.assertTrue(archer.position().subtract(origin).horizontalDistanceSqr() < 1.0E-8D,
                    "blocked strafe moved forward instead of releasing input at yaw=" + yaw
                            + ", input=" + archer.xxa + "," + archer.zza + ", displacement=" + archer.position().subtract(origin));
            for (int y = 0; y < 3; y++) helper.getLevel().setBlock(wall.above(y), Blocks.AIR.defaultBlockState(), 3);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_measured_strafe_speed", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void strafingTravelsSlowerThanCombatWalking(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(16, 2, 16));
        prepareFlatArea(helper, start, 20);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(false);
        archer.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5D);
        Zombie target = spawnTarget(helper, start.south(12));
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        for (int tick = 1; tick <= 20; tick++) movement.tick(helper.getLevel(), archer, now + tick);
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.STRAFE,
                "fixture did not enter STRAFE");
        Vec3 origin = archer.position();
        for (int tick = 0; tick < 20; tick++) {
            if (tick > 0) movement.tick(helper.getLevel(), archer, now + 20 + tick);
            archer.getMoveControl().tick();
            archer.travel(new Vec3(archer.xxa, 0.0D, archer.zza));
        }
        double strafeDistance = archer.position().subtract(origin).horizontalDistance();
        movement.stop(helper.getLevel(), archer, now + 40);
        archer.snapTo(origin.x, origin.y, origin.z);
        archer.setDeltaMovement(Vec3.ZERO);
        archer.setOnGround(true);
        for (int tick = 0; tick < 20; tick++) {
            archer.getMoveControl().setWantedPosition(origin.x, origin.y, origin.z + 15.0D, 0.5D);
            archer.getMoveControl().tick();
            archer.travel(new Vec3(archer.xxa, 0.0D, archer.zza));
        }
        double walkDistance = archer.position().subtract(origin).horizontalDistance();
        helper.assertTrue(strafeDistance > 0.5D && strafeDistance < walkDistance,
                "strafe should make useful progress below walking pace at the same movement attribute/modifier; strafe="
                        + strafeDistance + ", walk=" + walkDistance);
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_strafe_side_memory", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void consecutiveStrafesKeepSafeDirectionAndYieldToObstacles(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(24, 2, 24));
        prepareFlatArea(helper, start, 24, 4);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(false);
        archer.setOnGround(true);
        archer.setYRot(0.0F);
        archer.yHeadRot = archer.yBodyRot = 0.0F;
        Zombie target = spawnTarget(helper, start.south(12));
        Zombie hazard = spawnTarget(helper, start.east(12));
        hazard.setTarget(archer);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target, hazard));
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        RangedCombatState previous = null;
        int bursts = 0;
        float firstDirection = 0.0F;
        BlockPos obstacle = null;
        for (int tick = 1; tick <= 260; tick++) {
            archer.getSensing().tick();
            movement.tick(helper.getLevel(), archer, now + tick);
            archer.getMoveControl().tick();
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (state == RangedCombatState.STRAFE && previous != RangedCombatState.STRAFE) {
                bursts++;
                float direction = Math.signum(archer.xxa);
                if (bursts == 1) {
                    firstDirection = direction;
                    helper.assertTrue(direction == -1.0F, "fixture did not begin away from the east hazard");
                } else if (bursts == 2) {
                    helper.assertTrue(direction == firstDirection,
                            "equally open sides repicked the opposite direction after a distant hazard moved; first="
                                    + firstDirection + ", second=" + direction);
                } else {
                    helper.assertTrue(direction == -firstDirection,
                            "remembered strafe side overrode an obstacle instead of taking the open side");
                    for (int y = 0; y < 3; y++) {
                        helper.getLevel().setBlock(obstacle.above(y), Blocks.AIR.defaultBlockState(), 3);
                    }
                    helper.succeed();
                    return;
                }
            }
            if (previous == RangedCombatState.STRAFE && state == RangedCombatState.HOLD) {
                if (bursts == 1) {
                    hazard.snapTo(archer.getX() - 12.0D, archer.getY(), archer.getZ());
                } else if (bursts == 2) {
                    Vec3 lateral = Vec3.directionFromRotation(0.0F, archer.getYRot() - 90.0F);
                    BlockPos wall = BlockPos.containing(archer.position().add(lateral.scale(firstDirection * 2.0D)));
                    obstacle = wall;
                    setWallColumn(helper, wall);
                    helper.getLevel().setBlock(wall.above(2), Blocks.STONE.defaultBlockState(), 3);
                }
            }
            archer.travel(new Vec3(archer.xxa, 0.0D, archer.zza));
            previous = state;
        }
        helper.fail("fixture did not complete three strafe starts; bursts=" + bursts
                + ", state=" + previous + ", pos=" + archer.position());
    }

    @GameTest(batch = "mca_archer_safe_retreat_stop", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 120)
    public static void safeGroundedShotReleasesUnfinishedEmergencyWaypoint(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(20, 2, 20));
        prepareFlatArea(helper, start, 24, 4);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        archer.setNoAi(true);
        archer.setOnGround(true);
        Skeleton target = spawnSkeleton(helper, start.east(2), archer);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));
        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long now = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, now);
        movement.tick(helper.getLevel(), archer, now + 1);
        WalkTarget escape = archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(RangedCombatState.current(archer).orElse(null) == RangedCombatState.EMERGENCY_FLEE,
                "fixture did not publish an emergency escape");
        // A pursuer's movement or a bent route can provide a shot before the
        // original endpoint. Reproduce that pose without depending on ranking.
        archer.snapTo(target.getX(), target.getY(), target.getZ() - 11.0D);
        archer.setOnGround(true);
        helper.assertTrue(!((CombatEscapePositionTracker) escape.getTarget()).isReached(archer, 0),
                "fixture accidentally reached its original escape endpoint");
        for (int tick = 2; tick <= 5; tick++) {
            archer.getSensing().tick();
            movement.tick(helper.getLevel(), archer, now + tick);
        }
        var settled = RangedCombatState.current(archer).orElse(null);
        helper.assertTrue((settled == RangedCombatState.HOLD || settled == RangedCombatState.STRAFE)
                        && !archer.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                "safe grounded firing pose kept following an obsolete emergency waypoint; state="
                        + RangedCombatState.current(archer) + ", walk="
                        + archer.getBrain().getMemory(MemoryModuleType.WALK_TARGET));
        helper.succeed();
    }

    @GameTest(batch = "mca_archer_stable_strafe", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 360)
    public static void stableTargetUsesBoundedStrafeBursts(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(56, 2, 56));
        prepareFlatArea(helper, start.east(5), 40);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        int[] ticks = {0};
        int[] holdTicks = {0};
        int[] currentRunTicks = {0};
        int[] currentRunSign = {0};
        int[] completedRuns = {0};
        int[] lastRunEndTick = {-1000};

        helper.onEachTick(() -> {
            ticks[0]++;
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (state == RangedCombatState.HOLD) {
                holdTicks[0]++;
            }

            if (state == RangedCombatState.STRAFE) {
                if (currentRunTicks[0] == 0) {
                    int nonStrafeGap = ticks[0] - lastRunEndTick[0] - 1;
                    if (completedRuns[0] > 0) {
                        helper.assertTrue(nonStrafeGap >= 20, "STRAFE cooldown gap was only " + nonStrafeGap + " ticks");
                    }
                }

                currentRunTicks[0]++;
                int sign = Math.abs(archer.xxa) < 1.0E-3F ? 0 : archer.xxa > 0.0F ? 1 : -1;
                if (sign != 0) {
                    if (currentRunSign[0] == 0) {
                        currentRunSign[0] = sign;
                    } else {
                        helper.assertTrue(sign == currentRunSign[0], "STRAFE direction reversed inside one burst");
                    }
                }
                helper.assertTrue(currentRunTicks[0] <= 40, "STRAFE burst exceeded 40 ticks");
            } else if (currentRunTicks[0] > 0) {
                if (state == RangedCombatState.HOLD) {
                    helper.assertTrue(currentRunTicks[0] >= 24,
                            "clear-lane STRAFE burst returned to HOLD after only " + currentRunTicks[0] + " ticks");
                    helper.assertTrue(currentRunTicks[0] <= 40,
                            "clear-lane STRAFE burst lasted " + currentRunTicks[0] + " ticks");
                    completedRuns[0]++;
                    lastRunEndTick[0] = ticks[0] - 1;
                }
                currentRunTicks[0] = 0;
                currentRunSign[0] = 0;
            }

            if (ticks[0] >= 280) {
                helper.assertTrue(completedRuns[0] >= 2, "stable target produced fewer than two completed STRAFE bursts: " + completedRuns[0]);
                helper.assertTrue(holdTicks[0] > 0, "stable target never returned to HOLD between STRAFE bursts");
                helper.succeed();
            }
        });
    }

    @GameTest(batch = "mca_archer_blocked_strafe", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 260)
    public static void blockedStrafeCancelsWithoutDirectionFlip(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        prepareFlatArea(helper, start.east(5), 12);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, start.east(10));
        archer.setNoAi(true);
        archer.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        seedNearbyEnemies(archer, List.of(target));

        ArcherMovementTask<VillagerEntityMCA> movement = new ArcherMovementTask<>(15);
        long gameTime = helper.getLevel().getGameTime();
        movement.start(helper.getLevel(), archer, gameTime);

        boolean[] blockedBurst = {false};
        boolean[] sawCancellation = {false};
        int[] cancellationTick = {-1};
        int[] ticks = {0};

        helper.onEachTick(() -> {
            ticks[0]++;
            movement.tick(helper.getLevel(), archer, gameTime + ticks[0]);
            RangedCombatState state = RangedCombatState.current(archer).orElse(null);
            if (!blockedBurst[0] && state == RangedCombatState.STRAFE) {
                blockedBurst[0] = true;
                BlockPos feet = archer.blockPosition();
                for (BlockPos side : List.of(feet.north(), feet.south(), feet.east(), feet.west())) {
                    helper.getLevel().setBlock(side, Blocks.STONE.defaultBlockState(), 3);
                    helper.getLevel().setBlock(side.above(), Blocks.STONE.defaultBlockState(), 3);
                }
                return;
            }

            if (blockedBurst[0] && !sawCancellation[0]) {
                if (state == RangedCombatState.HOLD) {
                    sawCancellation[0] = true;
                    cancellationTick[0] = ticks[0];
                } else if (ticks[0] > 80) {
                    helper.fail("blocked STRAFE did not cancel to HOLD; state=" + state);
                }
                return;
            }

            if (sawCancellation[0]) {
                int sinceCancellation = ticks[0] - cancellationTick[0];
                if (sinceCancellation < 40) {
                    helper.assertTrue(state != RangedCombatState.STRAFE, "opposite STRAFE restarted before cooldown expiry at +" + sinceCancellation + " ticks");
                } else {
                    helper.succeed();
                }
            }
        });
    }

    @GameTest(batch = "mca_archer_strafe", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void sameBlockLeftRightShimmyDoesNotRecur(GameTestHelper helper) {
        cleanupTestEntities();
        BlockPos start = helper.absolutePos(new BlockPos(6, 2, 6));
        BlockPos targetPos = start.east(10);
        prepareFlatArea(helper, start.east(5), 10);
        VillagerEntityMCA archer = spawnArcher(helper, start);
        Zombie target = spawnTarget(helper, targetPos);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        target.setHealth(200.0F);
        archer.getBrain().setMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, target);

        Vec3 origin = archer.position();
        Vec3 toTarget = target.position().subtract(origin).multiply(1.0, 0.0, 1.0).normalize();
        Vec3 lateral = new Vec3(-toTarget.z, 0.0, toTarget.x);
        double[] lastProjection = {0.0D};
        Deque<Double> projections = new ArrayDeque<>();
        Deque<Integer> signs = new ArrayDeque<>();
        projections.add(0.0D);
        int[] ticks = {0};

        helper.onEachTick(() -> {
            ticks[0]++;
            double projection = archer.position().subtract(origin).dot(lateral);
            double delta = projection - lastProjection[0];
            // Measure actual reversals in one fixed world-space frame. Local strafe input
            // changes its world direction with yaw and cannot be mixed with this projection.
            int sign = Math.abs(delta) < 1.0E-3D ? 0 : delta > 0.0D ? 1 : -1;
            lastProjection[0] = projection;

            projections.addLast(projection);
            signs.addLast(sign);
            if (projections.size() > 21) {
                projections.removeFirst();
            }
            if (signs.size() > 20) {
                signs.removeFirst();
            }

            int lastSign = 0;
            int signChanges = 0;
            for (int sampleSign : signs) {
                if (sampleSign == 0) {
                    continue;
                }
                if (lastSign != 0 && sampleSign != lastSign) {
                    signChanges++;
                }
                lastSign = sampleSign;
            }
            double minProjection = projections.stream().mapToDouble(Double::doubleValue).min().orElse(projection);
            double maxProjection = projections.stream().mapToDouble(Double::doubleValue).max().orElse(projection);

            if (signChanges > 1 && maxProjection - minProjection < 1.0D) {
                helper.fail("repeated left/right shimmy inside one block over 20 ticks: signChanges=" + signChanges
                        + ", envelope=" + (maxProjection - minProjection) + ", pos=" + archer.position());
                return;
            }
            if (ticks[0] >= 260) {
                helper.succeed();
            }
        });
    }

    private static VillagerEntityMCA spawnArcher(GameTestHelper helper, BlockPos start) {
        return spawnArcher(helper, start, Items.BOW.getDefaultInstance());
    }

    private static VillagerEntityMCA spawnArcher(GameTestHelper helper, BlockPos start, ItemStack weapon) {
        helper.getLevel().getChunk(start);
        VillagerEntityMCA archer = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withProfession(ProfessionsMCA.ARCHER)
                .withPosition(Vec3.atBottomCenterOf(start))
                .withName("Archer Combat Movement Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        archer.setItemSlot(EquipmentSlot.MAINHAND, weapon);
        archer.refreshBrain(helper.getLevel());
        TEST_ENTITIES.add(archer);
        return archer;
    }

    private static Zombie spawnTarget(GameTestHelper helper, BlockPos pos) {
        helper.getLevel().getChunk(pos);
        Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (target == null) {
            throw new IllegalStateException("failed to create zombie target");
        }
        target.snapTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        target.setNoAi(true);
        helper.getLevel().addFreshEntity(target);
        TEST_ENTITIES.add(target);
        return target;
    }

    private static Skeleton spawnSkeleton(GameTestHelper helper, BlockPos pos, VillagerEntityMCA target) {
        helper.getLevel().getChunk(pos);
        Skeleton skeleton = EntityTypes.SKELETON.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (skeleton == null) {
            throw new IllegalStateException("failed to create skeleton threat");
        }
        skeleton.snapTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        skeleton.setNoAi(true);
        skeleton.setTarget(target);
        skeleton.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0D);
        skeleton.setHealth(200.0F);
        helper.getLevel().addFreshEntity(skeleton);
        TEST_ENTITIES.add(skeleton);
        return skeleton;
    }

    private static void seedNearbyEnemies(VillagerEntityMCA archer, List<? extends LivingEntity> enemies) {
        archer.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.copyOf(enemies));
        seedVisibleEnemies(archer, enemies);
    }

    private static void seedVisibleEnemies(VillagerEntityMCA archer, List<? extends LivingEntity> enemies) {
        archer.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities(
                        (net.minecraft.server.level.ServerLevel) archer.level(), archer, List.copyOf(enemies)
                )
        );
    }

    private static void setWallColumn(GameTestHelper helper, BlockPos feet) {
        helper.getLevel().setBlock(feet, Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.above(), Blocks.STONE.defaultBlockState(), 3);
    }

    private static void cleanupTestEntities() {
        TEST_ENTITIES.forEach(Entity::discard);
        TEST_ENTITIES.clear();
    }

    private static boolean tracksEntity(WalkTarget walkTarget, Entity entity) {
        return walkTarget != null
                && walkTarget.getTarget() instanceof EntityTracker tracker
                && tracker.getEntity() == entity;
    }

    private static double minimumDistanceSquared(Vec3 position, List<? extends Entity> threats) {
        double minimum = Double.POSITIVE_INFINITY;
        for (Entity threat : threats) {
            minimum = Math.min(minimum, position.distanceToSqr(threat.position()));
        }
        return minimum;
    }

    private static float yawTo(Vec3 from, Vec3 to) {
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        return (float)(Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
    }

}
