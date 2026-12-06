package net.conczin.mca.block;

import com.mojang.serialization.MapCodec;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.Infectable;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.Mourning;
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
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringUtil;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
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
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BooleanSupplier;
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
    public record Front(Identifier texture, int u, int v, int width, int height, int textureSize) {
        public static Front upright(String name) {
            return new Front(MCA.locate("textures/block/" + name + ".png"), 2, 2, 12, 13, 32);
        }

        public static Front slanted(String name) {
            return new Front(MCA.locate("textures/block/" + name + ".png"), 2, 0, 16, 12, 32);
        }

        public static Front vanilla(String texture, int width, int height) {
            return new Front(Identifier.withDefaultNamespace("textures/block/" + texture + ".png"), 0, 0, width, height, 16);
        }
    }

    private final Map<Direction, VoxelShape> shapes;

    private final int lineWidth;
    private final int maxTextHeight;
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
        this.maxTextHeight = maxNameHeight + 40;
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

    public int getMaxTextHeight() {
        return maxTextHeight;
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
        if (!world.isClientSide()) {
            GraveyardManager.get((ServerLevel) world).setTombstoneState(pos,
                    hasEntity(world, pos) ? GraveyardManager.TombstoneState.FILLED : GraveyardManager.TombstoneState.EMPTY
            );
        }
    }

    @Override
    public void affectNeighborsAfterRemoval(BlockState state, ServerLevel world, BlockPos pos, boolean movedByPiston) {
        updateNeighbors(state, world, pos);
        GraveyardManager.get(world).removeTombstoneState(pos);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return BlockEntityTypesMCA.TOMBSTONE.create(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level world, BlockState state, BlockEntityType<T> type) {
        if (world.isClientSide()) {
            return null;
        }
        return (w, pos, s, data) -> ((Data) data).tick();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.WATERLOGGED).add(BlockStateProperties.HORIZONTAL_FACING);
    }

    @Override
    public BlockState updateShape(BlockState state, LevelReader level, net.minecraft.world.level.ScheduledTickAccess ticks, BlockPos pos, Direction directionToNeighbour, BlockPos neighbourPos, BlockState neighbourState, RandomSource random) {
        if (state.getValue(BlockStateProperties.WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }

        if (directionToNeighbour == Direction.DOWN && !canSurvive(state, level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }

        return super.updateShape(state, level, ticks, pos, directionToNeighbour, neighbourPos, neighbourState, random);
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
    @SuppressWarnings("deprecation")
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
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
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!isRemains(stack) || !(level.getBlockEntity(pos) instanceof Data grave) || grave.hasEntity()) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        CompoundTag tag = Data.readStackTag(stack);
        Optional<Data.EntityData> remains = Data.readEntityData(tag);
        if (remains.isEmpty()) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (grave.text.isEmpty()) {
            grave.text = Data.readText(tag);
        }
        grave.setEntityData(remains);
        stack.consume(1, player);
        return InteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof Data grave
                && grave.beginEditing(serverPlayer)) {
            Network.sendToPlayer(new OpenTombstoneEditorMessage(pos), serverPlayer);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity, ItemStack tool) {
        PlayerBreak playerBreak = blockEntity instanceof Data grave ? grave.playerBreak : null;
        if (playerBreak == null || playerBreak.remains.isEmpty() || playerBreak.harvester != null) {
            super.playerDestroy(level, player, pos, state, blockEntity, tool);
            return;
        }
        // Both loaders call this only after removal and confirmation that the player may harvest.
        playerBreak.harvester = player;
        try {
            super.playerDestroy(level, player, pos, state, blockEntity, tool);
        } finally {
            playerBreak.harvester = null;
            playerBreak.lootClaimed = false;
        }
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (!(builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof Data grave)) {
            return super.getDrops(state, builder);
        }
        PlayerBreak harvest = grave.playerBreak;
        if (harvest != null && !harvest.claimLoot(builder.getOptionalParameter(LootContextParams.THIS_ENTITY))) {
            harvest = null;
        }
        List<ItemStack> stacks = super.getDrops(state, builder);
        ItemStack remains = harvest == null ? ItemStack.EMPTY : harvest.remains;
        if (grave.text.isEmpty() && remains.isEmpty()) {
            return stacks;
        }

        List<ItemStack> drops = new ArrayList<>(stacks);
        for (ItemStack stack : stacks) {
            if (stack.isEmpty() || !stack.is(asItem())) {
                continue;
            }
            grave.writeToStack(stack, false);
            if (!remains.isEmpty()) {
                ItemStack carrier = stack;
                if (stack.getCount() > 1) {
                    carrier = stack.split(1);
                    drops.add(carrier);
                }
                carrier.set(DataComponents.BLOCK_ENTITY_DATA, remains.get(DataComponents.BLOCK_ENTITY_DATA));
                remains = ItemStack.EMPTY;
            }
        }
        if (!remains.isEmpty()) {
            drops.add(remains);
        }
        if (harvest != null) {
            harvest.remains = ItemStack.EMPTY;
        }
        return drops;
    }

    private static final class PlayerBreak {
        private ItemStack remains = ItemStack.EMPTY;
        @Nullable
        private Player harvester;
        private boolean lootClaimed;

        private boolean claimLoot(@Nullable Entity breaker) {
            if (lootClaimed || harvester == null || harvester != breaker) {
                return false;
            }
            // Reserve the soul before loot callbacks can query the same grave again.
            // Keep the remains available for fallback until the real loot result is built.
            lootClaimed = true;
            return true;
        }
    }

    public static class Data extends BlockEntity {
        public static final int MAX_TEXT_LENGTH = 120;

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
        @Nullable
        private PlayerBreak playerBreak;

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

                if (level.getRandom().nextInt(10) > 5 && resurrectionProgress % 20 == 0) {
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
                            infectable.setInfectionProgress(cure ? 0.0f : Math.max(Mth.lerp(level.getRandom().nextFloat(), Infectable.FEVER_THRESHOLD, Infectable.BABBLING_THRESHOLD), infectable.getInfectionProgress())
                            );
                        }

                        if (!alreadySpawned && !level.addFreshEntity(entity)) {
                            return;
                        }

                        if (entity instanceof CompassionateEntity<?> compassionateEntity) {
                            compassionateEntity.getRelationships().onResurrection();
                        }

                        setEntity(null);
                    });
                }
            }
        }

        @Nullable
        private Villager cureResurrectedZombie(ZombieVillager zombie) {
            if (!(level instanceof ServerLevel serverLevel)) {
                return null;
            }

            Villager villager = zombie.convertTo(
                    EntityTypes.VILLAGER,
                    ConversionParams.single(zombie, false, false),
                    converted -> {
                        // Restore cure data without vanilla's equipment drops, player credit or nausea.
                        converted.setVillagerData(zombie.getVillagerData());
                        if (zombie.gossips != null) {
                            converted.setGossips(zombie.gossips.copy());
                        }
                        if (zombie.tradeOffers != null) {
                            converted.setOffers(zombie.tradeOffers.copy());
                        }
                        converted.setVillagerXp(zombie.getVillagerXp());
                        converted.finalizeSpawn(
                                serverLevel,
                                serverLevel.getCurrentDifficultyAt(converted.blockPosition()),
                                EntitySpawnReason.CONVERSION,
                                null
                        );
                        if (zombie instanceof VillagerLike<?> source && converted instanceof VillagerLike<?> target) {
                            // Setting the profession can randomize MCA clothing; retain the stored appearance.
                            target.copyVillagerAttributesFrom(source);
                        }
                        converted.refreshBrain(serverLevel);
                    }
            );

            if (villager == null || serverLevel.getEntity(villager.getUUID()) != villager) {
                return null;
            }
            return villager;
        }

        private void generateLightning() {
            level.setSkyFlashTime(10);
            LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
            if (bolt != null) {
                bolt.setVisualOnly(true);
                bolt.snapTo(worldPosition.getX() + 0.5F, worldPosition.getY(), worldPosition.getZ() + 0.5F);
                level.addFreshEntity(bolt);
            }
        }

        public void setEntity(@Nullable Entity entity) {
            setEntityData(Optional.ofNullable(entity).map(e -> new EntityData(
                    writeEntityToNbt(e),
                    e.getName().getString(),
                    EntityRelationship.of(e).map(EntityRelationship::getGender).orElse(Gender.MALE)
            )));
        }

        private void setEntityData(Optional<EntityData> data) {
            Optional<UUID> previousUuid = getEntityUuid();
            entityData = data;
            if (data.isEmpty()) {
                text = "";
            }
            computedText = null;
            setChanged();

            if (hasLevel()) {
                level.playSound(null, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1, 1);
                level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, worldPosition, Block.getId(getBlockState()));
                level.gameEvent(GameEvent.BLOCK_CHANGE, worldPosition, GameEvent.Context.of(getBlockState()));
                ((TombstoneBlock) getBlockState().getBlock()).updateNeighbors(getBlockState(), level, worldPosition);

                if (!level.isClientSide()) {
                    GraveyardManager graveyardManager = GraveyardManager.get((ServerLevel) level);
                    updateOccupiedGrave((ServerLevel) level, previousUuid);
                    graveyardManager.setTombstoneState(worldPosition,
                            hasEntity() ? GraveyardManager.TombstoneState.FILLED : GraveyardManager.TombstoneState.EMPTY
                    );
                    sync();
                }
            }
        }

        @Override
        public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level instanceof ServerLevel serverLevel) {
                GlobalPos grave = GlobalPos.of(serverLevel.dimension(), pos);
                getEntityUuid().ifPresent(uuid -> GraveyardManager.getGlobal(serverLevel).clearOccupiedGrave(uuid, grave));
                if (hasEntity()) {
                    ItemStack remains = prepareRemains();
                    if (playerBreak != null) {
                        playerBreak.remains = remains;
                    } else {
                        popResource(serverLevel, pos, remains);
                    }
                }
            }
            super.preRemoveSideEffects(pos, state);
        }

        public boolean breakByPlayer(ServerLevel level, BooleanSupplier breakBlock) {
            if (playerBreak != null) {
                return breakBlock.getAsBoolean();
            }
            PlayerBreak activeBreak = new PlayerBreak();
            playerBreak = activeBreak;
            try {
                return breakBlock.getAsBoolean();
            } finally {
                playerBreak = null;
                // A denied or creative harvest skips playerDestroy. A canceled break never captured remains.
                if (!activeBreak.remains.isEmpty()) {
                    popResource(level, worldPosition, activeBreak.remains);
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
                    .flatMap(nbt -> nbt.read("UUID", UUIDUtil.CODEC));
        }

        public String getText() {
            return text;
        }

        private boolean beginEditing(ServerPlayer player) {
            if (allowedEditor != null || !canEdit(player, 1.0)) {
                return false;
            }
            allowedEditor = player.getUUID();
            return true;
        }

        public void finishEditing(ServerPlayer player, Optional<String> replacement) {
            if (!player.getUUID().equals(allowedEditor)) {
                return;
            }
            allowedEditor = null;
            if (canEdit(player, 4.0)) {
                replacement.filter(value -> value.length() <= MAX_TEXT_LENGTH).ifPresent(this::setText);
            }
        }

        private boolean canEdit(ServerPlayer player, double additionalRange) {
            return level instanceof ServerLevel serverLevel
                    && player.level() == serverLevel
                    && !isRemoved()
                    && !player.isSpectator()
                    && player.mayBuild()
                    && player.isWithinBlockInteractionRange(worldPosition, additionalRange)
                    && serverLevel.mayInteract(player, worldPosition);
        }

        private static String sanitizeText(String text) {
            String bounded = StringUtil.truncateStringIfNecessary(text, MAX_TEXT_LENGTH, false);
            return StringUtil.filterText(bounded, true).strip();
        }

        public void setText(String text) {
            this.text = sanitizeText(text);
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
                return entityData.flatMap(data -> EntityType.create(
                        TagValueInput.create(ProblemReporter.DISCARDING, world.registryAccess(), withoutActiveEffects(data.nbt)),
                        world,
                        new EntitySpawnRequest(EntitySpawnReason.LOAD, true)
                ));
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
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, entity.level().registryAccess());
            entity.saveWithoutId(output);
            CompoundTag nbt = output.buildResult();
            nbt.putString("id", EntityType.getKey(entity.getType()).toString());
            return nbt;
        }

        protected void sync() {
            setChanged();
            level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            entityData = input.read("EntityData", CompoundTag.CODEC).map(tag -> {
                // The target format wraps the entity and its metadata in EntityData.
                // Legacy block entities instead store the raw entity here and metadata at the root.
                if (tag.getCompound("EntityData").isPresent()
                        || tag.getString("id").filter(id -> !id.isBlank()).isEmpty()) {
                    return new EntityData(tag);
                }
                return new EntityData(tag, input.getStringOr("EntityName", ""),
                        Gender.byId(input.getIntOr("EntityGender", 0)));
            });
            text = sanitizeText(input.getStringOr("Text", ""));
            computedText = null;
            resurrectionProgress = input.getIntOr("ResurrectionProgress", 0);
            cure = input.getBooleanOr("Cure", false);
            registerGraveIfPresent();
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            entityData.ifPresent(data -> {
                CompoundTag entityTag = new CompoundTag();
                data.writeNbt(entityTag);
                output.store("EntityData", CompoundTag.CODEC, entityTag);
            });
            output.putString("Text", text);
            output.putInt("ResurrectionProgress", resurrectionProgress);
            output.putBoolean("Cure", cure);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            return this.saveCustomOnly(registries);
        }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() {
            return ClientboundBlockEntityDataPacket.create(this, BlockEntity::getUpdateTag);
        }

        private static CompoundTag readStackTag(ItemStack stack) {
            return Optional.ofNullable(stack)
                    .map(s -> s.get(DataComponents.BLOCK_ENTITY_DATA))
                    .filter(data -> data.type() == BlockEntityTypesMCA.TOMBSTONE)
                    .map(TypedEntityData::copyTagWithoutId)
                    .orElseGet(CompoundTag::new);
        }

        private static Optional<EntityData> readEntityData(CompoundTag tag) {
            return tag.getCompound("EntityData")
                    .filter(entity -> entity.getString("id").filter(id -> !id.isBlank() && Identifier.tryParse(id) != null).isPresent()
                            && entity.read("UUID", UUIDUtil.CODEC).isPresent())
                    .map(entity -> new EntityData(tag));
        }

        private static String readText(CompoundTag tag) {
            return sanitizeText(tag.getStringOr("Text", ""));
        }

        public void readFromStack(ItemStack stack) {
            Optional<UUID> previousUuid = getEntityUuid();
            CompoundTag tag = readStackTag(stack);
            entityData = readEntityData(tag);
            text = readText(tag);
            computedText = null;
            if (level instanceof ServerLevel serverLevel) {
                updateOccupiedGrave(serverLevel, previousUuid);
                sync();
            }
        }

        private void updateOccupiedGrave(ServerLevel level, Optional<UUID> previousUuid) {
            GlobalPos grave = GlobalPos.of(level.dimension(), worldPosition);
            GraveyardManager manager = GraveyardManager.getGlobal(level);
            Optional<UUID> currentUuid = getEntityUuid();
            if (!previousUuid.equals(currentUuid)) {
                previousUuid.ifPresent(uuid -> manager.clearOccupiedGrave(uuid, grave));
            }
            currentUuid.ifPresent(uuid -> manager.setOccupiedGrave(uuid, grave));
        }

        private ItemStack prepareRemains() {
            ItemStack remains = new ItemStack(Items.BONE);
            getEntityName().ifPresent(name -> {
                remains.set(DataComponents.CUSTOM_NAME, Component.translatable("block.mca.tombstone.remains", remains.getHoverName(), name));
                remains.set(DataComponents.LORE, new ItemLore(List.of(
                        Component.translatable("block.mca.tombstone.remains.tooltip").withStyle(ChatFormatting.GRAY))));
            });
            writeToStack(remains);
            return remains;
        }

        public void writeToStack(ItemStack stack) {
            writeToStack(stack, true);
        }

        private void writeToStack(ItemStack stack, boolean includeEntity) {
            if ((!includeEntity || !hasEntity()) && text.isEmpty()) {
                return;
            }
            CompoundTag tag = new CompoundTag();
            if (includeEntity) {
                entityData.ifPresent(data -> data.writeNbt(tag));
            }
            tag.putString("Text", text);
            stack.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(BlockEntityTypesMCA.TOMBSTONE, tag));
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
                        nbt.getCompound("EntityData").orElseGet(CompoundTag::new),
                        nbt.getString("EntityName").orElse(""),
                        Gender.byId(nbt.getInt("EntityGender").orElse(0))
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
