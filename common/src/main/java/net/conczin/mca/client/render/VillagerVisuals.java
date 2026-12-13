package net.conczin.mca.client.render;

import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.VillagerDimensions;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.world.entity.LivingEntity;

public record VillagerVisuals(
        String genderDataName,
        boolean female,
        boolean baby,
        float breastSize,
        Dimensions dimensions,
        float rawHorizontalScaleFactor,
        float rawVerticalScaleFactor,
        boolean burned,
        boolean albinism,
        boolean rainbowHair,
        float skinGene,
        float melaninGene,
        float hemoglobinGene,
        float eumelaninGene,
        float pheomelaninGene,
        EyeTextureLayers.Appearance eyes,
        String skin,
        String hairBase,
        String hairBangs,
        String hairBack,
        String hairFront,
        String hairExtra,
        int skinDye,
        int hairDye,
        String clothes,
        float infectionProgress,
        int tickCount,
        int blinkTime,
        boolean sleeping,
        boolean deadOrDying,
        boolean slim,
        boolean zombie
) {
    public static VillagerVisuals require(Object state) {
        VillagerVisuals visuals = VillagerStateHolder.require(state).mca$getVisuals();
        if (visuals == null) {
            throw new IllegalStateException("No villager visuals available for render state");
        }
        return visuals;
    }

    public static VillagerVisuals capture(VillagerLike<?> villager) {
        return capture(villager, villager.asEntity());
    }

    public static VillagerVisuals capture(VillagerLike<?> villager, LivingEntity rendered) {
        Genetics genetics = villager.getGenetics();
        Traits traits = villager.getTraits();
        LivingEntity entity = villager.asEntity();
        Gender gender = genetics.getGender();
        AgeState ageState = villager.getAgeState();
        VillagerDimensions dimensions = ageState == AgeState.UNASSIGNED && entity.isBaby()
                ? AgeState.TODDLER
                : villager.getVillagerDimensions();
        float rawHorizontalScaleFactor = genetics.getHorizontalScaleFactor()
                * traits.getHorizontalScaleFactor()
                * dimensions.getWidth()
                * gender.getHorizontalScaleFactor();
        float rawVerticalScaleFactor = genetics.getVerticalScaleFactor()
                * traits.getVerticalScaleFactor()
                * dimensions.getHeight()
                * gender.getScaleFactor();
        return new VillagerVisuals(
                gender.getDataName(),
                gender == Gender.FEMALE,
                ageState == AgeState.BABY,
                genetics.getBreastSize(),
                new Dimensions(
                        dimensions.getWidth(),
                        dimensions.getHeight(),
                        dimensions.getBreasts(),
                        dimensions.getHead()
                ),
                rawHorizontalScaleFactor,
                rawVerticalScaleFactor,
                villager.isBurned(),
                traits.hasTrait(Traits.ALBINISM),
                traits.hasTrait(Traits.RAINBOW),
                genetics.getGene(Genetics.SKIN),
                genetics.getGene(Genetics.MELANIN),
                genetics.getGene(Genetics.HEMOGLOBIN),
                genetics.getGene(Genetics.EUMELANIN),
                genetics.getGene(Genetics.PHEOMELANIN),
                EyeTextureLayers.capture(villager),
                villager.getSkin(),
                getHairLayer(villager, LayeredHair.Category.BASE),
                getHairLayer(villager, LayeredHair.Category.BANGS),
                getHairLayer(villager, LayeredHair.Category.BACK),
                getHairLayer(villager, LayeredHair.Category.FRONT),
                getHairLayer(villager, LayeredHair.Category.EXTRA),
                villager.getSkinDye(),
                villager.getHairDye(),
                villager.getClothes(),
                villager.getInfectionProgress(),
                animationTickCount(rendered),
                rendered.tickCount / 2 + (int) (genetics.getGene(Genetics.HEMOGLOBIN) * 65536),
                rendered.isSleeping(),
                rendered.isDeadOrDying(),
                villager.isSlim(),
                villager instanceof net.conczin.mca.entity.ZombieVillagerEntityMCA
        );
    }

    private static String getHairLayer(VillagerLike<?> villager, LayeredHair.Category category) {
        String hair = villager.getLayeredHair(category);
        if (!isBlank(hair)) {
            return hair;
        }
        if (category == LayeredHair.Category.BASE) {
            return villager.getHairStyleId();
        }
        return "";
    }

    private static int animationTickCount(LivingEntity entity) {
        long ticks = entity.tickCount > 0 ? entity.tickCount : entity.level().getGameTime();
        return (int) (entity.getId() + ticks);
    }

    public boolean isBlinking() {
        return EyeTextureLayers.shouldRenderBlink(eyes.style(), blinkTime, sleeping, deadOrDying);
    }

    public String layeredHair(LayeredHair.Category category) {
        return switch (category) {
            case BASE -> hairBase;
            case BANGS -> hairBangs;
            case BACK -> hairBack;
            case FRONT -> hairFront;
            case EXTRA -> hairExtra;
        };
    }

    public int eyeColor(float tickDelta, boolean left) {
        return EyeTextureLayers.applyBrightness(eyes.color(tickCount + tickDelta, left), eyes.brightness());
    }

    public int staticEyeColor(boolean left) {
        return eyes.staticColor(left);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record Dimensions(
            float width,
            float height,
            float breasts,
            float head
    ) implements VillagerDimensions {
        @Override
        public float getWidth() {
            return width;
        }

        @Override
        public float getHeight() {
            return height;
        }

        @Override
        public float getBreasts() {
            return breasts;
        }

        @Override
        public float getHead() {
            return head;
        }
    }
}
