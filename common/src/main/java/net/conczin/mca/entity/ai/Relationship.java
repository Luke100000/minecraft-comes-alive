package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.entity.Status;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.relationship.CompassionateEntity;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipType;
import net.conczin.mca.entity.interaction.gifts.GiftSaturation;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.TagsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.conczin.mca.util.WorldUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * I know you, you know me, we're all a big happy family.
 */
public class Relationship<T extends Mob & VillagerLike<T>> implements EntityRelationship {
    private static final int WITNESS_MOURNER_LIMIT = 2;

    public static final Predicate IS_MARRIED = (villager, player) -> villager.getRelationships().isMarriedTo(player);
    public static final Predicate IS_ENGAGED = (villager, player) -> villager.getRelationships().isEngagedWith(player);
    public static final Predicate IS_PROMISED = (villager, player) -> villager.getRelationships().isPromisedTo(player);
    public static final Predicate IS_RELATIVE = (villager, player) -> villager.getRelationships().getFamilyEntry().isRelative(player);
    public static final Predicate IS_ROMANTIC_PARTNER = IS_MARRIED.or(IS_ENGAGED).or(IS_PROMISED);
    public static final Predicate IS_FAMILY = IS_MARRIED.or(IS_RELATIVE);
    public static final Predicate IS_PARENT = (villager, player) -> villager.getRelationships().getFamilyEntry().isParent(player);
    public static final Predicate IS_KID = (villager, player) -> FamilyTree.get(villager.getRelationships().getWorld()).getOrEmpty(player).filter(n -> n.isParent(villager.getRelationships().getUUID())).isPresent();
    public static final Predicate IS_ORPHAN = (villager, player) -> FamilyTree.get(villager.getRelationships().getWorld())
            .isOrphan(villager.getRelationships().getFamilyEntry());
    protected final T entity;
    private final GiftSaturation giftSaturation = new GiftSaturation();
    @Nullable CompoundTag conception;

    public Relationship(T entity) {
        this.entity = entity;
    }

    public static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return builder.addAll();
    }

    @Override
    public Gender getGender() {
        return entity.getGenetics().getGender();
    }

    @Override
    public ServerLevel getWorld() {
        return (ServerLevel) entity.level();
    }

    @Override
    public UUID getUUID() {
        return entity.getUUID();
    }

    @NotNull
    @Override
    public FamilyTreeNode getFamilyEntry() {
        return getFamilyTree().getOrCreate(entity);
    }

    private static boolean burialUpdatesStayLoaded(ServerLevel world, BlockPos pos, BlockState tombstone) {
        // A tombstone notifies the neighbors of itself and the block it faces. A comparator update
        // can also read one block past an adjacent conductor. Keep native notifications intact.
        int x = SectionPos.sectionRelative(pos.getX()), z = SectionPos.sectionRelative(pos.getZ());
        if (SectionPos.sectionRelative(pos.getY()) == 15 && world.isInWorldBounds(pos.above())
                && !WorldUtils.isBlockLoaded(world, pos.above())) return false;
        if (SectionPos.sectionRelative(pos.getY()) == 0 && world.isInWorldBounds(pos.below())
                && !WorldUtils.isBlockLoaded(world, pos.below())) return false;
        if (x >= 2 && x <= 13 && z >= 2 && z <= 13) return true;
        BlockPos front = pos.relative(tombstone.getValue(BlockStateProperties.HORIZONTAL_FACING));
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = pos.relative(side);
            BlockState adjacent = WorldUtils.getLoadedBlockState(world, neighbor);
            if (adjacent == null || !WorldUtils.isBlockLoaded(world, front.relative(side))) return false;
            if (!WorldUtils.isBlockLoaded(world, neighbor.relative(side))
                    && adjacent.isRedstoneConductor(world, neighbor)) return false;
        }
        return true;
    }

    @Nullable
    private static TombstoneBlock.Data emptyBurialSite(ServerLevel world, BlockPos pos) {
        BlockState state = WorldUtils.getLoadedBlockState(world, pos);
        if (state == null || !(state.getBlock() instanceof TombstoneBlock) || !state.is(TagsMCA.Blocks.TOMBSTONES)) return null;
        // Vanilla CHECK can unpack saved data. Only inspect live graves in ordinary chunks.
        var blockEntity = WorldUtils.hasExtendedHeight(world, pos.getX(), pos.getZ())
                ? world.getBlockEntity(pos)
                : world.getChunkAt(pos).getBlockEntities().get(pos);
        if (!(blockEntity instanceof TombstoneBlock.Data grave) || grave.isRemoved() || grave.hasEntity()) return null;
        return burialUpdatesStayLoaded(world, pos, state) ? grave : null;
    }

    private static boolean tryPlaceTombstone(ServerLevel world, BlockPos pos, BlockState state) {
        BlockState existing = WorldUtils.getLoadedBlockState(world, pos);
        return existing != null && existing.isAir() && burialUpdatesStayLoaded(world, pos, state)
                && state.canSurvive(world, pos) && world.setBlockAndUpdate(pos, state);
    }

    private Optional<BlockPos> placeTombstone(ServerLevel world, BlockPos entityPos) {
        BlockState tombstoneState = getConfiguredTombstoneState();
        int range = 3;
        for (int y = -range; y <= range; y++) {
            // prefer center
            BlockPos pos = entityPos.offset(0, y, 0);
            if (tryPlaceTombstone(world, pos, tombstoneState)) return Optional.of(pos);

            for (int x = -range; x <= range; x++) {
                for (int z = -range; z <= range; z++) {
                    if (x != 0 || z != 0) {
                        pos = entityPos.offset(x, y, z);
                        if (tryPlaceTombstone(world, pos, tombstoneState)) return Optional.of(pos);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private BlockState getConfiguredTombstoneState() {
        return configuredTombstoneState(Config.getInstance().defaultHeadstoneType);
    }

    static @Nullable Identifier configuredTombstoneId(@Nullable String configuredName) {
        if (configuredName != null && !configuredName.contains(":")) {
            configuredName = "mca:" + configuredName;
        }
        return configuredName == null ? null : Identifier.tryParse(configuredName);
    }

    static BlockState configuredTombstoneState(@Nullable String configuredName) {
        Identifier location = configuredTombstoneId(configuredName);
        Block block = location == null
                ? null
                : BuiltInRegistries.BLOCK.get(location).map(holder -> holder.value()).orElse(null);
        return selectConfiguredTombstone(block, BlocksMCA.CROSS_HEADSTONE).defaultBlockState();
    }

    static Block selectConfiguredTombstone(@Nullable Block configuredBlock, Block fallback) {
        return configuredBlock instanceof TombstoneBlock ? configuredBlock : fallback;
    }

    public void readConception(CompoundTag data) {
        conception = entity.getTrackedValue(Pregnancy.HAS_BABY) && data.contains(Pregnancy.CONCEPTION_NBT_KEY)
                ? data.getCompound(Pregnancy.CONCEPTION_NBT_KEY).orElseGet(CompoundTag::new).copy() : null;
    }

    public void writeConception(CompoundTag data) {
        if (conception != null) data.put(Pregnancy.CONCEPTION_NBT_KEY, conception.copy());
    }

    void updatePendingBirth(boolean pending) {
        if (conception != null && entity.level() instanceof ServerLevel level) {
            Pregnancy.readOtherParent(conception).flatMap(FamilyTree.get(level)::getOrEmpty)
                    .ifPresent(parent -> parent.setPendingBirth(entity.getUUID(), pending));
        }
    }

    @Override
    public void onResurrection() {
        EntityRelationship.super.onResurrection();
        updatePendingBirth(true);
    }

    public void onDeath(DamageSource cause) {
        MinecraftServer server = entity.level().getServer();
        if (server != null) {
            server.schedule(server.wrapRunnable(() -> finalizeDeath(cause)));
        }
    }

    private void finalizeDeath(DamageSource cause) {
        // The grave keeps the conception data. Only a living parent needs the pruning hold.
        updatePendingBirth(false);
        FamilyTreeNode entry = getFamilyEntry();
        boolean beRemembered = entry.willBeRemembered();
        boolean beLoved = entity.getVillagerBrain().getMemories().values().stream().anyMatch(m -> m.getHearts() > Config.getInstance().heartsRequiredToAutoSpawnGravestone);

        boolean eligibleForBurial = beRemembered || beLoved || !entity.isHostile();
        if (eligibleForBurial || entry.hasPendingBirths()) entry.setDeceased(true);
        if (eligibleForBurial) {
            ServerLevel world = (ServerLevel) entity.level();

            // look for a gravestone
            Optional<BlockPos> nearest = GraveyardManager.get(world).findNearest(entity.blockPosition(),
                    GraveyardManager.TombstoneState.EMPTY, 10, pos -> emptyBurialSite(world, pos) != null);

            // if no one was found, try to place one
            if ((beRemembered || beLoved) && nearest.isEmpty()) {
                nearest = placeTombstone(world, entity.blockPosition());
            }

            // fill it and yeet the villager into depression
            nearest.ifPresentOrElse(pos -> {
                var tombstone = emptyBurialSite(world, pos);
                if (tombstone != null) {
                    // Save the tombstone before onTragedy, so it keeps the pre-death mood.
                    tombstone.setEntity(entity);
                    onTragedy(cause, pos);
                } else {
                    onTragedy(cause, null);
                }
            }, () -> {
                onTragedy(cause, null);
            });
        } else {
            onTragedy(cause, null);
        }

        // the family is too small to be remembered
        if (!beRemembered && !entry.hasPendingBirths()) {
            entry.streamParents().forEach(getFamilyTree()::remove);
            getFamilyTree().remove(entity.getUUID());
        }
    }

    public void onTragedy(DamageSource cause, @Nullable BlockPos burialSite) {
        List<VillagerEntityMCA> witnesses = List.of();

        // The death of a villager negatively modifies the mood of nearby strangers
        if (!entity.isHostile()) {
            witnesses = WorldUtils.getCloseEntities(entity.level(), entity, 32, VillagerEntityMCA.class);
            witnesses.forEach(villager ->
                    villager.getRelationships().onTragedy(cause, burialSite, RelationshipType.STRANGER, entity));
        }

        onTragedy(cause, burialSite, RelationshipType.SELF, entity);

        if (Config.getInstance().enableMourning && burialSite != null) {
            witnesses.stream()
                    .filter(VillagerEntityMCA::isAlive)
                    .filter(villager -> !villager.getUUID().equals(entity.getUUID()))
                    .filter(villager -> villager.getBrain()
                            .getMemoryInternal(MemoryModuleTypeMCA.MOURNING_SITE).isEmpty())
                    .filter(villager -> !Mourning.isTemporarilyBlocked(villager))
                    .sorted(Comparator.comparingDouble(entity::distanceToSqr))
                    .limit(WITNESS_MOURNER_LIMIT)
                    .forEach(villager -> Mourning.start(villager, burialSite));
        }
    }

    @Override
    public void onTragedy(DamageSource cause, @Nullable BlockPos burialSite, RelationshipType type, Entity with) {
        if (!cause.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            int moodAffect = 5 * type.getProximityAmplifier();
            entity.level().broadcastEntityEvent(entity, Status.MCA_VILLAGER_TRAGEDY);
            entity.getVillagerBrain().modifyMoodValue(-moodAffect);

            // seen murder
            if (cause.getEntity() instanceof Player player) {
                entity.getVillagerBrain().getMemoriesForPlayer(player).modHearts(-20);
            }
        }

        // CHILD is the callback a parent receives when their child dies; PARENT is the callback
        // a child receives when their parent dies. Both directions should trigger family mourning.
        boolean familyMourning = type == RelationshipType.CHILD
                || type == RelationshipType.PARENT
                || type == RelationshipType.SIBLING
                || type == RelationshipType.SPOUSE;
        if (Config.getInstance().enableMourning
                && burialSite != null
                && familyMourning
                && !entity.getUUID().equals(with.getUUID())
                && entity instanceof VillagerEntityMCA villager) {
            Mourning.start(villager, burialSite);
        }

        EntityRelationship.super.onTragedy(cause, burialSite, type, with);
    }

    public GiftSaturation getGiftSaturation() {
        return giftSaturation;
    }

    public void readFromNbt(CompoundTag nbt) {
        giftSaturation.readFromNbt(nbt.getList("GiftSaturationQueue").orElseGet(net.minecraft.nbt.ListTag::new));
    }

    public void writeToNbt(CompoundTag nbt) {
        nbt.put("GiftSaturationQueue", giftSaturation.toNbt());
    }

    public interface Predicate extends BiPredicate<CompassionateEntity<?>, Entity> {

        boolean test(CompassionateEntity<?> villager, UUID partner);

        @Override
        default boolean test(CompassionateEntity<?> villager, Entity partner) {
            return partner != null && test(villager, partner.getUUID());
        }

        default Predicate or(Predicate b) {
            return (villager, partner) -> test(villager, partner) || b.test(villager, partner);
        }

        @Override
        default Predicate negate() {
            return (villager, partner) -> !test(villager, partner);
        }

        default BiPredicate<VillagerLike<?>, ServerPlayer> asConstraint() {
            return (villager, player) -> villager instanceof CompassionateEntity<?> && (test((CompassionateEntity<?>) villager, player));
        }
    }
}
