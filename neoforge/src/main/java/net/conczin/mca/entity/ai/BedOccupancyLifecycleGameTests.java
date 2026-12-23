package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.minecraft.world.entity.ConversionParams;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.gametest.GameTestPoi;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.util.InventoryUtils;
import net.conczin.mca.gametest.GameTestTerrain;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.server.SpawnQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.behavior.WakeUp;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@PrefixGameTestTemplate(false)
public final class BedOccupancyLifecycleGameTests {
    private static final String BATCH = "mca_bed_occupancy_lifecycle";
    private static final List<Mob> ACTORS = new ArrayList<>();

    private BedOccupancyLifecycleGameTests() {
    }

    @AfterBatch(batch = BATCH)
    public static void cleanActors(ServerLevel level) {
        for (Mob actor : ACTORS) {
            if (actor.isSleeping()) actor.stopSleeping();
            if (actor instanceof Villager villager) villager.releasePoi(MemoryModuleType.HOME);
            if (actor instanceof VillagerEntityMCA resident && level.getEntity(resident.getUUID()) == resident) {
                resident.getResidency().leaveVillage();
            }
            actor.discard();
        }
        ACTORS.clear();
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void normalWakeClearsOccupancyAndKeepsHome(GameTestHelper helper) {
        checkWake(helper, BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void archerWakeClearsOccupancyAndKeepsHome(GameTestHelper helper) {
        checkWake(helper, ProfessionsMCA.ARCHER);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingResidentSaveLoadKeepsBedAndSleepingPosition(GameTestHelper helper) {
        BlockPos head = placeBed(helper);
        VillagerEntityMCA source = spawnResident(helper, head,
                BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
        source.startSleeping(head);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        source.saveWithoutId(output);
        CompoundTag saved = output.buildResult();
        VillagerEntityMCA loaded = (VillagerEntityMCA) source.getType().create(helper.getLevel(), EntitySpawnReason.LOAD);
        helper.assertTrue(loaded != null, "could not create the reloaded resident");
        ACTORS.add(loaded);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), saved));
        helper.assertTrue(loaded.getSleepingPos().filter(head::equals).isPresent(),
                "save/load dropped the resident's sleeping position");
        helper.assertTrue(loaded.getBrain().getMemory(MemoryModuleType.HOME)
                        .filter(home -> home.pos().equals(head)).isPresent(),
                "save/load dropped the sleeping resident's HOME");
        assertOccupied(helper, head, true, "loading a valid sleeper cleared its occupied bed");
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void replacingSleepingVanillaVillagerDoesNotLeaveOccupiedBed(GameTestHelper helper) {
        BlockPos head = placeBed(helper);
        Villager source = EntityTypes.VILLAGER.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        helper.assertTrue(source != null, "could not create vanilla source villager");
        ACTORS.add(source);
        source.setNoAi(true);
        source.setPos(Vec3.atBottomCenterOf(head));
        boolean overwrite = Config.getInstance().overwriteOriginalVillagers;
        try {
            Config.getInstance().overwriteOriginalVillagers = false;
            helper.assertTrue(helper.getLevel().addFreshEntity(source), "fixture source was not admitted");
        } finally {
            Config.getInstance().overwriteOriginalVillagers = overwrite;
        }
        helper.assertTrue(helper.getLevel().getPoiManager().take(poi -> poi.is(PoiTypes.HOME),
                        (poi, pos) -> pos.equals(head), head, 1).isPresent(),
                "vanilla sleeper could not claim the fixture HOME");
        source.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(helper.getLevel().dimension(), head));
        source.startSleeping(head);
        assertOccupied(helper, head, true, "source did not occupy the fixture bed");

        // Drive the actual queued conversion used by MCA, without ticking unrelated AI.
        SpawnQueue.getInstance().convert(source);
        SpawnQueue.getInstance().tick(helper.getLevel());

        helper.assertTrue(source.isRemoved(), "queued conversion never removed its source");
        helper.getLevel().getEntitiesOfClass(VillagerEntityMCA.class,
                source.getBoundingBox().inflate(4)).forEach(ACTORS::add);
        assertOccupied(helper, head, false,
                "queued vanilla replacement discarded the sleeper but left occupied=true");
        helper.assertTrue(GameTestPoi.getFreeTickets(helper.getLevel().getPoiManager(), head) == 1,
                "queued replacement left its discarded source's HOME ticket claimed");
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void convertingSleepingResidentDoesNotLeaveOccupiedBed(GameTestHelper helper) {
        BlockPos head = placeBed(helper);
        VillagerEntityMCA source = spawnResident(helper, head,
                BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
        source.startSleeping(head);
        UUID identity = source.getUUID();

        Mob converted = source.convertTo(EntityTypes.ZOMBIE_VILLAGER,
                net.minecraft.world.entity.ConversionParams.single(source, false, false), convertedVillager -> {});
        helper.assertTrue(converted != null, "resident conversion failed");
        ACTORS.add(converted);
        helper.assertTrue(source.isRemoved() && identity.equals(converted.getUUID()),
                "conversion did not replace the source while preserving its identity");
        helper.assertTrue(!converted.isSleeping(), "converted zombie unexpectedly retained sleep");
        assertOccupied(helper, head, false,
                "MCA resident conversion discarded the sleeper but left occupied=true");
        helper.assertTrue(GameTestPoi.getFreeTickets(helper.getLevel().getPoiManager(), head) == 1,
                "zombification left the former resident's HOME ticket claimed");
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void rejectedInfectionKeepsSleepingResidentAndEquipmentUntilAccepted(GameTestHelper helper) {
        var world = helper.getLevel();
        BlockPos head = placeBed(helper);
        var source = spawnResident(helper, head,
                BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
        UUID id = source.getUUID();
        var coat = new ItemStack(Items.LEATHER_CHESTPLATE);
        var prop = InventoryUtils.temporary(new ItemStack(Items.FISHING_ROD));
        source.setItemSlot(EquipmentSlot.CHEST, coat);
        source.setItemSlot(EquipmentSlot.OFFHAND, prop);
        source.addTag("resident");
        source.addEffect(new MobEffectInstance(MobEffects.SPEED, 600, 1));
        source.startSleeping(head);
        var attempts = new ArrayList<ZombieVillagerEntityMCA>();
        Consumer<EntityJoinLevelEvent> veto = event -> {
            if (event.getLevel() == world && event.getEntity() instanceof ZombieVillagerEntityMCA target && id.equals(target.getUUID())) {
                attempts.add(target);
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
        Mob refused;
        try {
            refused = source.convertTo(EntityTypes.ZOMBIE_VILLAGER, ConversionParams.single(source, true, false), converted -> {});
        } finally {
            NeoForge.EVENT_BUS.unregister(veto);
        }
        helper.assertTrue(attempts.size() == 1, "fixture did not veto one infection through the regular join event");
        helper.assertTrue(refused == null && !source.isRemoved() && world.getEntity(id) == source,
                "rejected infection lost its source or returned an unregistered replacement");
        helper.assertTrue(source.isSleeping() && source.getBrain().getMemory(MemoryModuleType.HOME)
                        .filter(home -> home.pos().equals(head)).isPresent() && GameTestPoi.getFreeTickets(world.getPoiManager(), head) == 0,
                "rejected infection woke its source or released HOME");
        assertOccupied(helper, head, true, "rejected infection freed the bed");
        helper.assertTrue(source.entityTags().contains("resident") && source.hasEffect(MobEffects.SPEED),
                "rejected infection removed the resident's tag or effect");
        helper.assertTrue(source.getItemBySlot(EquipmentSlot.CHEST) == coat && !coat.isEmpty()
                        && source.getItemBySlot(EquipmentSlot.OFFHAND) == prop && !prop.isEmpty(),
                "rejected infection moved equipment or removed temporary items");

        Mob accepted = source.convertTo(EntityTypes.ZOMBIE_VILLAGER, ConversionParams.single(source, true, false), converted -> {});
        helper.assertTrue(accepted != null && world.getEntity(id) == accepted && source.isRemoved(),
                "infection did not replace exactly the original villager on retry");
        ACTORS.add(accepted);
        var speed = accepted.getEffect(MobEffects.SPEED);
        helper.assertTrue(accepted.entityTags().contains("resident") && speed != null && speed.getAmplifier() == 1,
                "accepted infection lost the resident's tag or active effect");
        helper.assertTrue(accepted.getItemBySlot(EquipmentSlot.CHEST).is(Items.LEATHER_CHESTPLATE)
                        && accepted.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty(),
                "retry failed to transfer only real equipment");
        var candidate = attempts.getFirst();
        helper.assertTrue(candidate.entityTags().contains("resident") && candidate.hasEffect(MobEffects.SPEED),
                "join veto saw a candidate without the resident's tag or effect");
        helper.assertTrue(GameTestPoi.getFreeTickets(world.getPoiManager(), head) == 1, "successful retry left HOME claimed");
        assertOccupied(helper, head, false, "successful retry left the bed occupied");
        helper.succeed();
    }

    private static void checkWake(GameTestHelper helper, VillagerProfession profession) {
        BlockPos head = placeBed(helper);
        VillagerEntityMCA resident = spawnResident(helper, head, profession);
        resident.startSleeping(head);
        resident.getBrain().setActiveActivityIfPossible(Activity.IDLE);
        helper.assertTrue(!resident.getBrain().isActive(Activity.REST), "wake fixture remained in REST");
        WakeUp.create().tryStart(helper.getLevel(), resident, helper.getLevel().getGameTime());
        helper.assertTrue(!resident.isSleeping(), "vanilla WakeUp did not wake the resident");
        assertOccupied(helper, head, false, "ordinary waking left occupied=true");
        helper.assertTrue(resident.getBrain().getMemory(MemoryModuleType.HOME)
                        .filter(home -> home.pos().equals(head)).isPresent(),
                "waking forgot the resident's HOME");
        helper.assertTrue(GameTestPoi.getFreeTickets(helper.getLevel().getPoiManager(), head) == 0,
                "waking released the resident's HOME ticket");
        helper.succeed();
    }

    private static VillagerEntityMCA spawnResident(GameTestHelper helper, BlockPos head,
                                                  VillagerProfession profession) {
        VillagerEntityMCA resident = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0).withProfession(profession).withPosition(Vec3.atBottomCenterOf(head.west(3)))
                .spawn(EntitySpawnReason.STRUCTURE);
        ACTORS.add(resident);
        resident.setNoAi(true);
        helper.assertTrue(helper.getLevel().getPoiManager().take(poi -> poi.is(PoiTypes.HOME),
                        (poi, pos) -> pos.equals(head), head, 1).isPresent(),
                "fixture resident could not claim HOME");
        resident.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(helper.getLevel().dimension(), head));
        resident.getResidency().onHomeClaimed();
        helper.assertTrue(resident.getResidency().mayReleaseHomePoiAt(helper.getLevel(), head),
                "fixture resident does not own its claimed HOME");
        return resident;
    }

    private static BlockPos placeBed(GameTestHelper helper) {
        BlockPos foot = helper.absolutePos(new BlockPos(6, 2, 6));
        for (BlockPos pos : BlockPos.betweenClosed(foot.offset(-4, -1, -3), foot.offset(4, 2, 3))) {
            helper.getLevel().setBlock(pos, pos.getY() == foot.getY() - 1
                    ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
        }
        return GameTestTerrain.placeBed(helper.getLevel(), foot, Direction.EAST, Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState());
    }

    private static void assertOccupied(GameTestHelper helper, BlockPos head, boolean expected, String message) {
        helper.assertTrue(helper.getLevel().getBlockState(head).getValue(BedBlock.OCCUPIED) == expected, message);
        BlockPos foot = head.west();
        helper.assertTrue(helper.getLevel().getBlockState(foot).getValue(BedBlock.OCCUPIED) == expected,
                message + " (bed foot)");
    }
}
