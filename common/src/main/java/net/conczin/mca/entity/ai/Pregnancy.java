package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CDataParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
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
    private final VillagerEntityMCA mother;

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
        if (!isPregnant() || !(mother.level() instanceof ServerLevel level)) {
            return;
        }

        int gestationTime = Config.getInstance().babyItemGrowUpTime;
        setBabyAge((int) Math.min((long) getBabyAge() + 60, gestationTime));

        if (getBabyAge() < gestationTime) {
            return;
        }

        VillagerEntityMCA father = getFather().orElse(null);
        if (father == null) {
            setBabyAge(0);
            return;
        }

        VillagerEntityMCA child = prepareChild(getGender(), father);
        child.setPos(mother.getX(), mother.getY(), mother.getZ());
        if (!WorldUtils.trySpawnEntity(level, child, EntitySpawnReason.BREEDING)) {
            FamilyTree.get(level).removeUnspawnedChild(child.getUUID());
            return;
        }

        setBabyAge(0);
        setPregnant(false);
        child.getRelationships().getFamilyEntry().clearParentsAndDiscardPlaceholders();
        recordBirth(child, father);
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

            setPregnant(true);
            mother.setTrackedValue(IS_BABY_MALE, mother.level().getRandom().nextBoolean());
            return true;
        }).orElse(false);
    }

    static int getNaturalChildStartingAge() {
        return AgeState.TODDLER.toAge();
    }

    public VillagerEntityMCA createChild(Gender gender, VillagerEntityMCA partner) {
        VillagerEntityMCA child = prepareChild(gender, partner);
        recordBirth(child, partner);
        return child;
    }

    private VillagerEntityMCA prepareChild(Gender gender, VillagerEntityMCA partner) {
        VillagerEntityMCA child = Objects.requireNonNull(gender.getVillagerType().create(mother.level(), EntitySpawnReason.BREEDING));

        child.getGenetics().combine(partner.getGenetics(), mother.getGenetics());
        child.getTraits().inherit(partner.getTraits());
        child.getTraits().inherit(mother.getTraits());
        child.getGenetics().finishEyeExpression(EyeGenetics.seed(child.getUUID(), 0));
        child.setAge(getNaturalChildStartingAge());
        return child;
    }

    private void recordBirth(VillagerEntityMCA child, VillagerEntityMCA partner) {
        child.getRelationships().getFamilyEntry().replaceParents(mother.getRelationships(), partner.getRelationships());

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
            for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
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
