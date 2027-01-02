package net.conczin.mca.entity;

import com.mojang.serialization.JsonOps;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.DialogueType;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.conczin.mca.entity.ai.Messenger;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.VillagerDimensions;
import net.conczin.mca.entity.interaction.EntityCommandHandler;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.resources.*;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.util.ImmersiveLibraryIds;
import net.conczin.mca.util.InventoryUtils;
import net.conczin.mca.util.network.datasync.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ARGB;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.ConversionType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerDataHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;

public interface VillagerLike<E extends Entity & VillagerLike<E>> extends CTrackedEntity<E>, VillagerDataHolder, Infectable, Messenger {
    float MAX_PHYSICAL_SCALE = 0.999F;
    /** PlayerRenderer's model scale; vanilla player dimensions are measured against the model at this scale. */
    float PLAYER_RENDER_SCALE = 0.9375F;
    /** PlayerModel height (32 px) before renderer scaling. MCA renders the model without PLAYER_RENDER_SCALE. */
    float PLAYER_MODEL_HEIGHT = 2.0F;
    float PLAYER_MODEL_EYE_HEIGHT = Player.DEFAULT_EYE_HEIGHT / PLAYER_RENDER_SCALE;
    float PLAYER_MODEL_NAME_TAG_HEIGHT = EntityTypes.PLAYER.getDimensions().height() / PLAYER_RENDER_SCALE;
    CDataParameter<String> CLOTHES = CParameter.create("Clothes", "");
    CDataParameter<Boolean> CLOTHING_LOCKED = CParameter.create("ClothingLocked", false);
    CDataParameter<String> SKIN = CParameter.create("Skin", "");
    CDataParameter<Boolean> SLIM = CParameter.create("Slim", false);
    CDataParameter<String> HAIR = CParameter.create("Hair", "");
    CDataParameter<String> HAIR_STYLE = CParameter.create("HairStyle", "");
    CDataParameter<String> HAIR_BASE = CParameter.create("HairBase", "");
    CDataParameter<String> HAIR_BANGS = CParameter.create("HairBangs", "");
    CDataParameter<String> HAIR_BACK = CParameter.create("HairBack", "");
    CDataParameter<String> HAIR_FRONT = CParameter.create("HairFront", "");
    CDataParameter<String> HAIR_EXTRA = CParameter.create("HairExtra", "");
    CResourceLocationParameter EYE_TEXTURE = CParameter.create("EyeTexture", EyeStyles.DEFAULT);
    CDataParameter<Integer> EYE_HEIGHT = new CDataParameter<>(
            "EyeHeight", EntityDataSerializers.INT, 0,
            (nbt, key, registries) -> nbt.get(key) instanceof IntTag height ? normalizeEyeHeight(height.value()) : 0,
            (nbt, key, value, registries) -> nbt.putInt(key, normalizeEyeHeight(value))
    ) {};
    CDataParameter<Integer> SKIN_COLOR = CParameter.create("SkinColor", 0xFF000000);
    CDataParameter<Integer> HAIR_COLOR = CParameter.create("HairColor", 0xFF000000);
    CDataParameter<Integer> EYE_COLOR = CParameter.create("EyeColor", 0xFFFFFFFF);
    CDataParameter<Integer> EYE_COLOR_LEFT = CParameter.create("EyeColorLeft", 0xFFFFFFFF);
    Identifier SPEED_ID = MCA.locate("trait_speed");
    Identifier DAMAGE_ID = MCA.locate("trait_damage");

    static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return builder
                .addAll(CLOTHES, SKIN, HAIR, HAIR_STYLE, HAIR_BASE, HAIR_BANGS, HAIR_BACK, HAIR_FRONT, HAIR_EXTRA,
                        EYE_TEXTURE, SKIN_COLOR, HAIR_COLOR, EYE_COLOR, EYE_COLOR_LEFT, CLOTHING_LOCKED, SLIM, EYE_HEIGHT)
                .add(Genetics::createTrackedData)
                .add(Traits::createTrackedData)
                .add(VillagerBrain::createTrackedData);
    }

    static VillagerLike<?> toVillager(PlayerSaveData player) {
        CompoundTag villagerData = player.getEntityData();
        VillagerEntityMCA villager = EntitiesMCA.MALE_VILLAGER.create(player.getWorld(), EntitySpawnReason.LOAD);
        if (villager == null) {
            return null;
        }
        villager.setUUID(player.getUUID());
        villager.readAdditionalSaveDataForEditor(villagerData);
        return villager;
    }

    static VillagerLike<?> toVillager(Entity entity) {
        if (entity instanceof VillagerLike<?>) {
            return (VillagerLike<?>) entity;
        } else if (entity instanceof ServerPlayer playerEntity) {
            return toVillager(PlayerSaveData.get(playerEntity));
        } else {
            return null;
        }
    }

    Genetics getGenetics();

    Traits getTraits();

    default void onTraitChanged(Traits.Trait trait, boolean active) {
    }

    default void onTraitsLoaded() {
    }

    VillagerBrain<?> getVillagerBrain();

    EntityCommandHandler<?> getInteractions();

    default void initialize(EntitySpawnReason spawnReason) {
        if (getGenetics().getGender() == Gender.UNASSIGNED) {
            getGenetics().setGender(Gender.getRandom());
        }

        if (spawnReason != EntitySpawnReason.CONVERSION) {
            if (spawnReason != EntitySpawnReason.BREEDING) {
                getGenetics().randomize();
                getTraits().randomize();
            }

            initializeSkin(false);
            getVillagerBrain().randomize();
        }

        if (asEntity().getCustomName() == null) {
            asEntity().setCustomName(Component.literal(Names.pickCitizenName(getGenetics().getGender(), asEntity())));
        }

        getGenetics().finishEyeExpression(EyeGenetics.seed(asEntity().getUUID(), 0));
        validateAppearance();

        asEntity().refreshDimensions();
    }

    @Override
    default boolean isSpeechImpaired() {
        return getInfectionProgress() > BABBLING_THRESHOLD;
    }

    @Override
    default boolean isToYoungToSpeak() {
        return getAgeState() == AgeState.BABY;
    }

    default void setName(String name) {
        if (!asEntity().level().isClientSide()) {
            EntityRelationship.of(asEntity()).ifPresent(relationship -> relationship.getFamilyEntry().setName(name));
        }
    }

    /**
     * @param villager the villager to check
     * @return the set of "valid" genders
     */
    default Set<Gender> getAttractedGenderSet(VillagerLike<?> villager) {
        if (villager.getTraits().hasTrait(Traits.BISEXUAL)) {
            return Set.of(Gender.MALE, Gender.FEMALE, Gender.NEUTRAL);
        } else if (villager.getTraits().hasTrait(Traits.HOMOSEXUAL)) {
            return Set.of(villager.getGenetics().getGender(), Gender.NEUTRAL);
        } else if (villager.getTraits().hasTrait(Traits.ASEXUAL)) {
            return Set.of(Gender.NEUTRAL);
        } else {
            return Set.of(villager.getGenetics().getGender().opposite(), Gender.NEUTRAL);
        }
    }

    default boolean canBeAttractedTo(VillagerLike<?> other) {
        return other != null && getAttractedGenderSet(this).contains(other.getGenetics().getGender()) && getAttractedGenderSet(other).contains(getGenetics().getGender());
    }

    default boolean canBeAttractedTo(PlayerSaveData other) {
        return !Config.getInstance().enableGenderCheckForPlayers || canBeAttractedTo(toVillager(other));
    }

    default InteractionHand getDominantHand() {
        return InteractionHand.MAIN_HAND;
    }

    default InteractionHand getOpposingHand() {
        return InteractionHand.OFF_HAND;
    }

    default EquipmentSlot getDominantSlot() {
        return getDominantHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
    }

    default EquipmentSlot getOpposingSlot() {
        return getOpposingHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
    }

    default Identifier getProfessionId() {
        return MCA.locate("none");
    }

    default String getProfessionName() {
        String professionName = (
                getProfessionId().getNamespace().equalsIgnoreCase("minecraft") ?
                        (getProfessionId().getPath().equals("none") ? "mca.none" : getProfessionId().getPath()) :
                        getProfessionId().toString()
        ).replace(":", ".");

        return MCA.isBlankString(professionName) ? "mca.none" : professionName;
    }

    default MutableComponent getProfessionText() {
        return Component.translatable("entity.minecraft.villager." + getProfessionName());
    }

    default boolean isProfessionImportant() {
        return false;
    }

    default boolean requiresHome() {
        return false;
    }

    default boolean canTradeWithProfession() {
        return false;
    }

    default String getClothes() {
        return getTrackedValue(CLOTHES);
    }

    default void setClothes(Identifier clothes) {
        setClothes(clothes.toString());
    }

    default void setClothes(String clothes) {
        setTrackedValue(CLOTHES, clothes);
    }

    default boolean isClothingLocked() {
        return getTrackedValue(CLOTHING_LOCKED);
    }

    default void setClothingLocked(boolean clothingLocked) {
        setTrackedValue(CLOTHING_LOCKED, clothingLocked);
    }

    default String getSkin() {
        return getTrackedValue(SKIN);
    }

    default boolean isSlim() {
        return getTrackedValue(SLIM);
    }

    default void setSlim(boolean slim) {
        setTrackedValue(SLIM, slim);
    }

    default void setSkin(String skin) {
        setTrackedValue(SKIN, skin);
    }

    default String getHair() {
        return getTrackedValue(HAIR);
    }

    default void setHair(Identifier hair) {
        setHair(hair.toString());
    }

    default void setHair(String hair) {
        setHairStyleId(hair);
    }

    default String getHairStyleId() {
        String hairStyle = getTrackedValue(HAIR_STYLE);
        return MCA.isBlankString(hairStyle) ? getTrackedValue(HAIR) : hairStyle;
    }

    default void setHairStyleId(String hairStyle) {
        setTrackedValue(HAIR_STYLE, hairStyle);
        setTrackedValue(HAIR, "");
    }

    default String getHairBase() {
        return getTrackedValue(HAIR_BASE);
    }

    default String getHairBangs() {
        return getTrackedValue(HAIR_BANGS);
    }

    default String getHairBack() {
        return getTrackedValue(HAIR_BACK);
    }

    default String getHairFront() {
        return getTrackedValue(HAIR_FRONT);
    }

    default String getHairExtra() {
        return getTrackedValue(HAIR_EXTRA);
    }

    default String getLayeredHair(LayeredHair.Category category) {
        return switch (category) {
            case BASE -> getHairBase();
            case BANGS -> getHairBangs();
            case BACK -> getHairBack();
            case FRONT -> getHairFront();
            case EXTRA -> getHairExtra();
        };
    }

    default void setLayeredHair(LayeredHair.Category category, String hair) {
        switch (category) {
            case BASE -> setTrackedValue(HAIR_BASE, hair);
            case BANGS -> setTrackedValue(HAIR_BANGS, hair);
            case BACK -> setTrackedValue(HAIR_BACK, hair);
            case FRONT -> setTrackedValue(HAIR_FRONT, hair);
            case EXTRA -> setTrackedValue(HAIR_EXTRA, hair);
        }
    }

    default void clearLayeredHair() {
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            setLayeredHair(category, "");
        }
    }

    default Identifier getEyeTexture() {
        return getTrackedValue(EYE_TEXTURE);
    }

    default void setEyeTexture(Identifier eyeTexture) {
        setTrackedValue(EYE_TEXTURE, eyeTexture);
    }

    static int normalizeEyeHeight(int height) {
        return height >= -1 && height <= 1 ? height : 0;
    }

    default int getEyeHeightOffset() {
        return normalizeEyeHeight(getTrackedValue(EYE_HEIGHT));
    }

    default void setEyeHeightOffset(int height) {
        setTrackedValue(EYE_HEIGHT, normalizeEyeHeight(height));
    }

    default void setHairStyle(HairStyle style) {
        setHairStyleId(style.getIdentifier());
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            setLayeredHair(category, style.layer(category));
        }
    }

    default void setHairDye(int color) {
        setTrackedValue(HAIR_COLOR, color);
    }

    default void setSkinDye(int color) {
        setTrackedValue(SKIN_COLOR, color);
    }

    default void clearSkinDye() {
        setSkinDye(0xFF000000);
    }

    default int getSkinDye() {
        return getTrackedValue(SKIN_COLOR);
    }

    default void clearHairDye() {
        setHairDye(0xFF000000);
    }

    default int getHairDye() {
        return getTrackedValue(HAIR_COLOR);
    }

    default void setEyeDye(int color) {
        setTrackedValue(EYE_COLOR, color);
    }

    default void clearEyeDye() {
        setEyeDye(0xFFFFFFFF);
    }

    default int getEyeDye() {
        return getTrackedValue(EYE_COLOR);
    }

    default void setEyeLeftDye(int color) {
        setTrackedValue(EYE_COLOR_LEFT, color);
    }

    default void clearEyeLeftDye() {
        setEyeLeftDye(0xFFFFFFFF);
    }

    default int getEyeLeftDye() {
        return getTrackedValue(EYE_COLOR_LEFT);
    }

    default void setHairDye(DyeColor color) {
        int components = color.getTextureDiffuseColor();
        int dye = getHairDye();
        if (dye > 0) {
            components = ARGB.srgbLerp(0.5f, components, dye);
        }

        setHairDye(components);
    }

    AgeState getAgeState();

    default VillagerDimensions getVillagerDimensions() {
        return getAgeState();
    }

    default boolean affectsDimensions(EntityDataAccessor<?> accessor) {
        CDataManager<?> data = getTypeDataManager();
        return Genetics.affectsDimensions(data, accessor)
                || Traits.affectsDimensions(data, accessor);
    }

    default boolean affectsDimensions(SynchedEntityData.DataValue<?> value) {
        CDataManager<?> data = getTypeDataManager();
        return Genetics.affectsDimensions(data, value)
                || Traits.affectsDimensions(data, value);
    }
    default void updateAttributes() {
        //set speed
        float speed = 1.0f;
        if (getTraits().hasTrait(Traits.ATHLETIC)) {
            speed *= 1.1f;
        }

        speed /= (0.9f + getGenetics().getGene(Genetics.WIDTH) * 0.2f);
        speed *= (0.9f + getGenetics().getGene(Genetics.SIZE) * 0.2f);

        speed *= getAgeState().getSpeed();

        AttributeInstance entityAttributeInstance = asEntity().getAttribute(Attributes.MOVEMENT_SPEED);
        if (entityAttributeInstance != null) {
            entityAttributeInstance.removeModifier(SPEED_ID);
            AttributeModifier speedModifier = new AttributeModifier(SPEED_ID, speed - 1.0f, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
            entityAttributeInstance.addTransientModifier(speedModifier);
        }

        // damage
        float damageMultiplier = 1.0f;
        if (getTraits().hasTrait(Traits.WEAK)) {
            damageMultiplier *= 0.75f;
        }
        if (getTraits().hasTrait(Traits.TOUGH)) {
            damageMultiplier *= 1.5f;
        }
        AttributeInstance attackAttributeInstance = asEntity().getAttribute(Attributes.ATTACK_DAMAGE);
        if (attackAttributeInstance != null) {
            attackAttributeInstance.removeModifier(DAMAGE_ID);
            AttributeModifier damageModifier = new AttributeModifier(DAMAGE_ID, damageMultiplier - 1.0f, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
            attackAttributeInstance.addTransientModifier(damageModifier);
        }
    }

    boolean setAgeState(AgeState state);

    /** Scale used by collision/physical dimensions. */
    default float getPhysicalHorizontalScaleFactor() {
        return Math.min(MAX_PHYSICAL_SCALE, getVisualHorizontalScaleFactor());
    }

    /** Uncapped scale used by the rendered model. */
    default float getVisualHorizontalScaleFactor() {
        if (getGenetics() == null || Config.getInstance().useSquidwardModels) {
            return asEntity().isBaby() ? 0.5f : 1.0f;
        }
        return getGenetics().getHorizontalScaleFactor()
               * getTraits().getHorizontalScaleFactor()
               * getVillagerDimensions().getWidth()
               * getGenetics().getGender().getHorizontalScaleFactor();
    }

    /** Scale used by collision/physical dimensions. */
    default float getPhysicalVerticalScaleFactor() {
        return Math.min(MAX_PHYSICAL_SCALE, getVisualVerticalScaleFactor());
    }

    /** Uncapped scale used by the rendered model. */
    default float getVisualVerticalScaleFactor() {
        if (getGenetics() == null || Config.getInstance().useSquidwardModels) {
            return asEntity().isBaby() ? 0.5f : 1.0f;
        } else {
            return getGenetics().getVerticalScaleFactor()
                   * getTraits().getVerticalScaleFactor()
                   * getVillagerDimensions().getHeight()
                   * getGenetics().getGender().getScaleFactor();
        }
    }

    /** Name tag anchor: vanilla's player name tag height, converted to the rendered PlayerModel scale. */
    default float getVisualNameTagHeight() {
        return PLAYER_MODEL_NAME_TAG_HEIGHT * getVisualVerticalScaleFactor();
    }

    /** Collision height; capped so villagers fit through two-block gaps. */
    default float getPhysicalStandingHeight() {
        return PLAYER_MODEL_HEIGHT * getPhysicalVerticalScaleFactor();
    }

    /** Eye height at the PlayerModel's eye line for the capped physical size. */
    default float getPhysicalStandingEyeHeight() {
        return PLAYER_MODEL_EYE_HEIGHT * getPhysicalVerticalScaleFactor();
    }

    @Override
    default DialogueType getDialogueType(Player receiver) {
        if (!receiver.level().isClientSide()) {
            // age specific
            DialogueType type = DialogueType.fromAge(getAgeState());

            // relationship specific
            if (!receiver.level().isClientSide()) {
                Optional<EntityRelationship> r = EntityRelationship.of(asEntity());
                if (r.isPresent()) {
                    FamilyTreeNode relationship = r.get().getFamilyEntry();
                    if (r.get().isMarriedTo(receiver.getUUID())) {
                        return DialogueType.SPOUSE;
                    } else if (r.get().isEngagedWith(receiver.getUUID())) {
                        return DialogueType.ENGAGED;
                    } else if (relationship.isParent(receiver.getUUID())) {
                        return type.toChild();
                    }
                }
            }

            // also sync with client
            getVillagerBrain().getMemoriesForPlayer(receiver).setDialogueType(type);
        }

        return getVillagerBrain().getMemoriesForPlayer(receiver).getDialogueType();
    }

    default void initializeSkin(boolean isPlayer) {
        randomizeSkin();
        randomizeClothes();
        randomizeHair();

        //colored hair
        if (!isPlayer) {
            Mob entity = asEntity();
            if (entity.getRandom().nextFloat() < Config.getInstance().coloredHairChance) {
                int n = entity.getRandom().nextInt(25);
                int o = DyeColor.values().length;
                int p = n % o;
                int q = (n + 1) % o;
                float r = entity.getRandom().nextFloat();
                int fs = DyeColor.byId(p).getTextureDiffuseColor();
                int gs = DyeColor.byId(q).getTextureDiffuseColor();
                int color = ARGB.srgbLerp(r, fs, gs);
                setHairDye(color);
            }
        }
    }

    default void randomizeClothes() {
        if (isClothingLocked()) {
            return;
        }

        forceRandomizeClothes();
    }

    default void forceRandomizeClothes() {
        setClothes(ClothingList.getInstance().getPool(this).pickOne());
    }

    default void randomizeSkin() {
        BodySkinList list = BodySkinList.getInstance();
        if (list == null) {
            setSkin("");
            return;
        }

        setSkin(list.getPool(getGenetics().getGender()).pickOne());
    }

    default void randomizeHair() {
        HairStyleList styles = HairStyleList.getInstance();
        Gender gender = getGenetics().getGender();

        if (styles != null) {
            HairStyle style = styles.pick(gender);
            if (style != null) {
                setHairStyle(style);
                return;
            }
        }

        clearLayeredHair();
        setHairStyleId("");
    }

    default void restoreGenderAfterLoad() {
        if (getGenetics().getGender() == Gender.UNASSIGNED) {
            EntityType<?> type = asEntity().getType();
            getGenetics().setGender(type == EntitiesMCA.FEMALE_VILLAGER || type == EntitiesMCA.FEMALE_ZOMBIE_VILLAGER
                    ? Gender.FEMALE : Gender.MALE);
        }
    }

    default void restoreMissingAppearance(CompoundTag data) {
        if (asEntity().level().isClientSide()) {
            return;
        }

        if (data.getString("Skin").isEmpty()) {
            randomizeSkin();
        }
        if (data.getString("Hair").isEmpty()
                && data.getString("HairStyle").isEmpty()
                && data.getString("HairBase").isEmpty()
                && data.getString("HairBangs").isEmpty()
                && data.getString("HairBack").isEmpty()
                && data.getString("HairFront").isEmpty()
                && data.getString("HairExtra").isEmpty()) {
            randomizeHair();
        }
    }

    default void validateAppearance() {
        if (!asEntity().level().isClientSide()) {
            migrateLegacyHairStyle();

            if (!MCA.isBlankString(getSkin()) && !SkinVisualIds.isBodySkin(getSkin())) {
                MCA.LOGGER.info("Villagers skin {} does not exist!", getSkin());
                randomizeSkin();
            }

            if (!SkinVisualIds.isClothing(getClothes())) {
                MCA.LOGGER.info("Villagers clothing {} does not exist!", getClothes());
                forceRandomizeClothes();
            }

            if (!MCA.isBlankString(getHairStyleId()) && !SkinVisualIds.isHairStyle(getHairStyleId())) {
                MCA.LOGGER.info("Villagers hair style {} does not exist!", getHairStyleId());
                randomizeHair();
            }

            for (LayeredHair.Category category : LayeredHair.Category.values()) {
                String hair = getLayeredHair(category);
                if (!MCA.isBlankString(hair) && !SkinVisualIds.isHairLayer(hair, category)) {
                    MCA.LOGGER.info("Villagers layered hair {} does not exist!", hair);
                    randomizeHair();
                    break;
                }
            }
        }
    }

    default void migrateLegacyHairStyle() {
        String legacyHair = getTrackedValue(HAIR);
        if (MCA.isBlankString(getTrackedValue(HAIR_STYLE)) && !MCA.isBlankString(legacyHair)) {
            HairStyleList styles = HairStyleList.getInstance();
            HairStyle style = styles == null ? null : styles.get(legacyHair);
            setHairStyle(style == null ? HairStyle.singleLayer(legacyHair, getGenetics().getGender(), 1.0F) : style);
            return;
        }

        String hairStyle = getHairStyleId();
        if (!MCA.isBlankString(hairStyle) && !hasLayeredHair()) {
            HairStyleList styles = HairStyleList.getInstance();
            HairStyle style = styles == null ? null : styles.get(hairStyle);
            if (style != null || ImmersiveLibraryIds.isValid(hairStyle)) {
                setHairStyle(style == null ? HairStyle.singleLayer(hairStyle, getGenetics().getGender(), 1.0F) : style);
            }
        }
    }

    private boolean hasLayeredHair() {
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            if (!MCA.isBlankString(getLayeredHair(category))) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    static <T extends Mob> T convertPreservingUuid(Mob source, EntityType<T> type, ConversionParams params,
                                                     EntitySpawnReason reason, Runnable prepareSource) {
        if (source.isRemoved() || !(source.level() instanceof ServerLevel)) {
            return null;
        }

        T converted = type.create(source.level(), reason);
        if (converted == null) {
            return null;
        }

        Entity vehicle = source.getVehicle();
        converted.copyPosition(source);
        converted.setDeltaMovement(source.getDeltaMovement());
        converted.fallDistance = source.fallDistance;
        converted.hurtTime = source.hurtTime;
        converted.yBodyRot = source.yBodyRot;
        converted.setOnGround(source.onGround());
        // Vanilla also moves the scoreboard entry. Keep it on the source until the join is accepted.
        ConversionType.convertCommon(source, converted,
                new ConversionParams(params.type(), params.keepEquipment(), params.preserveCanPickUpLoot(), null));
        var transferred = new ArrayList<ItemStack>();
        if (params.keepEquipment()) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (source instanceof VillagerEntityMCA villager && villager.isUsingRecoveryFood()
                        && slot == villager.getDominantSlot()) continue;
                ItemStack stack = source.getItemBySlot(slot);
                if (!stack.isEmpty() && !InventoryUtils.isTemporary(stack)) {
                    transferred.add(stack);
                    converted.setItemSlot(slot, stack.copy());
                    converted.setDropChance(slot, source.getDropChances().byEquipment(slot));
                }
            }
        }

        converted.setUUID(source.getUUID());

        if (!VillagerReplacement.admit(source, converted, () -> {
            prepareSource.run();
            // The replacement must start at the safe wake-up spot, but only after admission.
            if (source.isSleeping()) {
                source.stopSleeping();
                converted.copyPosition(source);
            }
            if (source instanceof Villager villager) {
                villager.releasePoi(MemoryModuleType.HOME);
                // Infection can convert a living villager. Vanilla already released the bell on death.
                if (!villager.isDeadOrDying()) villager.releasePoi(MemoryModuleType.MEETING_POINT);
            }
            transferred.forEach(stack -> stack.setCount(0));
            source.discard();
        })) return null;
        if (params.team() != null) {
            converted.level().getScoreboard().addPlayerToTeam(converted.getScoreboardName(), params.team());
        }
        if (vehicle != null) {
            converted.startRiding(vehicle, true, true);
        }
        return converted;
    }

    @SuppressWarnings({"unchecked", "RedundantSuppression"})
    default CompoundTag toNbtForConversion() {
        CompoundTag output = new CompoundTag();
        this.getTypeDataManager().save((E) asEntity(), output);
        writeAdditionalConversionData(output);
        return output;
    }

    @SuppressWarnings({"unchecked", "RedundantSuppression"})
    default void readNbtForConversion(CompoundTag input) {
        this.getTypeDataManager().load((E) asEntity(), input);
        readAdditionalConversionData(input);
        onTraitsLoaded();
        getGenetics().finishEyeExpression(EyeGenetics.seed(asEntity().getUUID(), 0));
        asEntity().refreshDimensions();
    }

    default void writeAdditionalConversionData(CompoundTag output) {
    }

    default void readAdditionalConversionData(CompoundTag input) {
    }

    void readAdditionalSaveDataForEditor(CompoundTag nbt);

    default void syncFromEditor(CompoundTag nbt) {
        Mob entity = asEntity();
        readAdditionalSaveDataForEditor(nbt);
        parseCustomName(entity.registryAccess(), nbt).ifPresent(entity::setCustomName);
    }

    default void copyVillagerAttributesFrom(VillagerLike<?> other) {
        readNbtForConversion(other.toNbtForConversion());
        this.setVillagerData(other.getVillagerData());
    }

    default boolean isHostile() {
        return false;
    }

    default PlayerModel getPlayerModel() {
        return PlayerModel.VILLAGER;
    }

    boolean isBurned();

    default void spawnBurntParticles() {
        RandomSource random = asEntity().getRandom();
        if (random.nextInt(4) == 0) {
            double d = random.nextGaussian() * 0.02;
            double e = random.nextGaussian() * 0.02;
            double f = random.nextGaussian() * 0.02;
            asEntity().level().addParticle(ParticleTypes.SMOKE, asEntity().getRandomX(1.0), asEntity().getRandomY() + 1.0, asEntity().getRandomZ(1.0), d, e, f);
        }
    }

    enum PlayerModel {
        VILLAGER,
        PLAYER,
        VANILLA;

        private static final PlayerModel[] VALUES = values();

        public static PlayerModel byId(int id) {
            return VALUES[Math.max(0, Math.min(VALUES.length - 1, id))];
        }
    }

    static Optional<Component> parseCustomName(net.minecraft.core.HolderLookup.Provider provider, CompoundTag nbt) {
        Tag customName = nbt.get("CustomName");
        if (customName == null) {
            return Optional.empty();
        }

        Optional<Component> fromNbt = ComponentSerialization.CODEC
                .parse(provider.createSerializationContext(NbtOps.INSTANCE), customName)
                .result();
        if (fromNbt.isPresent()) {
            return fromNbt.map(VillagerLike::cleanCustomName);
        }

        Optional<String> serialized = nbt.getString("CustomName");
        if (serialized.isEmpty() || MCA.isBlankString(serialized.get())) {
            return Optional.empty();
        }

        String name = serialized.get();
        try {
            return ComponentSerialization.CODEC
                    .parse(provider.createSerializationContext(JsonOps.INSTANCE), GsonHelper.parse(name))
                    .result()
                    .or(() -> Optional.of(Component.literal(name)))
                    .map(VillagerLike::cleanCustomName);
        } catch (Exception exception) {
            MCA.LOGGER.warn("Failed to parse entity custom name {}", name, exception);
            return Optional.of(Component.literal(name)).map(VillagerLike::cleanCustomName);
        }
    }

    @Nullable
    static Component cleanCustomName(@Nullable Component name) {
        if (name == null) {
            return null;
        }
        String str = name.getString();
        if (str.startsWith("\"") && str.endsWith("\"") && str.length() >= 2) {
            return Component.literal(str.substring(1, str.length() - 1)).setStyle(name.getStyle());
        }
        return name;
    }
}
