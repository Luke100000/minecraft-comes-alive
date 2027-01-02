package net.conczin.mca.item;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class MatchmakersRingGameTests {
    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void promisedVillagerRejectsMatchmakersRing(GameTestHelper helper) {
        checkCommittedTarget(helper, RelationshipState.PROMISED);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void engagedVillagerRejectsMatchmakersRing(GameTestHelper helper) {
        checkCommittedTarget(helper, RelationshipState.ENGAGED);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void ringSkipsPromisedCandidate(GameTestHelper helper) {
        checkCommittedCandidate(helper, RelationshipState.PROMISED);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void ringSkipsEngagedCandidate(GameTestHelper helper) {
        checkCommittedCandidate(helper, RelationshipState.ENGAGED);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void ringSkipsMarriedCandidate(GameTestHelper helper) {
        checkCommittedCandidate(helper, RelationshipState.MARRIED_TO_PLAYER);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void twoAvailableAdultsCanStillMarry(GameTestHelper helper) {
        var first = adult(helper, 0);
        var second = adult(helper, 0);
        var matchmaker = matchmaker(helper);
        try {
            offerRings(matchmaker, first);
            helper.assertTrue(first.getRelationships().isMarriedTo(second.getUUID())
                            && second.getRelationships().isMarriedTo(first.getUUID()),
                    "two available adults must still be married to each other");
            helper.assertTrue(matchmaker.getMainHandItem().isEmpty(), "a successful survival match must consume both rings");
        } finally {
            first.discard();
            second.discard();
        }
        helper.succeed();
    }

    private static void checkCommittedTarget(GameTestHelper helper, RelationshipState state) {
        var target = adult(helper, 0);
        var candidate = adult(helper, 0);
        var owner = player(helper, "partner");
        var matchmaker = matchmaker(helper);
        try {
            commit(helper, target, owner, state);
            offerRings(matchmaker, target);
            assertCommitment(helper, target, owner, state, "the ring must preserve");
            helper.assertTrue(candidate.getRelationships().getPartnerUUID().isEmpty(),
                    "a committed villager must not marry an available candidate");
            helper.assertTrue(matchmaker.getMainHandItem().getCount() == 2,
                    "refusing a match must not consume the rings");
        } finally {
            target.discard();
            candidate.discard();
        }
        helper.succeed();
    }

    private static void checkCommittedCandidate(GameTestHelper helper, RelationshipState state) {
        var target = adult(helper, 0);
        var committed = adult(helper, 0);
        var available = adult(helper, 0.5);
        var owner = player(helper, "partner");
        var matchmaker = matchmaker(helper);
        try {
            commit(helper, committed, owner, state);
            offerRings(matchmaker, target);
            assertCommitment(helper, committed, owner, state, "the ring must preserve");
            helper.assertTrue(target.getRelationships().isMarriedTo(available.getUUID())
                            && available.getRelationships().isMarriedTo(target.getUUID()),
                    "a nearer committed villager must not block an available match");
            helper.assertTrue(matchmaker.getMainHandItem().isEmpty(), "a successful survival match must consume both rings");
        } finally {
            target.discard();
            committed.discard();
            available.discard();
        }
        helper.succeed();
    }

    private static void commit(GameTestHelper helper, VillagerEntityMCA villager, ServerPlayer player, RelationshipState state) {
        var data = PlayerSaveData.get(player);
        var relationships = villager.getRelationships();
        switch (state) {
            case PROMISED -> {
                data.promise(villager);
                relationships.promise(player);
            }
            case ENGAGED -> {
                data.engage(villager);
                relationships.engage(player);
            }
            case MARRIED_TO_PLAYER -> {
                data.marry(villager);
                relationships.marry(player);
            }
            default -> throw new IllegalArgumentException("Invalid fixture relationship: " + state);
        }
        assertCommitment(helper, villager, player, state, "the fixture must establish");
    }

    private static void assertCommitment(GameTestHelper helper, VillagerEntityMCA villager, ServerPlayer player, RelationshipState state, String action) {
        var relationships = villager.getRelationships();
        var data = PlayerSaveData.get(player);
        RelationshipState playerState = state == RelationshipState.MARRIED_TO_PLAYER ? RelationshipState.MARRIED_TO_VILLAGER : state;
        helper.assertTrue(relationships.getRelationshipState() == state
                        && relationships.getPartnerUUID().filter(player.getUUID()::equals).isPresent()
                        && data.getRelationshipState() == playerState
                        && data.getPartnerUUID().filter(villager.getUUID()::equals).isPresent(),
                action + " both sides of the " + state + " relationship");
    }

    private static VillagerEntityMCA adult(GameTestHelper helper, double offsetX) {
        var position = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))).add(offsetX, 0, 0);
        var villager = VillagerFactory.newVillager(helper.getLevel())
                .withName("Adult").withGender(Gender.FEMALE).withAge(0)
                .withPosition(position).spawn(EntitySpawnReason.STRUCTURE);
        villager.getTraits().removeTrait(Traits.HOMOSEXUAL);
        villager.getTraits().removeTrait(Traits.ASEXUAL);
        villager.getTraits().addTrait(Traits.BISEXUAL);
        return villager;
    }

    private static ServerPlayer player(GameTestHelper helper, String name) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name)) {};
    }

    private static ServerPlayer matchmaker(GameTestHelper helper) {
        var player = player(helper, "matchmaker");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.MATCHMAKERS_RING, 2));
        return player;
    }

    private static void offerRings(ServerPlayer player, VillagerEntityMCA villager) {
        villager.getRelationships().giveGift(player, villager.getVillagerBrain().getMemoriesForPlayer(player));
    }
}
