package net.conczin.mca.entity;

import net.conczin.mca.Config;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@PrefixGameTestTemplate(false)
public final class VillagerChildSuffocationGameTests {
    private VillagerChildSuffocationGameTests() {
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cancelledNaturalBirthKeepsPregnancyAndDoesNotRecordAChild(GameTestHelper helper) {
        BlockPos birthPos = helper.absolutePos(new BlockPos(3, 1, 3));
        var mother = spawnAdult(helper, Gender.FEMALE, birthPos);
        var father = spawnAdult(helper, Gender.MALE, birthPos.east());
        mother.getRelationships().marry(father);
        father.getRelationships().marry(mother);
        var pregnancy = mother.getRelationships().getPregnancy();
        helper.assertTrue(pregnancy.tryStartGestation(), "fixture failed to start pregnancy");
        pregnancy.setBabyAge(Config.getInstance().babyItemGrowUpTime - 60);

        FamilyTree tree = FamilyTree.get(helper.getLevel());
        List<UUID> rejected = new ArrayList<>();
        List<UUID> placeholders = new ArrayList<>();
        Consumer<EntityJoinLevelEvent> cancelChild = event -> {
            if (event.getLevel() == helper.getLevel() && event.getEntity() instanceof VillagerEntityMCA child
                    && child != mother && child != father && child.blockPosition().equals(birthPos)) {
                rejected.add(child.getUUID());
                tree.getOrEmpty(child.getUUID()).ifPresent(entry -> entry.getParents()
                        .filter(parent -> parent.isUnpairedGeneratedParentOf(entry.id()))
                        .forEach(parent -> placeholders.add(parent.id())));
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, cancelChild);
        try {
            pregnancy.tick();
        } finally {
            NeoForge.EVENT_BUS.unregister(cancelChild);
        }

        helper.assertTrue(rejected.size() == 1, "fixture did not reject exactly one birth attempt");
        helper.assertTrue(tree.getOrEmpty(rejected.getFirst()).isEmpty(), "cancelled birth left a child in the family tree");
        helper.assertTrue(placeholders.stream().allMatch(id -> tree.getOrEmpty(id).isEmpty()),
                "cancelled birth left placeholder parents in the family tree");
        helper.assertTrue(pregnancy.isPregnant(), "cancelled birth consumed the pregnancy");

        pregnancy.tick();
        pregnancy.tick();
        var children = helper.getLevel().getEntitiesOfClass(VillagerEntityMCA.class, mother.getBoundingBox().inflate(3),
                child -> child != mother && child != father && child.getAgeState() == AgeState.TODDLER);
        helper.assertTrue(children.size() == 1 && !pregnancy.isPregnant(), "retry failed to deliver exactly one child");
        var entry = tree.getOrEmpty(children.getFirst().getUUID()).orElseThrow();
        helper.assertTrue(entry.isParent(mother.getUUID()) && entry.isParent(father.getUUID()), "birth did not register both parents");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void naturalBirthFromLowSeatedMotherDoesNotSpawnChildInsideFloor(GameTestHelper helper) {
        BlockPos floorPos = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos fatherPos = helper.absolutePos(new BlockPos(5, 1, 3));
        helper.getLevel().setBlock(floorPos, Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(floorPos.east(), Blocks.STONE.defaultBlockState(), 3);

        VillagerEntityMCA mother = spawnAdult(helper, Gender.FEMALE, floorPos.above());
        VillagerEntityMCA father = spawnAdult(helper, Gender.MALE, fatherPos);
        mother.setPos(floorPos.getX() + 0.5D, floorPos.getY() + 0.1D, floorPos.getZ() + 0.5D);
        helper.assertTrue(!mother.isInWall(), "fixture seated mother was already suffocating in the floor");

        mother.getRelationships().marry(father);
        father.getRelationships().marry(mother);
        var pregnancy = mother.getRelationships().getPregnancy();
        pregnancy.setPregnant(true);
        pregnancy.setBabyAge(Config.getInstance().babyItemGrowUpTime - 60);
        pregnancy.tick();

        List<VillagerEntityMCA> children = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                mother.getBoundingBox().inflate(4.0D),
                villager -> villager != mother && villager != father && villager.getAgeState() == AgeState.TODDLER
        );
        helper.assertTrue(children.size() == 1, "natural pregnancy lifecycle did not spawn exactly one toddler child");
        VillagerEntityMCA child = children.getFirst();

        helper.assertTrue(!child.isInWall(), "newborn child inherited the seated mother's low position and spawned inside the floor");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 40)
    public static void growthUnderLowClearanceDoesNotLeaveChildSuffocating(GameTestHelper helper) {
        checkGrowthUnderLowClearance(helper, false);
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void growthBeforeFirstTickDoesNotLeaveChildSuffocating(GameTestHelper helper) {
        checkGrowthUnderLowClearance(helper, true);
    }

    private static void checkGrowthUnderLowClearance(GameTestHelper helper, boolean beforeFirstTick) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.east().below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.east(), Blocks.AIR.defaultBlockState(), 3);

        int startAge = AgeState.TODDLER.toAge() + 88_000;
        VillagerEntityMCA child = VillagerFactory.newVillager(helper.getLevel())
                .withGender(Gender.MALE)
                .withAge(startAge)
                .withPosition(Vec3.atBottomCenterOf(feet))
                .spawn(EntitySpawnReason.BREEDING);
        child.getGenetics().setGene(Genetics.SIZE, 0.5F);
        child.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        child.refreshDimensions();

        child.setNoAi(true);
        if (!beforeFirstTick) {
            // Advance the real entity lifecycle, independently of the fixture chunk's ticking status.
            helper.getLevel().tickNonPassenger(child);
        }
        helper.assertTrue(beforeFirstTick ? child.tickCount == 0 : child.tickCount > 0,
                "fixture did not exercise the intended resize lifecycle");
        helper.assertTrue(!child.isInWall(), "fixture child was already suffocating before the ceiling was placed; "
                + describeGeometry(child));
        helper.getLevel().setBlock(feet.above(), Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(!child.isInWall(), "fixture ceiling already covered the child's eyes before growth; "
                + describeGeometry(child));

        Vec3 beforeGrowth = child.position();
        float beforeHeight = child.getBbHeight();
        child.setAge(startAge + 3_000);
        child.refreshDimensions();

        helper.assertTrue(child.getBbHeight() > beforeHeight, "fixture did not grow the child");
        helper.assertTrue(!child.isInWall(), "growth left the child suffocating under low clearance; before="
                + beforeGrowth + " after=" + child.position() + " height=" + beforeHeight + "->" + child.getBbHeight());
        child.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void youngVillagerIgnoresInWallDamage(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);

        VillagerEntityMCA child = VillagerFactory.newVillager(helper.getLevel())
                .withGender(Gender.MALE)
                .withAge(AgeState.CHILD.toAge())
                .withPosition(Vec3.atBottomCenterOf(feet))
                .spawn(EntitySpawnReason.BREEDING);
        float healthBefore = child.getHealth();

        boolean damaged = child.hurtServer(helper.getLevel(), helper.getLevel().damageSources().inWall(), 1.0F);

        helper.assertTrue(!damaged, "young villager accepted IN_WALL damage");
        helper.assertTrue(child.getHealth() == healthBefore, "young villager lost health to IN_WALL damage");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void blockedBabyItemPlacementIsRejectedWithoutConsumingItem(GameTestHelper helper) {
        BlockPos blockedFeet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(blockedFeet, Blocks.STONE.defaultBlockState(), 3);

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(blockedFeet.getX() + 0.5D, blockedFeet.getY(), blockedFeet.getZ() + 0.5D);

        ItemStack stack = ItemsMCA.BABY_BOY.getDefaultInstance();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Placement Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        int villagersBefore = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                player.getBoundingBox().inflate(3.0D)
        ).size();

        stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);

        int villagersAfter = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                player.getBoundingBox().inflate(3.0D)
        ).size();
        helper.assertTrue(stack.getCount() == 1, "blocked baby placement consumed the baby item");
        helper.assertTrue(villagersAfter == villagersBefore, "blocked baby placement spawned a villager elsewhere");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void babyItemPlacementUnderLowCeilingIsRejectedWithoutConsumingItem(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.above(), Blocks.STONE.defaultBlockState(), 3);

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);

        ItemStack stack = ItemsMCA.BABY_BOY.getDefaultInstance();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Low Ceiling Placement Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);

        List<VillagerEntityMCA> villagers = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                player.getBoundingBox().inflate(3.0D)
        );
        helper.assertTrue(stack.getCount() == 1, "low-ceiling baby placement consumed the baby item");
        helper.assertTrue(villagers.isEmpty(), "low-ceiling baby placement spawned a villager");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void babyItemPlacementAllowsEntityOverlapWhenBlocksAreClear(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
        spawnAdult(helper, Gender.FEMALE, feet);

        ItemStack stack = ItemsMCA.BABY_BOY.getDefaultInstance();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Placement Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);

        List<VillagerEntityMCA> villagers = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                player.getBoundingBox().inflate(2.0D)
        );
        helper.assertTrue(stack.isEmpty(), "clear baby placement did not consume the baby item");
        helper.assertTrue(villagers.size() == 2, "clear baby placement did not add exactly one villager at the intended position; count=" + villagers.size());
        VillagerEntityMCA placed = villagers.stream().filter(VillagerEntityMCA::isBaby).findFirst().orElse(null);
        helper.assertTrue(placed != null, "clear baby placement did not leave a young villager at the intended position");
        helper.assertTrue(!placed.isInWall(), "clear baby placement spawned the child suffocating");
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void successfulBabyItemBirthAddsOnlyTheRealChild(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        // The 26.1.2 GameTest enclosure puts its ceiling at this fixture's foot height.
        level.setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
        helper.assertTrue(level.getBlockState(feet).isAir() && level.getBlockState(feet.above()).isAir(),
                "birth fixture needs clear space above its support");
        var mother = spawnAdult(helper, Gender.FEMALE, feet.west());
        var father = spawnAdult(helper, Gender.MALE, feet.east());
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(feet));
        ItemStack stack = BabyItem.createItem(mother, father, 13);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Baby Tree Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var tree = FamilyTree.get(level);
        var before = tree.save(new CompoundTag(), level.registryAccess()).keySet();
        stack.getItem().use(level, player, InteractionHand.MAIN_HAND);
        var babies = level.getEntitiesOfClass(VillagerEntityMCA.class, player.getBoundingBox().inflate(2), VillagerEntityMCA::isBaby);
        helper.assertTrue(stack.isEmpty(), "birth must consume one item");
        helper.assertTrue(babies.size() == 1, "birth must spawn exactly one child, found " + babies.size());
        var child = babies.getFirst().getRelationships().getFamilyEntry();
        helper.assertTrue(child.isParent(mother.getUUID()) && child.isParent(father.getUUID())
                        && mother.getRelationships().getFamilyEntry().children().contains(child.id())
                        && father.getRelationships().getFamilyEntry().children().contains(child.id()),
                "birth must keep the two real parents and their reciprocal links");
        var after = tree.save(new CompoundTag(), level.registryAccess()).keySet();
        helper.assertTrue(after.containsAll(before) && after.contains(child.id().toString()) && after.size() == before.size() + 1,
                "successful baby item birth should add only the child; family tree grew by " + (after.size() - before.size()));
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cancelledBabySpawnKeepsTheItem(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos support = feet.below();
        helper.getLevel().setBlock(support, Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
        helper.assertTrue(helper.getLevel().getBlockState(feet).isAir()
                        && helper.getLevel().getBlockState(feet.above()).isAir(),
                "cancelled-spawn fixture obstructed at feet=" + helper.getLevel().getBlockState(feet)
                        + ", head=" + helper.getLevel().getBlockState(feet.above()));

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(feet));

        ItemStack stack = ItemsMCA.BABY_BOY.getDefaultInstance();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Cancelled Spawn Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        int[] cancelled = {0};
        List<UUID> rejectedFamilyIds = new ArrayList<>();
        Consumer<EntityJoinLevelEvent> cancellation = event -> {
            if (event.getLevel() == helper.getLevel()
                    && event.getEntity() instanceof VillagerEntityMCA child
                    && child.blockPosition().equals(feet)) {
                cancelled[0]++;
                rejectedFamilyIds.add(child.getUUID());
                child.getRelationships().getFamilyEntry().getParents()
                        .map(FamilyTreeNode::id)
                        .forEach(rejectedFamilyIds::add);
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, cancellation);
        try {
            InteractionResult airResult = stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(cancelled[0] == 1, "right-click in air did not reach the spawn event");
            helper.assertTrue(stack.getCount() == 1, "cancelled spawn consumed the baby item");
            helper.assertTrue(airResult == InteractionResult.FAIL, "cancelled spawn in air reported success");

            BlockHitResult hit = new BlockHitResult(Vec3.atBottomCenterOf(feet), Direction.UP, support, false);
            InteractionResult blockResult = stack.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            helper.assertTrue(cancelled[0] == 2, "right-click on a block did not reach the spawn event");
            helper.assertTrue(stack.getCount() == 1, "cancelled placement consumed the baby item");
            helper.assertTrue(blockResult == InteractionResult.FAIL, "cancelled placement reported success");

            FamilyTree tree = FamilyTree.get(helper.getLevel());
            helper.assertTrue(rejectedFamilyIds.stream().noneMatch(id -> tree.getOrEmpty(id).isPresent()),
                    "cancelled spawns left their provisional family entries behind");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancellation);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_child_suffocation", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void sirbenBabyUsesSharedPlacementAndAddsSirbenTrait(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);

        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);

        ItemStack stack = ItemsMCA.SIRBEN_BABY_BOY.getDefaultInstance();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Sirben Placement Test"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);

        VillagerEntityMCA child = helper.getLevel().getEntitiesOfClass(
                VillagerEntityMCA.class,
                player.getBoundingBox().inflate(2.0D),
                VillagerEntityMCA::isBaby
        ).stream().findFirst().orElse(null);
        helper.assertTrue(stack.isEmpty(), "Sirben baby placement did not consume the baby item");
        helper.assertTrue(child != null, "Sirben baby placement did not spawn a young villager");
        helper.assertTrue(child.getTraits().hasTrait(Traits.SIRBEN), "Sirben baby placement lost the Sirben trait");
        helper.assertTrue(!child.isInWall(), "Sirben baby placement spawned the child suffocating");
        helper.succeed();
    }

    private static VillagerEntityMCA spawnAdult(GameTestHelper helper, Gender gender, BlockPos feet) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withGender(gender)
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(feet))
                .spawn(EntitySpawnReason.BREEDING);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        return villager;
    }

    private static String describeGeometry(VillagerEntityMCA villager) {
        BlockPos feet = villager.blockPosition();
        BlockPos eye = BlockPos.containing(villager.getEyePosition());
        return "age=" + villager.getAge()
                + ", state=" + villager.getAgeState()
                + ", pos=" + villager.position()
                + ", eyeY=" + villager.getEyeY()
                + ", eyeHeight=" + villager.getEyeHeight()
                + ", feetBlock=" + feet + ":" + villager.level().getBlockState(feet)
                + ", eyeBlock=" + eye + ":" + villager.level().getBlockState(eye)
                + ", aboveBlock=" + feet.above() + ":" + villager.level().getBlockState(feet.above())
                + ", bb=" + villager.getBoundingBox()
                + ", size=" + villager.getBbWidth() + "x" + villager.getBbHeight();
    }
}
