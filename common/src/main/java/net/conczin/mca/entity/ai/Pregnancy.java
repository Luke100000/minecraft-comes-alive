package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CDataParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.Optional;

/**
 * The progenator. Preg-genator? Preg-genator.
 */
public class Pregnancy {
    private static final CDataParameter<Boolean> HAS_BABY = CParameter.create("HasBaby", false);
    private static final CDataParameter<Boolean> IS_BABY_MALE = CParameter.create("IsBabyMale", false);
    private static final CDataParameter<Integer> BABY_AGE = CParameter.create("BabyAge", 0);
    public static final String CONCEPTION_NBT_KEY = "PregnancyConception";
    private final VillagerEntityMCA mother;

    private CompoundTag conception;

    public void readConception(CompoundTag entityData) {
        conception = isPregnant() && entityData.contains(CONCEPTION_NBT_KEY) ? entityData.getCompound(CONCEPTION_NBT_KEY).copy() : null;
    }

    public void writeConception(CompoundTag entityData) {
        if (isPregnant() && conception != null) {
            entityData.put(CONCEPTION_NBT_KEY, conception.copy());
        }
    }

    Pregnancy(VillagerEntityMCA entity) {
        this.mother = entity;
    }

    public static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return builder.addAll(HAS_BABY, IS_BABY_MALE, BABY_AGE);
    }

    public boolean isPregnant() {
        return mother.getTrackedValue(HAS_BABY);
    }

    public void setPregnant(boolean pregnant) {
        if (conception != null && conception.hasUUID("OtherParent") && mother.level() instanceof ServerLevel level) {
            FamilyTree.get(level).getOrEmpty(conception.getUUID("OtherParent"))
                    .ifPresent(parent -> parent.setPendingBirth(mother.getUUID(), pregnant));
        }
        if (!pregnant) conception = null;
        mother.setTrackedValue(HAS_BABY, pregnant);
    }

    public int getBabyAge() {
        return mother.getTrackedValue(BABY_AGE);
    }

    public void setBabyAge(int age) {
        mother.setTrackedValue(BABY_AGE, age);
    }

    public Gender getGender() {
        return mother.getTrackedValue(IS_BABY_MALE) ? Gender.MALE : Gender.FEMALE;
    }

    public void tick() {
        if (!isPregnant()) {
            return;
        }

        int gestationTime = Config.getInstance().babyItemGrowUpTime;
        setBabyAge((int) Math.min((long) getBabyAge() + 60, gestationTime));

        if (getBabyAge() < gestationTime) {
            return;
        }

        ServerLevel level = (ServerLevel) mother.level();
        FamilyTree tree = FamilyTree.get(level);
        FamilyTreeNode father;
        VillagerEntityMCA child;
        if (conception != null) {
            if (!conception.hasUUID("OtherParent")) return;
            father = tree.getOrEmpty(conception.getUUID("OtherParent")).orElse(null);
            if (father == null) return;
            child = newChild(getGender());
            child.getGenetics().loadInheritance(conception);
            child.getTraits().loadInheritance(conception);
        } else {
            // Old saves contain no conception information. Preserve the established
            // loaded, reciprocal pair case; don't restart the timer or infer another parent.
            VillagerEntityMCA legacyFather = getFather()
                    .filter(partner -> partner.getRelationships().getPartnerUUID().filter(mother.getUUID()::equals).isPresent())
                    .orElse(null);
            if (legacyFather == null) return;
            father = legacyFather.getRelationships().getFamilyEntry();
            child = prepareChild(getGender(), legacyFather);
        }

        child.setPos(mother.getX(), mother.getY(), mother.getZ());
        if (!WorldUtils.trySpawnEntity(level, child, MobSpawnType.BREEDING)) {
            tree.removeUnspawnedChild(child.getUUID());
            return;
        }

        setBabyAge(0);
        child.getRelationships().getFamilyEntry().clearParentsAndDiscardPlaceholders();
        recordBirth(child, father);
        setPregnant(false);
        child.moveToSafePositionIfSuffocating();
    }

    public boolean tryStartGestation() {
        // You can't get double-pregnant
        if (isPregnant() || mother.getTraits().hasTrait(Traits.INFERTILE)) {
            return false;
        }

        return getFather().map(father -> {
            if (father.getTraits().hasTrait(Traits.INFERTILE)) {
                return false;
            }

            // In case we're the father, impregnate the other
            if (mother.getGenetics().getGender() == Gender.MALE && father.getGenetics().getGender() != Gender.MALE) {
                return father.getRelationships().getPregnancy().tryStartGestation();
            }

            mother.setTrackedValue(IS_BABY_MALE, mother.level().random.nextBoolean());
            VillagerEntityMCA expected = prepareChild(getGender(), father);
            var inherited = new CompoundTag();
            inherited.putUUID("OtherParent", father.getUUID());
            expected.getGenetics().saveInheritance(inherited);
            expected.getTraits().saveInheritance(inherited);
            conception = inherited;
            setPregnant(true);
            return true;
        }).orElse(false);
    }

    static int getNaturalChildStartingAge() {
        return AgeState.TODDLER.toAge();
    }

    public VillagerEntityMCA createChild(Gender gender, VillagerEntityMCA partner) {
        VillagerEntityMCA child = prepareChild(gender, partner);
        recordBirth(child, partner.getRelationships().getFamilyEntry());
        return child;
    }

    private VillagerEntityMCA prepareChild(Gender gender, VillagerEntityMCA partner) {
        VillagerEntityMCA child = newChild(gender);
        child.getGenetics().combine(partner.getGenetics(), mother.getGenetics());
        child.getTraits().inherit(partner.getTraits());
        child.getTraits().inherit(mother.getTraits());
        child.getGenetics().finishEyeExpression(EyeGenetics.seed(child.getUUID(), 0));
        return child;
    }

    private VillagerEntityMCA newChild(Gender gender) {
        VillagerEntityMCA child = Objects.requireNonNull(gender.getVillagerType().create(mother.level()));
        child.setAge(getNaturalChildStartingAge());
        return child;
    }

    private void recordBirth(VillagerEntityMCA child, FamilyTreeNode partner) {
        child.getRelationships().getFamilyEntry().replaceParents(mother.getRelationships().getFamilyEntry(), Optional.of(partner));

        // advancement
        child.getRelationships().getFamily(2, 0)
                .filter(ServerPlayer.class::isInstance)
                .map(ServerPlayer.class::cast)
                .forEach(CriterionMCA.FAMILY::trigger);

        // civil entry
        mother.getResidency().getHomeVillage().flatMap(Village::getCivilRegistry).ifPresent(r -> r.addText(Component.translatable("events.baby", mother.getName(), partner.getName())));
    }

    public VillagerEntityMCA createChild(Gender gender) {
        return createChild(gender, mother);
    }

    private Optional<VillagerEntityMCA> getFather() {
        return mother.getRelationships().getPartner()
                .filter(VillagerEntityMCA.class::isInstance)
                .map(VillagerEntityMCA.class::cast);
    }

    /** Baby items are unstackable, so each child requires its own free inventory slot. */
    public boolean hasRoomForBabies(Entity spouse, int count) {
        int freeSlots = 0;
        if (spouse instanceof Player player) {
            for (ItemStack stack : player.getInventory().items) {
                if (stack.isEmpty()) {
                    freeSlots++;
                }
            }
        }
        for (int slot = 0; slot < mother.getInventory().getContainerSize(); slot++) {
            if (mother.getInventory().getItem(slot).isEmpty()) {
                freeSlots++;
            }
        }
        return freeSlots >= count;
    }

    public int rollBabyCount() {
        RandomSource random = mother.getRandom();
        int count = 1;
        while (random.nextFloat() < Config.getInstance().twinBabyChance && count < 8) {
            count++;
        }
        return count;
    }

    public boolean procreate(Entity spouse) {
        return procreate(spouse, rollBabyCount());
    }

    public boolean procreate(Entity spouse, int count) {
        // Verify capacity for all children before generating any of them.
        if (!hasRoomForBabies(spouse, count)) {
            return false;
        }

        long seed = mother.getRandom().nextLong();
        for (int i = 0; i < count; i++) {
            boolean flip = mother.getGenetics().getGender() == Gender.MALE;
            ItemStack stack = BabyItem.createItem(flip ? spouse : mother, flip ? mother : spouse, seed);
            // Creative mode can consume an item while reporting addItem() success when full.
            if (!(spouse instanceof Player player && player.getInventory().getFreeSlot() >= 0 && player.addItem(stack))) {
                ItemStack remainder = mother.getInventory().addItem(stack);
                if (!remainder.isEmpty()) {
                    return false;
                }
            }
        }

        if (spouse instanceof ServerPlayer player) {
            CriterionMCA.BABY.trigger(player, count);
        }
        return true;
    }
}
