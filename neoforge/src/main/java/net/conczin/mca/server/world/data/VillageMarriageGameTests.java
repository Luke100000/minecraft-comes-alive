package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.server.world.data.villageComponents.VillageMarriageManager;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class VillageMarriageGameTests {
    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void parentalHeartsDoNotPenalizeAnAdultChild(GameTestHelper helper) {
        Village village = new Village(1, helper.getLevel());
        Player parent = helper.makeMockPlayer(GameType.SURVIVAL);
        VillagerEntityMCA child = adult(helper, village, "Child");
        child.getRelationships().getFamilyEntry().assignParent(FamilyTree.get(helper.getLevel()).getOrCreate(parent));
        child.getVillagerBrain().getMemoriesForPlayer(parent).setHearts(100);
        VillagerEntityMCA stranger = adult(helper, village, "Stranger");
        VillagerEntityMCA friend = adult(helper, village, "Friend");
        friend.getVillagerBrain().getMemoriesForPlayer(parent).setHearts(10);

        match(helper, village);

        helper.assertTrue(child.getRelationships().isMarriedTo(stranger.getUUID()),
                "Only the unrelated friend's hearts should lower marriage priority");
        helper.assertTrue(child.getVillagerBrain().getMemoriesForPlayer(parent).getHearts() == 100,
                "Marriage must preserve affection for parents");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void incompatibleFirstResidentDoesNotBlockAnotherCouple(GameTestHelper helper) {
        Village village = new Village(1, helper.getLevel());
        VillagerEntityMCA first = adult(helper, village, "First");
        first.getTraits().removeTrait(Traits.BISEXUAL);
        first.getTraits().addTrait(Traits.ASEXUAL);
        first.getVillagerBrain().getMemoriesForPlayer(helper.makeMockPlayer(GameType.SURVIVAL)).setHearts(-10);
        VillagerEntityMCA a = adult(helper, village, "Ada");
        VillagerEntityMCA b = adult(helper, village, "Bea");

        match(helper, village);

        helper.assertTrue(a.getRelationships().isMarriedTo(b.getUUID()) && b.getRelationships().isMarriedTo(a.getUUID()),
                "A resident with no compatible partner blocked the compatible pair");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void siblingsStayIneligibleAndOnlyOneCoupleMarries(GameTestHelper helper) {
        Village village = new Village(1, helper.getLevel());
        Player parent = helper.makeMockPlayer(GameType.SURVIVAL);
        FamilyTreeNode family = FamilyTree.get(helper.getLevel()).getOrCreate(parent);
        VillagerEntityMCA a = adult(helper, village, "Ada");
        VillagerEntityMCA b = adult(helper, village, "Bea");
        a.getRelationships().getFamilyEntry().assignParent(family);
        b.getRelationships().getFamilyEntry().assignParent(family);
        VillagerEntityMCA c = adult(helper, village, "Clara");
        c.getVillagerBrain().getMemoriesForPlayer(parent).setHearts(10);
        VillagerEntityMCA d = adult(helper, village, "Dora");
        d.getVillagerBrain().getMemoriesForPlayer(parent).setHearts(20);

        match(helper, village);

        helper.assertTrue(c.getRelationships().isMarriedTo(a.getUUID()) || c.getRelationships().isMarriedTo(b.getUUID()),
                "The siblings must skip each other and choose the next compatible adult");
        helper.assertTrue(!d.getRelationships().isMarried(), "Only one couple may marry per attempt");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void equallyRankedResidentsCanAllMarry(GameTestHelper helper) {
        Village village = new Village(1, helper.getLevel());
        adult(helper, village, "Ada");
        adult(helper, village, "Bea");
        adult(helper, village, "Clara");
        var residents = village.getResidents(helper.getLevel());
        var last = residents.getLast();
        for (int attempt = 0; attempt < 48; attempt++) {
            match(helper, village);
            if (last.getRelationships().isMarried()) {
                helper.succeed();
                return;
            }
            residents.forEach(v -> v.getRelationships().endRelationShip(RelationshipState.SINGLE));
        }
        helper.fail("Resident order always excluded the last equally ranked adult");
    }

    private static VillagerEntityMCA adult(GameTestHelper helper, Village village, String name) {
        VillagerEntityMCA adult = VillagerFactory.newVillager(helper.getLevel())
                .withName(name).withGender(Gender.FEMALE).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(BlockPos.ZERO)))
                .spawn(EntitySpawnReason.STRUCTURE);
        adult.getTraits().removeTrait(Traits.HOMOSEXUAL);
        adult.getTraits().removeTrait(Traits.ASEXUAL);
        adult.getTraits().addTrait(Traits.BISEXUAL);
        village.updateResident(adult);
        return adult;
    }

    private static void match(GameTestHelper helper, Village village) {
        Config config = Config.getInstance();
        float chance = config.marriageChancePerMinute;
        try {
            config.marriageChancePerMinute = 1.0f;
            new VillageMarriageManager(village).marry(helper.getLevel());
        } finally {
            config.marriageChancePerMinute = chance;
        }
    }
}
