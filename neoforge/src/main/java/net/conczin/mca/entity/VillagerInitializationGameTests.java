package net.conczin.mca.entity;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.resources.BodySkinList;
import net.conczin.mca.resources.HairStyleList;
import net.conczin.mca.resources.SkinVisualIds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.commands.SummonCommand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@PrefixGameTestTemplate(false)
public final class VillagerInitializationGameTests {
    private static final String BATCH = "mca_villager_initialization";
    private static final String MALE = "mca:male_villager";
    private static final String FEMALE = "mca:female_villager";
    private static final String ZOMBIE = "mca:male_zombie_villager";
    private static final float EPSILON = 0.0001F;

    private VillagerInitializationGameTests() {
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void dispenserSpawnsMcaEggs(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        var state = Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.UP);
        level.setBlockAndUpdate(pos, state);
        var dispenser = (DispenserBlockEntity) level.getBlockEntity(pos);
        var output = new AABB(pos.above()).inflate(0.25);
        helper.assertTrue(level.getEntities((Entity) null, output).isEmpty(), "Dispenser output must start empty");
        for (var item : List.of(ItemsMCA.MALE_VILLAGER_SPAWN_EGG, ItemsMCA.FEMALE_VILLAGER_SPAWN_EGG,
                ItemsMCA.MALE_ZOMBIE_VILLAGER_SPAWN_EGG, ItemsMCA.FEMALE_ZOMBIE_VILLAGER_SPAWN_EGG,
                ItemsMCA.GRIM_REAPER_SPAWN_EGG)) {
            var stack = new ItemStack(item, 2);
            var expected = ((SpawnEggItem) item).getType(stack);
            dispenser.setItem(0, stack);
            state.tick(level, pos, level.random);
            var entities = level.getEntities((Entity) null, output);
            try {
                helper.assertTrue(entities.size() == 1 && entities.getFirst().getType() == expected,
                        "Expected one " + expected + " from " + item + ", got " + entities);
                helper.assertTrue(dispenser.getItem(0).getCount() == 1, "Expected one remaining " + item);
            } finally {
                entities.forEach(Entity::discard);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void freshEntityHasCachedDimensions(GameTestHelper helper) {
        for (var type : List.of(EntitiesMCA.MALE_VILLAGER, EntitiesMCA.FEMALE_VILLAGER,
                EntitiesMCA.MALE_ZOMBIE_VILLAGER, EntitiesMCA.FEMALE_ZOMBIE_VILLAGER)) {
            Entity entity = type.create(helper.getLevel());
            try {
                assertCache(helper, entity);
            } finally {
                entity.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void minimalNbtPassengerSitsAtCorrectHeight(GameTestHelper helper) throws CommandSyntaxException {
        checkPassenger(helper, "minecraft:pig", FEMALE);
        checkPassenger(helper, "minecraft:horse", ZOMBIE);
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void missingMcaAgeUsesVanillaAge(GameTestHelper helper) throws CommandSyntaxException {
        int age = AgeState.TODDLER.toAge() + AgeState.getStageDuration() / 2;
        CompoundTag nbt = freshNbt();
        nbt.putInt("Age", age);
        VillagerEntityMCA villager = (VillagerEntityMCA) summon(helper, MALE, nbt, false);
        try {
            assertAge(helper, villager, AgeState.TODDLER, age);
        } finally {
            villager.discard();
        }

        nbt.putInt("Age", -AgeState.getMaxAge() * 2);
        villager = (VillagerEntityMCA) summon(helper, MALE, nbt, false);
        try {
            assertAge(helper, villager, AgeState.BABY, -AgeState.getMaxAge());
            villager.aiStep();
            helper.assertTrue(villager.getAgeState() == AgeState.BABY, "normal aging restored an invalid MCA age stage");
            helper.assertTrue(villager.getAge() == -AgeState.getMaxAge() + 1, "vanilla age was not normalized before aging");
        } finally {
            villager.discard();
        }

        CompoundTag babyNbt = freshNbt();
        babyNbt.putBoolean("IsBaby", true);
        ZombieVillagerEntityMCA zombie = (ZombieVillagerEntityMCA) summon(helper, ZOMBIE, babyNbt, false);
        try {
            helper.assertTrue(zombie.getAgeState() == AgeState.BABY, "missing MCA zombie age lost vanilla baby state");
            assertCache(helper, zombie);
        } finally {
            zombie.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void noAgingTraitSkipsNaturalGrowthWithoutSuppressingAgeEdits(GameTestHelper helper) {
        var villager = new VillagerEntityMCA(Gender.MALE.getVillagerType(), helper.getLevel(), Gender.MALE) {
            int stageChanges;

            @Override
            public boolean setAgeState(AgeState state) {
                boolean changed = super.setAgeState(state);
                if (changed) {
                    stageChanges++;
                }
                return changed;
            }
        };
        try {
            villager.setNoAi(true);
            villager.getTraits().addTrait(Traits.NO_AGING);
            for (AgeState stage : List.of(AgeState.BABY, AgeState.TODDLER, AgeState.CHILD)) {
                int age = stage.toAge();
                villager.setAge(age);
                villager.stageChanges = 0;
                villager.aiStep();
                helper.assertTrue(villager.getAge() == age, "no-aging " + stage + " aged naturally");
                helper.assertTrue(villager.getAgeState() == stage, "no-aging " + stage + " changed stage");
                helper.assertTrue(villager.stageChanges == 0, "no-aging " + stage + " temporarily changed stage");
            }

            int lastChildAge = AgeState.TEEN.toAge() - 1;
            villager.setAge(lastChildAge);
            villager.stageChanges = 0;

            villager.aiStep();
            helper.assertTrue(villager.getAge() == lastChildAge, "no-aging villager grew naturally");
            helper.assertTrue(villager.getAgeState() == AgeState.CHILD, "no-aging villager changed stage");
            helper.assertTrue(villager.stageChanges == 0, "no-aging villager temporarily changed life stage");

            villager.setAge(AgeState.TEEN.toAge());
            helper.assertTrue(villager.getAgeState() == AgeState.TEEN, "explicit age edit was suppressed");
            helper.assertTrue(villager.stageChanges == 1, "explicit age edit did not transition to teenager");

            villager.getTraits().removeTrait(Traits.NO_AGING);
            villager.setAge(lastChildAge);
            villager.stageChanges = 0;
            villager.aiStep();
            helper.assertTrue(villager.getAge() == AgeState.TEEN.toAge(), "normal growth did not resume");
            helper.assertTrue(villager.getAgeState() == AgeState.TEEN && villager.stageChanges == 1,
                    "normal growth did not transition to teenager");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void partialAgePreservesExplicitGrowthAndAppearance(GameTestHelper helper) throws CommandSyntaxException {
        int age = AgeState.CHILD.toAge() + AgeState.getStageDuration() / 2;
        CompoundTag nbt = freshNbt();
        nbt.putInt("Age", age);
        nbt.putInt("AgeState", AgeState.CHILD.ordinal());
        nbt.putInt("GrowthAmount", age);
        nbt.putString("Skin", "");
        nbt.putString("HairStyle", "");
        nbt.putString("Hair", "");
        VillagerEntityMCA villager = (VillagerEntityMCA) summon(helper, FEMALE, nbt, false);
        try {
            assertAge(helper, villager, AgeState.CHILD, age);
            helper.assertTrue(villager.getSkin().isBlank() && villager.getHairStyleId().isBlank(),
                    "explicit blank appearance was replaced");
            nbt.remove("GrowthAmount");
            nbt.putInt("Age", 0);
            villager.readAdditionalSaveData(nbt);
            assertAge(helper, villager, AgeState.CHILD, AgeState.CHILD.toAge());
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void missingAppearanceUsesLoadedCatalog(GameTestHelper helper) throws CommandSyntaxException {
        for (String type : List.of(MALE, ZOMBIE)) {
            Entity entity = summon(helper, type, freshNbt(), false);
            VillagerLike<?> villager = (VillagerLike<?>) entity;
            try {
                Gender gender = villager.getGenetics().getGender();
                helper.assertTrue(!BodySkinList.getInstance().getPool(gender).getEntries().isEmpty(), "body catalog fixture is empty");
                helper.assertTrue(!HairStyleList.getInstance().getPool(gender).getEntries().isEmpty(), "hair catalog fixture is empty");
                helper.assertTrue(!villager.getSkin().isBlank() && SkinVisualIds.isBodySkin(villager.getSkin()), "missing skin was not restored from the catalog");
                helper.assertTrue(!villager.getHairStyleId().isBlank() && SkinVisualIds.isHairStyle(villager.getHairStyleId()), "missing hair was not restored from the catalog");
            } finally {
                entity.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void changedScaleInputsRefreshDimensions(GameTestHelper helper) throws CommandSyntaxException {
        for (String type : List.of(MALE, ZOMBIE)) {
            Entity entity = summon(helper, type, freshNbt(), false);
            VillagerLike<?> villager = (VillagerLike<?>) entity;
            try {
                villager.getGenetics().setGene(Genetics.SIZE, 0.1F);
                assertCache(helper, entity);
                villager.getGenetics().setGene(Genetics.WIDTH, 0.1F);
                assertCache(helper, entity);
                villager.getGenetics().setGender(Gender.FEMALE);
                assertCache(helper, entity);
                villager.getTraits().addTrait(Traits.DWARFISM);
                assertCache(helper, entity);
                villager.getTraits().removeTrait(Traits.DWARFISM);
                assertCache(helper, entity);
            } finally {
                entity.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void syncedAgeSnapshotUsesFinalGrowth(GameTestHelper helper) throws CommandSyntaxException {
        int age = AgeState.TODDLER.toAge() + AgeState.getStageDuration() / 2;
        CompoundTag nbt = freshNbt();
        nbt.putInt("Age", age);
        nbt.putInt("AgeState", AgeState.TODDLER.ordinal());
        nbt.putInt("GrowthAmount", age);
        VillagerEntityMCA sender = (VillagerEntityMCA) summon(helper, MALE, nbt, false);
        VillagerEntityMCA replica = EntitiesMCA.MALE_VILLAGER.create(helper.getLevel());
        try {
            replica.getEntityData().assignValues(sender.getEntityData().getNonDefaultValues());
            assertAge(helper, replica, AgeState.TODDLER, age);
            sender.getEntityData().packDirty();
            int nextAge = AgeState.CHILD.toAge() + AgeState.getStageDuration() / 3;
            sender.setAge(nextAge);
            replica.getEntityData().assignValues(sender.getEntityData().packDirty());
            assertAge(helper, replica, AgeState.CHILD, nextAge);
        } finally {
            replica.discard();
            sender.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void normalSpawnReloadAndConversionRetainDimensions(GameTestHelper helper) throws CommandSyntaxException {
        VillagerEntityMCA original = (VillagerEntityMCA) summon(helper, FEMALE, new CompoundTag(), true);
        ZombieVillagerEntityMCA converted = EntitiesMCA.FEMALE_ZOMBIE_VILLAGER.create(helper.getLevel());
        CompoundTag saved = new CompoundTag();
        try {
            assertCache(helper, original);
            original.getTraits().addTrait(Traits.DWARFISM);
            original.getGenetics().setGene(Genetics.WIDTH, 0.2F);
            original.saveWithoutId(saved);
            converted.copyVillagerAttributesFrom(original);
            assertCache(helper, converted);
        } finally {
            original.discard();
            converted.discard();
        }
        saved.remove("UUID");
        VillagerEntityMCA loaded = (VillagerEntityMCA) summon(helper, FEMALE, saved, false);
        try {
            assertCache(helper, loaded);
            helper.assertTrue(loaded.getTraits().hasTrait(Traits.DWARFISM), "reload lost explicit trait");
            assertNear(helper, loaded.getGenetics().getGene(Genetics.WIDTH), 0.2F, "saved width gene");
        } finally {
            loaded.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void breedingFinalizationRetainsInheritedScale(GameTestHelper helper) {
        VillagerEntityMCA child = EntitiesMCA.FEMALE_VILLAGER.create(helper.getLevel());
        try {
            child.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 3))));
            child.setAge(AgeState.TODDLER.toAge());
            child.getGenetics().setGene(Genetics.SIZE, 0.2F);
            child.getGenetics().setGene(Genetics.WIDTH, 0.8F);
            child.getTraits().addTrait(Traits.DWARFISM);
            child.finalizeSpawn(helper.getLevel(), helper.getLevel().getCurrentDifficultyAt(child.blockPosition()), MobSpawnType.BREEDING, null);
            assertNear(helper, child.getGenetics().getGene(Genetics.SIZE), 0.2F, "inherited size");
            assertNear(helper, child.getGenetics().getGene(Genetics.WIDTH), 0.8F, "inherited width");
            helper.assertTrue(child.getTraits().hasTrait(Traits.DWARFISM), "breeding randomized inherited traits");
            assertAge(helper, child, AgeState.TODDLER, AgeState.TODDLER.toAge());
        } finally {
            child.discard();
        }
        helper.succeed();
    }

    private static void checkPassenger(GameTestHelper helper, String vehicleType, String passengerType) throws CommandSyntaxException {
        CompoundTag passengerNbt = freshNbt();
        passengerNbt.putString("id", passengerType);
        ListTag passengers = new ListTag();
        passengers.add(passengerNbt);
        CompoundTag vehicleNbt = freshNbt();
        vehicleNbt.put("Passengers", passengers);
        Entity vehicle = summon(helper, vehicleType, vehicleNbt, false);
        try {
            if (vehicle instanceof AbstractHorse horse) {
                horse.equipSaddle(new ItemStack(Items.SADDLE), null);
            }
            Entity passenger = vehicle.getFirstPassenger();
            helper.assertTrue(passenger instanceof VillagerLike<?>, "missing MCA passenger");
            VillagerLike<?> villager = (VillagerLike<?>) passenger;
            helper.assertTrue(villager.getAgeState() == AgeState.ADULT, "minimal NBT did not initialize adult age");
            vehicle.positionRider(passenger);
            assertCache(helper, passenger);
            assertNear(helper, vehicle.getPassengerRidingPosition(passenger).y - passenger.getY(),
                    villager.getVisualVerticalScaleFactor() * 0.6F,
                    "passenger seat offset");
        } finally {
            for (Entity entity : vehicle.getSelfAndPassengers().toList().reversed()) {
                entity.discard();
            }
        }
    }

    private static void assertAge(GameTestHelper helper, VillagerEntityMCA villager, AgeState stage, int age) {
        helper.assertTrue(villager.getAgeState() == stage, "expected " + stage + ", got " + villager.getAgeState());
        float expectedHeight = stage.getHeight() + AgeState.getDelta(age) * (stage.getNext().getHeight() - stage.getHeight());
        assertNear(helper, villager.getVillagerDimensions().getHeight(), expectedHeight, "growth height");
        assertCache(helper, villager);
    }

    private static void assertCache(GameTestHelper helper, Entity entity) {
        EntityDimensions fresh = entity.getDimensions(entity.getPose());
        assertNear(helper, entity.getBbWidth(), fresh.width(), "cached width");
        assertNear(helper, entity.getBbHeight(), fresh.height(), "cached height");
        assertNear(helper, entity.getEyeHeight(), fresh.eyeHeight(), "cached eye height");
        assertNear(helper, entity.getVehicleAttachmentPoint(entity).y,
                fresh.attachments().get(EntityAttachment.VEHICLE, 0, entity.getYRot()).y, "cached vehicle attachment");
    }

    private static void assertNear(GameTestHelper helper, double actual, double expected, String label) {
        helper.assertTrue(Math.abs(actual - expected) < EPSILON, label + ": expected " + expected + ", got " + actual);
    }

    private static CompoundTag freshNbt() {
        CompoundTag nbt = new CompoundTag();
        nbt.putBoolean("NoAI", true);
        nbt.putBoolean("PersistenceRequired", true);
        return nbt;
    }

    private static Entity summon(GameTestHelper helper, String type, CompoundTag nbt, boolean finalizeSpawn) throws CommandSyntaxException {
        var entityType = BuiltInRegistries.ENTITY_TYPE.getHolder(ResourceLocation.parse(type)).orElseThrow();
        var source = helper.getLevel().getServer().createCommandSourceStack().withLevel(helper.getLevel());
        return SummonCommand.createEntity(source, entityType, Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 3))), nbt, finalizeSpawn);
    }
}
