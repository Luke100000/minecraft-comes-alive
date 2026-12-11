package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.server.SpawnQueue;
import net.minecraft.commands.CommandSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.util.ProblemReporter;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.storage.TagValueInput;
import net.conczin.mca.gametest.GameTestPoi;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

@PrefixGameTestTemplate(false)
public final class ConversionOwnershipGameTests {
    private static final String BATCH = "mca_conversion_ownership";

    private static Villager vanilla(GameTestHelper h) {
        var world = h.getLevel();
        var v = EntityTypes.VILLAGER.create(world, EntitySpawnReason.STRUCTURE);
        h.assertTrue(v != null, "could not create fixture vanilla source");
        v.setNoAi(true);
        v.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 1, 2))));
        v.setCustomName(Component.literal("cv" + UUID.randomUUID()));
        boolean old = Config.getInstance().overwriteOriginalVillagers;
        try {
            Config.getInstance().overwriteOriginalVillagers = false;
            h.assertTrue(world.addFreshEntity(v) && world.getEntity(v.getUUID()) == v, "vanilla source was not admitted");
        } finally {
            Config.getInstance().overwriteOriginalVillagers = old;
        }
        return v;
    }

    private static List<VillagerEntityMCA> replacements(ServerLevel level, Villager v) {
        return level.getEntitiesOfClass(VillagerEntityMCA.class, v.getBoundingBox().inflate(2),
                e -> e.getName().getString().equals(v.getName().getString()));
    }

    private static void process(ServerLevel level, Villager source) {
        if (!source.isRemoved()) level.tickNonPassenger(source);
        VillageManager.get(level).tick();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void declinedConversionLeavesOriginalAndDoesNotRetry(GameTestHelper h) {
        var v = vanilla(h);
        var level = h.getLevel();
        int[] rejected = {0};
        Consumer<EntityJoinLevelEvent> veto = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof VillagerEntityMCA e
                    && v.getName().getString().equals(e.getName().getString())) {
                rejected[0]++;
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
        try {
            SpawnQueue.getInstance().convert(v);
            process(level, v);
            h.assertTrue(rejected[0] == 1, "fixture did not veto exactly one candidate");
            h.assertTrue(level.getEntity(v.getUUID()) == v && !v.isRemoved(), "rejected replacement discarded the live original");
            process(level, v);
            h.assertTrue(rejected[0] == 1 && replacements(level, v).isEmpty(), "conversion retried a veto");
        } finally {
            NeoForge.EVENT_BUS.unregister(veto);
            v.discard();
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void conversionReleasesTheOriginalWorkstationTicket(GameTestHelper h) {
        var v = vanilla(h);
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 1, 3));
        level.setBlockAndUpdate(pos, Blocks.COMPOSTER.defaultBlockState());
        var poi = level.getPoiManager();
        v.setVillagerData(v.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.FARMER));
        h.assertTrue(poi.take(p -> p.is(PoiTypes.FARMER), (p, at) -> at.equals(pos), pos, 1).isPresent(), "fixture did not claim workstation");
        v.getBrain().setMemory(MemoryModuleType.JOB_SITE, GlobalPos.of(level.dimension(), pos));
        try {
            SpawnQueue.getInstance().convert(v);
            process(level, v);
            h.assertTrue(v.isRemoved() && replacements(level, v).size() == 1, "conversion did not admit exactly one replacement");
            h.assertTrue(GameTestPoi.getFreeTickets(poi, pos) == 1 || replacements(level, v).getFirst().getBrain()
                            .getMemory(MemoryModuleType.JOB_SITE).filter(GlobalPos.of(level.dimension(), pos)::equals).isPresent(),
                    "discarded worker still owns workstation ticket and new worker did not acquire it");
        } finally {
            v.discard();
            replacements(level, v).forEach(Entity::discard);
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void repeatedExplicitConversionProducesOneReplacement(GameTestHelper h) {
        var v = vanilla(h);
        try {
            SpawnQueue.getInstance().convert(v);
            SpawnQueue.getInstance().convert(v);
            process(h.getLevel(), v);
            process(h.getLevel(), v);
            h.assertTrue(v.isRemoved() && replacements(h.getLevel(), v).size() == 1,
                    "two conversion requests for one source produced " + replacements(h.getLevel(), v).size() + " replacements");
        } finally {
            v.discard();
            replacements(h.getLevel(), v).forEach(Entity::discard);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_proto_conversion", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void protoChunkPreservesPendingInhabitantUntilItsOwningLevelLoads(GameTestHelper h) throws java.io.IOException {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 1, 2));
        var chunk = new ProtoChunk(ChunkPos.containing(pos), UpgradeData.EMPTY, level,
                PalettedContainerFactory.create(level.registryAccess()), null);
        var v = EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        h.assertTrue(v != null, "could not create fixture generated villager");
        v.setNoAi(true);
        v.setPos(Vec3.atBottomCenterOf(pos));
        v.setCustomName(Component.literal("proto" + UUID.randomUUID()));
        boolean oldFlag = Config.getInstance().overwriteOriginalVillagers;
        float oldFraction = Config.getInstance().fractionOfVanillaVillages;
        var oldReasons = Config.getInstance().allowedSpawnReasons;
        Villager restored = null;
        try {
            Config.getInstance().overwriteOriginalVillagers = true;
            Config.getInstance().fractionOfVanillaVillages = 0;
            Config.getInstance().allowedSpawnReasons = List.of("structure");
            v.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null);
            chunk.addEntity(v);
            var diskImage = SerializableChunkData.copyOf(level, chunk).write();
            var entries = diskImage.getListOrEmpty("entities");
            h.assertTrue(entries.size() == 1 && entries.getCompoundOrEmpty(0).read("UUID", UUIDUtil.CODEC).orElseThrow().equals(v.getUUID()),
                    "generated villager vanished from the native chunk save");
            // Optional two-process evidence: a new JVM consumes the first JVM's native chunk image.
            // A restricted UUID names a fixture under build/, never a player-supplied path or world.
            String write = System.getenv("MCA_GAMETEST_CONVERSION_WRITE"), read = System.getenv("MCA_GAMETEST_CONVERSION_READ");
            if (write != null || read != null) {
                h.assertTrue(write == null || read == null, "choose exactly one handoff mode");
                var token = UUID.fromString(write == null ? read : write);
                var file = java.nio.file.Path.of("..", "build", "gametest-evidence", "generated-villager-" + token + ".nbt");
                if (write != null) {
                    java.nio.file.Files.createDirectories(file.getParent());
                    java.nio.file.Files.createFile(file);
                    net.minecraft.nbt.NbtIo.writeCompressed(diskImage, file);
                } else {
                    entries = net.minecraft.nbt.NbtIo.readCompressed(file, net.minecraft.nbt.NbtAccounter.create(8_388_608L))
                            .getListOrEmpty("entities");
                    h.assertTrue(entries.size() == 1 && !entries.getCompoundOrEmpty(0).read("UUID", UUIDUtil.CODEC).orElseThrow().equals(v.getUUID()),
                            "cold load must use the previous JVM's generated resident, not the current fixture");
                }
            }
            restored = (Villager) EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), entries.getCompoundOrEmpty(0)), level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            h.assertTrue(restored.getUUID().equals(entries.getCompoundOrEmpty(0).read("UUID", UUIDUtil.CODEC).orElseThrow()), "rehydration lost the saved source UUID");
            restored.setPos(Vec3.atBottomCenterOf(pos)); // GameTest locations vary between server processes.
            level.addWorldGenChunkEntities(Stream.of(restored));
            h.assertTrue(level.getEntity(restored.getUUID()) == restored, "rehydrated source not admitted");
            process(level, restored);
            process(level, restored);
            var converted = replacements(level, restored);
            h.assertTrue(converted.size() == 1 && restored.isRemoved(), "reloaded resident must convert exactly once");
            converted.forEach(Entity::discard);
        } finally {
            Config.getInstance().overwriteOriginalVillagers = oldFlag;
            Config.getInstance().fractionOfVanillaVillages = oldFraction;
            Config.getInstance().allowedSpawnReasons = oldReasons;
            if (restored != null) {
                restored.discard();
                replacements(level, restored).forEach(Entity::discard);
            }
            v.discard();
            var registered = level.getEntity(v.getUUID());
            if (registered != null) registered.discard();
            replacements(level, v).forEach(Entity::discard);
        }
        h.succeed();
    }

    private static final class Messages implements CommandSource {
        final List<String> lines = new ArrayList<>();
        public void sendSystemMessage(Component text) { lines.add(text.getString()); }
        public boolean acceptsSuccess() { return true; }
        public boolean acceptsFailure() { return true; }
        public boolean shouldInformAdmins() { return false; }
    }

    private static Messages command(ServerLevel level, Vec3 pos, String subcommand) {
        var output = new Messages();
        var server = level.getServer();
        var source = server.createCommandSourceStack().withSource(output).withLevel(level).withPosition(pos);
        server.getCommands().performPrefixedCommand(source, "mca-admin " + subcommand);
        return output;
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void positionedConsoleCanConvertNearbyVillager(GameTestHelper h) {
        var v = vanilla(h);
        try {
            command(h.getLevel(), v.position(), "convertVanillaVillagers 1");
            process(h.getLevel(), v);
            h.assertTrue(v.isRemoved() && replacements(h.getLevel(), v).size() == 1,
                    "positioned nonentity command source did not convert its nearby villager");
        } finally {
            v.discard();
            replacements(h.getLevel(), v).forEach(Entity::discard);
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void ambiguousVillageDeletionReportsNeitherSuccessNorMissing(GameTestHelper h) {
        var level = h.getLevel();
        var list = new ListTag();
        for (int id : List.of(21, 22)) {
            var village = new Village(id, level);
            var site = new ExternalBuilding(new BlockPos(id * 16, 70, 4));
            site.setId(1);
            site.setType("graveyard");
            village.registerExternalBuilding(site);
            village.setName("AuditTwins");
            list.add(village.save());
        }
        var snapshot = new CompoundTag();
        snapshot.put("villages", list);
        VillageIndexGameTestFixture.withIndex(level, snapshot, manager -> {
            h.assertTrue(manager.findVillages(v -> v.getName().equals("AuditTwins")).count() == 2, "duplicate-name fixture invalid");
            var output = command(level, Vec3.ZERO, "removeVillage AuditTwins").lines;
            h.assertTrue(manager.getOrEmpty(21).isPresent() && manager.getOrEmpty(22).isPresent(), "ambiguous delete removed a village");
            h.assertTrue(output.size() == 1 && !output.getFirst().contains("deleted") && !output.getFirst().contains("No village")
                            && output.getFirst().toLowerCase(java.util.Locale.ROOT).contains("id"),
                    "ambiguous delete should ask for an ID, not report deleted/missing: " + output);
        });
        h.succeed();
    }

    @GameTest(batch = "mca_restore_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void rejectedAdminRestoreKeepsSnapshotForRetry(GameTestHelper h) {
        var level = h.getLevel();
        var resident = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 1, 2)))).spawn(EntitySpawnReason.STRUCTURE);
        UUID id = resident.getUUID();
        command(level, resident.position(), "clearLoadedVillagers");
        int[] rejected = {0};
        Consumer<EntityJoinLevelEvent> veto = event -> {
            if (id.equals(event.getEntity().getUUID())) {
                rejected[0]++;
                event.setCanceled(true);
            }
        };
        try {
            h.assertTrue(level.getEntity(id) == null, "clear command did not remove the test villager");
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
            try {
                command(level, resident.position(), "restoreClearedVillagers");
            } finally {
                NeoForge.EVENT_BUS.unregister(veto);
            }
            h.assertTrue(rejected[0] == 1 && level.getEntity(id) == null, "veto did not reject restoration");
            command(level, resident.position(), "restoreClearedVillagers");
            h.assertTrue(level.getEntity(id) != null, "failed restoration consumed the only recovery snapshot");
        } finally {
            var restored = level.getEntity(id);
            if (restored != null) restored.discard();
        }
        h.succeed();
    }

    @GameTest(batch = "mca_restore_ownership", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void anotherDimensionCannotConsumeAdminRestore(GameTestHelper h) {
        var level = h.getLevel();
        var other = level.getServer().getLevel(Level.NETHER);
        var resident = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 1, 2)))).spawn(EntitySpawnReason.STRUCTURE);
        UUID id = resident.getUUID();
        try {
            command(level, resident.position(), "clearLoadedVillagers");
            h.assertTrue(level.getEntity(id) == null, "clear command did not remove the test villager");
            command(other, resident.position(), "restoreClearedVillagers");
            command(level, resident.position(), "restoreClearedVillagers");
            h.assertTrue(level.getEntity(id) != null && other.getEntity(id) == null,
                    "restoring from another dimension consumed the original world's snapshot");
        } finally {
            for (var world : List.of(level, other)) {
                var restored = world.getEntity(id);
                if (restored != null) restored.discard();
            }
        }
        h.succeed();
    }
}
