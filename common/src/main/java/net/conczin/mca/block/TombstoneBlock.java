package net.conczin.mca.block;

import com.mojang.serialization.MapCodec;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.Infectable;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.Mourning;
import net.conczin.mca.entity.ai.RecentVillagerEvents;
import net.conczin.mca.entity.ai.brain.WalkTargetFailureMemory;
import net.conczin.mca.entity.ai.relationship.CompassionateEntity;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.s2c.OpenTombstoneEditorMessage;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.conczin.mca.util.VoxelShapeUtil;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

public class TombstoneBlock extends BaseEntityBlock implements SimpleWaterloggedBlock {
    public static final VoxelShape GRAVELLING_SHAPE = Block.box(1, 0, 1, 15, 1, 15);
    public static final VoxelShape UPRIGHT_SHAPE = Shapes.or(
            Block.box(2, 2, 7, 14, 15, 9),
            Block.box(1, 0, 6, 15, 2, 10)
    );
    public static final MapCodec<TombstoneBlock> CODEC = simpleCodec(TombstoneBlock::new);
    public static final VoxelShape CROSS_SHAPE = Shapes.or(
            Block.box(6, 0, 2, 10, 28, 4),
            Block.box(-1, 18, 2, 17, 21, 4)
    );
    public static final VoxelShape SLANTED_SHAPE = Block.box(0, 0, 2, 16, 7, 14);
    public static final VoxelShape WALL_SHAPE = Block.box(1, 1, 0, 15, 15, 1);

    /**
     * The part of a texture which is the face of the tombstone that carries the text, in texels.
     */
    public record Front(ResourceLocation texture, int u, int v, int width, int height, int textureSize) {
        public static Front upright(String name) {
            return new Front(MCA.locate("textures/block/" + name + ".png"), 2, 2, 12, 13, 32);
        }

        public static Front slanted(String name) {
            return new Front(MCA.locate("textures/block/" + name + ".png"), 2, 0, 16, 12, 32);
        }

        public static Front vanilla(String texture, int width, int height) {
            return new Front(ResourceLocation.withDefaultNamespace("textures/block/" + texture + ".png"), 0, 0, width, height, 16);
        }
    }

    private final Map<Direction, VoxelShape> shapes;

    private final int lineWidth;
    private final int maxNameHeight;
    private final Vec3 nameplateOffset;
    private final boolean requiresSolid;
    private final float rotation;
    private final Front front;

    public TombstoneBlock(Properties properties) {
        this(properties, 1, 1, Vec3.ZERO, 0, false, UPRIGHT_SHAPE, Front.upright("upright_headstone"));
    }

    public TombstoneBlock(Properties properties, int lineWidth, int maxNameHeight, Vec3 nameplateOffset, float rotation, boolean requiresSolid, VoxelShape baseShape, Front front) {
        super(properties);

        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, false));

        this.lineWidth = lineWidth;
        this.maxNameHeight = maxNameHeight;
        this.nameplateOffset = nameplateOffset;
        this.rotation = rotation;
        this.front = front;
        this.requiresSolid = requiresSolid;
        shapes = Arrays.stream(Direction.values())
                .filter(d -> d.getAxis() != Axis.Y)
                .collect(Collectors.toMap(
                        Function.identity(),
                        VoxelShapeUtil.rotator(baseShape))
                );
    }

    static boolean isRemains(ItemStack stack) {
        return stack.is(Items.BONE);
    }

    public int getLineWidth() {
        return lineWidth;
    }

    public int getMaxNameHeight() {
        return maxNameHeight;
    }

    public int getMaxTextHeight() {
        return maxNameHeight + 40;
    }

    public Vec3 getNameplateOffset() {
        return nameplateOffset;
    }

    public Front getFront() {
        return front;
    }

    public float getRotation() {
        return rotation;
    }

    @Override
    public boolean useShapeForLightOcclusion(BlockState state) {
        return true;
    }

    @Override
    @Deprecated
    public VoxelShape getShape(BlockState state, BlockGetter view, BlockPos pos, CollisionContext ePos) {
        if (this == BlocksMCA.SLANTED_HEADSTONE) {
            shapes.replaceAll((i, v) -> VoxelShapeUtil.rotator(SLANTED_SHAPE).apply(i));
        }

        return shapes.getOrDefault(state.getValue(BlockStateProperties.HORIZONTAL_FACING), Shapes.block());
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public void onPlace(BlockState state, Level world, BlockPos pos, BlockState oldState, boolean notify) {
        updateTombstoneState(world, pos);
    }

    @Override
    public void setPlacedBy(Level world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        Data.of(world.getBlockEntity(pos)).ifPresent(data -> data.readFromStack(stack));
        updateTombstoneState(world, pos);
    }

    private void updateTombstoneState(Level world, BlockPos pos) {
        if (!world.isClientSide) {
            GraveyardManager.get((ServerLevel) world).setTombstoneState(pos,
                    hasEntity(world, pos) ? GraveyardManager.TombstoneState.FILLED : GraveyardManager.TombstoneState.EMPTY
            );
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            Data.of(level.getBlockEntity(pos)).ifPresent(data ->
                    data.deferRemains = !player.isCreative() && player.hasCorrectToolForDrops(state));
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    // NeoForge supplies the actual harvest decision, including HarvestCheck event results.
    // This hook is absent from the common vanilla API used to compile Fabric.
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        if (level.isClientSide) {
            return level.setBlock(pos, fluid.createLegacyBlock(), 11);
        }
        Data.of(level.getBlockEntity(pos)).ifPresent(data -> data.deferRemains = willHarvest);
        return level.removeBlock(pos, false);
    }

    @Deprecated
    @Override
    public void onRemove(BlockState state, Level world, BlockPos pos, BlockState newState, boolean moved) {
        Optional<Data> data = Data.of(world.getBlockEntity(pos));
        Optional<UUID> deceasedId = data.flatMap(Data::getEntityUuid);
        super.onRemove(state, world, pos, newState, moved);
        if (!world.isClientSide && !state.is(newState.getBlock())) {
            data.filter(d -> d.hasEntity() && !d.deferRemains).ifPresent(d -> {
                ItemStack remains = new ItemStack(Items.BONE);
                d.prepareRemains(remains);
                popResource(world, pos, remains);
            });

            updateNeighbors(state, world, pos);
            GraveyardManager graveyardManager = GraveyardManager.get((ServerLevel) world);
            graveyardManager.removeTombstoneState(pos);
            GlobalPos grave = GlobalPos.of(world.dimension(), pos);
            GraveyardManager globalGraveyardManager = GraveyardManager.getGlobal((ServerLevel) world);
            deceasedId.ifPresent(uuid -> globalGraveyardManager.clearOccupiedGrave(uuid, grave));
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return BlockEntityTypesMCA.TOMBSTONE.create(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level world, BlockState state, BlockEntityType<T> type) {
        if (world.isClientSide) {
            return null;
        }
        return (w, pos, s, data) -> ((Data) data).tick();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.WATERLOGGED).add(BlockStateProperties.HORIZONTAL_FACING);
    }

    @Deprecated
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState, LevelAccessor world, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(BlockStateProperties.WATERLOGGED)) {
            world.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(world));
        }

        if (direction == Direction.DOWN && !canSurvive(state, world, pos)) {
            return Blocks.AIR.defaultBlockState();
        }

        return super.updateShape(state, direction, neighborState, world, pos, neighborPos);
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader world, BlockPos pos) {
        if (requiresSolid) {
            pos = pos.below();
            return world.getBlockState(pos).isFaceSturdy(world, pos, Direction.UP, SupportType.FULL);
        }

        return true;
    }

    @Deprecated
    @Override
    public FluidState getFluidState(BlockState state) {
        return state.getValue(BlockStateProperties.WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    private void updateNeighbors(BlockState state, Level world, BlockPos pos) {
        world.updateNeighborsAt(pos, this);
        world.updateNeighborsAt(pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING)), this);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rot) {
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING, rot.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
    }

    @Override
    public int getSignal(BlockState state, BlockGetter world, BlockPos pos, Direction direction) {
        return state.getDirectSignal(world, pos, direction);
    }

    @Override
    public int getDirectSignal(BlockState state, BlockGetter world, BlockPos pos, Direction direction) {
        return direction == state.getValue(BlockStateProperties.HORIZONTAL_FACING) && hasEntity(world, pos) ? 15 : 0;
    }

    protected boolean hasEntity(BlockGetter world, BlockPos pos) {
        return Data.of(world.getBlockEntity(pos)).map(Data::hasEntity).orElse(false);
    }

    @Override
    public boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    public void animateTick(BlockState state, Level world, BlockPos pos, RandomSource random) {
        Data.of(world.getBlockEntity(pos)).filter(Data::isResurrecting).ifPresent(data -> {
            for (int i = 0; i < random.nextInt(8) + 1; ++i) {
                world.addParticle(random.nextBoolean() ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE,
                        pos.getX() + random.nextFloat(),
                        pos.getY() + random.nextFloat(),
                        pos.getZ() + random.nextFloat(),
                        (random.nextFloat() - 0.5) / 10F,
                        0,
                        (random.nextFloat() - 0.5) / 10F
                );
            }
        });
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        Optional<Data> grave = Data.of(level.getBlockEntity(pos)).filter(data -> !data.hasEntity());
        Optional<Data.EntityData> remains = isRemains(stack) ? Data.readEntityData(stack) : Optional.empty();
        if (grave.isEmpty() || remains.isEmpty()) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        if (!level.isClientSide) {
            grave.get().setEntityData(remains.get());
            if (grave.get().getText().isEmpty()) {
                grave.get().setText(Data.readText(stack));
            }
            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            if (Data.of(level.getBlockEntity(pos)).filter(data -> data.beginEditing(serverPlayer)).isEmpty()) {
                return InteractionResult.PASS;
            }
            Network.sendToPlayer(new OpenTombstoneEditorMessage(pos), serverPlayer);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Deprecated
    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        List<ItemStack> stacks = super.getDrops(state, builder);
        Optional<Data> grave = Data.of(builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY)).filter(Data::hasContent);
        if (grave.isEmpty()) {
            return stacks;
        }

        Data data = grave.get();
        boolean transferSoul = data.hasEntity() && data.deferRemains && data.isRemoved();
        List<ItemStack> drops = new ArrayList<>(stacks);
        for (ItemStack stack : stacks) {
            if (!stack.isEmpty() && stack.getItem() == asItem()) {
                data.writeToStack(stack, false);
                if (transferSoul) {
                    ItemStack carrier = stack;
                    if (stack.getCount() > 1) {
                        carrier = stack.split(1);
                        drops.add(carrier);
                    }
                    data.writeToStack(carrier);
                    transferSoul = false;
                }
            }
        }

        if (transferSoul) {
            ItemStack remains = new ItemStack(Items.BONE);
            data.prepareRemains(remains);
            drops.add(remains);
        }
        return drops;
    }

    public static class Data extends BlockEntity {
        private Optional<EntityData> entityData = Optional.empty();

        @Nullable
        private FlowingText computedText;
        @Nullable
        private Object textLayoutKey;

        private int resurrectionProgress;
        private boolean cure;
        private String text = "";
        @Nullable
        private UUID allowedEditor;
        // Harvest loot receives the soul after removal, when the actual loot table result is known.
        private boolean deferRemains;

        public Data(BlockPos pos, BlockState state) {
            super(BlockEntityTypesMCA.TOMBSTONE, pos, state);
        }

        @Override
        public void setLevel(Level level) {
            super.setLevel(level);
            registerGraveIfPresent();
        }

        private void registerGraveIfPresent() {
            if (level instanceof ServerLevel serverLevel) {
                getEntityUuid().ifPresent(uuid -> GraveyardManager.getGlobal(serverLevel)
                        .registerMissingGrave(uuid, GlobalPos.of(serverLevel.dimension(), worldPosition)));
            }
        }

        public static Optional<Data> of(@Nullable BlockEntity be) {
            return Optional.ofNullable(be).filter(p -> p instanceof Data).map(Data.class::cast);
        }

        public boolean isResurrecting() {
            return resurrectionProgress > 0;
        }

        public void startResurrecting(boolean cure) {
            resurrectionProgress = 1;
            this.cure = cure;
            generateLightning();
            sync();
        }

        public void tick() {
            if (allowedEditor != null && (!(level.getPlayerByUUID(allowedEditor) instanceof ServerPlayer player)
                    || !canEdit(player, 4.0))) {
                allowedEditor = null;
            }
            if (hasEntity() && resurrectionProgress > 0) {
                resurrectionProgress++;
                if (resurrectionProgress <= 500) {
                    // Progress must survive saving, but clients only need the start/stop transition.
                    level.blockEntityChanged(worldPosition);
                }

                if (resurrectionProgress % 30 == 0) {
                    level.playSound(null, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), cure ? SoundEvents.BELL_BLOCK : SoundEvents.POLAR_BEAR_AMBIENT, SoundSource.BLOCKS, 1, 1);
                    level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, worldPosition, Block.getId(getBlockState()));
                }

                if (level.random.nextInt(10) > 5 && resurrectionProgress % 20 == 0) {
                    generateLightning();
                }

                if (resurrectionProgress > 500) {
                    resurrectionProgress = 0;
                    sync();

                    createEntity(level, false).ifPresent(entity -> {
                        generateLightning();
                        entity.clearFire();
                        entity.setPortalCooldown();
                        entity.setPos(worldPosition.getX() + 0.5F, worldPosition.getY() + 0.5F, worldPosition.getZ() + 0.5F);
                        if (entity instanceof LivingEntity l) {
                            l.setHealth(l.getMaxHealth());
                            l.removeAllEffects();
                            l.fallDistance = 0.0f;
                            l.deathTime = 0;
                        }

                        //enforcing a dimension update
                        if (entity instanceof AgeableMob mob) {
                            mob.setAge(mob.getAge());
                        }

                        boolean alreadySpawned = false;
                        if (cure && (entity instanceof ZombieVillager zombie)) {
                            Villager villager = cureResurrectedZombie(zombie);
                            if (villager == null) {
                                return;
                            }

                            entity = villager;
                            alreadySpawned = true;
                        }

                        if (entity instanceof VillagerEntityMCA villager) {
                            villager.getBrain().eraseMemory(MemoryModuleTypeMCA.LAST_AMBIENT_MOURNING);
                            Mourning.clear(villager);
                            villager.getBrain().eraseMemory(MemoryModuleType.PATH);
                            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                            villager.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
                            WalkTargetFailureMemory.clear(villager);
                        }

                        if (entity instanceof Infectable infectable) {
                            infectable.setInfectionProgress(cure ? 0.0f : Math.max(Mth.lerp(level.random.nextFloat(), Infectable.FEVER_THRESHOLD, Infectable.BABBLING_THRESHOLD), infectable.getInfectionProgress())
                            );
                        }

                        if (!alreadySpawned && !level.addFreshEntity(entity)) {
                            return;
                        }

                        if (entity instanceof CompassionateEntity<?> compassionateEntity) {
                            compassionateEntity.getRelationships().onResurrection();
                        }
                        if (entity instanceof VillagerEntityMCA villager) {
                            villager.getRecentVillagerEvents().record(
                                    RecentVillagerEvents.REVIVED,
                                    RecentVillagerEvents.gameTime(villager.level())
                            );
                        }
                        setEntity(null);
                    });
                }
            }
        }

        @Nullable
        private Villager cureResurrectedZombie(ZombieVillager zombie) {
            Villager villager = zombie.convertTo(EntityType.VILLAGER, true);
            if (villager == null || !(level instanceof ServerLevel serverLevel)
                || serverLevel.getEntity(villager.getUUID()) != villager) {
                return null;
            }

            // Restore cure data without vanilla's equipment drops, player credit or nausea.
            villager.setVillagerData(zombie.getVillagerData());
            if (zombie.gossips != null) {
                villager.setGossips(zombie.gossips.copy());
            }
            if (zombie.tradeOffers != null) {
                villager.setOffers(zombie.tradeOffers.copy());
            }
            villager.setVillagerXp(zombie.getVillagerXp());
            villager.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(villager.blockPosition()),
                    MobSpawnType.CONVERSION, null);
            if (zombie instanceof VillagerLike<?> source && villager instanceof VillagerLike<?> converted) {
                // Setting the profession can randomize MCA clothing; retain the stored appearance.
                converted.copyVillagerAttributesFrom(source);
            }
            villager.refreshBrain(serverLevel);
            return villager;
        }

        private void generateLightning() {
            level.setSkyFlashTime(10);
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
            bolt.setVisualOnly(true);
            bolt.absMoveTo(worldPosition.getX() + 0.5F, worldPosition.getY(), worldPosition.getZ() + 0.5F);
            level.addFreshEntity(bolt);
        }

        public void setEntity(@Nullable Entity entity) {
            setEntityData(Optional.ofNullable(entity).map(e -> new EntityData(
                    writeEntityToNbt(e),
                    e.getName().getString(),
                    EntityRelationship.of(e).map(EntityRelationship::getGender).orElse(Gender.MALE)
            )).orElse(null));
        }

        void setEntityData(@Nullable EntityData data) {
            Optional<UUID> previousUuid = getEntityUuid();
            entityData = Optional.ofNullable(data);
            if (data == null) {
                text = "";
            }
            computedText = null;
            setChanged();

            if (hasLevel()) {
                level.playSound(null, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1, 1);
                level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, worldPosition, Block.getId(getBlockState()));
                level.gameEvent(GameEvent.BLOCK_CHANGE, worldPosition, GameEvent.Context.of(getBlockState()));
                ((TombstoneBlock) getBlockState().getBlock()).updateNeighbors(getBlockState(), level, worldPosition);

                if (!level.isClientSide) {
                    GraveyardManager graveyardManager = GraveyardManager.get((ServerLevel) level);
                    GraveyardManager globalGraveyardManager = GraveyardManager.getGlobal((ServerLevel) level);
                    GlobalPos grave = GlobalPos.of(level.dimension(), worldPosition);
                    previousUuid.ifPresent(uuid -> globalGraveyardManager.clearOccupiedGrave(uuid, grave));
                    getEntityUuid().ifPresent(uuid -> globalGraveyardManager.setOccupiedGrave(uuid, grave));
                    graveyardManager.setTombstoneState(worldPosition,
                            hasEntity() ? GraveyardManager.TombstoneState.FILLED : GraveyardManager.TombstoneState.EMPTY
                    );
                    sync();
                }
            }
        }

        public boolean hasEntity() {
            return entityData.isPresent();
        }

        public Gender getGender() {
            return entityData.map(e -> e.gender).orElse(Gender.MALE);
        }

        public Optional<String> getEntityName() {
            return entityData.map(e -> e.name);
        }

        public Optional<UUID> getEntityUuid() {
            return entityData
                    .map(e -> e.nbt)
                    .filter(nbt -> nbt.hasUUID("UUID"))
                    .map(nbt -> nbt.getUUID("UUID"));
        }

        public String getText() {
            return text;
        }

        boolean beginEditing(ServerPlayer player) {
            if (!canEdit(player, 1.0) || (allowedEditor != null && !allowedEditor.equals(player.getUUID()))) {
                return false;
            }
            allowedEditor = player.getUUID();
            return true;
        }

        public void finishEditing(ServerPlayer player, Optional<String> replacement) {
            if (!player.getUUID().equals(allowedEditor) || !canEdit(player, 4.0)) {
                return;
            }
            allowedEditor = null;
            replacement.ifPresent(this::setText);
        }

        private boolean canEdit(ServerPlayer player, double additionalRange) {
            return level instanceof ServerLevel serverLevel
                    && player.serverLevel() == serverLevel
                    && !player.isSpectator()
                    && player.mayBuild()
                    && serverLevel.mayInteract(player, worldPosition)
                    && player.canInteractWithBlock(worldPosition, additionalRange);
        }

        public void setText(String text) {
            this.text = text;
            computedText = null;
            if (hasLevel()) {
                sync();
            } else {
                setChanged();
            }
        }

        public boolean hasContent() {
            return hasEntity() || !text.isEmpty();
        }

        public String getDisplayText(Function<String, String> translate) {
            if (!text.isEmpty() || !hasEntity()) {
                return text;
            }
            return translate.apply("block.mca.tombstone.header") + "\n" + getEntityName().orElse("") + "\n"
                   + translate.apply("block.mca.tombstone.footer." + getGender().binary().getDataName());
        }

        public FlowingText getOrCreateText(Object layoutKey, Function<String, String> translate, Function<String, FlowingText> layout) {
            if (computedText == null || textLayoutKey != layoutKey) {
                computedText = layout.apply(getDisplayText(translate));
                textLayoutKey = layoutKey;
            }
            return computedText;
        }

        public Optional<Entity> createEntity(Level world, boolean remove) {
            try {
                return entityData.flatMap(data -> EntityType.create(withoutActiveEffects(data.nbt), world));
            } finally {
                if (remove) {
                    setEntity(null);
                }
            }
        }

        private CompoundTag withoutActiveEffects(CompoundTag nbt) {
            CompoundTag copy = nbt.copy();
            copy.remove("ActiveEffects");
            return copy;
        }

        private CompoundTag writeEntityToNbt(Entity entity) {
            CompoundTag nbt = new CompoundTag();
            entity.saveWithoutId(nbt);
            nbt.putString("id", EntityType.getKey(entity.getType()).toString());
            return nbt;
        }

        protected void sync() {
            setChanged();
            level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }

        @Override
        public void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
            super.loadAdditional(tag, registries);
            entityData = tag.contains("EntityData", Tag.TAG_COMPOUND) ? Optional.of(new EntityData(tag)) : Optional.empty();
            text = tag.getString("Text");
            computedText = null;
            resurrectionProgress = tag.getInt("ResurrectionProgress");
            cure = tag.getBoolean("Cure");
            registerGraveIfPresent();
        }

        @Override
        public void saveAdditional(CompoundTag nbt, HolderLookup.Provider registries) {
            entityData.ifPresent(data -> data.writeNbt(nbt));
            nbt.putString("Text", text);
            nbt.putInt("ResurrectionProgress", resurrectionProgress);
            nbt.putBoolean("Cure", cure);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            CompoundTag tag = new CompoundTag();
            saveAdditional(tag, registries);
            return tag;
        }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() {
            return ClientboundBlockEntityDataPacket.create(this, BlockEntity::getUpdateTag);
        }

        static Optional<EntityData> readEntityData(ItemStack stack) {
            return Optional.ofNullable(stack)
                    .filter(s -> s.has(DataComponents.BLOCK_ENTITY_DATA))
                    .map(s -> s.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag())
                    .filter(tag -> tag.contains("EntityData", Tag.TAG_COMPOUND))
                    .map(EntityData::new);
        }

        static String readText(ItemStack stack) {
            return stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag().getString("Text");
        }

        public void readFromStack(ItemStack stack) {
            entityData = readEntityData(stack);
            text = readText(stack);
            computedText = null;
            if (hasLevel() && !level.isClientSide) {
                GlobalPos grave = GlobalPos.of(level.dimension(), worldPosition);
                getEntityUuid().ifPresent(uuid -> GraveyardManager.getGlobal((ServerLevel) level).setOccupiedGrave(uuid, grave));
            }
        }

        public void prepareRemains(ItemStack stack) {
            getEntityName().ifPresent(name -> {
                stack.set(DataComponents.CUSTOM_NAME, Component.translatable("block.mca.tombstone.remains", stack.getHoverName(), name));
                stack.set(DataComponents.LORE, new ItemLore(List.of(
                        Component.translatable("block.mca.tombstone.remains.tooltip").withStyle(ChatFormatting.GRAY)
                )));
            });
            writeToStack(stack);
        }

        public void writeToStack(ItemStack stack) {
            writeToStack(stack, true);
        }

        private void writeToStack(ItemStack stack, boolean includeEntity) {
            if (includeEntity && hasEntity() || !text.isEmpty()) {
                CompoundTag entityTag = new CompoundTag();
                if (includeEntity) {
                    entityData.ifPresent(data -> data.writeNbt(entityTag));
                }
                entityTag.putString("Text", text);
                BlockItem.setBlockEntityData(stack, BlockEntityTypesMCA.TOMBSTONE, entityTag);
            }
        }

        static final class EntityData {
            private final CompoundTag nbt;
            private final String name;
            private final Gender gender;

            public EntityData(CompoundTag nbt, String name, Gender gender) {
                this.nbt = nbt;
                this.name = name;
                this.gender = gender;
            }

            EntityData(CompoundTag nbt) {
                this(
                        nbt.getCompound("EntityData"),
                        nbt.getString("EntityName"),
                        Gender.byId(nbt.getInt("EntityGender"))
                );
            }

            void writeNbt(CompoundTag nbt) {
                nbt.put("EntityData", this.nbt);
                nbt.putString("EntityName", name);
                nbt.putInt("EntityGender", gender.ordinal());
            }
        }
    }
}
