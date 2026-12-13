package net.conczin.mca.server;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Objects;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class VillagerLifecycleMaintenanceGameTests {
    private VillagerLifecycleMaintenanceGameTests() {
    }

    @GameTest(batch = "mca_conversion_progress", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void convertedVillagerKeepsTradeExperience(GameTestHelper helper) {
        var level = helper.getLevel();
        var original = Objects.requireNonNull(EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE));
        var pos = helper.absolutePos(new BlockPos(2, 1, 2));
        String name = "Trade history " + UUID.randomUUID();
        original.setPos(Vec3.atBottomCenterOf(pos));
        original.setNoAi(true);
        original.setCustomName(Component.literal(name));
        original.setVillagerData(original.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.FARMER).withLevel(2));
        original.setVillagerXp(24);

        var config = Config.getInstance();
        boolean automatic = config.overwriteOriginalVillagers;
        try {
            config.overwriteOriginalVillagers = false;
            helper.assertTrue(level.addFreshEntity(original), "Fixture could not admit the original villager");
            SpawnQueue.getInstance().attempt(original, EntitySpawnReason.COMMAND, true);
            var replacements = level.getEntitiesOfClass(VillagerEntityMCA.class, original.getBoundingBox().inflate(2.0),
                    e -> name.equals(e.getName().getString()));
            helper.assertTrue(original.isRemoved() && replacements.size() == 1, "Expected one converted villager");
            var converted = replacements.getFirst();
            try {
                helper.assertTrue(converted.getVillagerXp() == 24,
                        "Conversion lost earned trade experience: " + converted.getVillagerXp());
                helper.assertTrue(converted.getVillagerData().profession().is(VillagerProfession.FARMER)
                                && converted.getVillagerData().level() == 2,
                        "Conversion changed the trader's profession or level");
            } finally {
                converted.discard();
            }
            helper.succeed();
        } finally {
            config.overwriteOriginalVillagers = automatic;
            original.discard();
        }
    }

    @GameTest(batch = "mca_conversion_progress", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void convertedZombieVillagerKeepsTradeExperienceForCuring(GameTestHelper helper) {
        var level = helper.getLevel();
        var original = Objects.requireNonNull(EntityTypes.ZOMBIE_VILLAGER.create(level, EntitySpawnReason.STRUCTURE));
        var pos = helper.absolutePos(new BlockPos(2, 1, 2));
        String name = "Trader awaiting cure " + UUID.randomUUID();
        original.setPos(Vec3.atBottomCenterOf(pos));
        original.setNoAi(true);
        original.setCustomName(Component.literal(name));
        original.setVillagerData(original.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.FARMER).withLevel(2));
        original.setVillagerXp(24);
        original.getRandom().setSeed(87L);

        var config = Config.getInstance();
        boolean automatic = config.overwriteOriginalZombieVillagers;
        float vanillaFraction = config.fractionOfVanillaZombies;
        try {
            config.overwriteOriginalZombieVillagers = false;
            config.fractionOfVanillaZombies = 0.0F;
            helper.assertTrue(level.addFreshEntity(original), "Fixture could not admit the zombie villager");
            SpawnQueue.getInstance().attempt(original, EntitySpawnReason.COMMAND, true);
            var replacements = level.getEntitiesOfClass(ZombieVillagerEntityMCA.class, original.getBoundingBox().inflate(2.0),
                    e -> name.equals(e.getName().getString()));
            helper.assertTrue(original.isRemoved() && replacements.size() == 1, "Expected one converted zombie villager");
            var converted = replacements.getFirst();
            try {
                helper.assertTrue(converted.getVillagerXp() == 24,
                        "The converted zombie villager lost trade experience needed for later curing");
            } finally {
                converted.discard();
            }
            helper.succeed();
        } finally {
            config.overwriteOriginalZombieVillagers = automatic;
            config.fractionOfVanillaZombies = vanillaFraction;
            original.discard();
        }
    }

    @GameTest(batch = "mca_divorce_papers", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void agreedDivorceConsumesExactlyOnePaper(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "McaDivorceTest")) {};
        var villager = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 2)))).spawn(EntitySpawnReason.STRUCTURE);
        villager.setNoAi(true);
        try {
            var playerData = PlayerSaveData.get(player);
            villager.getRelationships().marry(player);
            playerData.marry(villager);
            var inventory = player.getInventory();
            inventory.setItem(2, new ItemStack(ItemsMCA.DIVORCE_PAPERS));
            inventory.setItem(3, new ItemStack(ItemsMCA.DIVORCE_PAPERS));

            helper.assertTrue(villager.getInteractions().handle(player, "divorceConfirm"), "Divorce confirmation was not handled");
            helper.assertTrue(inventory.countItem(ItemsMCA.DIVORCE_PAPERS) == 1, "Divorce did not consume exactly one paper");
            helper.assertTrue(playerData.getRelationshipState() == RelationshipState.SINGLE
                            && villager.getRelationships().getRelationshipState() == RelationshipState.SINGLE,
                    "Divorce should still end the relationship for both");
            helper.succeed();
        } finally {
            villager.discard();
        }
    }
}
