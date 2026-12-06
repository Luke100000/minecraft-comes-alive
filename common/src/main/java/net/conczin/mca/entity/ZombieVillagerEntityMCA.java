package net.conczin.mca.entity;

import net.conczin.mca.Config;
import net.conczin.mca.datafix.McaDataFixers;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.conczin.mca.entity.ai.LongTermMemory;
import net.conczin.mca.entity.ai.Relationship;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.CompassionateEntity;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.interaction.ZombieCommandHandler;
import net.conczin.mca.registry.TagsMCA;
import net.conczin.mca.util.InventoryUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CEnumParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class ZombieVillagerEntityMCA extends ZombieVillager implements VillagerLike<ZombieVillagerEntityMCA>, CompassionateEntity<Relationship<ZombieVillagerEntityMCA>> {
    private static final CEnumParameter<AgeState> AGE_STATE = CParameter.create("AgeState", AgeState.UNASSIGNED);
    private static final CDataManager<ZombieVillagerEntityMCA> DATA = VillagerEntityMCA.createTrackedData(new CDataManager.Builder<>(
            ZombieVillagerEntityMCA.class,
            serializer -> SynchedEntityData.defineId(ZombieVillagerEntityMCA.class, serializer)
    )).addAll(AGE_STATE).build();
    private static final float VEHICLE_ATTACHMENT_Y = 0.6F;
    private final VillagerBrain<ZombieVillagerEntityMCA> mcaBrain = new VillagerBrain<>(this);

    private final Genetics genetics = new Genetics(this);
    private final Traits traits = new Traits(this);

    private final Relationship<ZombieVillagerEntityMCA> relations = new Relationship<>(this);

    private final ZombieCommandHandler interactions = new ZombieCommandHandler(this);
    private final UpdatableInventory inventory = new UpdatableInventory(27);
    private String chatAIPrompt = "";
    private CompoundTag nicknameData = new CompoundTag();
    private CompoundTag longTermMemoryData = new CompoundTag();
    private int burned;

    public ZombieVillagerEntityMCA(EntityType<? extends ZombieVillager> type, Level world, Gender gender) {
        super(type, world);
        genetics.setGender(gender);
        refreshDimensions();
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);

        getTypeDataManager().register(builder);
    }

    @Override
    public CDataManager<ZombieVillagerEntityMCA> getTypeDataManager() {
        return DATA;
    }

    @Override
    public Genetics getGenetics() {
        return genetics;
    }

    @Override
    public Traits getTraits() {
        return traits;
    }

    @Override
    public VillagerBrain<?> getVillagerBrain() {
        return mcaBrain;
    }

    @Override
    public ZombieCommandHandler getInteractions() {
        return interactions;
    }

    @Override
    public AgeState getAgeState() {
        return getTrackedValue(AGE_STATE);
    }

    @Override
    public boolean setAgeState(AgeState state) {
        AgeState old = getAgeState();
        if (state == old) {
            return false;
        }

        setTrackedValue(AGE_STATE, state);
        refreshDimensions();
        updateAttributes();
        return old != AgeState.UNASSIGNED;
    }

    @Override
    public boolean isBurned() {
        return burned > 0;
    }

    @Override
    public Relationship<ZombieVillagerEntityMCA> getRelationships() {
        return relations;
    }

    @Override
    public float getInfectionProgress() {
        return 1.0f;
    }

    @Override
    public void setInfectionProgress(float progress) {
        // noop
    }

    @Override
    public void setCustomName(@Nullable Component name) {
        Component cleaned = VillagerLike.cleanCustomName(name);
        super.setCustomName(cleaned);

        if (cleaned != null) {
            setName(cleaned.getString());
        }
    }

    @Override
    public Component getDisplayName() {
        return super.getDisplayName().copy().withStyle(ChatFormatting.RED);
    }

    @Override
    public EntityDimensions getDefaultDimensions(Pose pose) {

        if (pose == Pose.SLEEPING) {
            return SLEEPING_DIMENSIONS;
        }

        float height = getPhysicalStandingHeight();
        float width = getPhysicalHorizontalScaleFactor() * 0.6F;

        return EntityDimensions.scalable(width, height)
                .withEyeHeight(getPhysicalStandingEyeHeight())
                .withAttachments(EntityAttachments.builder()
                        .attach(EntityAttachment.VEHICLE, 0.0F, getVisualVerticalScaleFactor() * VEHICLE_ATTACHMENT_Y, 0.0F)
                        .attach(EntityAttachment.NAME_TAG, 0.0F, getVisualNameTagHeight(), 0.0F));
    }

    @Override
    public final InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand.equals(InteractionHand.MAIN_HAND) && !stack.is(TagsMCA.Items.ZOMBIE_EGGS) && stack.getItem() != Items.GOLDEN_APPLE) {
            if (player instanceof ServerPlayer) {
                String t = new String(new char[getRandom().nextInt(8) + 2]).replace("\0", ". ");
                sendChatMessage(Component.literal(t), player);
            }
        }
        return super.mobInteract(player, hand);
    }

    @Nullable
    @Override
    @SuppressWarnings("deprecation")
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor world, DifficultyInstance difficulty, EntitySpawnReason spawnReason, @Nullable SpawnGroupData entityData) {
        SpawnGroupData data = super.finalizeSpawn(world, difficulty, spawnReason, entityData);

        if (getAgeState() == AgeState.UNASSIGNED) {
            if (random.nextFloat() < Config.getInstance().babyZombieChance) {
                setAgeState(isBaby() ? AgeState.BABY : AgeState.random());
            } else {
                setAgeState(AgeState.ADULT);
            }
        }

        if (getAgeState() == AgeState.BABY) {
            // Baby zombie villagers cause weird lifecycle bugs, so skip that stage.
            setAgeState(AgeState.TODDLER);
        }

        initialize(spawnReason);

        return data;
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onOffspringSpawnedFromEgg(Player player, Mob child) {
        ServerLevelAccessor serverLevel = (ServerLevelAccessor) level();
        child.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(child.blockPosition()), EntitySpawnReason.SPAWN_ITEM_USE, null);
    }

    @Override
    public void aiStep() {
        super.aiStep();

        burned--;
        if (isOnFire()) {
            burned = Config.getInstance().burnedClothingTickLength;
        }
        if (burned > 0) {
            spawnBurntParticles();
        }
    }

    @Override
    public void setBaby(boolean isBaby) {
        super.setBaby(isBaby);
        setAgeState(isBaby ? AgeState.BABY : AgeState.ADULT);
    }

    @Override
    public boolean isHostile() {
        return true;
    }

    @Override
    public void die(DamageSource cause) {
        if (dead) {
            return;
        }

        super.die(cause);

        // NeoForge can cancel LivingDeathEvent inside super.die(). Only commit MCA's
        // inventory and relationship death handling after vanilla commits the death.
        if (!dead || level().isClientSide()) {
            return;
        }

        InventoryUtils.dropAllItems(this, inventory);

        relations.onDeath(cause);
    }

    public void setInventory(UpdatableInventory inventory) {
        CompoundTag nbt = new CompoundTag();
        InventoryUtils.saveToNBT(this.registryAccess(), inventory, nbt);
        InventoryUtils.readFromNBT(this.registryAccess(), this.inventory, nbt);
    }

    @SuppressWarnings({"unchecked", "rawtypes", "RedundantSuppression"})
    @Override
    @Nullable
    public <T extends Mob> T convertTo(EntityType<T> type, ConversionParams params, ConversionParams.AfterConversion<T> afterConversion) {
        boolean convertingToVillager = !isRemoved() && type == EntityTypes.VILLAGER;
        if (convertingToVillager) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (InventoryUtils.isTemporary(getItemBySlot(slot))) setItemSlot(slot, ItemStack.EMPTY);
            }
        }
        EntityType<? extends Mob> convertedType = convertingToVillager ? getGenetics().getGender().getVillagerType() : type;

        UUID oldUuid = getUUID();

        return (T) super.convertTo((EntityType) convertedType, params, mob -> {
            if (mob instanceof VillagerEntityMCA villager) {
                // Vanilla 26.2+ preserves this flag before the cure callback finalizes spawn.
                villager.setVillagerDataFinalized(getVillagerDataFinalized());
            }

            ((ConversionParams.AfterConversion) afterConversion).finalizeConversion(mob);

            if (mob instanceof VillagerLike<?> villager) {
                villager.copyVillagerAttributesFrom(this);
                villager.setInfected(false);
            }

            if (mob instanceof VillagerEntityMCA villager) {
                villager.setInventory(inventory);
                villager.setAge(getAgeState().toAge());
            }

            if (mob instanceof VillagerEntityMCA && params.type().shouldDiscardAfterConversion()) {
                mob.setUUID(oldUuid);
                // Vanilla registers the converted mob before discarding the source. Free the
                // preserved UUID now so addFreshEntity can register the replacement.
                this.discard();
            }
        });
    }

    @Override
    public void readAdditionalSaveData(ValueInput input) {
        CompoundTag nbt = McaDataFixers.update(VillagerEntityMCA.readMcaSaveData(input));
        super.readAdditionalSaveData(input);
        getTypeDataManager().load(this, nbt);
        restoreGenderAfterLoad();
        if (getAgeState() == AgeState.UNASSIGNED) {
            setTrackedValue(AGE_STATE, isBaby() ? AgeState.BABY : AgeState.ADULT);
        }
        getGenetics().finishEyeExpression(EyeGenetics.seed(getUUID(), 0));
        relations.readFromNbt(nbt);
        chatAIPrompt = nbt.getString(VillagerEntityMCA.CHAT_AI_PROMPT_KEY).orElse("");
        nicknameData = nbt.getCompound(VillagerEntityMCA.NICKNAMES_KEY).orElseGet(CompoundTag::new).copy();
        longTermMemoryData = nbt.getCompound(LongTermMemory.NBT_KEY).orElseGet(CompoundTag::new).copy();

        updateAttributes();

        inventory.clearContent();
        InventoryUtils.readFromNBT(this.registryAccess(), inventory, nbt);

        restoreMissingAppearance(nbt);
        validateAppearance();
        refreshDimensions();
    }

    @Override
    public void writeAdditionalConversionData(CompoundTag output) {
        output.putString(VillagerEntityMCA.CHAT_AI_PROMPT_KEY, chatAIPrompt);
        output.put(VillagerEntityMCA.NICKNAMES_KEY, nicknameData.copy());
        output.put(LongTermMemory.NBT_KEY, longTermMemoryData.copy());
    }

    @Override
    public void readAdditionalConversionData(CompoundTag input) {
        chatAIPrompt = input.getString(VillagerEntityMCA.CHAT_AI_PROMPT_KEY).orElse("");
        nicknameData = input.getCompound(VillagerEntityMCA.NICKNAMES_KEY).orElseGet(CompoundTag::new).copy();
        longTermMemoryData = input.getCompound(LongTermMemory.NBT_KEY).orElseGet(CompoundTag::new).copy();
    }

    @Override
    public void readAdditionalSaveDataForEditor(CompoundTag nbt) {
        readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, registryAccess(), nbt));
    }

    @Override
    public final void addAdditionalSaveData(ValueOutput output) {
        CompoundTag nbt = new CompoundTag();
        super.addAdditionalSaveData(output);
        getTypeDataManager().save(this, nbt);
        relations.writeToNbt(nbt);
        InventoryUtils.saveToNBT(this.registryAccess(), inventory, nbt);
        nbt.putString(VillagerEntityMCA.CHAT_AI_PROMPT_KEY, chatAIPrompt);
        nbt.put(VillagerEntityMCA.NICKNAMES_KEY, nicknameData.copy());
        nbt.put(LongTermMemory.NBT_KEY, longTermMemoryData.copy());
        McaDataFixers.stampCurrentVersion(nbt);
        VillagerEntityMCA.storeMcaSaveData(output, nbt);
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> par) {
        if (getTypeDataManager().isParam(AGE_STATE, par) || affectsDimensions(par)) {
            refreshDimensions();
        }

        super.onSyncedDataUpdated(par);
    }

    protected boolean shouldDespawnInPeaceful() {
        return !isPersistenceRequired();
    }
}
