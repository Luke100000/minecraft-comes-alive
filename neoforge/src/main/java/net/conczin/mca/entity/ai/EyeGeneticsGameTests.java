package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.network.c2s.VillagerEditorSyncRequest;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.resources.EyeCatalog;
import net.conczin.mca.resources.EyeStyles;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.registry.EntitiesMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class EyeGeneticsGameTests {
    private EyeGeneticsGameTests() {}

    private static VillagerEntityMCA villager(GameTestHelper helper) {
        return Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(helper.getLevel(), EntitySpawnReason.LOAD));
    }

    private static CompoundTag save(VillagerEntityMCA villager) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, villager.registryAccess());
        villager.saveWithoutId(output);
        return output.buildResult();
    }

    private static void load(VillagerEntityMCA villager, CompoundTag tag) {
        villager.load(TagValueInput.create(ProblemReporter.DISCARDING, villager.registryAccess(), tag));
    }

    private static CompoundTag appearance(CompoundTag tag) {
        return tag.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void founderSurvivesReload(GameTestHelper helper) {
        var first = villager(helper);
        first.getGenetics().randomize();
        CompoundTag eyes = first.getGenetics().getEyePayload();
        helper.assertTrue(!eyes.isEmpty(), "fresh founder has no persistent genotype");
        var second = villager(helper);
        load(second, save(first));
        helper.assertTrue(eyes.equals(second.getGenetics().getEyePayload()), "load changed founder DNA");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void closedEyeStyleSurvivesWorldSaveReload(GameTestHelper helper) {
        var closed = EyeStyles.CLOSED_EYES;
        helper.assertTrue(EyeCatalog.getInstance().contains(closed), "Server catalogue rejected Closed Eyes");
        var original = villager(helper);
        original.getGenetics().randomize();
        original.setEyeTexture(closed);
        original.setEyeHeightOffset(1);
        original.validateAppearance();

        var reloaded = villager(helper);
        load(reloaded, save(original));
        helper.assertTrue(closed.equals(reloaded.getEyeTexture()) && reloaded.getEyeHeightOffset() == 1,
                "Saving and reloading must keep the selected closed style and its eye height");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cosmeticEyeHeightSurvivesReload(GameTestHelper helper) {
        var original = villager(helper);
        original.getGenetics().randomize();
        original.setEyeHeightOffset(1);
        CompoundTag saved = save(original);
        var reloaded = villager(helper);
        load(reloaded, saved);
        helper.assertTrue(reloaded.getEyeHeightOffset() == 1, "saved eye height was lost");
        CompoundTag appearance = appearance(saved);
        appearance.remove("EyeHeight");
        load(reloaded, saved);
        helper.assertTrue(reloaded.getEyeHeightOffset() == 0, "legacy appearance must use normal eye height");
        appearance.putFloat("EyeHeight", -1.0F);
        load(reloaded, saved);
        helper.assertTrue(reloaded.getEyeHeightOffset() == 0, "malformed stored eye height must use normal placement");
        appearance.putInt("EyeHeight", 2);
        load(reloaded, saved);
        helper.assertTrue(reloaded.getEyeHeightOffset() == 0, "out-of-range stored eye height must use normal placement");
        helper.succeed();
    }
    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacyLoadPreservesSource(GameTestHelper helper) {
        CompoundTag legacy = new CompoundTag(); legacy.putFloat("GeneFace", 0.6F); legacy.putInt("EyeColor", -1);
        var entity = villager(helper);
        load(entity, legacy);
        var eyes = entity.getGenetics().getEyePayload();
        helper.assertTrue(eyes.getCompoundOrEmpty("LegacyNatural").getFloatOr("Scalar", Float.NaN) == 0.6F, "legacy source not persisted");
        EyeGenetics.decodeGenotype(eyes);
        var reloaded = villager(helper);
        load(reloaded, save(entity));
        helper.assertTrue(eyes.equals(reloaded.getGenetics().getEyePayload()), "legacy load/save rerolled genotype");
        helper.succeed();
    }
    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unrelatedSeededGeneBaseline(GameTestHelper helper) {
        var mother = villager(helper); var father = villager(helper); var child = villager(helper);
        for (Genetics.GeneType type : new Genetics.GeneType[]{Genetics.SIZE, Genetics.WIDTH, Genetics.BREAST, Genetics.MELANIN,
                Genetics.HEMOGLOBIN, Genetics.EUMELANIN, Genetics.PHEOMELANIN, Genetics.EYE_COLOR, Genetics.SKIN,
                Genetics.EYE_BRIGHTNESS, Genetics.VOICE, Genetics.VOICE_TONE}) {
            mother.getGenetics().setGene(type, 0.2F); father.getGenetics().setGene(type, 0.8F);
        }
        child.getGenetics().setGender(Gender.MALE);
        child.getGenetics().combine(mother.getGenetics(), father.getGenetics(), 431L);
        Map<String, Float> baseline = Map.ofEntries(Map.entry("VoiceTone", 0.26138198F), Map.entry("EyeBrightness", 0.29274F),
                Map.entry("Pheomelanin", 0.6682077F), Map.entry("Size", 0.67109233F), Map.entry("Hemoglobin", 0.6816057F),
                Map.entry("Breast", 0.2484419F), Map.entry("Skin", 0.54409933F), Map.entry("Voice", 0.41386658F),
                Map.entry("Eumelanin", 0.50012887F), Map.entry("Width", 0.33980185F), Map.entry("Melanin", 0.45508045F));
        for (Genetics.Gene gene : child.getGenetics()) if (gene.getType() != Genetics.EYE_COLOR) {
            helper.assertTrue(gene.get() == baseline.get(gene.getType().key()), "eye integration shifted " + gene.getType().key());
        }
        helper.assertTrue(child.getEyeTexture().equals(net.conczin.mca.resources.EyeStyles.DEFAULT), "eye texture RNG changed");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void missingParentsKeepKnownContributionAndSaveOnce(GameTestHelper helper) {
        var known = villager(helper);
        var genotype = new EyeGenetics.Genotype(new EyeGenetics.Locus(2, 2), new EyeGenetics.Locus(0, 0));
        known.getGenetics().setEyePayload(EyeGenetics.encode(genotype, null, new CompoundTag()));
        var child = villager(helper); child.getGenetics().combine(known.getGenetics(), null, 11);
        var dna = EyeGenetics.decodeGenotype(child.getGenetics().getEyePayload());
        helper.assertTrue(dna.pigmentation().first() == 2 && dna.modifier().first() == 0, "missing father erased known mother's alleles");
        var orphan = villager(helper); orphan.getGenetics().combine(null, null, 29);
        var payload = orphan.getGenetics().getEyePayload();
        orphan.getGenetics().initializeEyesIfMissing();
        helper.assertTrue(payload.equals(orphan.getGenetics().getEyePayload()), "orphan founder was rerolled");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void conversionPreservesEyePayload(GameTestHelper helper) {
        var entity = villager(helper); entity.getGenetics().randomize();
        entity.getTraits().addTrait(Traits.HETEROCHROMIA); entity.getGenetics().finishEyeExpression(83);
        var payload = entity.getGenetics().getEyePayload();
        entity.setPos(helper.getBounds().getCenter());
        helper.getLevel().addFreshEntity(entity);
        var zombie = entity.convertTo(EntityTypes.ZOMBIE_VILLAGER, ConversionParams.single(entity, false, false), converted -> {});
        try {
            helper.assertTrue(zombie instanceof ZombieVillagerEntityMCA, "infection did not use MCA zombie");
            helper.assertTrue(payload.equals(((ZombieVillagerEntityMCA) zombie).getGenetics().getEyePayload()), "infection changed eyes");
            var cured = zombie.convertTo(EntityTypes.VILLAGER, ConversionParams.single(zombie, false, false), converted -> {});
            try {
                helper.assertTrue(cured instanceof VillagerEntityMCA, "cure did not use MCA villager");
                helper.assertTrue(payload.equals(((VillagerEntityMCA) cured).getGenetics().getEyePayload()), "cure changed eyes");
            } finally {
                if (cured != null) cured.discard();
            }
        } finally {
            if (zombie != null) zombie.discard();
            entity.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void playerProxyUsesPersistedIdentityAndLocalExpression(GameTestHelper helper) throws ReflectiveOperationException {
        UUID identity = UUID.randomUUID();
        // Keep this fixture out of the server's persistent mca_player_<UUID> saved-data storage.
        var constructor = PlayerSaveData.class.getDeclaredConstructor(net.minecraft.server.level.ServerLevel.class, UUID.class);
        constructor.setAccessible(true);
        var owner = constructor.newInstance(helper.getLevel(), identity);
        helper.assertTrue(owner.isDirty(), "fresh player founder was not marked for persistence");
        CompoundTag data = owner.getEntityData();
        CompoundTag appearance = appearance(data);
        CompoundTag initial = appearance.getCompoundOrEmpty(EyeGenetics.KEY).copy();
        CompoundTag traits = appearance.getCompoundOrEmpty("Traits").copy();
        traits.putBoolean(Traits.HETEROCHROMIA.getId().toString(), true);
        appearance.put("Traits", traits);
        owner.setEntityData(data);
        CompoundTag expected = appearance(owner.getEntityData()).getCompoundOrEmpty(EyeGenetics.KEY);
        CompoundTag savedOwner = owner.save(new CompoundTag(), helper.getLevel().registryAccess());
        appearance(savedOwner.getCompoundOrEmpty("entityData")).getCompoundOrEmpty(EyeGenetics.KEY)
                .putString("CallerMutation", "must not reach player owner");
        helper.assertTrue(expected.equals(appearance(owner.getEntityData()).getCompoundOrEmpty(EyeGenetics.KEY)), "player save exposed mutable eye state");
        helper.assertTrue(expected.contains("Local"), "player trait edit did not persist local expression");
        helper.assertTrue(EyeGenetics.decodeGenotype(initial).equals(EyeGenetics.decodeGenotype(expected)), "player trait edit changed genotype");
        var first = VillagerLike.toVillager(owner); var second = VillagerLike.toVillager(owner);
        helper.assertTrue(first.asEntity().getUUID().equals(identity), "proxy used temporary identity");
        helper.assertTrue(expected.equals(first.getGenetics().getEyePayload()) && expected.equals(second.getGenetics().getEyePayload()), "proxy generated unsaved eyes");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void editorAndScalarApiKeepOneOwner(GameTestHelper helper) {
        var entity = villager(helper); CompoundTag legacy = new CompoundTag(); legacy.putFloat("GeneEyeColor", 0.6F);
        legacy.putInt("EyeColor", 0xFF112233);
        load(entity, legacy);
        var before = entity.getGenetics().getEyePayload();
        CompoundTag server = save(entity);
        CompoundTag patch = new CompoundTag();
        CompoundTag requestedAppearance = new CompoundTag();
        requestedAppearance.putFloat("GeneEyeColor", 0.1F);
        requestedAppearance.putInt("EyeColor", -1);
        requestedAppearance.putFloat("GeneSize", 0.9F);
        patch.put(VillagerEntityMCA.MCA_DATA_KEY, requestedAppearance);
        entity.syncFromEditor(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch));
        helper.assertTrue(before.equals(entity.getGenetics().getEyePayload()), "ordinary editor echo changed genetics/legacy mode");
        helper.assertTrue(entity.getGenetics().getGene(Genetics.SIZE) == 0.9F, "unrelated gene edit lost");
        helper.assertTrue(EyeTextureLayers.getStaticEyeColor(entity, false) == EyeGenetics.resolveLegacyNatural(before.getCompoundOrEmpty("LegacyNatural"), false, false, false), "dye clear lost legacy appearance");
        entity.getGenetics().getGenome(Genetics.EYE_COLOR).set(0.2F);
        helper.assertTrue(!entity.getGenetics().getEyePayload().contains("LegacyNatural"), "explicit scalar edit kept legacy mode");
        helper.assertTrue(entity.getGenetics().getGene(Genetics.EYE_COLOR) == entity.getGenetics().getGenome(Genetics.EYE_COLOR).get(), "legacy read routes disagree");
        var dna = entity.getGenetics().getEyePayload();
        try { entity.getGenetics().setGene(Genetics.EYE_COLOR, Float.NaN); helper.fail("NaN scalar accepted"); }
        catch (IllegalArgumentException expected) { helper.assertTrue(dna.equals(entity.getGenetics().getEyePayload()), "invalid edit changed DNA"); }
        entity.getTraits().addTrait(Traits.HETEROCHROMIA); entity.getGenetics().finishEyeExpression(131);
        var local = entity.getGenetics().getEyePayload();
        helper.assertTrue(local.contains("Local"), "trait addition did not generate local effect");
        helper.assertTrue(EyeGenetics.decodeGenotype(dna).equals(EyeGenetics.decodeGenotype(local)), "local effect changed genotype");
        entity.getTraits().removeTrait(Traits.HETEROCHROMIA);
        helper.assertTrue(entity.getGenetics().getNaturalEyeColor(true) == entity.getGenetics().getNaturalEyeColor(false), "removed trait still affects left eye");
        entity.getTraits().addTrait(Traits.HETEROCHROMIA); entity.getGenetics().finishEyeExpression(197);
        helper.assertTrue(local.equals(entity.getGenetics().getEyePayload()), "re-enabled trait rerolled local effect");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void storedBabyKeepsBirthGeneticsAfterParentsDisappear(GameTestHelper helper) {
        var mother = villager(helper); var father = villager(helper);
        mother.getGenetics().randomize(); father.getGenetics().randomize();
        var stack = BabyItem.createItem(mother, father, 263);
        var saved = stack.get(DataComponentsMCA.BABY_NBT).copyTag();
        CompoundTag expected = appearance(saved).getCompoundOrEmpty(EyeGenetics.KEY).copy();
        UUID placeholder = UUIDUtil.CODEC.parse(NbtOps.INSTANCE, saved.get("UUID")).getOrThrow();
        mother.discard();
        father.discard();
        BlockPos feet = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos secondFeet = feet.offset(3, 0, 0);
        for (BlockPos placement : List.of(feet, secondFeet)) {
            helper.getLevel().setBlock(placement.below(), Blocks.STONE.defaultBlockState(), 3);
            // The one-block-high template has a barrier at the placement height.
            helper.getLevel().setBlock(placement, Blocks.AIR.defaultBlockState(), 3);
            helper.getLevel().setBlock(placement.above(), Blocks.AIR.defaultBlockState(), 3);
        }
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(feet));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Stored Eyes"));
        stack.set(DataComponentsMCA.BABY_AGE, Config.getServerConfig().babyItemGrowUpTime);
        var duplicate = stack.copy();
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        stack.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
        helper.assertTrue(stack.isEmpty(), "first placement did not consume the stored baby item");
        var children = helper.getLevel().getEntitiesOfClass(VillagerEntityMCA.class, player.getBoundingBox().inflate(3));
        helper.assertTrue(children.size() == 1, "baby placement fixture did not spawn exactly one child");
        helper.assertTrue(expected.equals(children.getFirst().getGenetics().getEyePayload()), "placement rebuilt saved child DNA");
        helper.assertTrue(!placeholder.equals(children.getFirst().getUUID()), "baby placement reused the stored placeholder UUID");

        player.snapTo(Vec3.atBottomCenterOf(secondFeet));
        player.setItemInHand(InteractionHand.MAIN_HAND, duplicate);
        duplicate.getItem().use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
        helper.assertTrue(duplicate.isEmpty(), "second placement did not consume the duplicate baby item");
        var placed = helper.getLevel().getEntitiesOfClass(VillagerEntityMCA.class, player.getBoundingBox().inflate(5));
        helper.assertTrue(placed.size() == 2, "duplicated baby item did not spawn a second child");
        helper.assertTrue(placed.stream().map(VillagerEntityMCA::getUUID).distinct().count() == 2, "duplicated babies share an entity UUID");
        helper.assertTrue(placed.stream().allMatch(child -> expected.equals(child.getGenetics().getEyePayload())), "duplicate placement lost inherited eye DNA");
        placed.forEach(VillagerEntityMCA::discard);
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void opaqueFutureEyesSurviveReloadAndUseRandomContribution(GameTestHelper helper) {
        CompoundTag future = new CompoundTag(); future.putInt("Format", 99); future.putString("Evidence", "unchanged");
        var parent = villager(helper); parent.getGenetics().setEyePayload(future);
        var reloaded = villager(helper);
        load(reloaded, save(parent));
        helper.assertTrue(future.equals(reloaded.getGenetics().getEyePayload()), "unknown DNA was replaced on load");
        var known = villager(helper);
        var knownDna = new EyeGenetics.Genotype(new EyeGenetics.Locus(2, 2), new EyeGenetics.Locus(1, 1));
        known.getGenetics().setEyePayload(EyeGenetics.encode(knownDna, null, new CompoundTag()));
        var contributions = new java.util.HashSet<String>();
        for (long seed = 347; seed < 363; seed++) {
            var child = villager(helper);
            child.getGenetics().combine(reloaded.getGenetics(), known.getGenetics(), seed);
            var genotype = EyeGenetics.decodeGenotype(child.getGenetics().getEyePayload());
            helper.assertTrue(genotype.pigmentation().second() == 2 && genotype.modifier().second() == 1,
                    "fallback discarded the compatible parent's alleles");
            contributions.add(genotype.pigmentation().first() + ":" + genotype.modifier().first());
        }
        helper.assertTrue(contributions.size() > 1, "unknown parent always contributed the same alleles");
        var child = villager(helper);
        child.getGenetics().combine(parent.getGenetics(), reloaded.getGenetics(), 347);
        helper.assertTrue(EyeGenetics.hasGenotype(child.getGenetics().getEyePayload()), "two unknown parents produced unsupported child DNA");
        helper.assertTrue(future.equals(parent.getGenetics().getEyePayload()), "breeding rewrote the other unknown parent's DNA");
        helper.assertTrue(future.equals(reloaded.getGenetics().getEyePayload()), "breeding rewrote unknown parent DNA");
        helper.assertTrue(EyeGenetics.decodeGenotype(known.getGenetics().getEyePayload()).equals(knownDna), "breeding rewrote known parent DNA");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", skyAccess = true)
    public static void futureEyesAllowBirthWithRandomContribution(GameTestHelper helper) {
        var mother = villager(helper);
        var father = villager(helper);
        mother.getGenetics().setGender(Gender.FEMALE);
        father.getGenetics().setGender(Gender.MALE);
        mother.setEyeHeightOffset(-1);
        father.setEyeHeightOffset(1);
        var fixtureCenter = helper.getBounds().getCenter();
        mother.setPos(fixtureCenter.add(-0.2, 0, 0));
        father.setPos(fixtureCenter.add(0.2, 0, 0));
        helper.getLevel().addFreshEntity(mother);
        helper.getLevel().addFreshEntity(father);
        mother.getRelationships().marry(father);
        father.getRelationships().marry(mother);
        CompoundTag future = new CompoundTag();
        future.putInt("Format", 99);
        father.getGenetics().setEyePayload(future);
        var pregnancy = mother.getRelationships().getPregnancy();
        helper.assertTrue(pregnancy.tryStartGestation(), "unknown parental DNA blocked gestation");
        helper.assertTrue(pregnancy.isPregnant(), "gestation did not start");
        pregnancy.setBabyAge(Config.getInstance().babyItemGrowUpTime - 60);
        var childType = pregnancy.getGender().getVillagerType();
        pregnancy.tick();
        var children = helper.getEntities(childType).stream().filter(villager -> villager != mother && villager != father).toList();
        helper.assertTrue(children.size() == 1, "birth did not spawn exactly one child with fallback DNA");
        helper.assertTrue(!pregnancy.isPregnant(), "successful birth left the pregnancy active");
        helper.assertTrue(EyeGenetics.hasGenotype(children.getFirst().getGenetics().getEyePayload()), "child has no supported genotype");
        helper.assertTrue(children.getFirst().getEyeHeightOffset() == 0, "child inherited a cosmetic eye height override");
        helper.assertTrue(future.equals(father.getGenetics().getEyePayload()), "birth rewrote unknown parental DNA");
        pregnancy.tick();
        helper.assertTrue(helper.getEntities(childType).stream().filter(villager -> villager != mother && villager != father).count() == 1,
                "finished pregnancy spawned another child");
        var offspring = mother.getBreedOffspring(helper.getLevel(), father);
        helper.assertTrue(offspring != null && EyeGenetics.hasGenotype(offspring.getGenetics().getEyePayload()),
                "offspring hook rejected unknown parental DNA");
        helper.assertTrue(offspring.getEyeHeightOffset() == 0, "offspring inherited a cosmetic eye height override");
        offspring.discard();
        var baby = BabyItem.createItem(mother, father, 431);
        helper.assertTrue(EyeGenetics.hasGenotype(appearance(baby.get(DataComponentsMCA.BABY_NBT).copyTag()).getCompoundOrEmpty(EyeGenetics.KEY)),
                "baby item did not receive supported fallback DNA");
        helper.assertTrue(mother.getRelationships().startProcreating(father, helper.getLevel().getGameTime()),
                "unknown parental DNA blocked procreation animation");
        for (int tick = 0; tick <= 60; tick++) {
            mother.getRelationships().tick(1);
        }
        helper.assertTrue(!mother.getRelationships().isProcreating(), "procreation animation did not finish");
        helper.assertTrue(mother.getInventory().getItem(0).has(DataComponentsMCA.BABY_NBT), "procreation did not deliver a baby item");
        helper.assertTrue(future.equals(father.getGenetics().getEyePayload()), "procreation rewrote unknown parental DNA");
        children.getFirst().discard();
        mother.discard();
        father.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void missingEyeDatapackDoesNotEraseSavedSelection(GameTestHelper helper) {
        var original = net.minecraft.resources.Identifier.fromNamespaceAndPath("missing_eye_pack", "rare/iris");
        var entity = villager(helper);
        entity.setEyeTexture(original);
        entity.validateAppearance();
        helper.assertTrue(original.equals(entity.getEyeTexture()), "appearance validation overwrote an unavailable eye selection");

        var reloaded = villager(helper);
        load(reloaded, save(entity));
        helper.assertTrue(original.equals(reloaded.getEyeTexture()), "entity reload permanently lost a disabled eye datapack selection");
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void birthFinishesLocalExpressionAfterTraits(GameTestHelper helper) {
        var mother = villager(helper); var father = villager(helper);
        mother.getGenetics().randomize(); father.getGenetics().randomize();
        mother.getTraits().addTrait(Traits.HETEROCHROMIA); mother.getGenetics().finishEyeExpression(1);
        float prior = Config.getInstance().traitInheritChance;
        try {
            // Force this trait's 0.5 inheritance coefficient to probability 1 in the fixture.
            Config.getInstance().traitInheritChance = 2;
            var child = mother.getRelationships().getPregnancy().createChild(Gender.FEMALE, father);
            helper.assertTrue(child.getTraits().hasTrait(Traits.HETEROCHROMIA), "natural child did not inherit fixture trait");
            helper.assertTrue(child.getGenetics().getEyePayload().contains("Local"), "natural child generated expression before inheriting trait");
            var stack = BabyItem.createItem(mother, father, 431);
            CompoundTag dna = appearance(stack.get(DataComponentsMCA.BABY_NBT).copyTag()).getCompoundOrEmpty(EyeGenetics.KEY);
            var expected = EyeGenetics.localExpression(net.minecraft.util.RandomSource.create(431 ^ EyeGenetics.LOCAL_SALT));
            helper.assertTrue(expected.equals(EyeGenetics.decodeLocalExpression(dna)), "baby item local expression used wrong seed/order");
            helper.assertTrue(!dna.getCompoundOrEmpty("Local").equals(mother.getGenetics().getEyePayload().getCompoundOrEmpty("Local")), "child copied mother's somatic expression");
        } finally { Config.getInstance().traitInheritChance = prior; }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void trackedPayloadDoesNotAliasLoadOrSaveTags(GameTestHelper helper) {
        var first = villager(helper); first.getGenetics().randomize();
        CompoundTag saved = save(first);
        var expected = first.getGenetics().getEyePayload();
        var second = villager(helper);
        load(second, saved);
        appearance(saved).getCompoundOrEmpty(EyeGenetics.KEY).putString("MutationFromCaller", "must not reach tracker");
        helper.assertTrue(expected.equals(second.getGenetics().getEyePayload()), "load aliased the caller's mutable compound");
        CompoundTag output = save(second);
        appearance(output).getCompoundOrEmpty(EyeGenetics.KEY).putString("MutationFromSave", "must not reach tracker");
        helper.assertTrue(expected.equals(second.getGenetics().getEyePayload()), "save exposed the tracker's mutable compound");
        helper.succeed();
    }
}
