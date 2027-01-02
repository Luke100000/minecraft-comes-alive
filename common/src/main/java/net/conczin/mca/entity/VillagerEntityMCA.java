package net.conczin.mca.entity;

import com.mojang.serialization.MapCodec;
import net.conczin.mca.ClientProxy;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.datafix.McaDataFixers;
import net.conczin.mca.entity.ai.*;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.brain.sensor.GuardEnemiesSensor;
import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.conczin.mca.entity.ai.chatAI.ChatAIContext;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.conczin.mca.entity.ai.navigation.PersistentPathTarget;
import net.conczin.mca.entity.ai.relationship.*;
import net.conczin.mca.entity.interaction.VillagerCommandHandler;
import net.conczin.mca.registry.*;
import net.conczin.mca.resources.Names;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillagerTrackerManager;
import net.conczin.mca.util.InventoryUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CDataParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.OneShot;
import net.minecraft.world.entity.ai.behavior.SetWalkTargetAwayFrom;
import net.minecraft.world.entity.ai.control.BodyRotationControl;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.CrossbowAttackMob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;


/**
 * MCA villagers borrow inventory items for equipment and mark generated props with mca:temporary.
 * Replacing equipment stores real items in inventory and discards props. Equipment saves and death
 * drops exclude props and inventory references, so borrowed items are not counted a second time.
 */
public class VillagerEntityMCA extends Villager implements VillagerLike<VillagerEntityMCA>, MenuProvider, CompassionateEntity<BreedableRelationship>, CrossbowAttackMob {
    private static final OneShot<PathfinderMob> CREEPER_ESCAPE = SetWalkTargetAwayFrom.entity(
            MemoryModuleTypeMCA.NEAREST_IGNITED_CREEPER, 0.75F, 16, true);
    private static final CDataParameter<Float> INFECTION_PROGRESS = CParameter.create("InfectionProgress", 0.0f);
    private static final EntityDataAccessor<Long> DATA_VISUAL_AGE_ANCHOR = SynchedEntityData.defineId(VillagerEntityMCA.class, EntityDataSerializers.LONG);
    private static final float VEHICLE_ATTACHMENT_Y = 0.6F;
    public static final String MCA_DATA_KEY = "MCAData";
    public static final int MAX_NICKNAME_LENGTH = 32;
    static final String CHAT_AI_PROMPT_KEY = "ChatAIPrompt";
    static final String NICKNAMES_KEY = "nicknames";
    private static final CDataManager<VillagerEntityMCA> DATA = createTrackedData(new CDataManager.Builder<>(
            VillagerEntityMCA.class,
            serializer -> SynchedEntityData.defineId(VillagerEntityMCA.class, serializer)
    )).build();
    private static final EntityDataAccessor<Integer> COMBAT_PLAYER_TARGET_ID =
            SynchedEntityData.defineId(VillagerEntityMCA.class, EntityDataSerializers.INT);
    private static final int RECALCULATE_DIMENSIONS_EVERY_N_TICKS = 100;
    private static final int PANIC_SCREAM_INTERVAL = 40;
    private static final Map<Level, Long> LAST_PANIC_SCREAM = new WeakHashMap<>();
    public final ConversationManager conversationManager = new ConversationManager(this);
    private String chatAIPrompt = "";
    final Identifier EXTRA_HEALTH_EFFECT_ID = MCA.locate("trait_health");
    private final VillagerBrain<VillagerEntityMCA> mcaBrain = new VillagerBrain<>(this);
    private final LongTermMemory longTermMemory = new LongTermMemory(this);
    private final Genetics genetics = new Genetics(this);
    private final Traits traits = new Traits(this);
    private final Residency residency = new Residency(this);
    private final BreedableRelationship relations = new BreedableRelationship(this);
    private final VillagerCommandHandler interactions = new VillagerCommandHandler(this);
    private final UpdatableInventory inventory = new UpdatableInventory(27);
    private final EnumSet<EquipmentSlot> borrowedEquipment = EnumSet.noneOf(EquipmentSlot.class);
    private final VillagerDimensions.Mutable dimensions = new VillagerDimensions.Mutable(AgeState.UNASSIGNED);
    long lastCooldown = 0L;
    private PlayerModel playerModel;
    @Nullable
    private MCAFishingBobberEntity fishingBobber;
    private int despawnDelay;
    private int burned;
    private long lastHit = 0;
    private int prevVisualAge;
    private boolean ageStateEventsEnabled;
    private boolean interactedWith;
    private boolean wasPanicking;
    private double lastAppliedHealthBonus = Double.NaN;
    private boolean recoveryFoodUseActive;
    private int recoveryFoodUseTicks;
    private int recoveryFoodSlot = -1;
    private ItemStack recoveryFoodSource = ItemStack.EMPTY;
    private BooleanSupplier melodyTick;
    private long nextMelodyPerformanceTime;

    @SuppressWarnings("deprecation")
    public static CompoundTag readMcaSaveData(ValueInput input) {
        return input.read(MCA_DATA_KEY, CompoundTag.CODEC)
                .or(() -> input.read(MapCodec.assumeMapUnsafe(CompoundTag.CODEC)))
                .orElseGet(CompoundTag::new);
    }

    public static void storeMcaSaveData(ValueOutput output, CompoundTag nbt) {
        output.store(MCA_DATA_KEY, CompoundTag.CODEC, nbt);
    }
    private final Map<UUID, String> nicknames = new HashMap<>();

    public VillagerEntityMCA(EntityType<VillagerEntityMCA> type, Level w, Gender gender) {
        super(type, w);
        inventory.addListener(this::onInvChange);
        this.moveControl = new MCAMoveControl<>(this);
        genetics.setGender(gender);
        this.setPathfindingMalus(PathType.WATER, 16.0F);
        refreshDimensions();
    }

    @Override
    protected BodyRotationControl createBodyControl() {
        return new MCABodyRotationControl(
                this,
                // Aggression is synchronized to clients and remains set through
                // shot cooldowns; server-only Brain memories cannot drive pose.
                () -> this.isAggressive() && RangedWeaponHelper.isHoldingSupportedWeapon(this)
        );
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        return new MCAGroundPathNavigation(this, level);
    }

    @Override
    public Vec3 handleRelativeFrictionAndCalculateMovement(Vec3 input, float friction) {
        Vec3 movement = super.handleRelativeFrictionAndCalculateMovement(input, friction);
        return getNavigation() instanceof MCAGroundPathNavigation navigation
                ? navigation.adjustClimbableTravelMovement(movement)
                : movement;
    }

    @Override
    public boolean isDescending() {
        return super.isDescending()
                || getNavigation() instanceof MCAGroundPathNavigation navigation
                && navigation.isDescendingThroughScaffolding();
    }

    @Override
    public void setJumping(boolean jumping) {
        boolean navigationControlsClimb = this.getNavigation() instanceof MCAGroundPathNavigation navigation
                && navigation.isControllingClimbableMovement();
        boolean climbableSuppressesJump = this.onClimbable() && !this.getInBlockState().is(Blocks.SCAFFOLDING);
        super.setJumping(jumping && !climbableSuppressesJump && !navigationControlsClimb);
    }

    public static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return VillagerLike.createTrackedData(builder).addAll(INFECTION_PROGRESS)
                .add(Residency::createTrackedData)
                .add(BreedableRelationship::createTrackedData);
    }

    private static boolean canEat(ItemStack i) {
        return canEat(i, i.get(DataComponents.FOOD));
    }

    private static boolean canEat(ItemStack i, @Nullable FoodProperties foodProperties) {
        return foodProperties != null
                && foodProperties.nutrition() > 0
                && !hasDangerousConsumeEffects(i)
                && !hasDangerousStewEffects(i);
    }

    private static boolean hasDangerousConsumeEffects(ItemStack stack) {
        Consumable consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable == null) {
            return false;
        }

        return consumable.onConsumeEffects().stream()
                .filter(ApplyStatusEffectsConsumeEffect.class::isInstance)
                .map(ApplyStatusEffectsConsumeEffect.class::cast)
                .flatMap(effect -> effect.effects().stream())
                .map(MobEffectInstance::getEffect)
                .anyMatch(StatusEffectDangerSet.IS_DANGER::contains);
    }

    private static boolean hasDangerousStewEffects(ItemStack stack) {
        SuspiciousStewEffects stewEffects = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
        if (stewEffects == null) {
            return false;
        }

        return stewEffects.effects().stream()
                .map(SuspiciousStewEffects.Entry::effect)
                .anyMatch(StatusEffectDangerSet.IS_DANGER::contains);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Villager.createAttributes()
                .add(Attributes.LUCK)
                .add(Attributes.WATER_MOVEMENT_EFFICIENCY, 1.0D)
                .add(Attributes.ATTACK_DAMAGE, 3.0f)
                .add(Attributes.ATTACK_KNOCKBACK, 1.0f)
                .add(Attributes.MAX_HEALTH, Config.getInstance().villagerMaxHealth)
                .add(Attributes.FOLLOW_RANGE, Config.getInstance().getVillagerFollowRange());
    }

    @Override
    public CDataManager<VillagerEntityMCA> getTypeDataManager() {
        return DATA;
    }

    @Override
    public PlayerModel getPlayerModel() {
        return playerModel;
    }

    @Nullable
    public MCAFishingBobberEntity getFishingBobber() {
        return fishingBobber;
    }

    void setFishingBobber(@Nullable MCAFishingBobberEntity fishingBobber) {
        this.fishingBobber = fishingBobber;
    }

    @Override
    public boolean isBurned() {
        return burned > 0;
    }

    @Override
    public void restock() {
        super.restock();

        if (!level().isClientSide()) {
            Optional<Village> village = residency.getHomeVillage();
            if (village.isPresent() && Config.getInstance().villagerRestockNotification) {
                village.get().broadCastMessage((ServerLevel) level(), "events.restock", getName().getString());
            }
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);

        builder.define(COMBAT_PLAYER_TARGET_ID, 0);
        builder.define(DATA_VISUAL_AGE_ANCHOR, 0L);
        getTypeDataManager().register(builder);
    }

    @Override
    @SuppressWarnings("unchecked")
    protected Brain<Villager> makeBrain(Brain.Packed packedBrain) {
        return (Brain<Villager>) (Brain<?>) VillagerTasksMCA.initializeTasks(this, VillagerTasksMCA.createProfile().makeBrain(this, packedBrain));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void refreshBrain(ServerLevel world) {
        Brain<VillagerEntityMCA> brain = getMCABrain();
        brain.stopAll(world, this);
        this.brain = VillagerTasksMCA.createProfile().makeBrain(this, brain.pack());
        copyLiveBrainMemories(brain, getMCABrain());
        VillagerTasksMCA.initializeTasks(this, getMCABrain());
    }

    private static void copyLiveBrainMemories(Brain<?> source, Brain<?> target) {
        source.forEach(new Brain.Visitor() {
            @Override
            public <U> void acceptEmpty(MemoryModuleType<U> type) {
                target.eraseMemory(type);
            }

            @Override
            public <U> void accept(MemoryModuleType<U> type, U value) {
                target.setMemory(type, value);
            }

            @Override
            public <U> void accept(MemoryModuleType<U> type, U value, long timeToLive) {
                target.setMemoryWithExpiry(type, value, timeToLive);
            }
        });
    }

    @SuppressWarnings("unchecked")
    public Brain<VillagerEntityMCA> getMCABrain() {
        return (Brain<VillagerEntityMCA>) brain;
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
    public HumanoidArm getMainArm() {
        return getTraits().hasTrait(Traits.LEFT_HANDED) ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
    }

    @Override
    public BreedableRelationship getRelationships() {
        return relations;
    }

    @Override
    public VillagerBrain<?> getVillagerBrain() {
        return mcaBrain;
    }

    public LongTermMemory getLongTermMemory() {
        return longTermMemory;
    }

    public Residency getResidency() {
        return residency;
    }

    @Override
    public void releasePoi(MemoryModuleType<GlobalPos> memoryType) {
        if (memoryType != MemoryModuleType.HOME || residency.mayReleaseHomePoi()) {
            super.releasePoi(memoryType);
        }
    }

    @Override
    public VillagerCommandHandler getInteractions() {
        return interactions;
    }

    @Override
    protected Component getTypeName() {
        return getProfessionText();
    }

    @Nullable
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason spawnType, SpawnGroupData groupData) {
        SpawnGroupData data = super.finalizeSpawn(level, difficulty, spawnType, groupData);

        initialize(spawnType);

        if (spawnType != EntitySpawnReason.CONVERSION) {
            float chance = Config.getInstance().slimVillagerSpawnChance;
            setSlim(chance > 0.0f && random.nextFloat() < chance);
        }

        FamilyTreeNode entry = getRelationships().getFamilyEntry();
        if (!FamilyTreeNode.isValid(entry.father()) && !FamilyTreeNode.isValid(entry.mother())) {
            FamilyTree tree = FamilyTree.get(level.getLevel());
            FamilyTreeNode father = tree.getOrCreate(UUID.randomUUID(), Names.pickCitizenName(Gender.MALE), Gender.MALE);
            FamilyTreeNode mother = tree.getOrCreate(UUID.randomUUID(), Names.pickCitizenName(Gender.FEMALE), Gender.FEMALE);
            father.setDeceased(true);
            mother.setDeceased(true);
            entry.setFather(father);
            entry.setMother(mother);
        }

        ageStateEventsEnabled = true;
        return data;
    }

    public final VillagerProfession getProfession() {
        return getVillagerData().profession().value();
    }

    public boolean isInnGuest() {
        return getProfession() == ProfessionsMCA.ADVENTURER || getProfession() == ProfessionsMCA.CULTIST;
    }

    public final void setProfession(VillagerProfession profession) {
        VillagerProfession previous = getProfession();
        setVillagerData(getVillagerData().withProfession(BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(profession)));
        ServerLevel world = (ServerLevel) level();
        refreshBrain(world);
        // Factories also assign professions before spawning/positioning. Only
        // an already registered villager needs this live conversion handoff.
        if (previous != ProfessionsMCA.ARCHER && profession == ProfessionsMCA.ARCHER
                && world.getEntity(getId()) == this) {
            GuardEnemiesSensor.refreshNearbyEntities(world, this);
        }
    }

    @Override
    public Identifier getProfessionId() {
        return BuiltInRegistries.VILLAGER_PROFESSION.getKey(getProfession());
    }

    private ResourceKey<VillagerProfession> getProfessionKey() {
        return getVillagerData().profession().unwrapKey().orElse(VillagerProfession.NONE);
    }

    @Override
    public boolean isProfessionImportant() {
        return ProfessionsMCA.IS_IMPORTANT.contains(getProfessionKey());
    }

    @Override
    public boolean requiresHome() {
        return !ProfessionsMCA.NEEDS_NO_HOME.contains(getProfessionKey()) && getDespawnDelay() <= 0;
    }

    @Override
    public boolean canTradeWithProfession() {
        return !ProfessionsMCA.CAN_NOT_TRADE.contains(getProfessionKey()) || (offers != null && !offers.isEmpty());
    }

    @Override
    public void setVillagerData(VillagerData data) {
        boolean hasChanged = !level().isClientSide() && getProfession() != data.profession().value() && data.profession().value() != ProfessionsMCA.OUTLAW;
        super.setVillagerData(data);
        if (hasChanged) {
            randomizeClothes();
            getRelationships().getFamilyEntry().setProfession(data.profession().value());
        }
    }

    @Override
    public void setBaby(boolean isBaby) {
        setAge(isBaby ? -AgeState.getMaxAge() : 0);
    }

    @Override
    protected int getBabyStartAge() {
        return -AgeState.getMaxAge();
    }

    @Override
    public AgeState getAgeState() {
        return AgeState.byCurrentAge(getVisualAge());
    }

    @Override
    public void setAge(int age) {
        AgeState previousState = getAgeState();
        super.setAge(age);
        syncVisualAgeAnchor(age);

        AgeState current = AgeState.byCurrentAge(age);
        if (current != previousState) {
            refreshDimensions();
            updateAttributes();
            if (ageStateEventsEnabled && !level().isClientSide()) {
                onAgeStateChanged(current);
            }
        }
    }

    public int getVisualAge() {
        if (!level().isClientSide()) {
            return super.getAge();
        }

        long anchor = entityData.get(DATA_VISUAL_AGE_ANCHOR);
        if (anchor <= 0L) {
            return (int) anchor;
        }
        return (int) Mth.clamp(level().getGameTime() - anchor, Integer.MIN_VALUE, 0L);
    }

    private long createVisualAgeAnchor(int age) {
        int lifecycleAge = Math.min(age, 0);
        if (lifecycleAge == 0) {
            return 0L;
        }
        if (isAgeLocked()) {
            return lifecycleAge;
        }
        return level().getGameTime() - (long) lifecycleAge;
    }

    private void syncVisualAgeAnchor(int age) {
        entityData.set(DATA_VISUAL_AGE_ANCHOR, createVisualAgeAnchor(age));
    }

    public boolean canToggleAgeLockWith(ItemStack stack) {
        return AgeableMob.canUseGoldenDandelion(stack, isBaby(), ageLockParticleTimer, this);
    }

    public void toggleAgeLockedAtCurrentAge() {
        setAgeLocked(!isAgeLocked());
        ageLockParticleTimer = AGE_LOCK_COOLDOWN_TICKS;
    }

    @Override
    protected void setAgeLocked(boolean locked) {
        int age = getVisualAge();
        super.setAgeLocked(locked);
        syncVisualAgeAnchor(age);
        if (locked) {
            getTraits().addTrait(Traits.NO_AGING);
        } else {
            getTraits().removeTrait(Traits.NO_AGING);
        }
    }

    @Override
    public void onTraitChanged(Traits.Trait trait, boolean active) {
        if (trait == Traits.NO_AGING && super.isAgeLocked() != active) {
            int age = getVisualAge();
            super.setAgeLocked(active);
            syncVisualAgeAnchor(age);
        }
    }

    @Override
    public void onTraitsLoaded() {
        int age = getVisualAge();
        super.setAgeLocked(getTraits().hasTrait(Traits.NO_AGING));
        syncVisualAgeAnchor(age);
    }

    @Override
    public boolean doHurtTarget(ServerLevel level, Entity target) {
        if (target instanceof LivingEntity living && !canAttack(living)) {
            return false;
        }
        boolean hurt = super.doHurtTarget(level, target);
        if (hurt) {
            attackedEntity(target);
        }
        return hurt;
    }

    @Override
    public boolean canAttack(LivingEntity target) {
        return (!(target instanceof Creeper creeper) || GuardEnemiesSensor.canAttackCreeper(creeper))
                && !hasIgnitedCreeperThreat() && super.canAttack(target);
    }

    public boolean hasIgnitedCreeperThreat() {
        return getBrain().getMemoryInternal(MemoryModuleTypeMCA.NEAREST_IGNITED_CREEPER)
                .filter(threat -> threat instanceof Creeper creeper && creeper.isIgnited()
                        && threat.isAlive() && !threat.isRemoved() && threat.level() == level()
                        && distanceToSqr(threat) < 16.0 * 16.0).isPresent();
    }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        mcaBrain.selectAssignedChoreActivity();
        super.customServerAiStep(level);
        if (hasIgnitedCreeperThreat()) {
            if (isSleeping()) {
                stopSleeping();
            }
            getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            stopUsingItem();
            setAggressive(false);
            var threat = getBrain().getMemory(MemoryModuleTypeMCA.NEAREST_IGNITED_CREEPER).orElseThrow();
            var walk = getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
            if (walk == null || walk.getTarget().currentPosition().subtract(position())
                    .dot(threat.position().subtract(position())) >= 0) {
                // Vanilla's escape sampler can fail without replacing WALK_TARGET.
                // Retract conflicting intent first; retain an existing retreat.
                getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                getBrain().eraseMemory(MemoryModuleType.PATH);
                getNavigation().stop();
                getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
            }
            // Run after ordinary Brain movement producers so emergency escape wins.
            // Trigger the vanilla one-shot directly: it carries no per-villager state.
            CREEPER_ESCAPE.trigger(level, this, level.getGameTime());
        }
    }

    public void onRangedAttackLanded(Entity target) {
        attackedEntity(target);
    }

    private void attackedEntity(Entity target) {
        if (target instanceof Player player) {
            pardonPlayers(player);
        }
    }

    /**
     * decrease the personal bounty counter by one
     */
    private void pardonPlayers() {
        pardonPlayers(1);
    }

    public void pardonPlayers(int amount) {
        int bounty = getSmallBounty();
        if (bounty <= amount) {
            getBrain().eraseMemory(MemoryModuleTypeMCA.SMALL_BOUNTY);
            getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            getBrain().eraseMemory(MemoryModuleTypeMCA.HIT_BY_PLAYER);
        } else {
            getBrain().setMemory(MemoryModuleTypeMCA.SMALL_BOUNTY, bounty - amount);
        }
    }

    private void pardonPlayers(Player attacker) {
        pardonPlayers();
        int bounty = getSmallBounty();
        if (bounty <= getMaxWarnings(attacker)) {
            getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        }
    }

    public boolean canInteractWithItemStackInHand(ItemStack stack) {
        return stack.getItem() != ItemsMCA.VILLAGER_EDITOR
               && stack.getItem() != ItemsMCA.NEEDLE_AND_THREAD
               && stack.getItem() != ItemsMCA.COMB
               && stack.getItem() != ItemsMCA.POTION_OF_FEMININITY
               && stack.getItem() != ItemsMCA.POTION_OF_MASCULINITY;
    }

    private boolean isCombatTarget(Player player) {
        if (level().isClientSide()) {
            return getEntityData().get(COMBAT_PLAYER_TARGET_ID) == player.getId();
        }
        return getBrain().isMemoryValue(MemoryModuleType.ATTACK_TARGET, player);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 pos) {
        if (isCombatTarget(player)) return InteractionResult.PASS;
        // This allows hitbox interactions to be ignored if the player is carrying a child villager.
        if (getVehicle() != null && getVehicle().equals(player)) return InteractionResult.PASS;

        ItemStack stack = player.getItemInHand(hand);
        boolean isOnBlacklist = Config.getInstance().villagerInteractionItemBlacklist.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        if (hand.equals(InteractionHand.MAIN_HAND) && !isOnBlacklist && !stack.is(TagsMCA.Items.VILLAGER_EGGS) && canInteractWithItemStackInHand(stack) && !getVillagerBrain().isPanicking()) {
            //make sure dialogueType is synced in case the client needs it
            getDialogueType(player);

            if (player.isShiftKeyDown()) {
                if (!level().isClientSide() && canTradeWithProfession()) {
                    getInteractions().stopInteracting();
                    startTrading(player);
                }
            } else {
                playWelcomeSound();
                interactedWith = true;
                if (player instanceof ServerPlayer serverPlayer) {
                    ChatAI.selectVillagerForConversation(serverPlayer, this);
                }
                return interactions.interactAt(player, pos, hand);
            }
        }
        return super.interact(player, hand, pos);
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (isCombatTarget(player)) return InteractionResult.PASS;
        // This allows hitbox interactions to be ignored if the player is carrying a child villager.
        if (getVehicle() != null && getVehicle().equals(player)) return InteractionResult.PASS;

        ItemStack stack = player.getItemInHand(hand);
        boolean isOnBlacklist = Config.getInstance().villagerInteractionItemBlacklist.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        if (!isOnBlacklist && !stack.is(TagsMCA.Items.VILLAGER_EGGS) && isAlive() && !isTrading() && !isSleeping() && canInteractWithItemStackInHand(stack) && !getVillagerBrain().isPanicking()) {
            if (isBaby()) {
                setUnhappy();
            } else if (!level().isClientSide()) {
                boolean hasOffers = hasTradeOffers();
                if (hand == InteractionHand.MAIN_HAND) {
                    if (!hasOffers && !level().isClientSide()) {
                        setUnhappy();
                    }

                    player.awardStat(Stats.TALKED_TO_VILLAGER);
                }

                if (hasOffers && !level().isClientSide()) {
                    startTrading(player);
                }
            }
            return level().isClientSide() ? InteractionResult.SUCCESS : InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    public boolean hasTradeOffers() {
        return !getOffers().isEmpty();
    }

    @Override
    public MerchantOffers getOffers() {
        MerchantOffers offers = super.getOffers();
        int previousSize = offers.size();
        offers.removeIf(offer -> offer.getResult().isEmpty());

        int removed = previousSize - offers.size();
        if (removed > 0) {
            MCA.LOGGER.warn("Removed {} invalid villager trade(s) with empty result for villager {} (profession {}, level {})",
                    removed, getUUID(), getProfessionId(), getVillagerData().level());
        }
        return offers;
    }

    @Override
    public VillagerEntityMCA getBreedOffspring(ServerLevel level, AgeableMob partner) {
        VillagerEntityMCA child = partner instanceof VillagerEntityMCA partnerVillager
                ? relations.getPregnancy().createChild(Gender.getRandom(), partnerVillager)
                : relations.getPregnancy().createChild(Gender.getRandom());

        child.setVillagerData(child.getVillagerData().withType(getRandomType(partner)));

        child.finalizeSpawn(level, level.getCurrentDifficultyAt(child.blockPosition()), EntitySpawnReason.BREEDING, null);
        return child;
    }

    @Override
    protected void onOffspringSpawnedFromEgg(Player player, Mob child) {
        super.onOffspringSpawnedFromEgg(player, child);

        if (child instanceof VillagerEntityMCA villager && villager.getCustomName() == null) {
            villager.setCustomName(Component.literal(villager.getRelationships().getFamilyEntry().getName()));
        }
    }

    private Holder<VillagerType> getRandomType(AgeableMob partner) {
        double d = random.nextDouble();

        if (d < 0.5D) {
            return level().registryAccess().getOrThrow(VillagerType.byBiome(level().getBiome(blockPosition())));
        }

        if (d < 0.75D) {
            return getVillagerData().type();
        }

        return ((Villager) partner).getVillagerData().type();
    }

    @Override
    public boolean isInvulnerableTo(ServerLevel level, DamageSource source) {
        return super.isInvulnerableTo(level, source)
                || (getVehicle() instanceof CribEntity
                        && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && !source.isCreativePlayer());
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damageAmount) {
        if (isBaby() && source.is(DamageTypes.IN_WALL)) {
            return false;
        }

        // no baby squishes
        if (getVehicle() instanceof Player) {
            return super.hurtServer(level, source, 0.0f);
        }

        // you can't hit babies!
        // TODO: Verify the `isUnblockable` replacement for 1.19.4, ensure same behavior
        if (!Config.getInstance().canHurtBabies && !source.is(DamageTypeTags.BYPASSES_SHIELD) && getAgeState() == AgeState.BABY) {
            if (source.getEntity() instanceof Player && requestCooldown()) {
                sendEventMessage(Component.translatable("villager.baby_hit"));
            }
            return super.hurtServer(level, source, 0.0f);
        }

        // Guards take 50% less damage
        if (getProfession() == ProfessionsMCA.GUARD) {
            damageAmount *= 0.5f;
        }

        if (getTraits().hasTrait(Traits.TOUGH)) {
            damageAmount *= 0.75f;
        }

        if (!level().isClientSide()) {
            //scream and loose hearts
            if (source.getEntity() instanceof Player player) {
                if (level().getGameTime() - lastHit > 40) {
                    lastHit = level().getGameTime();
                    if (!isGuard() && requestCooldown()) {
                        if (getHealth() < getMaxHealth() / 2) {
                            sendChatMessage(player, "villager.badly_hurt");
                        } else {
                            sendChatMessage(player, "villager.hurt");
                        }
                    }
                }

                //loose hearts, the weaker the villager, the more it is scared. The first hit might be an accident.
                int trustIssues = (int) ((1.0 - getHealth() / getMaxHealth() * 0.75) * (3.0 + 2.0 * damageAmount));
                getVillagerBrain().getMemoriesForPlayer(player).modHearts(-trustIssues);
            }

            //infect the villager
            if (source.getDirectEntity() instanceof Zombie
                && getProfession() != ProfessionsMCA.GUARD
                && Config.getInstance().enableInfection
                && random.nextFloat() < Config.getInstance().zombieBiteInfectionChance
                && random.nextFloat() > (getVillagerData().level() - 1) * Config.getInstance().infectionChanceDecreasePerLevel
                && (getResidency().getHomeVillage().filter(v -> v.hasBuilding("infirmary")).isEmpty() || random.nextBoolean())) {
                setInfected(true);
                sendChatToAllAround("villager.bitten");
                MCA.LOGGER.info("{} has been infected", getName());
            }
        }

        Entity attacker = source.getEntity();

        // Notify the surrounding guards when a villager is attacked.
        if (attacker instanceof LivingEntity livingEntity) {
            notifyNearbyGuards(this, livingEntity);
        }

        // Iron Golem got his revenge, now chill
        if (attacker instanceof IronGolem golem && !isHostile()) {
            golem.stopBeingAngry();
            damageAmount *= 0.0f;
        }

        return super.hurtServer(level, source, damageAmount);
    }

    public static void notifyNearbyGuards(LivingEntity victim, LivingEntity attacker) {
        if (victim.level().isClientSide() || isVillageFriendly(attacker)) {
            return;
        }
        int victimBountyBeforeHit = 0;
        if (victim instanceof VillagerEntityMCA villager) {
            if (villager.isHostile()) {
                return;
            }
            victimBountyBeforeHit = villager.getSmallBounty();
            villager.getBrain().setMemory(MemoryModuleTypeMCA.HIT_BY_PLAYER, Optional.of(attacker));
            villager.getBrain().setMemory(MemoryModuleTypeMCA.SMALL_BOUNTY, victimBountyBeforeHit + 1);
        }

        Vec3 pos = victim.position();
        for (VillagerEntityMCA guard : victim.level().getEntitiesOfClass(VillagerEntityMCA.class, new AABB(pos, pos).inflate(32))) {
            if (!guard.isGuard() || victim.distanceToSqr(guard) >
                    (guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty() ? 1024 : 64)) {
                continue;
            }
            if (attacker instanceof Player player) {
                int bounty = guard == victim ? victimBountyBeforeHit : guard.getSmallBounty();
                int maxWarning = guard.getMaxWarnings(player);
                if (bounty > maxWarning) {
                    guard.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, attacker);
                } else if (bounty == 0 || bounty == maxWarning) {
                    if (guard.getBrain().isMemoryValue(MemoryModuleType.ATTACK_TARGET, player)) {
                        guard.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                    }
                    guard.sendChatMessage(player, "villager.warning");
                }
                guard.getBrain().setMemory(MemoryModuleTypeMCA.SMALL_BOUNTY, bounty + 1);
            } else {
                VillagerTasksMCA.respondToGuardAlarm(guard, victim, attacker);
            }
        }
    }

    private boolean requestCooldown() {
        if (level().getGameTime() - lastCooldown > 100) {
            lastCooldown = level().getGameTime();
            return true;
        } else {
            return false;
        }
    }

    public boolean isGuard() {
        return getProfession() == ProfessionsMCA.GUARD || getProfession() == ProfessionsMCA.ARCHER;
    }

    public int getSmallBounty() {
        return Objects.requireNonNull(getBrain().getMemoryInternal(MemoryModuleTypeMCA.SMALL_BOUNTY)).orElse(0);
    }

    public boolean isHitBy(ServerPlayer player) {
        return Objects.requireNonNull(getBrain().getMemoryInternal(MemoryModuleTypeMCA.HIT_BY_PLAYER)).filter(v -> v == player).isPresent();
    }

    private int getMaxWarnings(Player attacker) {
        return getVillagerBrain().getMemoriesForPlayer(attacker).getHearts() / Math.max(1, Config.getInstance().heartsForPardonHit);
    }

    @Override
    public void aiStep() {
        updateSwingTime();

        super.aiStep();

        if (burned > 0) {
            burned--;
        }
        if (isOnFire()) {
            burned = Config.getInstance().burnedClothingTickLength;
        }
        if (burned > 0) {
            spawnBurntParticles();
        }

        if (!level().isClientSide()) {
            tickRecoveryFoodUse();

            if (melodyTick != null && !melodyTick.getAsBoolean()) {
                melodyTick = null;
            }

            if (tickCount % 200 == 0
                    && getHealth() < getMaxHealth()
                    && canRecoverHealthNow()) {
                if (!startRecoveryFoodUse()) {
                    heal(1); // natural regeneration
                }
            }

            tickDespawnDelay();
            if (isRemoved()) {
                return;
            }

            residency.tick();

            relations.tick(tickCount);

            inventory.update(this);

            if (tickCount % Config.getInstance().pardonPlayerTicks == 0) {
                pardonPlayers();
            }

            // Brain and pregnancy depend on the above states, so we tick them last
            // Every 1 second
            mcaBrain.think();

            // pop a item from the desaturation queue
            if (tickCount % Config.getInstance().giftDesaturationReset == 0) {
                getRelationships().getGiftSaturation().pop();
            }

            // track the position from time to time
            if (interactedWith && tickCount % Config.getInstance().trackVillagerPositionEveryNTicks == 0) {
                VillagerTrackerManager.update(this);
            }
        }
    }

    protected boolean findAndEquipToMain(Predicate<ItemStack> predicate) {
        int slot = InventoryUtils.getFirstSlotContainingItem(getInventory(), predicate);

        if (slot > -1) {
            ItemStack replacement = getInventory().getItem(slot).split(1);

            if (!replacement.isEmpty()) {
                setItemInHand(getDominantHand(), replacement);
                return true;
            }
        }

        return false;
    }

    private void clearEquipment() {
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            setItemSlot(slot, ItemStack.EMPTY);
        }
    }

    @Override
    public void setItemSlot(EquipmentSlot slot, ItemStack stack) {
        ItemStack previous = super.getItemBySlot(slot);
        boolean borrowed = borrowedEquipment != null && borrowedEquipment.remove(slot);
        if (inventory != null && !stack.isEmpty() && InventoryUtils.containsReference(inventory, stack)) {
            borrowedEquipment.add(slot);
        }

        super.setItemSlot(slot, stack);

        if (!level().isClientSide() && inventory != null && previous != stack) {
            if (!borrowed && !previous.isEmpty() && !InventoryUtils.isTemporary(previous)
                && !InventoryUtils.containsReference(inventory, previous)) {
                ItemStack leftover = inventory.addItem(previous.copyAndClear());
                if (!leftover.isEmpty()) {
                    spawnAtLocation((ServerLevel) level(), leftover, 0.0F);
                }
            }

            if (recoveryFoodUseActive && slot == getDominantSlot() && stack != recoveryFoodSource) {
                stopUsingItem();
            }
        }
    }

    @Override
    public ItemStack equipItemIfPossible(ServerLevel level, ItemStack stack) {
        EquipmentSlot slot = getEquipmentSlotForItem(stack);
        if (!isEquippableInSlot(stack, slot)) return ItemStack.EMPTY;
        ItemStack previous = getItemBySlot(slot);
        boolean canReplace = canReplaceCurrentItem(stack, previous, slot);
        if (slot.isArmor() && !canReplace) {
            slot = EquipmentSlot.MAINHAND;
            canReplace = getItemBySlot(slot).isEmpty();
        }

        if (!canReplace || !canHoldItem(stack)) return ItemStack.EMPTY;

        // The setter stores displaced equipment; vanilla would drop it before calling the setter.
        ItemStack equipped = slot.limit(stack);
        setItemSlotAndDropWhenKilled(slot, equipped);
        return equipped;
    }

    public void setMelodyTick(BooleanSupplier tick) {
        melodyTick = tick;
    }

    public long getNextMelodyPerformanceTime() {
        return nextMelodyPerformanceTime;
    }

    public void setNextMelodyPerformanceTime(long nextMelodyPerformanceTime) {
        this.nextMelodyPerformanceTime = nextMelodyPerformanceTime;
    }

    public boolean isUsingRecoveryFood() {
        return recoveryFoodUseActive;
    }

    private boolean canRecoverHealthNow() {
        return !recoveryFoodUseActive && !isUsingItem() && canContinueRecoveryFoodUse();
    }

    private void tickRecoveryFoodUse() {
        if (!recoveryFoodUseActive) {
            return;
        }

        if (!canContinueRecoveryFoodUse()) {
            stopUsingItem();
            return;
        }

        recoveryFoodUseTicks++;
        ItemStack food = getItemInHand(getDominantHand());
        if (!food.isEmpty()
                && level() instanceof ServerLevel serverLevel
                && recoveryFoodUseTicks > food.getUseDuration(this) * 7 / 32
                && recoveryFoodUseTicks % 4 == 0) {
            spawnRecoveryFoodParticles(serverLevel, food, 4);
        }
    }

    private boolean canContinueRecoveryFoodUse() {
        return !isInRecoveryDanger();
    }

    private boolean isInRecoveryDanger() {
        return getVillagerBrain().isPanicking()
                || hasActiveRecoveryThreat(MemoryModuleType.ATTACK_TARGET)
                || hasActiveRecoveryThreat(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY);
    }

    private boolean hasActiveRecoveryThreat(MemoryModuleType<? extends LivingEntity> memoryType) {
        return getBrain().getMemoryInternal(memoryType)
                .filter(entity -> entity.isAlive() && !entity.isRemoved())
                .isPresent();
    }

    private boolean startRecoveryFoodUse() {
        int slot = InventoryUtils.getFirstSlotContainingItem(getInventory(), VillagerEntityMCA::canEat);
        if (slot < 0) {
            return false;
        }

        ItemStack food = getInventory().getItem(slot);
        if (!canEat(food)) {
            return false;
        }

        recoveryFoodUseActive = true;
        recoveryFoodUseTicks = 0;
        recoveryFoodSlot = slot;
        recoveryFoodSource = food;
        setItemInHand(getDominantHand(), food);
        startUsingItem(getDominantHand());

        if (!isUsingItem()) {
            endRecoveryFoodUse();
            return false;
        }

        return true;
    }

    private void endRecoveryFoodUse() {
        if (!recoveryFoodUseActive) {
            return;
        }

        boolean stillHoldingFood = getItemInHand(getDominantHand()) == recoveryFoodSource;
        recoveryFoodUseActive = false;
        recoveryFoodUseTicks = 0;
        recoveryFoodSlot = -1;
        recoveryFoodSource = ItemStack.EMPTY;
        if (stillHoldingFood) {
            setItemInHand(getDominantHand(), ItemStack.EMPTY);
        }
    }

    @Override
    public void tick() {
        super.tick();
        mcaBrain.tickPanicAnimation();

        int visualAge = getVisualAge();
        if (visualAge < 0
                && visualAge / RECALCULATE_DIMENSIONS_EVERY_N_TICKS != prevVisualAge / RECALCULATE_DIMENSIONS_EVERY_N_TICKS) {
            prevVisualAge = visualAge;
            refreshDimensions();
        }

        if (level().isClientSide()) {
            // procreate anim
            if (relations.isProcreating()) {
                yHeadRot += 50;
            }

            // mood particles
            Mood mood = mcaBrain.getMood();
            if (mood.getParticle() != null && this.tickCount % mood.getParticleInterval() == 0 && getRandom().nextBoolean()) {
                addParticlesAroundSelf(mood.getParticle());
            }
        } else {
            // Brain memories are server-only, but the client must predict whether item use can proceed.
            LivingEntity combatTarget = getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            int combatPlayerTargetId = combatTarget instanceof Player ? combatTarget.getId() : 0;
            if (getEntityData().get(COMBAT_PLAYER_TARGET_ID) != combatPlayerTargetId) {
                getEntityData().set(COMBAT_PLAYER_TARGET_ID, combatPlayerTargetId);
            }

            // infection
            float infection = getInfectionProgress();
            if (infection > 0 && this.tickCount % 20 == 0) {
                if (infection > FEVER_THRESHOLD && getRandom().nextInt(25) == 0) {
                    sendChatToAllAround("villager.sickness");
                }

                infection += 1.0f / Config.getInstance().infectionTime;
                setInfectionProgress(infection);

                if (infection > 1.0f) {
                    convertTo(EntityTypes.ZOMBIE_VILLAGER, ConversionParams.single(this, false, false), this::finalizeInfectionConversion);
                }
            }

            // one scream per villager per panic wave, at most one per level per PANIC_SCREAM_INTERVAL
            boolean panicking = mcaBrain.isPanicking();
            if (panicking && !wasPanicking) {
                long now = level().getGameTime();
                Long lastScream = LAST_PANIC_SCREAM.get(level());
                if (lastScream == null || now - lastScream > PANIC_SCREAM_INTERVAL) {
                    LAST_PANIC_SCREAM.put(level(), now);
                    sendChatToAllAround("villager.scream");
                }
            }
            wasPanicking = panicking;

            // sirben noises
            if (this.tickCount % 60 == 0 && random.nextInt(50) == 0 && traits.hasTrait(Traits.SIRBEN)) {
                sendChatToAllAround("sirben");
            }

            updateLevelHealthBonus();

            //twice a day, randomize the mood a bit
            if (this.tickCount % 12000 == 0) {
                int base = Math.round(mcaBrain.getMoodValue() / 12.0f);
                int value = random.nextInt(7) - 3;
                mcaBrain.modifyMoodValue(value - base);
            }
        }
    }

    private void updateLevelHealthBonus() {
        int level = this.getVillagerData().level() - 1;
        double bonus = Config.getInstance().villagerHealthBonusPerLevel * level;

        if (bonus == lastAppliedHealthBonus) {
            return;
        }

        lastAppliedHealthBonus = bonus;

        AttributeInstance instance = this.getAttributes().getInstance(Attributes.MAX_HEALTH);
        if (instance == null) {
            return;
        }

        instance.removeModifier(EXTRA_HEALTH_EFFECT_ID);

        if (bonus != 0.0D) {
            instance.addTransientModifier(new AttributeModifier(
                    EXTRA_HEALTH_EFFECT_ID,
                    bonus,
                    AttributeModifier.Operation.ADD_VALUE
            ));
        }
    }

    @Override
    public void refreshDimensions() {
        float oldWidth = getBbWidth();
        float oldHeight = getBbHeight();

        updateDimensionsForAge(getVisualAge());

        // todo calculateDimensions call move, move sets some flags, but since it's a "fake" move no collision happen
        // without collision the pathfinder skips the frame, causing children to not move
        // there are more flags affected, none of them seem to affect the game tho
        boolean oldOnGround = this.onGround();
        super.refreshDimensions();
        this.setOnGround(oldOnGround);

        if ((getBbWidth() > oldWidth || getBbHeight() > oldHeight)
                && isBaby()
                && level() instanceof ServerLevel serverLevel
                && serverLevel.getEntity(getUUID()) == this
                && isInWall()) {
            // Vanilla already attempts resize repositioning; rescue any remaining collision,
            // including growth before the first tick when vanilla skips that search.
            moveToSafePositionIfSuffocating();
        }
    }

    /**
     * Performs one bounded rescue when a young villager is spawned while suffocating,
     * or when vanilla's resize repositioning cannot resolve a growth collision.
     */
    public boolean moveToSafePositionIfSuffocating() {
        if (!isInWall()) {
            return true;
        }

        BlockPos origin = blockPosition();
        Vec3 currentPosition = position();
        int[] verticalOffsets = {0, 1, -1};

        for (int radius = 0; radius <= 2; radius++) {
            for (int dy : verticalOffsets) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                            continue;
                        }

                        BlockPos candidate = origin.offset(dx, dy, dz);
                        double floorHeight = level().getBlockFloorHeight(candidate);
                        if (!Double.isFinite(floorHeight) || floorHeight >= 1.0D) {
                            continue;
                        }
                        if (getType().isBlockDangerous(level().getBlockState(candidate))
                                || floorHeight <= 0.0D && getType().isBlockDangerous(level().getBlockState(candidate.below()))) {
                            continue;
                        }

                        Vec3 candidatePosition = Vec3.upFromBottomCenterOf(candidate, floorHeight);
                        AABB candidateBox = getBoundingBox().move(candidatePosition.subtract(currentPosition));
                        if (!level().noCollision(this, candidateBox)) {
                            continue;
                        }

                        setPos(candidatePosition.x, candidatePosition.y, candidatePosition.z);
                        return true;
                    }
                }
            }
        }

        return false;
    }

    @Override
    protected void completeUsingItem() {
        if (!recoveryFoodUseActive || !isUsingItem() || getUsedItemHand() != getDominantHand()) {
            super.completeUsingItem();
            return;
        }

        ItemStack held = getItemInHand(getDominantHand());
        boolean valid = canContinueRecoveryFoodUse()
                        && canEat(held)
                        && held == recoveryFoodSource
                        && getInventory().getItem(recoveryFoodSlot) == recoveryFoodSource;

        recoveryFoodUseActive = false;
        recoveryFoodUseTicks = 0;
        recoveryFoodSlot = -1;
        recoveryFoodSource = ItemStack.EMPTY;

        if (valid) {
            // Consume exactly one, atomically: give vanilla a one-item stack so food effects and
            // container items (bowls, bottles) behave, then stow the returned container.
            ItemStack portion = held.split(1);
            this.useItem = portion;
            setItemInHand(getDominantHand(), portion);
            FoodProperties food = portion.get(DataComponents.FOOD);
            if (food != null) heal(food.nutrition());
            super.completeUsingItem();

            getInventory().setChanged();
            setItemInHand(getDominantHand(), ItemStack.EMPTY);
        } else {
            super.stopUsingItem();
            setItemInHand(getDominantHand(), ItemStack.EMPTY);
        }
    }

    @Override
    public void stopUsingItem() {
        super.stopUsingItem();
        endRecoveryFoodUse();
    }

    private void spawnRecoveryFoodParticles(ServerLevel level, ItemStack food, int count) {
        RandomSource random = getRandom();
        ItemParticleOption particle = new ItemParticleOption(ParticleTypes.ITEM, ItemStackTemplate.fromNonEmptyStack(food));

        for (int i = 0; i < count; i++) {
            Vec3 velocity = new Vec3(
                    (random.nextFloat() - 0.5) * 0.1,
                    random.nextFloat() * 0.1 + 0.1,
                    0.0
            );
            velocity = velocity.xRot(-getXRot() * ((float) Math.PI / 180f));
            velocity = velocity.yRot(-getYRot() * ((float) Math.PI / 180f));

            Vec3 position = new Vec3(
                    (random.nextFloat() - 0.5) * 0.3,
                    -random.nextFloat() * 0.6 - 0.3,
                    0.6
            );
            position = position.xRot(-getXRot() * ((float) Math.PI / 180f));
            position = position.yRot(-getYRot() * ((float) Math.PI / 180f));
            position = position.add(getX(), getEyeY(), getZ());

            level.sendParticles(
                    particle,
                    position.x, position.y, position.z,
                    1,
                    velocity.x, velocity.y + 0.05, velocity.z,
                    0.0
            );
        }
    }

    @Override
    public void rideTick() {
        super.rideTick();

        Entity vehicle = getVehicle();

        if (vehicle instanceof PathfinderMob pathAwareEntity) {
            yBodyRot = pathAwareEntity.yBodyRot;
        }

        if (vehicle instanceof Player player) {
            List<Entity> passengers = vehicle.getPassengers();

            float yaw = -player.yBodyRot * 0.017453292F;

            boolean left = passengers.get(0) == this;
            boolean head = passengers.size() > 2 && passengers.get(2) == this;

            Vec3 offset = head ? new Vec3(0, 0.55f, 0) : new Vec3(left ? 0.4F : -0.4F, 0.05f, 0).yRot(yaw);
            Vec3 pos = this.position();

            // Keep the physical carry position identical on both sides so the bounding box follows the passenger.
            this.setPos(pos.x() + offset.x(), pos.y() + offset.y(), pos.z() + offset.z());

            // Player genetics rendering is client-only. Preserve its original visual adjustment without moving the physical box.
            if (isClientSide()) {
                Optional<Float> passengerScale = ClientProxy.getGeneticsPassengerScale(player.getUUID());
                if (passengerScale.isPresent()) {
                    float height = passengerScale.get();
                    offset = offset.multiply(1.0f, height, 1.0f);
                    offset = offset.add(0, (height - 1) * 1.5 - 0.7, 0);
                    this.setPosRaw(pos.x() + offset.x(), pos.y() + offset.y(), pos.z() + offset.z());
                }
            }

            if (vehicle.isShiftKeyDown()) {
                stopRiding();
            }
        }
    }

    @Override
    public boolean startRiding(Entity entityToRide, boolean force, boolean sendEventAndTriggers) {
        boolean mounted = super.startRiding(entityToRide, force, sendEventAndTriggers);
        if (mounted && entityToRide instanceof Player) {
            refreshDimensions();
        }
        return mounted;
    }

    @Override
    public void stopRiding() {
        boolean wasRidingPlayer = getVehicle() instanceof Player;
        super.stopRiding();
        if (wasRidingPlayer) {
            refreshDimensions();
        }
    }

    /** Maximum horizontal displacement from the centre of a supported block for a sneaking interaction. */
    public double getSneakEdgeOffset() {
        return moveControl instanceof MCAMoveControl control ? control.sneakEdgeOffset() : 0.0D;
    }

    /** A local interaction, renewed by the caller only while it still needs the exposed face. */
    public boolean sneakToEdge(BlockPos support, Direction face) {
        return moveControl instanceof MCAMoveControl control && control.sneakToEdge(support, face);
    }

    /** Walks to the middle of the block the villager already stands on. Call each tick; false once there, or if it can't. */
    public boolean stepToCenter(BlockPos feet) {
        return moveControl instanceof MCAMoveControl control && control.stepToCenter(feet);
    }

    public boolean isSneakingOn(BlockPos support) {
        return moveControl instanceof MCAMoveControl control && control.isSneakingOn(support);
    }

    @Override
    protected Vec3 maybeBackOffFromEdge(Vec3 movement, MoverType type) {
        if (type == MoverType.SELF && moveControl instanceof MCAMoveControl control) {
            return control.limitLedgeStep(movement);
        }
        return super.maybeBackOffFromEdge(movement, type);
    }

    @Override
    public void travel(Vec3 input) {
        if (isSleeping()) {
            // SleepInBed can start between navigation and MoveControl ticks. Ignore remaining
            // approach input and gravity while vanilla's sleeping position owns the anchor.
            setDeltaMovement(Vec3.ZERO);
            calculateEntityAnimation(false);
            return;
        }
        super.travel(input);
    }

    @Override
    public boolean isPushable() {
        return !isSleeping() && super.isPushable();
    }

    @Override
    protected void doPush(Entity entity) {
        if (isSleeping()) return;
        if (entity instanceof VillagerEntityMCA other) {
            if (!Config.getServerConfig().enableVillagerCollisions) return;
            // Both villagers have already separated as far as this shaft permits.
            // Recheck the walls on contact so a new exit takes effect immediately.
            if (blockPosition().equals(other.blockPosition()) && getY() == other.getY()
                    && other.onGround() && pinnedInCorner() && other.pinnedInCorner()
                    && getNavigation() instanceof MCAGroundPathNavigation navigation
                    && navigation.isEnclosedAtFeet()) return;
        }
        super.doPush(entity);
    }

    private boolean pinnedInCorner() {
        var box = getBoundingBox();
        return (box.minX <= getBlockX() + 1.0E-7 || box.maxX >= getBlockX() + 1.0 - 1.0E-7)
                && (box.minZ <= getBlockZ() + 1.0E-7 || box.maxZ >= getBlockZ() + 1.0 - 1.0E-7);
    }

    @Override
    public EntityDimensions getDefaultDimensions(Pose pose) {
        Entity vehicle = getVehicle();
        if (vehicle instanceof Player) {
            return SLEEPING_DIMENSIONS;
        }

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
    protected void dropCustomDeathLoot(ServerLevel serverLevel, DamageSource cause, boolean recentlyHit) {
        // MCA owns villager equipment separately, so do not let Mob drop equipped items here.
    }

    @Override
    public void die(DamageSource cause) {
        if (dead) {
            return;
        }

        Component deathMessage = getCombatTracker().getDeathMessage();
        super.die(cause);

        // NeoForge can cancel LivingDeathEvent inside super.die(). Leave MCA's persistent
        // death state untouched unless vanilla committed the death.
        if (!dead) {
            return;
        }

        // Stow real equipment and discard props before MCA drops its inventory.
        clearEquipment();

        if (level().isClientSide()) {
            return;
        }

        getResidency().getHomeVillage().flatMap(Village::getCivilRegistry)
                .ifPresent(registry -> registry.addText(deathMessage));

        //drop stuff
        InventoryUtils.dropAllItems(this, inventory);

        //alert family and nearby villagers
        relations.onDeath(cause);

        Optional<Village> village = residency.getHomeVillage();
        if (village.isPresent() && cause.getEntity() != null && level() instanceof ServerLevel serverLevel) {
            serverLevel.players().forEach(player -> {
                Rank relationToVillage = Tasks.getRank(village.get(), player);
                Identifier causeId = EntityType.getKey(cause.getEntity().getType());
                CriterionMCA.FATE.trigger(player, causeId, relationToVillage);
            });
        }

        //move out
        if (!requiresHome()) {
            residency.clearGuestHomeClaims();
        }
        residency.leaveVillage();

        if (interactedWith) {
            VillagerTrackerManager.update(this);
        }
    }
    @Override
    public void teleportTo(double destX, double destY, double destZ) {
        if (isPassenger()) {
            Entity rootVehicle = getRootVehicle();
            if (rootVehicle instanceof Mob) {
                rootVehicle.teleportTo(destX, destY, destZ);
                return; // villagers can travel by teleporting, so make sure they take their mount with
            }
        }

        super.teleportTo(destX, destY, destZ);
    }

    @Override
    public SoundEvent getDeathSound() {
        if (Config.getInstance().useMCAVoices) {
            return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_SCREAM : SoundsMCA.VILLAGER_FEMALE_SCREAM;
        } else if (Config.getInstance().useVanillaVoices) {
            return super.getDeathSound();
        } else {
            return SoundsMCA.SILENT;
        }
    }

    public SoundEvent getSurprisedSound() {
        if (Config.getInstance().useMCAVoices) {
            return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_SURPRISE : SoundsMCA.VILLAGER_FEMALE_SURPRISE;
        } else {
            return SoundsMCA.SILENT;
        }
    }

    @Nullable
    @Override
    protected final SoundEvent getAmbientSound() {
        if (Config.getInstance().useMCAVoices) {
            //baby sounds
            if (getAgeState() == AgeState.BABY) {
                return SoundsMCA.VILLAGER_BABY_LAUGH;
            }

            //snoring
            if (isSleeping()) {
                return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_SNORE : SoundsMCA.VILLAGER_FEMALE_SNORE;
            }

            //scream in terror and pain
            if (getVillagerBrain().isPanicking()) {
                return getDeathSound();
            }

            //coughing
            if (isInfected() && random.nextBoolean()) {
                return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_COUGH : SoundsMCA.VILLAGER_FEMALE_COUGH;
            }

            //sirben
            if (random.nextBoolean() && getTraits().hasTrait(Traits.SIRBEN)) {
                return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_SIRBEN : SoundsMCA.VILLAGER_FEMALE_SIRBEN;
            }

            //generic mood sounds
            Mood mood = getVillagerBrain().getMood();
            if (mood.getSoundInterval() > 0 && tickCount % mood.getSoundInterval() == 0) {
                return getGenetics().getGender() == Gender.MALE ? mood.getSoundMale() : mood.getSoundFemale();
            }

            return SoundsMCA.SILENT;
        } else if (Config.getInstance().useVanillaVoices) {
            return super.getAmbientSound();
        } else {
            return SoundsMCA.SILENT;
        }
    }

    @Override
    protected final SoundEvent getHurtSound(DamageSource cause) {
        if (Config.getInstance().useMCAVoices) {
            return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_HURT : SoundsMCA.VILLAGER_FEMALE_HURT;
        } else if (Config.getInstance().useVanillaVoices) {
            return super.getHurtSound(cause);
        } else {
            return SoundsMCA.SILENT;
        }
    }

    public final void playWelcomeSound() {
        if (Config.getInstance().useMCAVoices && !getVillagerBrain().isPanicking() && getAgeState() != AgeState.BABY) {
            playSound(getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_GREET : SoundsMCA.VILLAGER_FEMALE_GREET, getSoundVolume(), getVoicePitch());
        }
    }

    public final void playSurprisedSound() {
        if (Config.getInstance().useMCAVoices) {
            playSound(getSurprisedSound(), getSoundVolume(), getVoicePitch());
        }
    }

    @Override
    public SoundEvent getNotifyTradeSound() {
        if (Config.getInstance().useMCAVoices) {
            return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_YES : SoundsMCA.VILLAGER_FEMALE_YES;
        } else if (Config.getInstance().useVanillaVoices) {
            return super.getNotifyTradeSound();
        } else {
            return SoundsMCA.SILENT;
        }
    }

    public SoundEvent getNoSound() {
        if (Config.getInstance().useMCAVoices) {
            return getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_NO : SoundsMCA.VILLAGER_FEMALE_NO;
        } else if (Config.getInstance().useVanillaVoices) {
            return SoundEvents.VILLAGER_NO;
        } else {
            return SoundsMCA.SILENT;
        }
    }

    @Override
    protected SoundEvent getTradeUpdatedSound(boolean sold) {
        if (Config.getInstance().useMCAVoices) {
            return sold ? getNotifyTradeSound() : getNoSound();
        } else if (Config.getInstance().useVanillaVoices) {
            return super.getTradeUpdatedSound(sold);
        } else {
            return SoundsMCA.SILENT;
        }
    }

    @Override
    public void playCelebrateSound() {
        if (Config.getInstance().useMCAVoices) {
            playSound(getGenetics().getGender() == Gender.MALE ? SoundsMCA.VILLAGER_MALE_CELEBRATE : SoundsMCA.VILLAGER_FEMALE_CELEBRATE, getSoundVolume(), getVoicePitch());
        } else if (Config.getInstance().useVanillaVoices) {
            super.playCelebrateSound();
        } else {
            playSound(SoundsMCA.SILENT, getSoundVolume(), getVoicePitch());
        }
    }

    @Override
    public float getVoicePitch() {
        float r = (random.nextFloat() - 0.5f) * 0.05f;
        float g = (genetics.getGene(Genetics.VOICE) - 0.5f) * 0.3f;
        float a = Mth.lerp(AgeState.getDelta(getVisualAge()), getAgeState().getPitch(), getAgeState().getNext().getPitch());
        return a + r + g;
    }

    @Override
    public final Component getDisplayName() {
        Component name = super.getDisplayName();

        if (getVillagerBrain() != null) {
            MoveState state = getVillagerBrain().getMoveState();
            if (state != MoveState.MOVE) {
                name = name.plainCopy().append(" (").append(state.getName()).append(")");
            }
            Chore chore = getVillagerBrain().getCurrentJob();
            if (chore != Chore.NONE) {
                name = name.plainCopy().append(" (").append(chore.getName()).append(")");
            }
        }

        if (isInfected()) {
            return name.plainCopy().withStyle(ChatFormatting.GREEN);
        } else if (getProfession() == ProfessionsMCA.OUTLAW) {
            return name.plainCopy().withStyle(ChatFormatting.RED);
        }
        return name;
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
    public float getInfectionProgress() {
        return getTrackedValue(INFECTION_PROGRESS);
    }

    @Override
    public void setInfectionProgress(float progress) {
        setTrackedValue(INFECTION_PROGRESS, progress);
    }

    @Override
    public void playSpeechEffect() {
        if (isSpeechImpaired()) {
            playSound(SoundEvents.ZOMBIE_AMBIENT, getSoundVolume(), getVoicePitch());
        }
    }

    // we make it public here
    @Override
    public void addParticlesAroundSelf(ParticleOptions parameters) {
        super.addParticlesAroundSelf(parameters);
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int i, Inventory playerInventory, Player playerEntity) {
        return ChestMenu.threeRows(i, playerInventory, inventory);
    }

    @Override
    public VillagerDimensions getVillagerDimensions() {
        updateDimensionsForAge(getVisualAge());
        return dimensions;
    }

    private void updateDimensionsForAge(int age) {
        AgeState current = AgeState.byCurrentAge(age);
        AgeState next = current.getNext();
        if (next != current) {
            dimensions.interpolate(current, next, AgeState.getDelta(age));
        } else {
            dimensions.set(current);
        }
    }

    @Override
    public boolean setAgeState(AgeState state) {
        if (state == AgeState.UNASSIGNED || state == getAgeState()) {
            return false;
        }

        setAge(state.toAge());
        return true;
    }

    private void onAgeStateChanged(AgeState state) {
        // trigger grow up advancements
        relations.getParents()
                .filter(ServerPlayer.class::isInstance)
                .map(ServerPlayer.class::cast).forEach(
                        e -> CriterionMCA.CHILD_AGE_STATE_CHANGE.trigger(e, state.name())
                );

        if (state == AgeState.ADULT) {
            // Notify player parents of the age up and set correct dialogue type.
            relations.getParents()
                    .filter(Player.class::isInstance)
                    .map(Player.class::cast).forEach(
                            p -> sendEventMessage(Component.translatable("notify.child.grownup", getName()), p)
                    );
        }

        refreshBrain((ServerLevel) level());
        getVillagerBrain().randomize(state);
        randomizeClothes();
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> par) {
        if (DATA_VISUAL_AGE_ANCHOR.equals(par) || affectsDimensions(par)) {
            refreshDimensions();
        }

        super.onSyncedDataUpdated(par);
    }

    @Override
    public void onSyncedDataUpdated(List<SynchedEntityData.DataValue<?>> values) {
        super.onSyncedDataUpdated(values);
        // Per-accessor notifications may occur before the remaining values in this packet.
        // Recalculate once from the completed snapshot, using the 26.1.2 visual-age anchor.
        if (values.stream().anyMatch(value -> value.id() == DATA_VISUAL_AGE_ANCHOR.id() || affectsDimensions(value))) {
            refreshDimensions();
        }
    }

    @Override
    public UpdatableInventory getInventory() {
        return inventory;
    }

    public void setInventory(UpdatableInventory inventory) {
        this.inventory.copyFrom(inventory);
    }

    public void moveTowards(BlockPos pos, float speed, int closeEnoughDist) {
        this.brain.setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(pos, speed, closeEnoughDist));
        this.lookAt(pos);
    }

    public void moveTowardsPersistent(BlockPos pos, float speed, int closeEnoughDist) {
        WalkTarget walkTarget = this.brain.getMemoryInternal(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walkTarget != null
                && walkTarget.getTarget() instanceof PersistentPathTarget
                && walkTarget.getTarget().currentBlockPosition().equals(pos)
                && walkTarget.getSpeedModifier() == speed
                && walkTarget.getCloseEnoughDist() == closeEnoughDist) {
            // Chores repeat their intent each tick, but either sink can clear its
            // memory independently. Retain the walk request and restore looking
            // through its existing static tracker when needed.
            if (this.brain.getMemoryInternal(MemoryModuleType.LOOK_TARGET).orElse(null) != walkTarget.getTarget()) {
                this.brain.setMemory(MemoryModuleType.LOOK_TARGET, walkTarget.getTarget());
            }
            return;
        }
        BehaviorUtils.setWalkAndLookTargetMemories(this, new PersistentPathTarget(pos), speed, closeEnoughDist);
    }

    public void moveTowards(BlockPos pos, float speed) {
        moveTowards(pos, speed, 1);
    }

    public void moveTowards(BlockPos pos) {
        moveTowards(pos, 0.5F);
    }

    public void lookAt(BlockPos pos) {
        this.brain.setMemory(MemoryModuleType.LOOK_TARGET, new BlockPosTracker(pos));
    }

    @Override
    public void handleEntityEvent(byte id) {
        switch (id) {
            case Status.MCA_VILLAGER_NEG_INTERACTION ->
                    level().addAlwaysVisibleParticle(ParticleTypesMCA.NEG_INTERACTION, true, getX(), getEyeY() + 0.5, getZ(), 0, 0, 0);
            case Status.MCA_VILLAGER_POS_INTERACTION ->
                    level().addAlwaysVisibleParticle(ParticleTypesMCA.POS_INTERACTION, true, getX(), getEyeY() + 0.5, getZ(), 0, 0, 0);
            case Status.MCA_VILLAGER_TRAGEDY -> this.addParticlesAroundSelf(ParticleTypes.DAMAGE_INDICATOR);
            default -> super.handleEntityEvent(id);
        }
    }

    public void onInvChange(Container inventoryFromListener) {
        if (level().isClientSide()) return;

        // Inventory transfers can move the actual stack object to a player; do not stow it again.
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (borrowedEquipment.contains(slot)
                && !InventoryUtils.containsReference(inventory, getItemBySlot(slot))) {
                setItemSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    private void finalizeInfectionConversion(ZombieVillager zombie) {
        ServerLevel serverLevel = (ServerLevel) level();
        zombie.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(zombie.blockPosition()), EntitySpawnReason.CONVERSION,
                new Zombie.ZombieGroupData(false, true));
        level().levelEvent(null, 1026, blockPosition(), 0);
    }

    private void prepareForConversion() {
        stopUsingItem();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (InventoryUtils.isTemporary(getItemBySlot(slot))) setItemSlot(slot, ItemStack.EMPTY);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    @Nullable
    public <T extends Mob> T convertTo(EntityType<T> type, ConversionParams params,
                                      EntitySpawnReason reason, ConversionParams.AfterConversion<T> afterConversion) {
        if (type != EntityTypes.ZOMBIE_VILLAGER || !params.type().shouldDiscardAfterConversion()) {
            prepareForConversion();
            return super.convertTo(type, params, reason, afterConversion);
        }

        ZombieVillagerEntityMCA zombie = VillagerLike.convertPreservingUuid(this, getGenetics().getGender().getZombieType(),
                params, reason, () -> {
                    prepareForConversion();
                    residency.leaveVillage();
                });
        if (zombie == null) return null;
        zombie.setVillagerDataFinalized(getVillagerDataFinalized());

        // Native callbacks can spend equipment, award credit, and fire events. Run them only for an admitted replacement.
        afterConversion.finalizeConversion((T) zombie);
        zombie.setVillagerData(getVillagerData());
        zombie.setGossips(getGossips().copy());
        zombie.setTradeOffers(getOffers().copy());
        zombie.setVillagerXp(getVillagerXp());
        zombie.setPersistenceRequired();
        zombie.copyVillagerAttributesFrom(this);
        clearEquipment();
        zombie.setInventory(inventory);
        zombie.setAgeState(getAgeState());
        return (T) zombie;
    }

    @Override
    public void readAdditionalSaveData(ValueInput input) {
        Optional<Integer> savedVanillaAge = input.getInt("Age");
        CompoundTag nbt = McaDataFixers.update(readMcaSaveData(input));
        ageStateEventsEnabled = false;
        stopUsingItem();
        borrowedEquipment.clear();
        super.readAdditionalSaveData(input);

        if (!level().isClientSide() && isSleeping()) {
            boolean sleepingAtHome = getBrain().getMemory(MemoryModuleType.HOME)
                    .filter(home -> home.dimension().equals(level().dimension()))
                    .map(home -> home.pos())
                    .equals(getSleepingPos());
            if (!sleepingAtHome) {
                // Vanilla persists sleeping_pos independently from the Brain. Do not restore a stale
                // sleeping pose when the saved villager no longer owns that position as HOME.
                stopSleeping();
            }
        }

        boolean vanillaAgeLocked = super.isAgeLocked();
        getTypeDataManager().load(this, nbt);
        relations.readConception(nbt);
        restoreGenderAfterLoad();
        // The persisted tracked flag is restored by CDataManager.load, not by
        // the vanilla super call. Clear an interrupted animation only afterwards.
        relations.clearProcreation();
        if (savedVanillaAge.isEmpty()) {
            migrateLegacyLifecycleAge(nbt);
        }
        if (super.getAge() < -AgeState.getMaxAge()) {
            super.setAge(-AgeState.getMaxAge());
        }
        // The migration flag is for saves without native AgeLocked data.
        boolean migratedAgeLock = input.getInt(McaDataFixers.AGE_LOCKED_MIGRATION_KEY).isEmpty()
                && nbt.getBooleanOr(McaDataFixers.AGE_LOCKED_MIGRATION_KEY, false);
        setAgeLocked(vanillaAgeLocked || migratedAgeLock);
        getGenetics().finishEyeExpression(EyeGenetics.seed(getUUID(), 0));
        relations.readFromNbt(nbt);
        readSocialData(nbt);

        playerModel = PlayerModel.byId(nbt.getIntOr("PlayerModel", 0));

        updateAttributes();

        inventory.clearContent();
        InventoryUtils.readFromNBT(this.registryAccess(), inventory, nbt);

        if (nbt.contains("DespawnDelay")) {
            this.despawnDelay = nbt.getIntOr("DespawnDelay", this.despawnDelay);
        }

        if (nbt.contains("InteractedWith")) {
            this.interactedWith = nbt.getBooleanOr("InteractedWith", this.interactedWith);
        }

        restoreMissingAppearance(nbt);
        validateAppearance();

        if (getVillagerBrain().getPersonality() == Personality.UNASSIGNED) {
            getVillagerBrain().randomize();
        }

        ItemStack mourningFlower = Mourning.getReloadableFlower(this);
        boolean restoreMourningFlower = !mourningFlower.isEmpty();

        // Older saves kept the displaced mourning item only in Brain memory.
        // Migrate it into the inventory that now owns real equipment.
        if (!nbt.getBooleanOr("EquipmentInventorySeparated", false) && restoreMourningFlower) {
            getBrain().getMemoryInternal(MemoryModuleTypeMCA.MOURNING_PREVIOUS_MAIN_HAND)
                    .filter(stack -> !stack.isEmpty() && !InventoryUtils.isTemporary(stack))
                    .filter(stack -> InventoryUtils.stream(inventory).noneMatch(item -> ItemStack.matches(item, stack)))
                    .ifPresent(stack -> {
                        ItemStack leftover = inventory.addItem(stack.copy());
                        if (!leftover.isEmpty() && level() instanceof ServerLevel serverLevel) {
                            spawnAtLocation(serverLevel, leftover);
                        }
                    });
        }
        if (restoreMourningFlower && ItemStack.matches(getMainHandItem(), mourningFlower)) {
            super.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }

        // Older saves also serialized borrowed inventory stacks as equipment.
        if (!nbt.getBooleanOr("EquipmentInventorySeparated", false)) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                ItemStack stack = getItemBySlot(slot);
                if (InventoryUtils.getFirstSlotContainingItem(inventory, item -> ItemStack.matches(stack, item)) >= 0) {
                    super.setItemSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        // Rebuild equipment from inventory; the setter preserves equipment-only real items.
        clearEquipment();
        if (restoreMourningFlower) {
            Mourning.restoreLoadedFlower(this, mourningFlower);
        }

        refreshDimensions();
        ageStateEventsEnabled = true;
    }

    private void migrateLegacyLifecycleAge(CompoundTag nbt) {
        Optional<Integer> growthAmount = nbt.getInt("GrowthAmount");
        if (growthAmount.isPresent()) {
            setAge(growthAmount.get());
            return;
        }

        nbt.getInt("AgeState")
                .map(AgeState::byId)
                .filter(state -> state != AgeState.UNASSIGNED)
                .ifPresent(state -> setAge(state.toAge()));
    }

    @Override
    public void readAdditionalSaveDataForEditor(CompoundTag nbt) {
        CompoundTag mcaData = McaDataFixers.update(nbt.getCompound(MCA_DATA_KEY).orElse(nbt));
        CompoundTag traitData = mcaData.getCompound("Traits").orElseGet(CompoundTag::new);
        boolean noAging = traitData.contains(Traits.NO_AGING.getId().toString());
        readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, registryAccess(), nbt));
        setAgeLocked(noAging);
    }

    @Override
    public final void addAdditionalSaveData(ValueOutput output) {
        CompoundTag nbt = new CompoundTag();
        super.addAdditionalSaveData(output);
        nbt.putBoolean("EquipmentInventorySeparated", true);
        EntityEquipment savedEquipment = new EntityEquipment();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = getItemBySlot(slot);
            if (!InventoryUtils.isTemporary(stack) && !borrowedEquipment.contains(slot)
                    && !InventoryUtils.containsReference(inventory, stack)) {
                savedEquipment.set(slot, stack);
            }
        }
        output.store("equipment", EntityEquipment.CODEC, savedEquipment);

        relations.writeToNbt(nbt);
        writeSocialData(nbt);

        getTypeDataManager().save(this, nbt);
        relations.writeConception(nbt);
        InventoryUtils.saveToNBT(this.registryAccess(), inventory, nbt);

        nbt.putInt("DespawnDelay", this.despawnDelay);
        nbt.putBoolean("InteractedWith", this.interactedWith);

        if (interactedWith) {
            VillagerTrackerManager.update(this);
        }

        storeMcaSaveData(output, nbt);
    }

    public String getChatAIPrompt() {
        if (chatAIPrompt.isBlank()) {
            chatAIPrompt = ChatAIContext.createVillagerPrompt();
        }
        return chatAIPrompt;
    }

    public void setChatAIPrompt(String chatAIPrompt) {
        this.chatAIPrompt = chatAIPrompt;
    }

    private boolean isCarriedByPlayer() {
        return getVehicle() instanceof Player;
    }

    /**
     * Vanilla excludes passengers from entity chunk storage. MCA children riding
     * players are not restored from player data, so they must remain save roots.
     */
    @Override
    public boolean shouldBeSaved() {
        if (!isCarriedByPlayer()) {
            return super.shouldBeSaved();
        }

        Entity.RemovalReason removalReason = getRemovalReason();
        return removalReason == null || removalReason.shouldSave();
    }

    @Override
    public boolean save(ValueOutput output) {
        return isCarriedByPlayer() ? saveAsPassenger(output) : super.save(output);
    }

    @Override
    public void writeAdditionalConversionData(CompoundTag output) {
        writeSocialData(output);
        relations.writeConception(output);
    }

    @Override
    public void readAdditionalConversionData(CompoundTag input) {
        readSocialData(input);
        relations.readConception(input);
    }

    @Override
    public boolean isHostile() {
        return getProfession() == ProfessionsMCA.OUTLAW;
    }

    public static boolean isVillageFriendly(Entity entity) {
        return entity instanceof IronGolem
                || entity instanceof Villager && (!(entity instanceof VillagerEntityMCA villager) || !villager.isHostile());
    }

    public boolean canFireProjectileWeapon(ProjectileWeaponItem weapon) {
        return true;
    }

    @Override
    public void setChargingCrossbow(boolean charging) {
        //nop
    }

    @Override
    public void onCrossbowAttackPerformed() {
        //nop
    }

    @Override
    public void thunderHit(ServerLevel world, LightningBolt lightning) {
        getTraits().addTrait(Traits.ELECTRIFIED);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void performRangedAttack(LivingEntity target, float pullProgress) {
        if (!(this.level() instanceof ServerLevel) || !RangedWeaponHelper.isValidAttackTarget(this, target)) {
            return;
        }

        InteractionHand weaponHand = RangedWeaponHelper.getWeaponHoldingHand(this);
        if (weaponHand == null) {
            return;
        }

        ItemStack weaponStack = this.getItemInHand(weaponHand);
        if (weaponStack.getItem() instanceof CrossbowItem crossbow) {
            crossbow.performShooting(
                    this.level(),
                    this,
                    weaponHand,
                    weaponStack,
                    RangedWeaponHelper.CROSSBOW_PROJECTILE_SPEED,
                    RangedWeaponHelper.crossbowInaccuracy(this.level().getDifficulty()),
                    target
            );
            this.onCrossbowAttackPerformed();
            return;
        }

        if (weaponStack.getItem() instanceof BowItem) {
            tryPerformBowAttack(target, pullProgress);
        }
    }

    public boolean tryPerformBowAttack(LivingEntity target, float pullProgress) {
        InteractionHand bowHand = RangedWeaponHelper.getBowHoldingHand(this);
        if (!(level() instanceof ServerLevel serverLevel) || bowHand == null || !RangedWeaponHelper.isValidAttackTarget(this, target)) {
            return false;
        }
        ItemStack weapon = getItemInHand(bowHand);
        ItemStack ammunition = getProjectile(weapon);
        AbstractArrow projectile = ProjectileUtil.getMobArrow(this, ammunition, pullProgress, weapon);
        boolean ordinaryArrow = projectile.getClass() == net.minecraft.world.entity.projectile.arrow.Arrow.class
                || projectile.getClass() == net.minecraft.world.entity.projectile.arrow.SpectralArrow.class;
        Vec3 direction;
        if (ordinaryArrow && !projectile.isNoGravity()
                && RangedWeaponHelper.canPredictBowTrajectory(this, weapon, ammunition)) {
            var solution = RangedWeaponHelper.solveBowShot(projectile.position(), target.position(),
                    target.getBbHeight(), RangedWeaponHelper.observedTargetVelocity(target));
            if (solution.isEmpty() || !RangedWeaponHelper.hasClearBowTrajectory(this, projectile.position(), solution.get())) {
                return false;
            }
            direction = solution.get().direction();
        } else if (projectile.isNoGravity()) {
            direction = target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D).subtract(projectile.position());
        } else {
            direction = RangedWeaponHelper.solveBowShot(projectile.position(), target.position(),
                            target.getBbHeight(), Vec3.ZERO)
                    .map(RangedWeaponHelper.BowShot::direction)
                    .orElseGet(() -> {
                        double dx = target.getX() - projectile.getX();
                        double dy = target.getY(1.0D / 3.0D) - projectile.getY();
                        double dz = target.getZ() - projectile.getZ();
                        double horizontal = Math.sqrt(dx * dx + dz * dz);
                        return new Vec3(dx, dy + horizontal * 0.2D, dz);
                    });
        }
        projectile.shoot(direction.x, direction.y, direction.z,
                RangedWeaponHelper.BOW_PROJECTILE_SPEED, RangedWeaponHelper.BOW_INACCURACY);
        if (!level().addFreshEntity(projectile)) {
            return false;
        }
        projectile.applyOnProjectileSpawned(serverLevel, ammunition);
        playSound(SoundEvents.SKELETON_SHOOT, 1.0F, 1.0F / (getRandom().nextFloat() * 0.4F + 0.8F));
        return true;
    }

    @Override
    @SuppressWarnings("deprecation")
    public ItemStack getProjectile(ItemStack stack) {
        if (stack.getItem() instanceof ProjectileWeaponItem weapon) {
            Predicate<ItemStack> predicate = weapon.getSupportedHeldProjectiles();
            ItemStack itemStack = ProjectileWeaponItem.getHeldProjectile(this, predicate);
            return itemStack.isEmpty() ? new ItemStack(Items.ARROW) : itemStack;
        } else {
            return ItemStack.EMPTY;
        }
    }

    private void tickDespawnDelay() {
        if (this.despawnDelay > 0 && !this.isTrading() && --this.despawnDelay == 0) {
            if (getRelationships().getPartner().isPresent() || getVillagerBrain().getMemories().values().stream().anyMatch(m -> random.nextInt(Config.getInstance().marriageHeartsRequirement) < m.getHearts())) {
                setProfession(BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
                setDespawnDelay(0);
            } else {
                if (isSleeping() && residency.mayReleaseHomePoi()) {
                    stopSleeping();
                }
                releasePoi(MemoryModuleType.HOME);
                releasePoi(MemoryModuleType.MEETING_POINT);
                residency.clearGuestHomeClaims();
                this.discard();
            }
        }
    }

    public int getDespawnDelay() {
        return this.despawnDelay;
    }

    public void setDespawnDelay(int despawnDelay) {
        this.despawnDelay = despawnDelay;
    }

    public void makeMercenary() {
        if (isInnGuest()) {
            var brain = getBrain();
            var meeting = brain.getMemory(MemoryModuleType.MEETING_POINT);
            var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).map(WalkTarget::getTarget).orElse(null);
            if (walk instanceof PersistentPathTarget trip && trip.isRequiredFor(Activity.IDLE)
                    || walk instanceof BlockPosTracker && brain.isActive(Activity.MEET)
                    && meeting.filter(p -> p.pos().equals(walk.currentBlockPosition())).isPresent()) {
                brain.eraseMemory(MemoryModuleType.WALK_TARGET);
                if (brain.isMemoryValue(MemoryModuleType.LOOK_TARGET, walk)) brain.eraseMemory(MemoryModuleType.LOOK_TARGET);
            }
            releasePoi(MemoryModuleType.MEETING_POINT);
            brain.eraseMemory(MemoryModuleType.MEETING_POINT);
        }
        setProfession(ProfessionsMCA.MERCENARY);

        inventory.addItem(new ItemStack(Items.IRON_SWORD));
        inventory.addItem(new ItemStack(Items.IRON_AXE));
        inventory.addItem(new ItemStack(Items.IRON_PICKAXE));
        inventory.addItem(new ItemStack(Items.IRON_HOE));
        inventory.addItem(new ItemStack(Items.FISHING_ROD));
        inventory.addItem(new ItemStack(Items.BREAD, 16));
    }

    public void customLevelUp() {
        this.setVillagerData(this.getVillagerData().withLevel(this.getVillagerData().level() + 1));
        this.updateTrades((ServerLevel) this.level());
    }

    public String getNickname(UUID playerUUID) {
        return nicknames.getOrDefault(playerUUID, "");
    }

    public void setNickname(UUID playerUUID, String nickname) {
        String value = nickname.strip();
        if (value.length() > MAX_NICKNAME_LENGTH) {
            return;
        }

        if (value.isEmpty()) {
            nicknames.remove(playerUUID);
        } else {
            nicknames.put(playerUUID, value);
        }
    }

    private void readSocialData(CompoundTag nbt) {
        chatAIPrompt = nbt.getStringOr(CHAT_AI_PROMPT_KEY, "");
        longTermMemory.readFromNbt(nbt);
        nicknames.clear();

        CompoundTag data = nbt.getCompound(NICKNAMES_KEY).orElseGet(CompoundTag::new);
        for (String playerUUID : data.keySet()) {
            try {
                setNickname(UUID.fromString(playerUUID), data.getString(playerUUID).orElse(""));
            } catch (IllegalArgumentException exception) {
                MCA.LOGGER.warn("Ignoring invalid nickname player UUID '{}'", playerUUID);
            }
        }
    }

    private void writeSocialData(CompoundTag nbt) {
        nbt.putString(CHAT_AI_PROMPT_KEY, getChatAIPrompt());
        longTermMemory.writeToNbt(nbt);
        CompoundTag data = new CompoundTag();
        nicknames.forEach((playerUUID, nickname) -> data.putString(playerUUID.toString(), nickname));
        nbt.put(NICKNAMES_KEY, data);
    }
}
