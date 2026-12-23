package net.conczin.mca.entity.ai.brain.sensor;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.SchedulesMCA;
import net.conczin.mca.registry.ProfessionsMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class GuardEnemiesSensorGameTests {
    private static final List<Entity> TEST_ENTITIES = new ArrayList<>();
    private static final List<ChunkPos> BEDTIME_FORCED_CHUNKS = new ArrayList<>();
    private static Long originalBedtimeDayTime;

    private GuardEnemiesSensorGameTests() {
    }

    private record Bedtime(VillagerEntityMCA guard, Zombie target, BlockPos head, BlockPos encounter) {}

    private static Bedtime prepareBedtime(GameTestHelper helper, VillagerProfession profession) {
        cleanupTestEntities();
        var level = helper.getLevel();
        originalBedtimeDayTime = getDayTime(level);
        setDayTime(level, 14990);

        BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos enemyPos = guardPos.east(24);
        prepareClearLane(helper, guardPos, enemyPos);
        // The air template has no floor alongside the sightline. Provide a
        // solid approach to HOME so falling into the void is not a false failure.
        for (BlockPos floor : BlockPos.betweenClosed(guardPos.offset(-4, -1, -5),
                guardPos.offset(9, -1, 5))) {
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(floor.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(floor.above(2), Blocks.AIR.defaultBlockState(), 3);
        }
        // Test bedtime selection, not long-distance pathfinding: HOME is beside the guard.
        BlockPos foot = guardPos.north();
        BlockPos head = foot.east();
        level.setBlock(foot.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(head.below(), Blocks.STONE.defaultBlockState(), 3);
        var bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState()
                .setValue(BedBlock.FACING, Direction.EAST)
                .setValue(BedBlock.PART, BedPart.FOOT);
        level.setBlock(foot, bed, 3);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 3);

        // The one-block air template only forces its own chunk. Actor offsets
        // can cross that boundary; getChunk alone does not enable entity ticks.
        BlockPos encounter = head.east(profession == ProfessionsMCA.ARCHER ? 6 : 2);
        for (BlockPos actorPos : List.of(guardPos, enemyPos, foot, head, encounter)) {
            ChunkPos chunk = ChunkPos.containing(actorPos);
            if (!level.getForceLoadedChunks().contains(chunk.pack())) {
                BEDTIME_FORCED_CHUNKS.add(chunk);
                level.setChunkForced(chunk.x(), chunk.z(), true);
            }
            level.getChunk(actorPos);
        }
        VillagerEntityMCA guard = VillagerFactory.newVillager(level)
                .withAge(0)
                .withProfession(profession)
                .withPosition(Vec3.atBottomCenterOf(guardPos))
                .withName("Guard Bedtime Combat Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        TEST_ENTITIES.add(guard);
        helper.assertTrue(level.getEntity(guard.getId()) == guard,
                "bedtime guard fixture was not added to the world");
        guard.refreshBrain(level);
        guard.getBrain().setSchedule(SchedulesMCA.GUARD);
        guard.getBrain().updateActivityFromSchedule(level.environmentAttributes(), level.getGameTime(), guard.position());
        helper.assertTrue(level.getPoiManager().take(poi -> poi.is(PoiTypes.HOME),
                        (poi, pos) -> pos.equals(head), head, 1).isPresent(),
                "fixture failed to reserve a real HOME bed");
        guard.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), head));

        Zombie target = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.STRUCTURE);
        if (target == null) {
            throw new IllegalStateException("failed to create distant enemy");
        }
        target.snapTo(enemyPos.getX() + 0.5D, enemyPos.getY(), enemyPos.getZ() + 0.5D);
        target.setNoAi(true);
        target.setTarget(guard);
        level.addFreshEntity(target);
        TEST_ENTITIES.add(target);
        new GuardEnemiesSensor().doTick(level, guard);
        helper.assertTrue(guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY)
                        .orElse(null) == target,
                "fixture guard failed to detect the 24-block enemy while on duty");
        // A distant monster detected by the guard sensor is not, by itself,
        // an ongoing fight. Do not seed ATTACK_TARGET: combat already underway
        // is covered by the separate REST target-continuity regression.
        guard.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        setDayTime(level, 15010);
        // The fixture jumps the time-of-day forward by 20 ticks without
        // advancing game time. Vanilla throttles schedule updates by 20 game
        // ticks; simulate that elapsed interval for this controlled handoff.
        guard.getBrain().updateActivityFromSchedule(level.environmentAttributes(), level.getGameTime() + 21L, guard.position());
        helper.assertTrue(guard.getBrain().isActive(Activity.REST),
                "guard did not enter its scheduled REST activity with no attack target");
        return new Bedtime(guard, target, head, encounter);
    }

    @GameTest(batch = "mca_guard_bedtime_far_enemy", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 240)
    public static void distantEnemyDoesNotKeepGuardAwakeAtBedtime(GameTestHelper helper) {
        var fixture = prepareBedtime(helper, ProfessionsMCA.GUARD);
        var level = helper.getLevel();
        var guard = fixture.guard();
        var target = fixture.target();
        var head = fixture.head();
        long started = level.getGameTime();
        helper.onEachTick(() -> {
            if (guard.isSleeping()) {
                helper.assertTrue(guard.getBrain().isActive(Activity.REST),
                        "guard fell asleep outside its REST activity");
                helper.assertTrue(guard.getSleepingPos().filter(head::equals).isPresent(),
                        "guard slept in a different bed");
                helper.assertTrue(guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty(),
                        "guard kept the distant enemy while sleeping");
                helper.succeed();
            } else if (level.getGameTime() - started >= 180) {
                helper.assertTrue(guard.tickCount > 0,
                        "bedtime guard never ticked after being spawned into the world");
                helper.fail("guard stayed awake at bedtime with a 24-block enemy: activity="
                        + guard.getBrain().getActiveNonCoreActivity() + ", attackTarget="
                        + guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                        + ", daytime=" + getDayTime(level)
                        + ", enemyDistance=" + guard.distanceTo(target)
                        + ", bedState=" + level.getBlockState(head)
                        + ", entityTicks=" + guard.tickCount
                        + ", home=" + guard.getBrain().getMemory(MemoryModuleType.HOME)
                        + ", walk=" + guard.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                        + ", path=" + guard.getNavigation().getPath()
                        + ", pos=" + guard.position());
            }
        });
    }

    @GameTest(batch = "mca_guard_wake", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 520)
    public static void sleepingGuardGetsUpToFight(GameTestHelper helper) {
        checkSleepingDefender(helper, ProfessionsMCA.GUARD);
    }

    @GameTest(batch = "mca_archer_wake", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 520)
    public static void sleepingArcherGetsUpToShoot(GameTestHelper helper) {
        checkSleepingDefender(helper, ProfessionsMCA.ARCHER);
    }

    private static void checkSleepingDefender(GameTestHelper helper, VillagerProfession profession) {
        var fixture = prepareBedtime(helper, profession);
        var level = helper.getLevel();
        var guard = fixture.guard();
        var target = fixture.target();
        var head = fixture.head();
        boolean archer = profession == ProfessionsMCA.ARCHER;
        // Keep fighting beyond vanilla's 100-tick wake cooldown.
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
        target.setHealth(500);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        helper.onEachTick(new Runnable() {
            int engaged;
            boolean approached;
            boolean attacked;

            @Override
            public void run() {
                if (!approached) {
                    if (guard.isSleeping()) {
                        helper.assertTrue(guard.getSleepingPos().filter(head::equals).isPresent(), "wrong bed");
                        helper.assertTrue(level.isPositionEntityTicking(fixture.encounter()),
                                "fixture must keep the approaching zombie's chunk entity ticking");
                        target.snapTo(Vec3.atBottomCenterOf(fixture.encounter()));
                        approached = true;
                    }
                    return;
                }
                if (engaged >= 120) {
                    if (guard.getSleepingPos().filter(head::equals).isPresent()) {
                        helper.succeed();
                    }
                    return;
                }
                helper.assertTrue(target.isAlive(), "zombie disappeared before sustained combat");
                if (guard.getBrain().isMemoryValue(MemoryModuleType.ATTACK_TARGET, target)) {
                    engaged++;
                }
                if (engaged > 0) {
                    helper.assertTrue(!guard.isSleeping() && !level.getBlockState(head).getValue(BedBlock.OCCUPIED),
                            "defender still in bed during combat, held=" + guard.getItemInHand(guard.getDominantHand())
                                    + ", drawing=" + guard.isUsingItem() + ", enemy health=" + target.getHealth());
                    attacked |= archer
                            ? !level.getEntitiesOfClass(AbstractArrow.class, guard.getBoundingBox().inflate(10),
                                    arrow -> arrow.getOwner() == guard).isEmpty()
                            : target.getLastHurtByMob() == guard;
                    if (engaged >= 120) {
                        helper.assertTrue(attacked, "defender never attacked the approaching zombie");
                        target.discard();
                    }
                }
            }
        });
    }

    @AfterBatch(batch = "mca_guard_wake")
    public static void restoreGuardWake(net.minecraft.server.level.ServerLevel level) {
        restoreBedtimeGameTest(level);
    }

    @AfterBatch(batch = "mca_archer_wake")
    public static void restoreArcherWake(net.minecraft.server.level.ServerLevel level) {
        restoreBedtimeGameTest(level);
    }

    @GameTest(batch = "mca_guard_bedtime_near_enemy", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void nearbyEnemyStillKeepsGuardDefendingAtBedtime(GameTestHelper helper) {
        cleanupTestEntities();
        var level = helper.getLevel();
        originalBedtimeDayTime = getDayTime(level);
        setDayTime(level, 15010);

        BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos enemyPos = guardPos.east(6);
        prepareClearLane(helper, guardPos, enemyPos);
        BlockPos foot = guardPos.north();
        BlockPos head = foot.east();
        level.setBlock(foot.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(head.below(), Blocks.STONE.defaultBlockState(), 3);
        var bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState()
                .setValue(BedBlock.FACING, Direction.EAST)
                .setValue(BedBlock.PART, BedPart.FOOT);
        level.setBlock(foot, bed, 3);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 3);

        VillagerEntityMCA guard = VillagerFactory.newVillager(level)
                .withAge(0)
                .withProfession(ProfessionsMCA.GUARD)
                .withPosition(Vec3.atBottomCenterOf(guardPos))
                .withName("Guard Nearby Bedtime Defense Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        TEST_ENTITIES.add(guard);
        guard.refreshBrain(level);
        guard.getBrain().setSchedule(SchedulesMCA.GUARD);
        helper.assertTrue(level.getPoiManager().take(poi -> poi.is(PoiTypes.HOME),
                        (poi, pos) -> pos.equals(head), head, 1).isPresent(),
                "fixture failed to reserve a real HOME bed");
        guard.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), head));

        Zombie target = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.STRUCTURE);
        if (target == null) {
            throw new IllegalStateException("failed to create nearby enemy");
        }
        target.snapTo(enemyPos.getX() + 0.5D, enemyPos.getY(), enemyPos.getZ() + 0.5D);
        target.setNoAi(true);
        level.addFreshEntity(target);
        TEST_ENTITIES.add(target);
        guard.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
        guard.getBrain().setActiveActivityIfPossible(Activity.IDLE);
        guard.getBrain().updateActivityFromSchedule(level.environmentAttributes(), level.getGameTime(), guard.position());

        helper.runAfterDelay(10, () -> {
            helper.assertTrue(target.isAlive() && guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                            .orElse(null) == target,
                    "a nearby hostile stopped being a valid attack target during REST");
            helper.assertTrue(!guard.isSleeping(),
                    "guard slept instead of defending against the nearby hostile");
            helper.succeed();
        });
    }

    @AfterBatch(batch = "mca_guard_bedtime_far_enemy")
    public static void restoreBedtimeGameTest(net.minecraft.server.level.ServerLevel level) {
        cleanupTestEntities();
        BEDTIME_FORCED_CHUNKS.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
        BEDTIME_FORCED_CHUNKS.clear();
        if (originalBedtimeDayTime != null) {
            setDayTime(level, originalBedtimeDayTime);
            originalBedtimeDayTime = null;
        }
    }

    @AfterBatch(batch = "mca_guard_bedtime_near_enemy")
    public static void restoreNearbyBedtimeGameTest(net.minecraft.server.level.ServerLevel level) {
        restoreBedtimeGameTest(level);
    }

    @GameTest(batch = "mca_guard_scan_bounds", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void distantFollowedPlayerDoesNotCreateUnboundedGuardScan(GameTestHelper helper)
            throws ReflectiveOperationException {
        BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
        VillagerEntityMCA guard = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withProfession(ProfessionsMCA.GUARD)
                .withPosition(Vec3.atBottomCenterOf(guardPos))
                .withName("Guard Scan Bounds Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        Player followedPlayer = helper.makeMockPlayer(GameType.SURVIVAL);
        Method getBounds = GuardEnemiesSensor.class.getDeclaredMethod(
                "getGuardScanBounds", AABB.class, Optional.class);
        getBounds.setAccessible(true);
        try {
            AABB guardOnly = guard.getBoundingBox().inflate(32.0D);

            followedPlayer.snapTo(guard.getX() + 24.0D, guard.getY(), guard.getZ());
            AABB nearbyFollowBounds = (AABB) getBounds.invoke(new GuardEnemiesSensor(),
                    guardOnly, Optional.of(followedPlayer.getBoundingBox().inflate(32.0D)));
            helper.assertTrue(nearbyFollowBounds.equals(
                            guardOnly.minmax(followedPlayer.getBoundingBox().inflate(32.0D))),
                    "nearby followed players should retain both 32-block defense areas");

            followedPlayer.snapTo(guard.getX() + 320.0D, guard.getY(), guard.getZ());
            AABB distantFollowBounds = (AABB) getBounds.invoke(new GuardEnemiesSensor(),
                    guardOnly, Optional.of(followedPlayer.getBoundingBox().inflate(32.0D)));
            helper.assertTrue(distantFollowBounds.equals(guardOnly),
                    "a distant followed player must not expand the guard scan across unloaded space; bounds="
                            + distantFollowBounds);
            helper.succeed();
        } finally {
            guard.discard();
            followedPlayer.discard();
        }
    }

    @GameTest(batch = "mca_guard_followed_player_defense", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void distantFollowedPlayerEnemiesAreScannedWithoutHugeBoundingBox(GameTestHelper helper) {
        // Keep the attacker in the test's ticking chunk and the sightline
        // above other templates, without changing terrain outside this fixture.
        BlockPos enemyPos = helper.absolutePos(new BlockPos(3, 140, 3));
        BlockPos guardPos = enemyPos.east(116);

        VillagerEntityMCA guard = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withProfession(ProfessionsMCA.GUARD)
                .withPosition(Vec3.atBottomCenterOf(enemyPos))
                .withName("Distant Followed Player Defense Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        Player followedPlayer = helper.makeMockPlayer(GameType.SURVIVAL);
        Zombie enemy = (Zombie) BuiltInRegistries.ENTITY_TYPE
                .getOptional(Identifier.withDefaultNamespace("zombie")).orElseThrow()
                .create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (enemy == null) {
            throw new IllegalStateException("failed to create followed player attacker");
        }
        try {
            guard.setNoAi(true);
            guard.refreshBrain(helper.getLevel());
            guard.snapTo(Vec3.atBottomCenterOf(guardPos).x, guardPos.getY(),
                    Vec3.atBottomCenterOf(guardPos).z);
            followedPlayer.snapTo(enemyPos.getX() - 3.5D, enemyPos.getY(), enemyPos.getZ() + 0.5D);
            enemy.snapTo(enemyPos.getX() + 0.5D, enemyPos.getY(), enemyPos.getZ() + 0.5D);
            enemy.setNoAi(true);
            enemy.setTarget(followedPlayer);
            helper.getLevel().addFreshEntity(enemy);
            guard.getBrain().setMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING, followedPlayer);

            helper.assertTrue(guard.distanceToSqr(enemy) > 32.0D * 32.0D,
                    "fixture enemy must be outside guard's own 32-block scan");
            helper.assertTrue(followedPlayer.distanceToSqr(enemy) < 32.0D * 32.0D,
                    "fixture enemy must be in followed player's defense range");
            helper.assertTrue(helper.getLevel().getEntitiesOfClass(
                            LivingEntity.class,
                            followedPlayer.getBoundingBox().inflate(32.0D),
                            candidate -> candidate == enemy).contains(enemy),
                    "fixture enemy must be queryable in the test's loaded area");
            helper.assertTrue(guard.getSensing().hasLineOfSight(enemy),
                    "fixture guard must have line of sight to distant enemy");
            helper.assertTrue(guard.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING)
                            .orElse(null) == followedPlayer && enemy.getTarget() == followedPlayer,
                    "fixture must preserve the followed-player memory and attacker target");

            new GuardEnemiesSensor().doTick(helper.getLevel(), guard);
            helper.assertTrue(guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY)
                            .orElse(null) == enemy,
                    "sensor failed to defend the distant followed player despite clear line of sight");
            helper.succeed();
        } finally {
            enemy.discard();
            guard.discard();
            followedPlayer.discard();
        }
    }

    @GameTest(batch = "mca_guard_enemy_range", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void guardSearchStopsAtThirtyTwoBlocks(GameTestHelper helper) {
        cleanupTestEntities();
        try {
            BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
            prepareClearLane(helper, guardPos, guardPos.east(34));
            VillagerEntityMCA guard = VillagerFactory.newVillager(helper.getLevel())
                    .withAge(0).withProfession(ProfessionsMCA.GUARD)
                    .withPosition(Vec3.atBottomCenterOf(guardPos)).spawn(EntitySpawnReason.STRUCTURE);
            guard.setNoAi(true);
            guard.refreshBrain(helper.getLevel());
            TEST_ENTITIES.add(guard);
            Zombie enemy = EntityTypes.ZOMBIE.create(helper.getLevel(), net.minecraft.world.entity.EntitySpawnReason.STRUCTURE);
            if (enemy == null) throw new IllegalStateException("No zombie for guard range regression");
            enemy.setNoAi(true);
            enemy.snapTo(guard.getX() + 32, guard.getY(), guard.getZ());
            helper.getLevel().addFreshEntity(enemy);
            TEST_ENTITIES.add(enemy);
            GuardEnemiesSensor sensor = new GuardEnemiesSensor();
            sensor.doTick(helper.getLevel(), guard);
            helper.assertTrue(guard.getBrain().isMemoryValue(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY, enemy),
                    "melee guard failed to acquire a visible enemy at the 32-block boundary");
            enemy.snapTo(guard.getX() + 33, guard.getY(), guard.getZ());
            sensor.doTick(helper.getLevel(), guard);
            helper.assertTrue(guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).isEmpty(),
                    "melee guard acquired a new enemy beyond the 32-block boundary");
            helper.succeed();
        } finally {
            cleanupTestEntities();
        }
    }

    @GameTest(batch = "mca_guard_enemy_range", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void guardDetectsVisibleEnemyBeyondVanillaSixteenBlockScan(GameTestHelper helper) {
        cleanupTestEntities();
        try {
            BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
            BlockPos targetPos = guardPos.east(24);
            prepareClearLane(helper, guardPos, targetPos);

            VillagerEntityMCA guard = VillagerFactory.newVillager(helper.getLevel())
                    .withAge(0)
                    .withProfession(ProfessionsMCA.GUARD)
                    .withPosition(Vec3.atBottomCenterOf(guardPos))
                    .withName("Guard Enemy Sensor Probe")
                    .spawn(EntitySpawnReason.STRUCTURE);
            guard.refreshBrain(helper.getLevel());
            TEST_ENTITIES.add(guard);

            LivingEntity nearby = EntityTypes.COW.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
            if (nearby == null) {
                throw new IllegalStateException("failed to create nearby entity");
            }
            BlockPos nearbyPos = guardPos.east(8);
            nearby.snapTo(nearbyPos.getX() + 0.5D, nearbyPos.getY(), nearbyPos.getZ() + 0.5D);
            helper.getLevel().addFreshEntity(nearby);
            TEST_ENTITIES.add(nearby);

            Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
            if (target == null) {
                throw new IllegalStateException("failed to create zombie target");
            }
            target.snapTo(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 0.5D);
            target.setNoAi(true);
            target.setTarget(guard);
            helper.getLevel().addFreshEntity(target);
            TEST_ENTITIES.add(target);

            guard.getBrain().eraseMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES);
            guard.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES);
            new GuardEnemiesSensor().doTick(helper.getLevel(), guard);
            Entity detected = guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null);
            List<LivingEntity> nearbyEntities = guard.getBrain()
                    .getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES)
                    .orElse(List.of());
            boolean targetInScan = helper.getLevel().getEntitiesOfClass(
                    LivingEntity.class,
                    guard.getBoundingBox().inflate(32.0D),
                    candidate -> candidate == target
            ).contains(target);
            boolean lineOfSight = guard.getSensing().hasLineOfSight(target);
            helper.assertTrue(
                    detected == target,
                    "guard sensor did not detect a visible enemy 24 blocks away; detected=" + detected
                            + ", targetInScan=" + targetInScan
                            + ", lineOfSight=" + lineOfSight
                            + ", distanceSqr=" + guard.distanceToSqr(target)
                            + ", guardPos=" + guard.position()
                            + ", targetPos=" + target.position()
                            + ", targetMobTargetIsGuard=" + (target.getTarget() == guard)
            );
            helper.assertTrue(
                    nearbyEntities.contains(nearby),
                    "guard sensor did not preserve vanilla nearby-entity memory inside 16 blocks"
            );
            helper.assertTrue(
                    !nearbyEntities.contains(target),
                    "guard sensor leaked a 24-block entity into vanilla 16-block nearby memory"
            );
            helper.succeed();
        } finally {
            cleanupTestEntities();
        }
    }

    @GameTest(batch = "mca_guard_priority_config", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void guardPriorityConfigChangesAreObservedWithoutRestart(GameTestHelper helper) {
        cleanupTestEntities();
        Map<String, Integer> previousTargets = Config.getInstance().guardsTargetEntities;
        boolean previousTargetMonsters = Config.getInstance().guardsTargetMonsters;
        try {
            BlockPos guardPos = helper.absolutePos(new BlockPos(3, 2, 3));
            BlockPos targetPos = guardPos.east(8);
            prepareClearLane(helper, guardPos, targetPos);

            VillagerEntityMCA guard = VillagerFactory.newVillager(helper.getLevel())
                    .withAge(0)
                    .withProfession(ProfessionsMCA.GUARD)
                    .withPosition(Vec3.atBottomCenterOf(guardPos))
                    .withName("Guard Config Refresh Probe")
                    .spawn(EntitySpawnReason.STRUCTURE);
            guard.refreshBrain(helper.getLevel());
            TEST_ENTITIES.add(guard);

            Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
            if (target == null) {
                throw new IllegalStateException("failed to create zombie target");
            }
            target.snapTo(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 0.5D);
            target.setNoAi(true);
            helper.getLevel().addFreshEntity(target);
            TEST_ENTITIES.add(target);

            Config.getInstance().guardsTargetMonsters = false;
            Config.getInstance().guardsTargetEntities = Map.of("minecraft:zombie", 4);
            GuardEnemiesSensor sensor = new GuardEnemiesSensor();
            sensor.doTick(helper.getLevel(), guard);
            helper.assertTrue(
                    guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).orElse(null) == target,
                    "configured zombie priority was not used before the config change"
            );

            Config.getInstance().guardsTargetEntities = Map.of("minecraft:zombie", -1);
            sensor.doTick(helper.getLevel(), guard);
            helper.assertTrue(
                    guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).isEmpty(),
                    "guard sensor retained stale configured priority after guardsTargetEntities changed"
            );
            helper.succeed();
        } finally {
            Config.getInstance().guardsTargetEntities = previousTargets;
            Config.getInstance().guardsTargetMonsters = previousTargetMonsters;
            cleanupTestEntities();
        }
    }

    @GameTest(batch = "mca_noncombat_nearby_memory", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void nonCombatVillagerNearbyMemoryRemainsBoundedAndSorted(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(40, 2, 40));
        prepareClearLane(helper, origin, origin.east(24));
        List<Entity> actors = new ArrayList<>();
        try {
            VillagerEntityMCA villager = VillagerFactory.newVillager(level).withAge(0)
                    .withPosition(Vec3.atBottomCenterOf(origin))
                    .spawn(EntitySpawnReason.STRUCTURE);
            actors.add(villager);
            villager.setNoAi(true);
            villager.refreshBrain(level);

            Cow farther = EntityTypes.COW.create(level, EntitySpawnReason.STRUCTURE);
            Cow closer = EntityTypes.COW.create(level, EntitySpawnReason.STRUCTURE);
            Zombie outside = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.STRUCTURE);
            if (farther == null || closer == null || outside == null) {
                throw new IllegalStateException("could not create noncombat scan fixture");
            }
            actors.add(farther);
            actors.add(closer);
            actors.add(outside);
            farther.setNoAi(true);
            closer.setNoAi(true);
            outside.setNoAi(true);
            farther.snapTo(villager.getX() + 8, villager.getY(), villager.getZ());
            closer.snapTo(villager.getX() + 4, villager.getY(), villager.getZ());
            outside.snapTo(villager.getX() + 24, villager.getY(), villager.getZ());
            helper.assertTrue(level.addFreshEntity(farther) && level.addFreshEntity(closer)
                            && level.addFreshEntity(outside),
                    "noncombat scan fixture actors must be admitted");
            helper.assertTrue(!villager.isGuard()
                            && villager.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING).isEmpty()
                            && villager.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty(),
                    "fixture must use the ordinary noncombat sensor branch");
            helper.assertTrue(farther.isAlive() && closer.isAlive() && outside.isAlive()
                            && villager.distanceToSqr(closer) == 16.0
                            && villager.distanceToSqr(farther) == 64.0
                            && villager.distanceToSqr(outside) == 576.0
                            && villager.hasLineOfSight(closer) && villager.hasLineOfSight(farther),
                    "fixture must contain two visible nearby actors and an outside hostile");
            villager.getBrain().setMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY, outside);

            // A normal sensor tick selects this villager's range for vanilla visibility checks.
            new GuardEnemiesSensor().tick(level, villager);
            var nearby = villager.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElseThrow();
            var visible = villager.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElseThrow();
            helper.assertTrue(nearby.stream().filter(actor -> actor == closer).count() == 1
                            && nearby.stream().filter(actor -> actor == farther).count() == 1
                            && nearby.indexOf(closer) < nearby.indexOf(farther),
                    "ordinary nearby memory lost, duplicated, or misordered the two cows");
            helper.assertTrue(visible.contains(closer) && visible.contains(farther),
                    "ordinary visible memory lost an eligible nearby cow");
            helper.assertTrue(!nearby.contains(outside) && !nearby.contains(villager)
                            && !visible.contains(outside) && !visible.contains(villager),
                    "ordinary 16-block sensor included the outside hostile or self");
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY).isEmpty(),
                    "ordinary noncombat scan retained or acquired a guard enemy");
            helper.succeed();
        } finally {
            actors.forEach(Entity::discard);
        }
    }

    @GameTest(batch = "mca_guard_merged_followed_scan", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void mergedFollowedPlayerScanPreservesNearbyActorsAndDefense(GameTestHelper helper) {
        assertFollowedPlayerScan(helper, false);
    }

    @GameTest(batch = "mca_guard_overlap_followed_scan", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void overlappingFollowedPlayerScanDoesNotDuplicateNearbyActors(GameTestHelper helper) {
        assertFollowedPlayerScan(helper, true);
    }

    private static void assertFollowedPlayerScan(GameTestHelper helper, boolean split) {
        var level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(40, 2, 40));
        List<Entity> actors = new ArrayList<>();
        try {
            VillagerEntityMCA guard = VillagerFactory.newVillager(level).withAge(0)
                    .withProfession(ProfessionsMCA.GUARD).withPosition(Vec3.atBottomCenterOf(origin))
                    .spawn(EntitySpawnReason.STRUCTURE);
            actors.add(guard);
            guard.setNoAi(true);
            guard.refreshBrain(level);

            Player followedPlayer = helper.makeMockPlayer(GameType.SURVIVAL);
            actors.add(followedPlayer);
            followedPlayer.snapTo(guard.getX() + (split ? 30 : 24), guard.getY(),
                    guard.getZ() + (split ? 30 : 0));
            Cow cow = EntityTypes.COW.create(level, EntitySpawnReason.STRUCTURE);
            Zombie enemy = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.STRUCTURE);
            if (cow == null || enemy == null) {
                throw new IllegalStateException("could not create followed-player scan fixture");
            }
            actors.add(cow);
            actors.add(enemy);
            cow.setNoAi(true);
            enemy.setNoAi(true);
            cow.snapTo(guard.getX() + 8, guard.getY(), guard.getZ() + 8);
            enemy.snapTo(guard.getX() + (split ? 36 : 40), guard.getY(),
                    guard.getZ() + (split ? 30 : 0));
            level.getChunk(cow.blockPosition());
            level.getChunk(enemy.blockPosition());
            helper.assertTrue(level.addFreshEntity(cow) && level.addFreshEntity(enemy),
                    "followed-player scan fixture actors must be admitted");
            enemy.setTarget(followedPlayer);
            guard.getBrain().setMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING, followedPlayer);

            AABB guardBounds = guard.getBoundingBox().inflate(32.0D);
            AABB playerBounds = followedPlayer.getBoundingBox().inflate(32.0D);
            AABB combined = guardBounds.minmax(playerBounds);
            double combinedVolume = combined.getXsize() * combined.getYsize() * combined.getZsize();
            double guardVolume = guardBounds.getXsize() * guardBounds.getYsize() * guardBounds.getZsize();
            helper.assertTrue((combinedVolume > 2 * guardVolume) == split
                            && guardBounds.intersects(cow.getBoundingBox())
                            && playerBounds.intersects(cow.getBoundingBox())
                            && guard.getBoundingBox().inflate(16.0D).intersects(cow.getBoundingBox()),
                    "fixture must exercise its intended merge/split geometry and overlapping nearby cow");
            helper.assertTrue(!guardBounds.intersects(enemy.getBoundingBox())
                            && playerBounds.intersects(enemy.getBoundingBox())
                            && followedPlayer.distanceToSqr(enemy) < 1024.0D
                            && enemy.isAlive() && guard.isGuard()
                            && followedPlayer.isAlive() && followedPlayer.level() == level
                            && guard.hasLineOfSight(cow) && guard.hasLineOfSight(enemy),
                    "fixture must contain a visible enemy outside guard range and inside player defense range");
            helper.assertTrue(level.getEntitiesOfClass(LivingEntity.class, playerBounds,
                            candidate -> candidate == enemy).contains(enemy)
                            && guard.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING)
                            .orElse(null) == followedPlayer && enemy.getTarget() == followedPlayer,
                    "fixture must expose the enemy to the player query and preserve the follow and attack targets");

            // A different mob's sensor may have run immediately before this guard's sensor.
            enemy.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(8.0D);
            new GuardEnemiesSensor().tick(level, enemy);
            new GuardEnemiesSensor().tick(level, guard);
            var nearby = guard.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElseThrow();
            var visible = guard.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElseThrow();
            helper.assertTrue(nearby.stream().filter(actor -> actor == cow).count() == 1,
                    "followed-player query lost or duplicated the overlapping nearby cow");
            helper.assertTrue(visible.contains(cow),
                    "overlapping nearby cow was missing from visible memory");
            helper.assertTrue(!nearby.contains(enemy) && !visible.contains(enemy),
                    "followed-player query leaked a distant enemy into vanilla nearby memories");
            helper.assertTrue(guard.getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY)
                            .orElse(null) == enemy,
                    "guard did not acquire the enemy attacking its followed player");
            helper.succeed();
        } finally {
            actors.forEach(Entity::discard);
        }
    }

    private static void prepareClearLane(GameTestHelper helper, BlockPos from, BlockPos to) {
        for (int x = from.getX(); x <= to.getX(); x++) {
            BlockPos feet = new BlockPos(x, from.getY(), from.getZ());
            helper.getLevel().getChunk(feet);
            helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
            helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void cleanupTestEntities() {
        TEST_ENTITIES.forEach(Entity::discard);
        TEST_ENTITIES.clear();
    }

    private static long getDayTime(ServerLevel level) {
        return level.clockManager().getInstance(level.dimensionType().defaultClock().orElseThrow()).totalTicks();
    }

    private static void setDayTime(ServerLevel level, long ticks) {
        level.clockManager().setTotalTicks(level.dimensionType().defaultClock().orElseThrow(), ticks);
        level.environmentAttributes().invalidateTickCache();
    }
}
