package net.conczin.mca.server.world.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.datafix.McaDataFixers;
import net.conczin.mca.entity.PlayerDimensions;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.entity.ai.relationship.RelationshipType;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.s2c.ShowToastRequest;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.resources.API;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class PlayerSaveData extends SavedData implements EntityRelationship {
    private final ServerLevel world;
    private final UUID uuid;
    private final List<Letter> inbox = new LinkedList<>();
    private record VillageRef(ResourceLocation dimension, int id) {}
    @Nullable private VillageRef lastSeenVillage;
    // Older records lack a dimension. Preserve their number without using it for membership.
    @Nullable private Integer legacyLastSeenVillageId;
    private boolean entityDataSet;
    private boolean overrideVillageRequirements;
    private String chatAIPrompt = "";
    private CompoundTag entityData;
    private PlayerDimensions.Scale dimensionsScale;
    private boolean unreadableSavedData;

    PlayerSaveData(ServerLevel world, UUID uuid) {
        this.world = world;
        this.uuid = uuid;

        resetEntityData();
    }

    PlayerSaveData(ServerLevel world, UUID uuid, CompoundTag nbt) {
        this.world = world;
        this.uuid = uuid;

        if (nbt.contains("lastSeenVillage", Tag.TAG_INT)) legacyLastSeenVillageId = nbt.getInt("lastSeenVillage");
        CompoundTag villageRef = nbt.getCompound("lastSeenVillageRef");
        if (villageRef.contains("id", Tag.TAG_INT) && villageRef.contains("dimension", Tag.TAG_STRING)) {
            ResourceLocation dimension = ResourceLocation.tryParse(villageRef.getString("dimension"));
            if (dimension != null) lastSeenVillage = new VillageRef(dimension, villageRef.getInt("id"));
        }
        entityDataSet = nbt.contains("entityDataSet") && nbt.getBoolean("entityDataSet");
        overrideVillageRequirements = nbt.contains("overrideVillageRequirements") && nbt.getBoolean("overrideVillageRequirements");
        chatAIPrompt = nbt.getString("chatAIPrompt");

        if (nbt.contains("entityData")) {
            CompoundTag storedEntityData = nbt.getCompound("entityData");
            entityData = normalizeEntityData(storedEntityData);
            if (!entityData.equals(storedEntityData)) {
                setDirty();
            }
        } else {
            resetEntityData();
        }

        ListTag inbox = nbt.getList("inbox", Tag.TAG_COMPOUND);
        this.inbox.addAll(NbtHelper.toList(inbox, e -> new Letter((CompoundTag) e, world.registryAccess())));
    }

    public static PlayerSaveData get(ServerPlayer player) {
        return get((ServerLevel) player.level(), player.getUUID());
    }

    public static PlayerSaveData get(ServerLevel world, UUID uuid) {
        ServerLevel overworld = world.getServer().overworld();
        return loadSafely(overworld, uuid, overworld.getDataStorage(),
                overworld.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
    }

    static PlayerSaveData loadSafely(ServerLevel world, UUID uuid, DimensionDataStorage storage, Path dataFolder) {
        ServerLevel overworld = world.getServer().overworld();
        return WorldUtils.loadDataSafely(
                storage,
                dataFolder,
                dataId(uuid),
                () -> new PlayerSaveData(overworld, uuid),
                (nbt, provider) -> read(overworld, uuid, storage, nbt),
                data -> {
                    data.unreadableSavedData = true;
                    MCA.LOGGER.error("MCA player data {} could not be loaded. Original save will not be overwritten.", uuid);
                }
        );
    }

    private static String dataId(UUID uuid) {
        return "mca_player_" + uuid;
    }

    private static PlayerSaveData read(ServerLevel world, UUID uuid, DimensionDataStorage storage, CompoundTag nbt) {
        if (nbt.isEmpty()) WorldUtils.requireDataEnvelope(storage, dataId(uuid));
        // Vanilla's typed getters would silently replace malformed values with empty data.
        if (nbt.contains("entityData") && !nbt.contains("entityData", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid entityData in " + dataId(uuid));
        }
        Tag inbox = nbt.get("inbox");
        if (inbox != null && (!(inbox instanceof ListTag letters)
                || !letters.isEmpty() && letters.getElementType() != Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid inbox in " + dataId(uuid));
        }
        return new PlayerSaveData(world, uuid, nbt);
    }

    public static String getRelativeSavePath(UUID uuid) {
        return "data/" + dataId(uuid) + ".dat";
    }

    public boolean hasUnreadableSavedData() {
        return unreadableSavedData;
    }

    public Set<UUID> getCallableFamilyIds() {
        FamilyTreeNode entry = getFamilyEntry();
        return Stream.concat(
                entry.getAllRelatives(4).filter(entry::isRelative),
                getPartnerUUID().stream()
        ).collect(Collectors.toUnmodifiableSet());
    }

    @SuppressWarnings("DataFlowIssue")
    public static Optional<PlayerSaveData> getIfPresent(ServerLevel world, UUID uuid) {
        ServerLevel overworld = world.getServer().overworld();
        var storage = overworld.getDataStorage();
        return Optional.ofNullable(storage.get(new SavedData.Factory<>(
                () -> null,
                (nbt, provider) -> read(overworld, uuid, storage, nbt),
                null
        ), dataId(uuid))).filter(data -> !data.hasUnreadableSavedData());
    }

    public static void showMailNotification(ServerPlayer player) {
        Network.sendToPlayer(new ShowToastRequest(
                "server.mail.title",
                "server.mail.description"
        ), player);
    }

    private void resetEntityData() {
        entityData = new CompoundTag();

        VillagerEntityMCA villager = EntitiesMCA.MALE_VILLAGER.create(world);
        assert villager != null;
        villager.setUUID(uuid);
        villager.initializeSkin(true);
        villager.getGenetics().randomize();
        villager.getTraits().randomize();
        villager.getGenetics().finishEyeExpression(EyeGenetics.seed(uuid, 0));
        villager.getVillagerBrain().randomize();
        villager.addAdditionalSaveData(entityData);
        setDirty();
    }

    public boolean isEntityDataSet() {
        return entityDataSet;
    }

    public void setEntityDataSet(boolean entityDataSet) {
        if (this.entityDataSet == entityDataSet) {
            return;
        }
        this.entityDataSet = entityDataSet;
        setDirty();
        refreshPlayerDimensions();
    }

    public void restoreCustomName(ServerPlayer player) {
        if (hasUnreadableSavedData()) {
            return;
        }
        String serialized = entityData.getString("CustomName");
        if (MCA.isBlankString(serialized)) {
            // No MCA-owned name to restore. Leave unrelated vanilla names alone.
            return;
        }
        try {
            Component name = Component.Serializer.fromJson(serialized, player.registryAccess());
            if (name != null && !MCA.isBlankString(name.getString())) {
                player.setCustomName(name);
                player.setCustomNameVisible(true);
            }
        } catch (RuntimeException exception) {
            MCA.LOGGER.warn("Failed to restore MCA player custom name for {}", player.getUUID(), exception);
        }
    }

    public CompoundTag getEntityData() {
        return entityData.copy();
    }

    public String getChatAIPrompt() {
        return chatAIPrompt;
    }

    public void setChatAIPrompt(String chatAIPrompt) {
        this.chatAIPrompt = chatAIPrompt;
        setDirty();
    }

    public PlayerDimensions.Scale getDimensionsScale() {
        if (dimensionsScale == null) {
            dimensionsScale = PlayerDimensions.fromPlayerData(this);
        }
        return dimensionsScale;
    }

    public void setEntityData(CompoundTag entityData) {
        CompoundTag copy = normalizeEntityData(entityData);
        if (copy.equals(this.entityData)) {
            return;
        }
        this.entityData = copy;
        dimensionsScale = PlayerDimensions.fromPlayerData(this);
        setDirty();
        refreshPlayerDimensions();
    }

    private CompoundTag normalizeEntityData(CompoundTag entityData) {
        CompoundTag normalized = McaDataFixers.update(entityData.copy());
        if (normalized.getInt(McaDataFixers.DATA_VERSION_KEY) > McaDataFixers.CURRENT_VERSION) return normalized;
        VillagerLike.EYE_HEIGHT.save(normalized, VillagerLike.EYE_HEIGHT.load(normalized, RegistryAccess.EMPTY), RegistryAccess.EMPTY);
        normalized.put(EyeGenetics.KEY, EyeGenetics.initializeSavedPayload(normalized.getCompound(EyeGenetics.KEY), uuid,
                normalized.getCompound("Traits").contains(Traits.HETEROCHROMIA.getId().toString()), EyeGenetics.seed(uuid, 0)));
        return normalized;
    }

    @Nullable
    private ServerPlayer findOnlinePlayer() {
        ServerPlayer player = world.getServer().getPlayerList().getPlayer(uuid);
        if (player != null) {
            return player;
        }
        for (ServerLevel level : world.getServer().getAllLevels()) {
            if (level.getPlayerByUUID(uuid) instanceof ServerPlayer levelPlayer) {
                return levelPlayer;
            }
        }
        return null;
    }

    private void refreshPlayerDimensions() {
        ServerPlayer player = findOnlinePlayer();
        if (player != null) {
            PlayerDimensions.debugRefresh(player, "before server player data refresh");
            player.refreshDimensions();
            PlayerDimensions.debugRefresh(player, "after server player data refresh");
        }
    }

    @Override
    public void onTragedy(DamageSource cause, @Nullable BlockPos burialSite, RelationshipType type, Entity victim) {
        EntityRelationship.super.onTragedy(cause, burialSite, type, victim);

        // send letter of condolence
        if (victim instanceof VillagerEntityMCA victimVillager) {
            sendLetterOfCondolence(victimVillager.getName().getString(),
                    victimVillager.getResidency().getHomeVillage().map(Village::getName).orElse(API.getVillagePool().pickVillageName("village")));
        }
    }

    public void updateLastSeenVillage(VillageManager manager, ServerPlayer self) {
        Optional<Village> prevVillage = getLastSeenVillage(manager);
        Optional<Village> nextVillage = prevVillage
                .filter(v -> v.isWithinBorder(self))
                .or(() -> manager.findNearestVillage(self));

        setLastSeenVillage(self, prevVillage.orElse(null), nextVillage.orElse(null));

        // village rank advancement
        if (nextVillage.isPresent()) {
            Rank rank = Tasks.getRank(nextVillage.get(), self);
            CriterionMCA.RANK.trigger(self, rank);
        }
    }

    public void setLastSeenVillage(ServerPlayer self, Village oldVillage, @Nullable Village newVillage) {
        lastSeenVillage = newVillage == null ? null : new VillageRef(self.serverLevel().dimension().location(), newVillage.getId());
        setDirty();

        if (oldVillage != newVillage) {
            if (oldVillage != null) {
                onLeave(self, oldVillage);
            }
            if (newVillage != null) {
                onEnter(self, newVillage);
            }
        }
    }

    public Optional<Village> getLastSeenVillage(VillageManager manager) {
        return lastSeenVillage != null && lastSeenVillage.dimension().equals(manager.dimensionId())
                ? manager.getOrEmpty(lastSeenVillage.id()) : Optional.empty();
    }

    public boolean lastSawVillage(ServerLevel level, int id) {
        return lastSeenVillage != null && lastSeenVillage.id() == id
                && lastSeenVillage.dimension().equals(level.dimension().location());
    }

    protected void onLeave(Player self, Village village) {
        if (Config.getInstance().enterVillageNotification && village.isVillage()) {
            self.displayClientMessage(Component.translatable("gui.village.left", village.getName()).withStyle(ChatFormatting.GOLD), true);
        }
    }

    protected void onEnter(Player self, Village village) {
        if (Config.getInstance().enterVillageNotification && village.isVillage()) {
            self.displayClientMessage(Component.translatable("gui.village.welcome", village.getName()).withStyle(ChatFormatting.GOLD), true);
        }
        village.onEnter((ServerLevel) self.level());
    }

    @Override
    public void marry(Entity spouse) {
        EntityRelationship.super.marry(spouse);
        setDirty();
    }

    @Override
    public void endRelationShip(RelationshipState newState) {
        EntityRelationship.super.endRelationShip(newState);
        setDirty();
    }

    @Override
    public ServerLevel getWorld() {
        return world;
    }

    @Override
    public UUID getUUID() {
        return uuid;
    }

    @Override
    public Gender getGender() {
        if (entityData.contains("Gender")) {
            return Gender.byId(entityData.getInt("Gender"));
        }
        if (entityData.contains("gender")) {
            return Gender.byId(entityData.getInt("gender"));
        }
        return Gender.UNASSIGNED;
    }

    @Override
    public @NotNull FamilyTreeNode getFamilyEntry() {
        return getFamilyTree().getOrEmpty(uuid).orElseGet(() -> {
            String name = Optional.ofNullable(findOnlinePlayer()).map(p -> p.getName().getString()).orElse("Unnamed Adventurer");
            return getFamilyTree().getOrCreate(uuid, name, getGender(), true);
        });
    }

    public void reset() {
        endRelationShip(RelationshipState.SINGLE);
        setDirty();
    }

    @Override
    public void save(File file, HolderLookup.Provider provider) {
        if (unreadableSavedData) {
            if (isDirty()) {
                MCA.LOGGER.error("Refusing to overwrite unreadable MCA player data at {}", file);
                setDirty(false);
            }
            return;
        }
        super.save(file, provider);
    }
    @Override
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        if (legacyLastSeenVillageId != null) nbt.putInt("lastSeenVillage", legacyLastSeenVillageId);
        if (lastSeenVillage != null) {
            CompoundTag villageRef = new CompoundTag();
            villageRef.putString("dimension", lastSeenVillage.dimension().toString());
            villageRef.putInt("id", lastSeenVillage.id());
            nbt.put("lastSeenVillageRef", villageRef);
        }
        McaDataFixers.stampCurrentVersion(entityData);
        nbt.put("entityData", entityData.copy());
        nbt.putBoolean("entityDataSet", entityDataSet);
        nbt.putBoolean("overrideVillageRequirements", overrideVillageRequirements);
        nbt.putString("chatAIPrompt", chatAIPrompt);
        nbt.put("inbox", NbtHelper.fromList(inbox, v -> v.toTag(provider)));
        return nbt;
    }

    public void sendMail(Letter pages) {
        if (Config.getInstance().enableVillagerMailingPlayers) {
            inbox.add(pages);
        }
        setDirty();
    }

    public boolean hasMail() {
        return !inbox.isEmpty();
    }

    public ItemStack getMail() {
        if (hasMail()) {
            Letter letter = inbox.removeFirst();
            ItemStack stack = new ItemStack(ItemsMCA.LETTER, 1);
            stack.set(DataComponentsMCA.BOOK_PAGES, letter.pages());
            setDirty();
            return stack;
        } else {
            return null;
        }
    }

    public void sendLetterOfCondolence(String name, String village) {
        sendLetter(Component.translatable("mca.letter.condolence", getFamilyEntry().getName(), name, village));
    }

    public void sendLetter(Component... lines) {
        sendMail(new Letter("", Arrays.asList(lines)));
        ServerPlayer player = findOnlinePlayer();
        if (player != null) {
            showMailNotification(player);
        }
    }

    public record Letter(String title, List<Component> pages) {
        private static final Codec<List<Component>> PAGES_CODEC = ComponentSerialization.FLAT_CODEC.listOf();

        public Letter(CompoundTag nbt, HolderLookup.Provider registries) {
            this(
                    nbt.getString("title"),
                    Optional.ofNullable(nbt.get("pages"))
                            .flatMap(tag -> PAGES_CODEC
                                    .parse(registries.createSerializationContext(NbtOps.INSTANCE), tag)
                                    .resultOrPartial(MCA.LOGGER::error))
                            .orElse(List.of())
            );
        }

        CompoundTag toTag(HolderLookup.Provider registries) {
            CompoundTag nbt = new CompoundTag();
            nbt.putString("title", title);

            DynamicOps<Tag> dynamicOps = registries.createSerializationContext(NbtOps.INSTANCE);
            ComponentSerialization.FLAT_CODEC.listOf()
                    .encodeStart(dynamicOps, pages).
                    resultOrPartial(MCA.LOGGER::error)
                    .ifPresent(tag -> nbt.put("pages", tag));

            return nbt;
        }
    }

    public boolean isOverrideVillageRequirements() {
        return overrideVillageRequirements;
    }

    public void setOverrideVillageRequirements(boolean overrideVillageRequirements) {
        if (this.overrideVillageRequirements != overrideVillageRequirements) {
            this.overrideVillageRequirements = overrideVillageRequirements;
            setDirty();
        }
    }
}
