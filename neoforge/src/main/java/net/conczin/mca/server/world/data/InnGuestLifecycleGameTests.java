package net.conczin.mca.server.world.data;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.brain.tasks.EnterBuildingTask;
import net.conczin.mca.entity.ai.navigation.PersistentPathTarget;
import net.conczin.mca.gametest.GameTestTerrain;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.server.world.data.villageComponents.VillageInnManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class InnGuestLifecycleGameTests {
    private static final String BATCH = "mca_natural_inn_day";
    private static final String HIRE = "mca_inn_hire";
    private static final String NO_BELL = "mca_inn_no_bell";
    private static final String SOCIAL = "mca_inn_social";
    private static final String ORDERS = "mca_inn_orders";
    private static final List<ChunkPos> chunks = new ArrayList<>();
    private static final List<Observation> actors = new ArrayList<>();
    private static long originalTime;
    private static boolean daylight;
    private static float arrivalChance;
    private static Village village;

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 24200)
    public static void guestsFindTheirInnAndSleepAfterDaytimeVisits(GameTestHelper helper) {
        runDay(helper, BATCH);
    }

    @GameTest(batch = HIRE, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 24200)
    public static void idleMercenarySleepsAfterHire(GameTestHelper helper) {
        runDay(helper, HIRE);
    }

    @GameTest(batch = NO_BELL, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 24200)
    public static void guestsWithoutBellStillReturnAndSleep(GameTestHelper helper) {
        runDay(helper, NO_BELL);
    }

    @GameTest(batch = SOCIAL, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 1400)
    public static void guestStopsApproachingWhenResidentFallsAsleep(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos center = prepareDay(helper);
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == -1 || x == 7 || z != 0) level.setBlockAndUpdate(center.offset(x, 0, z), Blocks.OAK_FENCE.defaultBlockState());
            }
        }
        BlockPos bed = GameTestTerrain.placeBed(level, center.east(5), Direction.EAST, Blocks.RED_BED.defaultBlockState());
        var resident = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(center.east(4))).spawn(MobSpawnType.STRUCTURE);
        resident.setNoAi(true); // Only the target is controlled. The guest chooses its own approach.
        var guest = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(center)).spawn(MobSpawnType.STRUCTURE);
        guest.setProfession(ProfessionsMCA.ADVENTURER);
        actors.add(new Observation("resident", resident));
        actors.add(new Observation("guest", guest));
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(follows(guest, resident), "guest never approached an awake resident");
        }).thenExecute(() -> resident.startSleeping(bed)).thenIdle(3).thenExecute(() -> {
            helper.assertTrue(resident.isSleeping(), "control woke unexpectedly");
            helper.assertFalse(follows(guest, resident), "guest kept walking toward a sleeping resident");
        }).thenSucceed();
    }

    private static boolean follows(VillagerEntityMCA actor, VillagerEntityMCA resident) {
        return actor.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                .filter(w -> w.getTarget() instanceof EntityTracker t && t.getEntity() == resident).isPresent();
    }

    @GameTest(batch = ORDERS, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 600)
    public static void mercenaryOrdersTakePrecedenceAtBedtime(GameTestHelper helper) {
        var level = helper.getLevel();
        var center = prepareDay(helper);
        level.setDayTime(12450);
        var mercenary = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(center)).spawn(MobSpawnType.STRUCTURE);
        actors.add(new Observation("mercenary", mercenary));
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "InnOrders"));
        player.moveTo(Vec3.atBottomCenterOf(center.east(10)));
        player.getInventory().add(new ItemStack(Items.EMERALD, 5));
        var commands = mercenary.getInteractions();
        helper.assertTrue(commands.handle(player, "hire_short") && commands.handle(player, "stay"), "stay command failed");
        helper.startSequence().thenIdle(100).thenExecute(() -> {
            helper.assertTrue(mercenary.blockPosition().equals(center) && !mercenary.getBrain().isActive(Activity.REST),
                    "bedtime displaced stay order");
            helper.assertTrue(commands.handle(player, "follow"), "follow command failed");
        }).thenWaitUntil(() -> {
            helper.assertTrue(mercenary.distanceTo(player) < 4, "mercenary did not follow after bedtime");
        }).thenExecute(() -> {
            helper.assertTrue(commands.handle(player, "move"), "release command failed");
        }).thenWaitUntil(() -> {
            helper.assertTrue(mercenary.getBrain().isActive(Activity.REST)
                    && mercenary.getResidency().getHome().isEmpty(), "free mercenary without a bed did not resume rest");
        }).thenSucceed();
    }

    @AfterBatch(batch = ORDERS)
    public static void cleanupOrders(ServerLevel level) { cleanup(level); }

    private static BlockPos prepareDay(GameTestHelper helper) {
        var level = helper.getLevel();
        originalTime = level.getDayTime();
        daylight = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
        arrivalChance = Config.getInstance().adventurerAtInnChancePerMinute;
        level.setDayTime(1000);
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(true, level.getServer());
        BlockPos center = helper.absolutePos(new BlockPos(56, 1, 56));
        GameTestTerrain.prepareFlatArea(helper, center, 24, 5, chunks);
        for (int i = -22; i <= 22; i++) {
            for (var edge : List.of(center.offset(i, 0, 22), center.offset(i, 0, -22),
                    center.offset(22, 0, i), center.offset(-22, 0, i))) {
                level.setBlockAndUpdate(edge, Blocks.OAK_FENCE.defaultBlockState());
            }
        }
        return center;
    }

    private static void runDay(GameTestHelper helper, String scenario) {
        var level = helper.getLevel();
        BlockPos center = prepareDay(helper);
        var manager = VillageManager.get(level);
        level.setBlockAndUpdate(center, Blocks.BELL.defaultBlockState());
        helper.assertTrue(manager.processBuilding(center) == Building.validationResult.SUCCESS, "bell registration failed");
        village = manager.findNearestVillage(center, 0).orElseThrow();
        // Keep the doorway outside the bell gathering area.
        BlockPos inn = center.offset(-15, 0, 7);
        BlockPos house = center.offset(3, 0, 3);
        registerRoom(helper, inn, true);
        registerRoom(helper, house, false);
        helper.assertTrue(village.getBuildingsOfType("inn").count() == 1
                && village.getBuildingsOfType("house").count() == 1, "expected one inn and one house in the bell village");

        var resident = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(house.offset(3, 0, 1))).spawn(MobSpawnType.STRUCTURE);
        resident.setVillagerXp(1); // Keep the control out of guard recruitment.
        actors.add(new Observation("resident", resident));
        spawnGuests(helper, inn);
        if (NO_BELL.equals(scenario)) level.removeBlock(center, false);
        var innRoom = village.getBuildingsOfType("inn").findFirst().orElseThrow();
        helper.startSequence().thenExecuteFor(24000, () -> {
            for (var actor : actors) actor.observe(helper, center, innRoom);
            var early = actors.get(1);
            if (HIRE.equals(scenario) && early.actor.isInnGuest() && early.claimed
                    && early.actor.getBrain().hasMemoryValue(MemoryModuleType.MEETING_POINT)
                    && level.getDayTime() < 9000) hire(helper, early, center);
            var returning = actors.get(2);
            if (HIRE.equals(scenario) && returning.eveningTrip != null && returning.actor.isInnGuest()) {
                hire(helper, returning, center);
                helper.assertFalse(returning.actor.getBrain().isMemoryValue(MemoryModuleType.WALK_TARGET, returning.eveningTrip),
                        "new mercenary retained the trip to the inn");
            }
        }).thenExecute(() -> {
            for (var actor : actors) actor.report();
            helper.assertTrue(Math.abs(level.getDayTime() - 25000) <= 2,
                    "daylight cycle incomplete " + level.getDayTime());
            helper.assertTrue(actors.getFirst().slept && actors.getFirst().woke && actors.getFirst().foundInn,
                    "control did not find the inn, sleep and wake");
            List<String> failures = new ArrayList<>();
            for (var guest : actors.subList(1, actors.size())) {
                String name = guest.name;
                if (!guest.claimed || !guest.slept || !guest.woke || guest.rest == 0) failures.add(name + " missed sleep or wake-up");
                if (guest.actor.getResidency().getHomeVillage().isPresent()) failures.add(name + " enrolled as resident");
                if (HIRE.equals(scenario)) {
                    if (guest.actor.getProfession() != ProfessionsMCA.MERCENARY) failures.add(name + " was never hired");
                    if (guest == actors.get(1) && (guest.met || guest.eveningTrip != null)) failures.add("early hire used visitor routine");
                    if (guest == actors.get(2) && guest.eveningTrip == null) failures.add("no mid-trip hire occurred");
                    continue;
                }
                if (!guest.foundInn) failures.add(name + " could not find the inn outside");
                if (guest.met != BATCH.equals(scenario)) failures.add(name + " incorrect bell attendance");
                if (!guest.insideAtBedtime || !(guest.stayedInside || guest.completedEarlierTrip || guest.eveningTrip != null)) {
                    failures.add(name + " neither stayed inside nor returned to the inn by bedtime");
                }
                if (guest.chasingSleeper > 20) failures.add(name + " pursued a sleeper");
            }
            helper.assertTrue(failures.isEmpty(), String.join(", ", failures));
            if (BATCH.equals(scenario)) {
                var guest = actors.get(1).actor;
                var pois = level.getPoiManager();
                helper.assertTrue(guest.getBrain().getMemory(MemoryModuleType.MEETING_POINT)
                        .filter(point -> point.pos().equals(center)).isPresent(), "guest did not reserve the bell");
                int free = pois.getFreeTickets(center);
                guest.setDespawnDelay(1);
                guest.aiStep();
                helper.assertTrue(guest.isRemoved(), "guest did not depart");
                helper.assertTrue(pois.getFreeTickets(center) == free + 1, "departing guest leaked its bell ticket");
            }
        }).thenSucceed();
    }

    private static void hire(GameTestHelper helper, Observation guest, BlockPos center) {
        var level = helper.getLevel();
        helper.assertTrue(guest.claimed, "guest had no inn bed before hire");
        var bell = guest.actor.getBrain().getMemory(MemoryModuleType.MEETING_POINT);
        int free = level.getPoiManager().getFreeTickets(center);
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "InnHire"));
        player.getInventory().add(new ItemStack(Items.EMERALD, 5));
        helper.assertTrue(guest.actor.getInteractions().handle(player, "hire_short")
                && guest.actor.getProfession() == ProfessionsMCA.MERCENARY, "hire failed");
        if (bell.isPresent()) helper.assertTrue(level.getPoiManager().getFreeTickets(center) == free + 1
                && !guest.actor.getBrain().hasMemoryValue(MemoryModuleType.MEETING_POINT), "hire retained a bell reservation");
    }

    private static void registerRoom(GameTestHelper helper, BlockPos min, boolean inn) {
        var level = helper.getLevel();
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= 7; z++) {
                for (int y = 0; y <= 3; y++) {
                    if (x == -1 || z == -1 || x == 7 || z == 7 || y == 3) {
                        level.setBlockAndUpdate(min.offset(x, y, z), Blocks.OAK_PLANKS.defaultBlockState());
                    }
                }
            }
        }
        BlockPos entry = min.offset(3, 0, -1);
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
        level.setBlockAndUpdate(entry, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(entry.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(entry, door);
        level.setBlockAndUpdate(entry.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        for (int x = 0; x < (inn ? 7 : 1); x += 2) {
            GameTestTerrain.placeBed(level, min.offset(x, 0, 5), Direction.SOUTH, Blocks.RED_BED.defaultBlockState());
        }
        if (inn) {
            level.setBlockAndUpdate(min, Blocks.JUKEBOX.defaultBlockState());
            level.setBlockAndUpdate(min.east(6), Blocks.SMOKER.defaultBlockState());
        }
        var workflow = new RoomWorkflow(VillageManager.get(level), level);
        var scan = workflow.analyzeBuildingAddition(min.offset(3, 0, 2));
        String type = inn ? "inn" : "house";
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS, type + " scan " + scan.result());
        helper.assertTrue(workflow.commitAddition(scan, scan.isAmbiguous() ? type : null).status() == RoomWorkflow.Status.COMMITTED,
                type + " registration failed");
    }

    private static void spawnGuests(GameTestHelper helper, BlockPos inn) {
        var level = helper.getLevel();
        var config = Config.getInstance();
        boolean traders = config.innSpawnsWanderingTraders;
        boolean adventurers = config.innSpawnsAdventurers;
        boolean cultists = config.innSpawnsCultists;
        var arrivals = new VillageInnManager(village);
        var bounds = AABB.encapsulatingFullBlocks(inn, inn.offset(6, 3, 6));
        try {
            config.adventurerAtInnChancePerMinute = 1;
            config.innSpawnsWanderingTraders = false;
            for (var profession : List.of(ProfessionsMCA.ADVENTURER, ProfessionsMCA.CULTIST)) {
                config.innSpawnsAdventurers = profession == ProfessionsMCA.ADVENTURER;
                config.innSpawnsCultists = profession == ProfessionsMCA.CULTIST;
                for (int attempt = 0; attempt < 128; attempt++) {
                    arrivals.updateInn(level);
                    var guests = level.getEntitiesOfClass(VillagerEntityMCA.class, bounds, v -> v.getProfession() == profession);
                    if (!guests.isEmpty()) {
                        actors.add(new Observation(profession.toString(), guests.getFirst()));
                        break;
                    }
                }
            }
            helper.assertTrue(actors.size() == 3, "missing guest spawn");
        } finally {
            config.innSpawnsWanderingTraders = traders;
            config.innSpawnsAdventurers = adventurers;
            config.innSpawnsCultists = cultists;
            config.adventurerAtInnChancePerMinute = 0;
        }
    }

    // Read the same candidate list as the daytime behavior without starting it or requesting a path.
    private static final class Observation extends EnterBuildingTask {
        final String name;
        final VillagerEntityMCA actor;
        boolean claimed, foundInn, slept, woke, met, stayedInside, insideAtBedtime;
        WalkTarget daytimeTrip, eveningTrip;
        boolean completedEarlierTrip;
        BlockPos firstBed;
        int rest, chasingSleeper;

        Observation(String name, VillagerEntityMCA actor) {
            super("inn", 0.5F);
            this.name = name;
            this.actor = actor;
        }

        void observe(GameTestHelper helper, BlockPos bell, Building inn) {
            long time = helper.getLevel().getDayTime();
            var brain = actor.getBrain();
            var home = brain.getMemory(MemoryModuleType.HOME);
            var walk = brain.getMemory(MemoryModuleType.WALK_TARGET);
            var control = actors.getFirst().actor;
            if (actor != control && control.isSleeping() && follows(actor, control)) chasingSleeper++;
            if (brain.isActive(Activity.REST)) rest++;
            if (time >= 12500 && time < 24010 && actor.isSleeping() && actor.getSleepingPos().filter(p -> p.equals(firstBed)).isPresent()) slept = true;
            if (time >= 9000 && time < 11000 && brain.isActive(Activity.MEET) && bell.closerToCenterThan(actor.position(), 7)) met = true;
            if (time == 10999) daytimeTrip = walk.orElse(null);
            if (time >= 11000 && time < 12500) {
                boolean inInn = inn.containsPos(actor.blockPosition());
                stayedInside = inInn && (time == 11000 || stayedInside);
                if (time == 12499) insideAtBedtime = inInn;
                // A daytime trip can survive the transition, especially without a bell.
                var current = walk.orElse(null);
                if (!inInn) completedEarlierTrip = false;
                if (current != null && current.getTarget() instanceof PersistentPathTarget target
                        && target.isRequiredFor(Activity.IDLE) && inn.containsPos(target.currentBlockPosition())) {
                    if (current == daytimeTrip && inInn) completedEarlierTrip = true;
                    if (current != daytimeTrip && !inInn && eveningTrip == null) eveningTrip = current;
                }
            }
            if (time > 24010 && slept && !actor.isSleeping()) woke = true;
            if (helper.getTick() % 20 != 0) return;
            helper.assertTrue(actor.isAlive() && actor.tickCount + 5 >= helper.getTick(), name + " stopped ticking");
            if (firstBed == null && home.isPresent()) {
                firstBed = home.orElseThrow().pos();
                claimed = inn.containsPos(firstBed);
            }
            if (!foundInn && time < 12500 && !inn.containsPos(actor.blockPosition()) && (actor == control || claimed)) {
                foundInn = getMatchingBuildings(actor, "inn").contains(inn);
            }
        }

        void report() {
            MCA.LOGGER.info("[InnDay] {} -> {} bed={} bell={} foundInn={} stayedInside={} completedEarlierTrip={} eveningTrip={} insideAtBedtime={} restTicks={} slept={} woke={} targetingSleeperTicks={}",
                    name, actor.getProfession(), firstBed, met, foundInn, stayedInside, completedEarlierTrip, eveningTrip != null, insideAtBedtime,
                    rest, slept, woke, chasingSleeper);
        }
    }

    private static final String RELEASE = "mca_bell_release";

    @AfterBatch(batch = RELEASE)
    public static void cleanupRelease(ServerLevel level) { cleanup(level); }

    @GameTest(batch = RELEASE, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 1500)
    public static void residentBellRelease(GameTestHelper helper) {
        var level = helper.getLevel();
        var bell = prepareDay(helper);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        var pois = level.getPoiManager();
        int initial = pois.getFreeTickets(bell);
        for (int x : List.of(-3, 3)) {
            var villager = VillagerFactory.newVillager(level).withAge(0)
                    .withPosition(Vec3.atBottomCenterOf(bell.offset(x, 0, 0))).spawn(MobSpawnType.STRUCTURE);
            actors.add(new Observation("resident", villager));
        }
        helper.startSequence().thenWaitUntil(() -> {
            for (var o : actors) helper.assertTrue(o.actor.getBrain().getMemory(MemoryModuleType.MEETING_POINT)
                    .filter(p -> p.pos().equals(bell)).isPresent(), "waiting for bell");
        }).thenExecute(() -> {
            int claimed = pois.getFreeTickets(bell);
            helper.assertTrue(claimed == initial - 2, "expected two real bell claims");
            actors.getFirst().actor.die(level.damageSources().generic());
            int death = pois.getFreeTickets(bell);
            helper.assertTrue(death == claimed + 1, "death left a bell ticket");
            var zombie = actors.getLast().actor.convertTo(net.minecraft.world.entity.EntityType.ZOMBIE_VILLAGER, false);
            helper.assertTrue(zombie != null && actors.getLast().actor.isRemoved(), "conversion failed");
            int converted = pois.getFreeTickets(bell);
            MCA.LOGGER.info("[BellRelease] initial={} claimed={} death={} conversion={}", initial, claimed, death, converted);
            zombie.discard();
            helper.assertTrue(converted == initial, "successful zombie conversion left a bell ticket");
        }).thenSucceed();
    }

    @AfterBatch(batch = SOCIAL)
    public static void cleanupSocial(ServerLevel level) { cleanup(level); }

    @AfterBatch(batch = HIRE)
    public static void cleanupHire(ServerLevel level) { cleanup(level); }

    @AfterBatch(batch = NO_BELL)
    public static void cleanupNoBell(ServerLevel level) { cleanup(level); }

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        actors.forEach(a -> a.actor.discard());
        actors.clear();
        if (village != null) VillageManager.get(level).removeVillage(village.getId());
        village = null;
        Config.getInstance().adventurerAtInnChancePerMinute = arrivalChance;
        level.setDayTime(originalTime);
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(daylight, level.getServer());
        chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
        chunks.clear();
    }
}
