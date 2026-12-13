package net.conczin.mca.server.world.data;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.gametest.GameTestEntity;
import net.conczin.mca.Config;
import net.conczin.mca.ducks.ConversionCandidate;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.gossip.GossipContainer;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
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
import net.neoforged.neoforge.common.util.FakePlayer;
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
        return admit(h, EntityTypes.VILLAGER.create(h.getLevel(), EntitySpawnReason.STRUCTURE));
    }

    private static Villager admit(GameTestHelper h, Villager v) {
        var world = h.getLevel();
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

    private static void process(ServerLevel level, Mob source) {
        if (!source.isRemoved()) level.tickNonPassenger(source);
        VillageManager.get(level).tick();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void extendedInventoryOnlyBlocksConversionWhenOverflowIsOccupied(GameTestHelper h) {
        var level = h.getLevel();
        var source = admit(h, new Villager(EntityTypes.VILLAGER, level) {
            private final SimpleContainer extended = new SimpleContainer(36);

            @Override
            public SimpleContainer getInventory() {
                return extended;
            }
        });
        try {
            source.getInventory().setItem(26, new ItemStack(Items.BREAD, 3));
            source.getInventory().setItem(27, new ItemStack(Items.WHEAT_SEEDS, 7));
            SpawnQueue.getInstance().convert(source);
            process(level, source);
            h.assertTrue(level.getEntity(source.getUUID()) == source && replacements(level, source).isEmpty()
                            && source.getInventory().countItem(Items.WHEAT_SEEDS) == 7,
                    "conversion lost items outside the destination slots");
            source.getInventory().removeItemNoUpdate(27);
            SpawnQueue.getInstance().convert(source);
            process(level, source);
            var targets = replacements(level, source);
            h.assertTrue(source.isRemoved() && targets.size() == 1
                            && targets.getFirst().getInventory().getItem(26).is(Items.BREAD)
                            && targets.getFirst().getInventory().countItem(Items.BREAD) == 3,
                    "empty extension slots blocked a lossless conversion");
        } finally {
            source.discard();
            replacements(level, source).forEach(Entity::discard);
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void declinedConversionLeavesOriginalAndDoesNotRetry(GameTestHelper h) {
        var v = vanilla(h);
        v.getInventory().setItem(7, new ItemStack(Items.WHEAT_SEEDS, 13));
        var level = h.getLevel();
        v.setVillagerData(v.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.FARMER));
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        v.getGossips().add(player.getUUID(), GossipType.TRADING, 8);
        int offers = v.getOffers().size();
        h.assertTrue(offers > 0, "fixture farmer has no offers");
        int[] rejected = {0};
        Consumer<EntityJoinLevelEvent> veto = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof VillagerEntityMCA e
                    && v.getName().getString().equals(e.getName().getString())) {
                rejected[0]++;
                e.getOffers().clear();
                e.getInventory().clearContent();
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
        try {
            SpawnQueue.getInstance().convert(v);
            process(level, v);
            h.assertTrue(rejected[0] == 1, "fixture did not veto exactly one candidate");
            h.assertTrue(v.getInventory().countItem(Items.WHEAT_SEEDS) == 13, "veto consumed the farmer's seeds");
            h.assertTrue(v.getOffers().size() == offers && v.getPlayerReputation(player) == 8,
                    "the rejected candidate changed the original farmer's trades or reputation");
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

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void queuedAdminConversionDoesNotReplaceDyingVillager(GameTestHelper h) {
        var world = h.getLevel();
        var v = vanilla(h);
        try {
            command(world, v.position(), "convertVanillaVillagers 1");
            v.hurt(world.damageSources().genericKill(), Float.MAX_VALUE);
            h.assertTrue(!v.isAlive() && !v.isRemoved() && world.getEntity(v.getUUID()) == v,
                    "fixture expected a dead villager still waiting for vanilla death removal");
            process(world, v);
            h.assertTrue(replacements(world, v).isEmpty(), "conversion gave a dying villager a living replacement");
            h.assertTrue(!v.isRemoved(), "conversion interrupted the vanilla death lifecycle");
        } finally {
            replacements(world, v).forEach(Entity::discard);
            v.discard();
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void queuedAutomaticConversionDoesNotReplaceDyingZombie(GameTestHelper h) {
        assertAutomaticZombieConversion(h, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void queuedAutomaticConversionStillReplacesLivingZombie(GameTestHelper h) {
        assertAutomaticZombieConversion(h, false);
    }

    private static void assertAutomaticZombieConversion(GameTestHelper h, boolean dying) {
        var world = h.getLevel();
        var zombie = EntityTypes.ZOMBIE.create(world, EntitySpawnReason.STRUCTURE);
        zombie.setNoAi(true);
        zombie.setCustomName(Component.literal("auto" + UUID.randomUUID()));
        zombie.setPos(Vec3.atBottomCenterOf(h.absolutePos(BlockPos.ZERO.above())));
        var config = Config.getInstance();
        boolean previous = config.overwriteAllZombiesWithZombieVillagers;
        var area = zombie.getBoundingBox().inflate(2);
        try {
            config.overwriteAllZombiesWithZombieVillagers = true;
            h.assertTrue(world.addFreshEntity(zombie), "fixture could not admit the vanilla zombie");
            h.assertTrue(zombie.isAlive() && world.getEntity(zombie.getUUID()) == zombie,
                    "fixture zombie was not registered");
            if (dying) {
                zombie.hurt(world.damageSources().genericKill(), Float.MAX_VALUE);
                h.assertTrue(!zombie.isAlive() && !zombie.isRemoved(),
                        "fixture expected a dead zombie still waiting for vanilla death removal");
            }

            VillageManager.get(world).tick();
            long replaced = world.getEntitiesOfClass(ZombieVillagerEntityMCA.class, area,
                    e -> e.getName().getString().equals(zombie.getName().getString())).size();
            h.assertTrue(replaced == (dying ? 0 : 1),
                    dying ? "conversion gave a dying zombie a living replacement" : "living zombie did not convert");
            h.assertTrue(zombie.isRemoved() != dying, "automatic conversion bypassed the original zombie's lifecycle");
        } finally {
            config.overwriteAllZombiesWithZombieVillagers = previous;
            world.getEntitiesOfClass(ZombieVillagerEntityMCA.class, area,
                    e -> e.getName().getString().equals(zombie.getName().getString())).forEach(Entity::discard);
            zombie.discard();
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void activeVanillaCureSurvivesQueuedTakeoverAndReload(GameTestHelper h) {
        var world = h.getLevel();
        var zombie = pendingZombieVillager(h);
        var player = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "CureTest"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(zombie.position());
        world.addNewPlayer(player);
        try {
            zombie.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 200));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLDEN_APPLE));
            zombie.mobInteract(player, InteractionHand.MAIN_HAND);
            h.assertTrue(player.getMainHandItem().isEmpty() && zombie.isConverting(), "fixture did not start a paid cure");

            var saved = new CompoundTag();
            h.assertTrue(GameTestEntity.save(zombie, saved), "could not save the pending cure");
            zombie.discard();
            // Keep the real starter and pending request; skip the several-minute vanilla countdown.
            saved.putInt("ConversionTime", 40);
            var restored = (ZombieVillager) EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING,
                    world.registryAccess(), saved), world, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            h.assertTrue(world.addFreshEntity(restored), "could not reload the curing villager");
            process(world, restored);
            h.assertTrue(world.getEntity(restored.getUUID()) == restored && restored.isConverting(),
                    "queued replacement interrupted a paid vanilla cure");
            for (int tick = 0; tick < 40 && !restored.isRemoved(); tick++) world.tickNonPassenger(restored);
            var cured = world.getEntitiesOfClass(Villager.class, zombie.getBoundingBox().inflate(2),
                    v -> zombie.getName().equals(v.getName()));
            h.assertTrue(cured.size() == 1 && cured.getFirst().getPlayerReputation(player) > 0,
                    "vanilla cure did not credit the original player");
        } finally {
            world.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            clearZombieFixture(world, zombie);
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void idleZombieVillagerConvertsWithStoredReputationAndOffers(GameTestHelper h) {
        var world = h.getLevel();
        var zombie = pendingZombieVillager(h);
        try {
            var gossip = new GossipContainer();
            gossip.add(UUID.randomUUID(), GossipType.TRADING, 8);
            zombie.setGossips(gossip);
            var offers = new MerchantOffers();
            offers.add(new MerchantOffer(new ItemCost(Items.PAPER, 2), new ItemStack(Items.EMERALD), 12, 1, 0.05F));
            offers.getFirst().increaseUses();
            zombie.setTradeOffers(offers);
            zombie.setVillagerXp(17);

            VillageManager.get(world).tick();
            var replacements = world.getEntitiesOfClass(ZombieVillagerEntityMCA.class, zombie.getBoundingBox().inflate(2),
                    v -> v.getName().equals(zombie.getName()));
            h.assertTrue(zombie.isRemoved() && replacements.size() == 1, "non-curing zombie villager did not convert exactly once");
            var converted = replacements.getFirst();
            h.assertTrue(converted.gossips != null && converted.gossips != gossip
                            && gossip.getGossipEntries().equals(converted.gossips.getGossipEntries()),
                    "zombie villager lost or shared stored reputation");
            h.assertTrue(converted.getVillagerXp() == 17 && converted.tradeOffers != null
                            && converted.tradeOffers.size() == 1 && converted.tradeOffers.getFirst().getUses() == 1,
                    "zombie villager lost XP or stored trades");
        } finally {
            clearZombieFixture(world, zombie);
        }
        h.succeed();
    }

    private static ZombieVillager pendingZombieVillager(GameTestHelper h) {
        var world = h.getLevel();
        var zombie = EntityTypes.ZOMBIE_VILLAGER.create(world, EntitySpawnReason.STRUCTURE);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        zombie.setPos(Vec3.atBottomCenterOf(h.absolutePos(BlockPos.ZERO.above())));
        zombie.setCustomName(Component.literal("cv" + UUID.randomUUID()));
        h.assertTrue(world.addFreshEntity(zombie), "could not admit the vanilla zombie villager");
        return zombie;
    }

    private static void clearZombieFixture(ServerLevel world, ZombieVillager zombie) {
        world.getEntitiesOfClass(Mob.class, zombie.getBoundingBox().inflate(2),
                mob -> zombie.getName().equals(mob.getName())).forEach(Entity::discard);
    }

    @GameTest(batch = "mca_proto_conversion", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void pendingVillagersDrainWithinBudgetWithoutIndividualMobTicks(GameTestHelper h) {
        var level = h.getLevel();
        var config = Config.getInstance();
        boolean enabled = config.overwriteOriginalVillagers;
        float fraction = config.fractionOfVanillaVillages;
        var villagers = List.of(EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE), EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE), EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE));
        try {
            config.overwriteOriginalVillagers = true;
            config.fractionOfVanillaVillages = 0;
            for (var v : villagers) {
                v.setPos(Vec3.atBottomCenterOf(h.absolutePos(BlockPos.ZERO.above())));
                v.setCustomName(Component.literal("budget" + v.getUUID()));
                h.assertTrue(level.addFreshEntity(v), "fixture could not register villager");
            }
            h.assertTrue(villagers.stream().noneMatch(Entity::isRemoved), "conversion ran during registration");
            var departing = villagers.getFirst();
            departing.discard();
            VillageManager.get(level).tick();
            h.assertTrue(villagers.stream().filter(Entity::isRemoved).count() == 2,
                    "the departing villager must leave the first drain available for one replacement");
            VillageManager.get(level).tick();
            h.assertTrue(replacements(level, departing).isEmpty(), "a removed villager was replaced");
            for (var v : villagers.subList(1, villagers.size())) {
                h.assertTrue(v.isRemoved() && replacements(level, v).size() == 1,
                        "pending villager needed a mob tick or converted twice");
            }
        } finally {
            config.overwriteOriginalVillagers = enabled;
            config.fractionOfVanillaVillages = fraction;
            for (var v : villagers) {
                v.discard();
                replacements(level, v).forEach(Entity::discard);
            }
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

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacySpawnEggRequestHonorsOriginalAllowlist(GameTestHelper h) {
        var level = h.getLevel();
        var original = vanilla(h);
        var config = Config.getInstance();
        var oldReasons = config.allowedSpawnReasons;
        boolean oldFlag = config.overwriteOriginalVillagers;
        float oldFraction = config.fractionOfVanillaVillages;
        Villager restored = null;
        try {
            var saved = new CompoundTag();
            h.assertTrue(GameTestEntity.save(original, saved), "fixture could not serialize a vanilla villager");
            original.discard();
            var pending = new CompoundTag();
            pending.putString("reason", "SPAWN_EGG");
            saved.put("mca:conversion", pending);
            config.overwriteOriginalVillagers = true;
            config.fractionOfVanillaVillages = 0;
            config.allowedSpawnReasons = List.of("spawn_egg");
            restored = (Villager) EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING,
                    level.registryAccess(), saved), level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            h.assertTrue(((ConversionCandidate) restored).mca$hasPendingConversion(),
                    "a pre-26.1 spawn egg was treated as an unknown request");
            h.assertTrue(level.addFreshEntity(restored), "fixture could not admit the pending villager");
            process(level, restored);
            h.assertTrue(restored.isRemoved() && replacements(level, restored).size() == 1,
                    "the source spawn_egg allowlist must also permit its renamed spawn reason");
        } finally {
            config.allowedSpawnReasons = oldReasons;
            config.overwriteOriginalVillagers = oldFlag;
            config.fractionOfVanillaVillages = oldFraction;
            original.discard();
            if (restored != null) restored.discard();
            replacements(level, original).forEach(Entity::discard);
        }
        h.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void savedAutomaticConversionRespectsSettingsButAdminCanOverride(GameTestHelper h) {
        var level = h.getLevel();
        var original = vanilla(h);
        var config = Config.getInstance();
        boolean oldFlag = config.overwriteOriginalVillagers;
        float oldFraction = config.fractionOfVanillaVillages;
        Villager restored = null;
        try {
            config.overwriteOriginalVillagers = true;
            config.fractionOfVanillaVillages = 0;
            SpawnQueue.getInstance().prepare(original);
            var saved = new CompoundTag();
            h.assertTrue(GameTestEntity.save(original, saved), "fixture could not serialize the marked villager");
            original.discard();

            config.overwriteOriginalVillagers = false;
            restored = (Villager) EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING,
                    level.registryAccess(), saved), level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false)).orElseThrow();
            h.assertTrue(level.addFreshEntity(restored), "fixture could not admit the reloaded villager");
            process(level, restored);
            h.assertTrue(level.getEntity(restored.getUUID()) == restored && replacements(level, restored).isEmpty(),
                    "a saved automatic request converted a villager after conversion was disabled");

            command(level, restored.position(), "convertVanillaVillagers 1");
            process(level, restored);
            h.assertTrue(restored.isRemoved() && replacements(level, restored).size() == 1,
                    "an explicit admin request must still convert exactly once");
        } finally {
            config.overwriteOriginalVillagers = oldFlag;
            config.fractionOfVanillaVillages = oldFraction;
            original.discard();
            if (restored != null) restored.discard();
            replacements(level, original).forEach(Entity::discard);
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
        var seeds = new ItemStack(Items.WHEAT_SEEDS, 13);
        seeds.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Spring crop"));
        v.getInventory().setItem(7, seeds);
        v.getInventory().setItem(0, new ItemStack(Items.BREAD, 3));
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        v.setVillagerData(v.getVillagerData().withProfession(h.getLevel().registryAccess(), VillagerProfession.FARMER));
        v.getGossips().add(player.getUUID(), GossipType.TRADING, 8);
        v.setVillagerXp(17);
        v.getOffers().getFirst().increaseUses();
        try {
            command(h.getLevel(), v.position(), "convertVanillaVillagers 1");
            process(h.getLevel(), v);
            h.assertTrue(v.isRemoved() && replacements(h.getLevel(), v).size() == 1,
                    "positioned nonentity command source did not convert its nearby villager");
            var converted = replacements(h.getLevel(), v).getFirst();
            h.assertTrue(converted.getInventory().countItem(Items.BREAD) == 3
                            && converted.getInventory().countItem(Items.WHEAT_SEEDS) == 13
                            && ItemStack.matches(converted.getInventory().getItem(7), seeds)
                            && converted.getInventory().getItem(7) != seeds,
                    "conversion must copy food and named seeds without sharing stacks");
            h.assertTrue(converted.getPlayerReputation(player) == 8, "converted farmer lost trading reputation");
            h.assertTrue(converted.getVillagerXp() == 17 && converted.getOffers().getFirst().getUses() == 1,
                    "converted farmer lost trade XP or offer uses");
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
                            && output.getFirst().contains("/mca-admin listVillages")
                            && output.getFirst().contains("/mca-admin removeVillageWithId <id>"),
                    "ambiguous delete should explain how to find and select the intended ID: " + output);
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
