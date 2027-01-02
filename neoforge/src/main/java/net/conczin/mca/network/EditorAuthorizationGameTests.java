package net.conczin.mca.network;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.objects.Object2LongArrayMap;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.Personality;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.gametest.GameTestTerrain;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.network.c2s.CallToPlayerMessage;
import net.conczin.mca.network.c2s.GetVillagerRequest;
import net.conczin.mca.network.c2s.InteractionVillagerMessage;
import net.conczin.mca.network.c2s.VillagerEditorSyncRequest;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.resources.BodySkinList;
import net.conczin.mca.resources.ClothingList;
import net.conczin.mca.resources.HairStyleList;
import net.conczin.mca.resources.LayeredHairList;
import net.conczin.mca.resources.SkinVisualIds;
import net.conczin.mca.resources.data.skin.BodySkin;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.server.ServerInteractionManager;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.util.NbtHelper;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class EditorAuthorizationGameTests {
    private EditorAuthorizationGameTests() {
    }

    @GameTest(batch = "mca_procreation_request_expiry", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void expiredProcreationRequestCannotBeAcceptedBeforeCleanup(GameTestHelper helper) throws ReflectiveOperationException {
        ServerPlayer sender = createPlayer(helper, "expiry-sender", new BlockPos(2, 2, 2));
        ServerPlayer spouse = createPlayer(helper, "expiry-spouse", new BlockPos(4, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        helper.getLevel().addNewPlayer(spouse);
        ServerInteractionManager manager = ServerInteractionManager.getInstance();
        Field field = ServerInteractionManager.class.getDeclaredField("procreateMap");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Object2LongArrayMap<Pair<UUID, UUID>> requests = (Object2LongArrayMap<Pair<UUID, UUID>>) field.get(manager);
        var outgoing = Pair.of(sender.getUUID(), spouse.getUUID());
        var incoming = Pair.of(spouse.getUUID(), sender.getUUID());
        var expiredUnrelated = Pair.of(UUID.randomUUID(), UUID.randomUUID());
        var activeUnrelated = Pair.of(UUID.randomUUID(), UUID.randomUUID());
        try {
            PlayerSaveData.get(sender).marry(spouse);
            PlayerSaveData.get(spouse).marry(sender);
            helper.assertTrue(PlayerSaveData.get(sender).getPartner().orElse(null) == spouse,
                    "married spouse must resolve through the live level");
            manager.procreate(sender);
            helper.assertTrue(requests.containsKey(outgoing) && spouse.getInventory().isEmpty(),
                    "a request without a pending spouse request must not immediately deliver a baby");
            requests.removeLong(outgoing);
            long now = System.currentTimeMillis();
            requests.put(incoming, now - 1_000L);
            requests.put(expiredUnrelated, now - 1_000L);
            requests.put(activeUnrelated, now + 60_000L);

            manager.procreate(sender);
            helper.assertTrue(spouse.getInventory().isEmpty(),
                    "an expired request must not produce a baby before cleanup");
            helper.assertTrue(!requests.containsKey(incoming) && !requests.containsKey(expiredUnrelated),
                    "access must prune expired requests");
            helper.assertTrue(requests.containsKey(activeUnrelated), "access must retain unrelated active requests");
            helper.assertTrue(requests.getLong(outgoing) >= now + 10_000L,
                    "the rejected acceptance must create a fresh ten-second request");

            manager.procreate(spouse);
            helper.assertTrue(!requests.containsKey(outgoing), "successful acceptance must consume the fresh request");
            manager.procreate(spouse);
            helper.assertTrue(requests.containsKey(incoming) && !requests.containsKey(outgoing),
                    "the spouse's next command must start a new request in the opposite direction");
            helper.assertTrue(sender.getInventory().getNonEquipmentItems().stream().filter(stack -> stack.getItem() instanceof BabyItem)
                            .mapToInt(ItemStack::getCount).sum() == 1 && spouse.getInventory().isEmpty(),
                    "the accepted request must deliver exactly one baby");
        } finally {
            requests.removeLong(outgoing);
            requests.removeLong(incoming);
            requests.removeLong(expiredUnrelated);
            requests.removeLong(activeUnrelated);
            PlayerSaveData.get(sender).endRelationShip(RelationshipState.SINGLE);
            PlayerSaveData.get(spouse).endRelationShip(RelationshipState.SINGLE);
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
            helper.getLevel().removePlayerImmediately(spouse, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void senderCannotEditAnotherPlayer(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-sender", new BlockPos(2, 2, 2));
        ServerPlayer target = createPlayer(helper, "editor-target", new BlockPos(4, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        helper.getLevel().addNewPlayer(target);
        try {
            helper.assertTrue(helper.getLevel().getEntity(target.getUUID()) == target,
                    "player target was not registered in the test level");
            CompoundTag original = PlayerSaveData.get(target).getEntityData();
            FamilyTreeNode targetFamily = FamilyTree.get(helper.getLevel()).getOrCreate(target);
            UUID originalPartner = targetFamily.partner();

            CompoundTag patch = new CompoundTag();
            patch.putString("CustomName", "Forged name");
            patch.putString("FamilyTreeNewSpouseName", "Forged spouse");
            mca(patch).putInt("EyeHeight", -1);
            new VillagerEditorSyncRequest("sync", target.getUUID(), patch).handleServer(sender);

            helper.assertTrue(PlayerSaveData.get(target).getEntityData().equals(original),
                    "unauthorized sender changed another player's saved editor data");
            helper.assertTrue(Objects.equals(targetFamily.partner(), originalPartner),
                    "unauthorized sender changed another player's partner");
        } finally {
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
            helper.getLevel().removePlayerImmediately(target, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void operatorCanEditAnotherPlayer(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-operator", new BlockPos(2, 2, 2), 2);
        ServerPlayer target = createPlayer(helper, "editor-op-target", new BlockPos(4, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        helper.getLevel().addNewPlayer(target);
        try {
            CompoundTag patch = new CompoundTag();
            patch.putString("CustomName", "Edited by operator");
            mca(patch).putInt("EyeHeight", 1);
            new VillagerEditorSyncRequest("sync", target.getUUID(), patch).handleServer(sender);

            helper.assertTrue("Edited by operator".equals(PlayerSaveData.get(target).getEntityData().getString("CustomName").orElse("")),
                    "an operator should be able to edit another player's name without an editor item");
            helper.assertTrue(mca(PlayerSaveData.get(target).getEntityData()).getIntOr("EyeHeight", 0) == 1,
                    "an operator should be able to edit another player's cosmetic eye height");
        } finally {
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
            helper.getLevel().removePlayerImmediately(target, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void manualAppearanceIgnoresGenderButRejectsUnknownIds(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "appearance-editor", new BlockPos(2, 2, 2), 2);
        helper.getLevel().addNewPlayer(sender);
        String skin = "mca:skins/skin/female/0.png";
        String eye = "mca:skins/face/normal/female/0.png";
        String clothes = "mca:skins/clothing/normal/female/none/0.png";
        String styleId = "mca:gametest/female_style";
        String base = "mca:skins/layered_hair/base/1.png";
        HairStyleList styles = HairStyleList.getInstance();
        HairStyle previousStyle = styles.styles.put(styleId, new HairStyle(styleId, Gender.FEMALE, 1.0F, base, "", "", "", ""));
        try {
            helper.assertTrue(SkinVisualIds.isBodySkin(skin, Gender.FEMALE) && !SkinVisualIds.isBodySkin(skin, Gender.MALE),
                    "Fixture must use a female-only body skin");
            helper.assertTrue(SkinVisualIds.isClothing(clothes, Gender.FEMALE) && !SkinVisualIds.isClothing(clothes, Gender.MALE),
                    "Fixture must use female-only clothing");
            helper.assertTrue(SkinVisualIds.isHairStyle(styleId, Gender.FEMALE) && !SkinVisualIds.isHairStyle(styleId, Gender.MALE),
                    "Fixture must use a female-only hairstyle");
            PlayerSaveData save = PlayerSaveData.get(sender);
            CompoundTag initial = save.getEntityData();
            mca(initial).putInt("Gender", Gender.MALE.getId());
            mca(initial).putString("Skin", "mca:skins/skin/male/0.png");
            mca(initial).putString("EyeTexture", "mca:skins/face/normal/male/0.png");
            mca(initial).putString("Clothes", "mca:skins/clothing/normal/male/none/0.png");
            mca(initial).remove("EyeHeight");
            save.setEntityData(initial);
            helper.assertTrue(Objects.requireNonNull(VillagerLike.toVillager(save)).getEyeHeightOffset() == 0,
                    "Legacy player appearance must use normal eye height");

            CompoundTag patch = new CompoundTag();
            mca(patch).putString("Skin", skin);
            mca(patch).putString("EyeTexture", eye);
            mca(patch).putInt("EyeHeight", -1);
            mca(patch).putString("Clothes", clothes);
            mca(patch).putString("HairStyle", styleId);
            mca(patch).putString("HairBase", base);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), patch).handleServer(sender);

            CompoundTag edited = mca(save.getEntityData());
            helper.assertTrue(edited.getIntOr("Gender", -1) == Gender.MALE.getId(), "Manual appearance must not change gender");
            helper.assertTrue(skin.equals(edited.getString("Skin").orElse("")), "Manual female skin should persist on a male target");
            helper.assertTrue(eye.equals(edited.getString("EyeTexture").orElse("")), "Manual female eyes should persist on a male target");
            helper.assertTrue(edited.getIntOr("EyeHeight", 0) == -1, "Manual eye height should persist");
            helper.assertTrue(Objects.requireNonNull(VillagerLike.toVillager(save)).getEyeHeightOffset() == -1,
                    "Player appearance must retain the edited height when reconstructed");
            helper.assertTrue(clothes.equals(edited.getString("Clothes").orElse("")), "Manual female clothing should persist on a male target");
            helper.assertTrue(styleId.equals(edited.getString("HairStyle").orElse("")), "Manual female hairstyle should persist on a male target");
            helper.assertTrue(base.equals(edited.getString("HairBase").orElse("")), "Manual hair base should persist");

            CompoundTag invalid = new CompoundTag();
            mca(invalid).putString("Skin", "mca:gametest/unknown_skin");
            mca(invalid).putString("EyeTexture", "mca:skins/face/normal/gametest_unknown.png");
            mca(invalid).putInt("EyeHeight", 2);
            mca(invalid).putString("Clothes", "mca:gametest/unknown_clothes");
            mca(invalid).putString("HairStyle", "mca:gametest/unknown_style");
            mca(invalid).putString("HairBase", "mca:skins/layered_hair/bangs/1.png");
            new VillagerEditorSyncRequest("sync", sender.getUUID(), invalid).handleServer(sender);
            CompoundTag afterInvalid = mca(save.getEntityData());
            helper.assertTrue(skin.equals(afterInvalid.getString("Skin").orElse("")), "Unknown skin must not replace valid selection");
            helper.assertTrue(eye.equals(afterInvalid.getString("EyeTexture").orElse("")), "Unknown eyes must not replace valid selection");
            helper.assertTrue(afterInvalid.getIntOr("EyeHeight", 0) == -1, "Out-of-range eye height must retain the valid choice");
            CompoundTag malformedHeight = new CompoundTag();
            mca(malformedHeight).putString("EyeHeight", "lower");
            new VillagerEditorSyncRequest("sync", sender.getUUID(), malformedHeight).handleServer(sender);
            helper.assertTrue(mca(save.getEntityData()).getIntOr("EyeHeight", 0) == -1,
                    "Non-integer eye height must retain the valid choice");
            helper.assertTrue(clothes.equals(afterInvalid.getString("Clothes").orElse("")), "Unknown clothing must not replace valid selection");
            helper.assertTrue(styleId.equals(afterInvalid.getString("HairStyle").orElse("")), "Unknown hairstyle must not replace valid selection");
            helper.assertTrue(base.equals(afterInvalid.getString("HairBase").orElse("")), "Hair bangs must not replace a valid base");
        } finally {
            if (previousStyle == null) {
                styles.styles.remove(styleId);
            } else {
                styles.styles.put(styleId, previousStyle);
            }
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void villagerMenuActionsStopBeyondTwentyFiveBlocks(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "menu-range", new BlockPos(2, 2, 2));
        VillagerEntityMCA villager = spawnVillager(helper, new BlockPos(5, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        try {
            villager.setPos(sender.position().add(25, 0, 0));
            new InteractionVillagerMessage("stay", villager.getUUID()).handleServer(sender);
            helper.assertTrue(villager.getVillagerBrain().getMoveState() == MoveState.STAY,
                    "a villager menu action should work exactly 25 blocks away");

            villager.setPos(sender.position().add(26, 0, 0));
            new InteractionVillagerMessage("move", villager.getUUID()).handleServer(sender);
            helper.assertTrue(villager.getVillagerBrain().getMoveState() == MoveState.STAY,
                    "a villager menu action should be rejected beyond 25 blocks");
        } finally {
            villager.discard();
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void itemlessSenderCannotEditNearbyVillager(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-itemless", new BlockPos(2, 2, 2));
        VillagerEntityMCA target = spawnVillager(helper, new BlockPos(4, 2, 2));
        try {
            target.setCustomName(Component.literal("Original name"));
            CompoundTag patch = new CompoundTag();
            patch.putString("CustomName", "Forged name");

            new VillagerEditorSyncRequest("sync", target.getUUID(), patch).handleServer(sender);

            helper.assertTrue("Original name".equals(target.getCustomName().getString()),
                    "sender changed a villager without holding the editor item");
        } finally {
            target.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void mixedLimitedPatchDoesNotPartiallyApply(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-limited", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        try {
            Config.getInstance().allowLimitedPlayerEditor = true;
            Config.getInstance().allowFullPlayerEditor = false;
            helper.assertTrue(!sender.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER),
                    "limited-editor fixture must be a non-operator");
            CompoundTag original = PlayerSaveData.get(sender).getEntityData();

            CompoundTag patch = new CompoundTag();
            patch.putString("CustomName", "Legal field");
            mca(patch).putInt("Gender", mca(original).getInt("Gender").orElse(0) == 1 ? 0 : 1);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), patch).handleServer(sender);

            helper.assertTrue(PlayerSaveData.get(sender).getEntityData().equals(original),
                    "limited editor partially accepted a mixed allowed/forbidden patch");
        } finally {
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            Config.getInstance().allowFullPlayerEditor = originalFull;
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void reassigningSpousesDetachesBothFormerPartners(GameTestHelper helper) {
        var editor = createPlayer(helper, "spouse-editor", new BlockPos(2, 2, 2));
        editor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.VILLAGER_EDITOR));
        var a = spawnVillager(helper, new BlockPos(3, 2, 2));
        var b = spawnVillager(helper, new BlockPos(4, 2, 2));
        var c = spawnVillager(helper, new BlockPos(5, 2, 2));
        var d = spawnVillager(helper, new BlockPos(6, 2, 2));
        try {
            a.getRelationships().marry(b);
            b.getRelationships().marry(a);
            c.getRelationships().marry(d);
            d.getRelationships().marry(c);
            setEditorSpouse(editor, a, c.getUUID().toString());
            helper.assertTrue(a.getRelationships().getPartnerUUID().filter(c.getUUID()::equals).isPresent()
                            && c.getRelationships().getPartnerUUID().filter(a.getUUID()::equals).isPresent(),
                    "authorized editor must establish the new reciprocal marriage");
            helper.assertTrue(b.getRelationships().getRelationshipState() == RelationshipState.SINGLE
                            && d.getRelationships().getRelationshipState() == RelationshipState.SINGLE,
                    "both displaced spouses must be single after a two-couple reassignment");
            setEditorSpouse(editor, b, "");
            helper.assertTrue(a.getRelationships().getPartnerUUID().filter(c.getUUID()::equals).isPresent()
                            && c.getRelationships().getPartnerUUID().filter(a.getUUID()::equals).isPresent(),
                    "editing a displaced spouse must not undo the new marriage");
        } finally {
            for (var villager : List.of(a, b, c, d)) villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void clearingStaleSpouseLinkLeavesCurrentMarriageAlone(GameTestHelper helper) {
        var editor = createPlayer(helper, "old-link-editor", new BlockPos(2, 2, 2));
        editor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.VILLAGER_EDITOR));
        var stale = spawnVillager(helper, new BlockPos(3, 2, 2));
        var current = spawnVillager(helper, new BlockPos(4, 2, 2));
        var spouse = spawnVillager(helper, new BlockPos(5, 2, 2));
        try {
            current.getRelationships().marry(spouse);
            spouse.getRelationships().marry(current);
            // An older tree can contain this one-way relation as well as the intact current pair.
            stale.getRelationships().getFamilyEntry().updatePartner(current.getRelationships().getFamilyEntry());
            setEditorSpouse(editor, stale, "");
            helper.assertTrue(stale.getRelationships().getRelationshipState() == RelationshipState.SINGLE,
                    "editor must clear the stale record");
            helper.assertTrue(current.getRelationships().getPartnerUUID().filter(spouse.getUUID()::equals).isPresent()
                            && spouse.getRelationships().getPartnerUUID().filter(current.getUUID()::equals).isPresent(),
                    "clearing a stale relationship must leave both ends of the current marriage intact");
        } finally {
            for (var villager : List.of(stale, current, spouse)) villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void editingWidowsNewMarriageLeavesDeceasedHistoryAlone(GameTestHelper helper) {
        var editor = createPlayer(helper, "widow-editor", new BlockPos(2, 2, 2));
        editor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.VILLAGER_EDITOR));
        var deceased = spawnVillager(helper, new BlockPos(3, 2, 2));
        var survivor = spawnVillager(helper, new BlockPos(4, 2, 2));
        var next = spawnVillager(helper, new BlockPos(5, 2, 2));
        deceased.getRelationships().marry(survivor);
        survivor.getRelationships().marry(deceased);
        deceased.getRelationships().onDeath(helper.getLevel().damageSources().generic());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(deceased.getRelationships().getFamilyEntry().isDeceased(), "waiting for queued death finalization"))
                .thenExecute(() -> {
                    try {
                        setEditorSpouse(editor, survivor, next.getUUID().toString());
                        var history = deceased.getRelationships().getFamilyEntry();
                        helper.assertTrue(history.getRelationshipState() == RelationshipState.WIDOW
                                        && history.partner().equals(survivor.getUUID()), "remarriage must not erase a deceased spouse's history");
                        deceased.getRelationships().onResurrection();
                        helper.assertTrue(history.activePartner().isEmpty()
                                        && survivor.getRelationships().getPartnerUUID().filter(next.getUUID()::equals).isPresent()
                                        && next.getRelationships().getPartnerUUID().filter(survivor.getUUID()::equals).isPresent(),
                                "resurrection must not reclaim a remarried spouse");
                    } finally {
                        for (var villager : List.of(deceased, survivor, next)) villager.discard();
                    }
                }).thenSucceed();
    }

    private static void setEditorSpouse(ServerPlayer editor, VillagerEntityMCA target, String spouse) {
        CompoundTag patch = new CompoundTag();
        patch.putString("FamilyTreeNewSpouseName", spouse);
        new VillagerEditorSyncRequest("sync", target.getUUID(), patch).handleServer(editor);
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void nearbyEditorItemRetainsFamilyEdit(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-held", new BlockPos(2, 2, 2));
        sender.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.VILLAGER_EDITOR));
        VillagerEntityMCA target = spawnVillager(helper, new BlockPos(4, 2, 2));
        List<ChunkPos> ownedChunks = new ArrayList<>();
        ChunkPos distantChunk = ChunkPos.containing(helper.absolutePos(new BlockPos(22, 2, 2)));
        GameTestTerrain.ensureEntityTickingChunks(helper, distantChunk, distantChunk, ownedChunks);
        VillagerEntityMCA distantTarget = spawnVillager(helper, new BlockPos(22, 2, 2));
        try {
            FamilyTreeNode family = target.getRelationships().getFamilyEntry();
            UUID originalPartner = family.partner();

            CompoundTag patch = new CompoundTag();
            patch.putString("FamilyTreeNewSpouseName", "Editor Partner");
            patch.putString("CustomName", "Legal edit");
            new VillagerEditorSyncRequest("sync", target.getUUID(), patch).handleServer(sender);

            helper.assertTrue(!Objects.equals(originalPartner, family.partner()),
                    "nearby editor-item user could not change villager family relationships");
            helper.assertTrue("Legal edit".equals(target.getCustomName().getString()),
                    "nearby editor-item user could not apply another legal full-editor field");

            helper.assertTrue(sender.distanceToSqr(distantTarget) > 64.0D,
                    "distant villager fixture must be > 8 blocks away");
            helper.assertTrue(helper.getLevel().getEntity(distantTarget.getUUID()) == distantTarget,
                    "distant editor target must be registered in the level's entity lookup");
            helper.assertTrue(helper.getLevel().isPositionEntityTicking(distantTarget.blockPosition()),
                    "distant editor target must be inside an entity-ticking chunk");
            CompoundTag distantPatch = new CompoundTag();
            distantPatch.putString("CustomName", "Distant editor edit");
            new VillagerEditorSyncRequest("sync", distantTarget.getUUID(), distantPatch).handleServer(sender);
            helper.assertTrue("Distant editor edit".equals(distantTarget.getCustomName().getString()),
                    "holding ItemsMCA.VILLAGER_EDITOR must authorize editing villagers > 8 blocks away");
        } finally {
            target.discard();
            distantTarget.discard();
            ownedChunks.forEach(chunk -> helper.getLevel().setChunkForced(chunk.x(), chunk.z(), false));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void acceptedPlayerNameEditUpdatesVanillaCustomNameAndReset(GameTestHelper helper) {
        ServerPlayer player = createPlayer(helper, "actual-name-editor", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(player);
        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        try {
            Config.getInstance().allowLimitedPlayerEditor = true;
            Config.getInstance().allowFullPlayerEditor = false;
            PlayerSaveData save = PlayerSaveData.get(player);
            Component chosen = Component.literal("Arturo");
            String account = player.getName().getString();
            String display = player.getDisplayName().getString();
            CompoundTag patch = new CompoundTag();
            patch.put("CustomName", ComponentSerialization.CODEC.encodeStart(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), chosen).getOrThrow());
            new VillagerEditorSyncRequest("sync", player.getUUID(), patch).handleServer(player);

            helper.assertTrue(patch.get("CustomName").equals(save.getEntityData().get("CustomName")),
                    "authorized name must be saved in MCA player data");
            helper.assertTrue("Arturo".equals(save.getFamilyEntry().getName()), "family tree must have the approved name");
            helper.assertTrue(chosen.equals(player.getCustomName()), "approved rename must update the actual vanilla player CustomName");
            helper.assertTrue(account.equals(player.getName().getString()) && display.equals(player.getDisplayName().getString()),
                    "MCA character name must not change vanilla account or display name");

            Config.getInstance().allowLimitedPlayerEditor = false;
            patch.putString("CustomName", "\"Rejected\"");
            new VillagerEditorSyncRequest("sync", player.getUUID(), patch).handleServer(player);
            helper.assertTrue(chosen.equals(player.getCustomName()) && "Arturo".equals(save.getFamilyEntry().getName()),
                    "denied changes must not affect player CustomName or family tree");

            Config.getInstance().allowLimitedPlayerEditor = true;
            patch.putString("CustomName", "");
            new VillagerEditorSyncRequest("sync", player.getUUID(), patch).handleServer(player);
            helper.assertTrue(!save.getEntityData().contains("CustomName") && player.getCustomName() == null,
                    "explicit reset must clear both MCA and actual vanilla custom names");
            helper.assertTrue(account.equals(save.getFamilyEntry().getName()), "reset must restore the family name to the account username");
        } finally {
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            Config.getInstance().allowFullPlayerEditor = originalFull;
            helper.getLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void loginRestoresSavedPlayerCustomNameWithoutHitboxScaling(GameTestHelper helper) {
        assertSavedPlayerNameRestored(helper, true);
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void respawnRestoresSavedPlayerCustomNameWithoutHitboxScaling(GameTestHelper helper) {
        assertSavedPlayerNameRestored(helper, false);
    }

    private static void assertSavedPlayerNameRestored(GameTestHelper helper, boolean joining) {
        ServerPlayer player = createPlayer(helper, joining ? "name-join" : "name-respawn", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(player);
        boolean originalScaling = Config.getInstance().scalePlayerHitboxWithSizeAndWidth;
        try {
            Config.getInstance().scalePlayerHitboxWithSizeAndWidth = false;
            PlayerSaveData save = PlayerSaveData.get(player);
            CompoundTag stored = save.getEntityData();
            Component name = Component.literal("Arturo");
            stored.put("CustomName", ComponentSerialization.CODEC.encodeStart(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), name).getOrThrow());
            save.setEntityData(stored);
            save.setEntityDataSet(true);
            // Model a new player entity which has not yet received its MCA identity.
            player.setCustomName(null);
            if (joining) {
                ServerInteractionManager.getInstance().onPlayerJoin(player);
            } else {
                ServerInteractionManager.getInstance().onPlayerRespawn(player);
            }
            helper.assertTrue(name.equals(player.getCustomName()),
                    "MCA must restore the saved name on " + (joining ? "login" : "respawn") + " even when hitbox scaling is disabled");
        } finally {
            Config.getInstance().scalePlayerHitboxWithSizeAndWidth = originalScaling;
            helper.getLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void playerWithoutMcaNameRetainsExistingVanillaCustomName(GameTestHelper helper) {
        ServerPlayer player = createPlayer(helper, "no-mca-name", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(player);
        boolean originalScaling = Config.getInstance().scalePlayerHitboxWithSizeAndWidth;
        try {
            Config.getInstance().scalePlayerHitboxWithSizeAndWidth = false;
            PlayerSaveData save = PlayerSaveData.get(player);
            CompoundTag stored = save.getEntityData();
            stored.remove("CustomName");
            save.setEntityData(stored);
            save.setEntityDataSet(true);
            Component externalName = Component.literal("External custom name");
            player.setCustomName(externalName);
            ServerInteractionManager.getInstance().onPlayerJoin(player);
            helper.assertTrue(externalName.equals(player.getCustomName()), "join without an MCA name must not erase a vanilla name owned elsewhere");
            ServerInteractionManager.getInstance().onPlayerRespawn(player);
            helper.assertTrue(externalName.equals(player.getCustomName()), "respawn without an MCA name must not erase a vanilla name owned elsewhere");
        } finally {
            Config.getInstance().scalePlayerHitboxWithSizeAndWidth = originalScaling;
            helper.getLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void limitedSelfEditorRetainsNameEdit(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "editor-self", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(sender);
        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        try {
            Config.getInstance().allowLimitedPlayerEditor = true;
            Config.getInstance().allowFullPlayerEditor = false;
            PlayerSaveData save = PlayerSaveData.get(sender);
            CompoundTag legacy = save.getEntityData();
            mca(legacy).remove("EyeHeight");
            save.setEntityData(legacy);
            CompoundTag patch = new CompoundTag();
            patch.putString("CustomName", "Legal own name");
            mca(patch).putInt("EyeHeight", 0);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), patch).handleServer(sender);

            helper.assertTrue("Legal own name".equals(save.getEntityData().getString("CustomName").orElse("")),
                    "limited self editor was denied legal name field with legacy eye height echo");
            patch.putString("CustomName", "Rejected name");
            mca(patch).putInt("EyeHeight", -1);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), patch).handleServer(sender);
            helper.assertTrue("Legal own name".equals(save.getEntityData().getString("CustomName").orElse(""))
                            && mca(save.getEntityData()).getIntOr("EyeHeight", 0) == 0,
                    "limited self editor accepted a forbidden eye height change");
        } finally {
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            Config.getInstance().allowFullPlayerEditor = originalFull;
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void nonOpDestinySessionCanCustomizeAndMarkEntityDataSet(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "destiny-self", new BlockPos(2, 2, 2));
        VillagerEntityMCA bystander = spawnVillager(helper, new BlockPos(5, 2, 2));
        String bystanderName = "DestinyBystander-" + UUID.randomUUID();
        bystander.setCustomName(Component.literal(bystanderName));
        bystander.getRelationships().getFamilyEntry().setName(bystanderName);
        helper.getLevel().addNewPlayer(sender);

        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        boolean originalBody = Config.getInstance().allowBodyCustomizationInDestiny;
        boolean originalTraits = Config.getInstance().allowTraitCustomizationInDestiny;
        try {
            Config.getInstance().allowFullPlayerEditor = false;
            Config.getInstance().allowLimitedPlayerEditor = true;
            Config.getInstance().allowBodyCustomizationInDestiny = true;
            Config.getInstance().allowTraitCustomizationInDestiny = true;

            PlayerSaveData saveData = PlayerSaveData.get(sender);
            CompoundTag seeded = saveData.getEntityData();
            seeded.putBoolean("VillagerDataFinalized", true);
            saveData.setEntityData(seeded);
            saveData.setEntityDataSet(false);

            ServerInteractionManager.launchDestiny(sender);
            helper.assertTrue(ServerInteractionManager.getInstance().hasActiveDestinySession(sender),
                    "launchDestiny must register an active Destiny session");

            Gender nextGender = Gender.byId(mca(seeded).getInt("Gender").orElse(0)) == Gender.FEMALE ? Gender.MALE : Gender.FEMALE;
            String nextHairBase = pickDifferentHairBase(nextGender, mca(seeded).getString("HairBase").orElse(""));
            String nextClothes = pickDifferentClothes(nextGender, mca(seeded).getString("Clothes").orElse(""));
            String nextSkin = pickBodySkin(nextGender, mca(seeded).getString("Skin").orElse(""));

            CompoundTag genderPatch = VillagerEditorSyncRequest.createEditorPatch(saveData.getEntityData());
            mca(genderPatch).putInt("Gender", nextGender.getId());
            if (!nextSkin.isEmpty()) {
                mca(genderPatch).putString("Skin", nextSkin);
            }
            mca(genderPatch).putString("Clothes", nextClothes);
            genderPatch.putString("FamilyTreeNewSpouseName", bystanderName);
            new VillagerEditorSyncRequest("gender", sender.getUUID(), genderPatch).handleServer(sender);

            CompoundTag syncPatch = VillagerEditorSyncRequest.createEditorPatch(saveData.getEntityData());
            mca(syncPatch).putString("HairBase", nextHairBase);
            mca(syncPatch).putString("Clothes", nextClothes);
            syncPatch.putString("FamilyTreeNewSpouseName", bystanderName);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), syncPatch).handleServer(sender);

            CompoundTag updated = saveData.getEntityData();
            helper.assertTrue(saveData.isEntityDataSet(),
                    "active Destiny session sync must mark entityDataSet=true");
            helper.assertTrue(mca(updated).getInt("Gender").orElse(0) == nextGender.getId(),
                    "Destiny session should update Gender");
            helper.assertTrue(nextHairBase.equals(mca(updated).getString("HairBase").orElse("")),
                    "Destiny session should update HairBase");
            helper.assertTrue(nextClothes.equals(mca(updated).getString("Clothes").orElse("")),
                    "Destiny session should update Clothes");
            helper.assertTrue(!FamilyTreeNode.isValid(FamilyTree.get(helper.getLevel()).getOrCreate(sender).partner()),
                    "Destiny session must ignore injected FamilyTreeNewSpouseName");
            helper.assertTrue(!FamilyTreeNode.isValid(bystander.getRelationships().getFamilyEntry().partner()),
                    "Destiny session must not marry bystander villager");
        } finally {
            ServerInteractionManager.getInstance().clearDestinySession(sender.getUUID());
            Config.getInstance().allowFullPlayerEditor = originalFull;
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            Config.getInstance().allowBodyCustomizationInDestiny = originalBody;
            Config.getInstance().allowTraitCustomizationInDestiny = originalTraits;
            bystander.discard();
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void nonOpCombAndNeedleWorkOnSelfAndNearbyVillagerOnlyForOwnedKeys(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "comb-needle-user", new BlockPos(2, 2, 2));
        VillagerEntityMCA nearbyVillager = spawnVillager(helper, new BlockPos(5, 2, 2));
        List<ChunkPos> ownedChunks = new ArrayList<>();
        ChunkPos at25 = ChunkPos.containing(BlockPos.containing(sender.position().add(25, 0, 0)));
        ChunkPos at26 = ChunkPos.containing(BlockPos.containing(sender.position().add(26, 0, 0)));
        GameTestTerrain.ensureEntityTickingChunks(helper, at25, at26, ownedChunks);
        VillagerEntityMCA farVillager = spawnVillager(helper, new BlockPos(14, 2, 2));
        helper.getLevel().addNewPlayer(sender);

        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        try {
            Config.getInstance().allowFullPlayerEditor = false;
            Config.getInstance().allowLimitedPlayerEditor = true;

            PlayerSaveData selfSave = PlayerSaveData.get(sender);
            CompoundTag selfSeeded = selfSave.getEntityData();
            selfSeeded.putBoolean("VillagerDataFinalized", true);
            selfSave.setEntityData(selfSeeded);

            // A comb can change hair on self and on villagers within range.
            sender.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.COMB));

            Gender selfGender = Gender.byId(mca(selfSave.getEntityData()).getInt("Gender").orElse(0));
            String selfNewHair = pickDifferentHairBase(selfGender, mca(selfSave.getEntityData()).getString("HairBase").orElse(""));
            CompoundTag selfCombPatch = VillagerEditorSyncRequest.createEditorPatch(selfSave.getEntityData());
            mca(selfCombPatch).putString("HairBase", selfNewHair);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), selfCombPatch).handleServer(sender);
            helper.assertTrue(selfNewHair.equals(mca(selfSave.getEntityData()).getString("HairBase").orElse("")),
                    "Comb should allow changing HairBase on self");

            String selfOriginalClothes = mca(selfSave.getEntityData()).getString("Clothes").orElse("");
            CompoundTag selfForbiddenClothesPatch = VillagerEditorSyncRequest.createEditorPatch(selfSave.getEntityData());
            mca(selfForbiddenClothesPatch).putString("Clothes", pickDifferentClothes(selfGender, selfOriginalClothes));
            new VillagerEditorSyncRequest("sync", sender.getUUID(), selfForbiddenClothesPatch).handleServer(sender);
            helper.assertTrue(selfOriginalClothes.equals(mca(selfSave.getEntityData()).getString("Clothes").orElse("")),
                    "Comb must reject Clothes changes");

            Gender nearbyGender = nearbyVillager.getGenetics().getGender();
            String nearbyNewHair = pickDifferentHairBase(nearbyGender, nearbyVillager.getLayeredHair(LayeredHair.Category.BASE));
            CompoundTag nearbyCombPatch = VillagerEditorSyncRequest.createEditorPatch(
                    Objects.requireNonNull(GetVillagerRequest.getVillagerData(nearbyVillager)));
            mca(nearbyCombPatch).putString("HairBase", nearbyNewHair);
            new VillagerEditorSyncRequest("sync", nearbyVillager.getUUID(), nearbyCombPatch).handleServer(sender);
            helper.assertTrue(nearbyNewHair.equals(nearbyVillager.getLayeredHair(LayeredHair.Category.BASE)),
                    "Comb should allow changing HairBase on villager 3 blocks away");

            farVillager.setPos(sender.position().add(25, 0, 0));
            helper.assertTrue(helper.getLevel().getEntity(farVillager.getUUID()) == farVillager,
                    "25-block comb target must be registered in the level's entity lookup");
            helper.assertTrue(helper.getLevel().isPositionEntityTicking(farVillager.blockPosition()),
                    "25-block comb target must be inside an entity-ticking chunk");
            String farOriginalHair = farVillager.getLayeredHair(LayeredHair.Category.BASE);
            String farNewHair = pickDifferentHairBase(farVillager.getGenetics().getGender(), farOriginalHair);
            CompoundTag farCombPatch = VillagerEditorSyncRequest.createEditorPatch(
                    Objects.requireNonNull(GetVillagerRequest.getVillagerData(farVillager)));
            mca(farCombPatch).putString("HairBase", farNewHair);
            new VillagerEditorSyncRequest("sync", farVillager.getUUID(), farCombPatch).handleServer(sender);
            helper.assertTrue(farNewHair.equals(farVillager.getLayeredHair(LayeredHair.Category.BASE)),
                    "Comb should allow changing hair exactly 25 blocks away");

            farVillager.setPos(sender.position().add(26, 0, 0));
            mca(farCombPatch).putString("HairBase", pickDifferentHairBase(farVillager.getGenetics().getGender(), farNewHair));
            new VillagerEditorSyncRequest("sync", farVillager.getUUID(), farCombPatch).handleServer(sender);
            helper.assertTrue(farNewHair.equals(farVillager.getLayeredHair(LayeredHair.Category.BASE)),
                    "Comb must reject a villager beyond 25 blocks");

            // 2. Holding NEEDLE_AND_THREAD: Clothes allowed; HairBase & Gender rejected.
            sender.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.NEEDLE_AND_THREAD));

            String nearbyNewClothes = pickDifferentClothes(nearbyGender, nearbyVillager.getClothes());
            CompoundTag nearbyNeedlePatch = VillagerEditorSyncRequest.createEditorPatch(
                    Objects.requireNonNull(GetVillagerRequest.getVillagerData(nearbyVillager)));
            mca(nearbyNeedlePatch).putString("Clothes", nearbyNewClothes);
            new VillagerEditorSyncRequest("sync", nearbyVillager.getUUID(), nearbyNeedlePatch).handleServer(sender);
            helper.assertTrue(nearbyNewClothes.equals(nearbyVillager.getClothes()),
                    "Needle and Thread should allow changing Clothes on nearby villager");

            CompoundTag needleHairReject = VillagerEditorSyncRequest.createEditorPatch(selfSave.getEntityData());
            mca(needleHairReject).putString("HairBase", pickDifferentHairBase(selfGender, mca(selfSave.getEntityData()).getString("HairBase").orElse("")));
            new VillagerEditorSyncRequest("sync", sender.getUUID(), needleHairReject).handleServer(sender);
            helper.assertTrue(selfNewHair.equals(mca(selfSave.getEntityData()).getString("HairBase").orElse("")),
                    "Needle and Thread must reject HairBase changes");

            int originalGenderId = mca(selfSave.getEntityData()).getInt("Gender").orElse(0);
            CompoundTag needleGenderReject = VillagerEditorSyncRequest.createEditorPatch(selfSave.getEntityData());
            mca(needleGenderReject).putInt("Gender", selfGender == Gender.FEMALE ? Gender.MALE.getId() : Gender.FEMALE.getId());
            new VillagerEditorSyncRequest("sync", sender.getUUID(), needleGenderReject).handleServer(sender);
            helper.assertTrue(mca(selfSave.getEntityData()).getInt("Gender").orElse(0) == originalGenderId,
                    "Needle and Thread must reject Gender changes");
        } finally {
            Config.getInstance().allowFullPlayerEditor = originalFull;
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            nearbyVillager.discard();
            farVillager.discard();
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
            ownedChunks.forEach(chunk -> helper.getLevel().setChunkForced(chunk.x(), chunk.z(), false));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void limitedSelfEditorAllowsEchoedVillagerDataFinalizedAndBlocksFamilyHijack(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "limited-echo-self", new BlockPos(2, 2, 2));
        VillagerEntityMCA targetVillager = spawnVillager(helper, new BlockPos(12, 2, 2));
        String villagerName = "UnrelatedVillager-" + UUID.randomUUID();
        targetVillager.setCustomName(Component.literal(villagerName));
        targetVillager.getRelationships().getFamilyEntry().setName(villagerName);
        Vec3 villagerInitialPos = targetVillager.position();
        helper.getLevel().addNewPlayer(sender);

        boolean originalLimited = Config.getInstance().allowLimitedPlayerEditor;
        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        try {
            PlayerSaveData saveData = PlayerSaveData.get(sender);
            CompoundTag seeded = saveData.getEntityData();
            seeded.putBoolean("VillagerDataFinalized", true);
            saveData.setEntityData(seeded);

            // 1. Limited self-editor allows echoed VillagerDataFinalized: true with CustomName edit.
            Config.getInstance().allowLimitedPlayerEditor = true;
            Config.getInstance().allowFullPlayerEditor = false;

            CompoundTag limitedPatch = VillagerEditorSyncRequest.createEditorPatch(saveData.getEntityData().copy());
            limitedPatch.putBoolean("VillagerDataFinalized", true);
            limitedPatch.putString("CustomName", "Echoed Finalized Name");
            new VillagerEditorSyncRequest("sync", sender.getUUID(), limitedPatch).handleServer(sender);

            helper.assertTrue("Echoed Finalized Name".equals(saveData.getEntityData().getString("CustomName").orElse("")),
                    "limited self editor should accept echoed VillagerDataFinalized when CustomName changes");

            // 2. Full player self-editor cannot link spouse via FamilyTreeNewSpouseName or authorize CallToPlayerMessage.
            Config.getInstance().allowFullPlayerEditor = true;
            CompoundTag hijackPatch = VillagerEditorSyncRequest.createEditorPatch(saveData.getEntityData().copy());
            hijackPatch.putString("FamilyTreeNewSpouseName", villagerName);
            new VillagerEditorSyncRequest("sync", sender.getUUID(), hijackPatch).handleServer(sender);

            helper.assertTrue(!FamilyTreeNode.isValid(FamilyTree.get(helper.getLevel()).getOrCreate(sender).partner()),
                    "allowFullPlayerEditor self-edit must not link villager via FamilyTreeNewSpouseName");
            helper.assertTrue(!saveData.getCallableFamilyIds().contains(targetVillager.getUUID()),
                    "hijacked villager must not appear in callable family IDs");

            sender.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.WHISTLE));
            new CallToPlayerMessage(targetVillager.getUUID()).handleServer(sender);
            helper.assertTrue(targetVillager.position().equals(villagerInitialPos),
                    "unlinked villager must not be teleported by CallToPlayerMessage");
        } finally {
            Config.getInstance().allowLimitedPlayerEditor = originalLimited;
            Config.getInstance().allowFullPlayerEditor = originalFull;
            targetVillager.discard();
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void combSucceedsAfterVillagerAgeTicksWithoutRollingBackAgeAndRejectsNonHairKeys(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "comb-drift-user", new BlockPos(2, 2, 2));
        VillagerEntityMCA childVillager = spawnVillager(helper, new BlockPos(5, 2, 2));
        helper.getLevel().addNewPlayer(sender);

        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        try {
            Config.getInstance().allowFullPlayerEditor = false;
            sender.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ItemsMCA.COMB));

            // Capture t=0 client snapshot while villager is a growing child.
            childVillager.setAge(-12000);
            childVillager.getVillagerBrain().modifyMoodValue(2);
            CompoundTag clientSnapshot = VillagerEditorSyncRequest.createEditorPatch(
                    Objects.requireNonNull(GetVillagerRequest.getVillagerData(childVillager))
            );

            // Simulate server ticks advancing Age and Mood while CombScreen is open on the client.
            childVillager.setAge(-11920);
            childVillager.getVillagerBrain().modifyMoodValue(5);
            int tickedMood = childVillager.getVillagerBrain().getMoodValue();

            Gender gender = childVillager.getGenetics().getGender();
            String nextHair = pickDifferentHairBase(gender, childVillager.getLayeredHair(LayeredHair.Category.BASE));
            CompoundTag combPatch = clientSnapshot.copy();
            mca(combPatch).putString("HairBase", nextHair);
            new VillagerEditorSyncRequest("sync", childVillager.getUUID(), combPatch).handleServer(sender);

            helper.assertTrue(nextHair.equals(childVillager.getLayeredHair(LayeredHair.Category.BASE)),
                    "Comb edit must succeed even when villager Age/Mood ticked after client snapshot; expected="
                            + nextHair + " actual=" + childVillager.getLayeredHair(LayeredHair.Category.BASE));
            helper.assertTrue(childVillager.getAge() == -11920,
                    "Comb edit must not roll back live server Age to stale client snapshot, got " + childVillager.getAge());
            helper.assertTrue(childVillager.getVillagerBrain().getMoodValue() == tickedMood,
                    "Comb edit must not roll back live server Mood to stale client snapshot");

            // Comb packet attempting to mutate Clothes or Traits must still be rejected.
            String originalClothes = childVillager.getClothes();
            CompoundTag clothesTamper = clientSnapshot.copy();
            mca(clothesTamper).putString("HairBase", pickDifferentHairBase(gender, nextHair));
            mca(clothesTamper).putString("Clothes", pickDifferentClothes(gender, originalClothes));
            new VillagerEditorSyncRequest("sync", childVillager.getUUID(), clothesTamper).handleServer(sender);
            helper.assertTrue(originalClothes.equals(childVillager.getClothes()) && nextHair.equals(childVillager.getLayeredHair(LayeredHair.Category.BASE)),
                    "Comb packet tampering with Clothes must be rejected completely");

            boolean hadRainbow = childVillager.getTraits().hasTrait(Traits.RAINBOW);
            CompoundTag traitsTamper = clientSnapshot.copy();
            CompoundTag forgedTraits = mca(traitsTamper).getCompound("Traits").orElseGet(CompoundTag::new).copy();
            if (hadRainbow) {
                forgedTraits.remove(Traits.RAINBOW.getId().toString());
            } else {
                forgedTraits.putBoolean(Traits.RAINBOW.getId().toString(), true);
            }
            mca(traitsTamper).put("Traits", forgedTraits);
            new VillagerEditorSyncRequest("sync", childVillager.getUUID(), traitsTamper).handleServer(sender);
            helper.assertTrue(childVillager.getTraits().hasTrait(Traits.RAINBOW) == hadRainbow,
                    "Comb packet tampering with Traits must be rejected");
        } finally {
            Config.getInstance().allowFullPlayerEditor = originalFull;
            childVillager.discard();
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_editor_authorization", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void destinySessionAcceptsPresetWithPersonalityAndAgeWithoutMutatingAdminKeys(GameTestHelper helper) {
        ServerPlayer sender = createPlayer(helper, "destiny-preset-self", new BlockPos(2, 2, 2));
        helper.getLevel().addNewPlayer(sender);

        boolean originalFull = Config.getInstance().allowFullPlayerEditor;
        boolean originalBody = Config.getInstance().allowBodyCustomizationInDestiny;
        boolean originalTraits = Config.getInstance().allowTraitCustomizationInDestiny;
        try {
            Config.getInstance().allowFullPlayerEditor = false;
            Config.getInstance().allowBodyCustomizationInDestiny = true;
            Config.getInstance().allowTraitCustomizationInDestiny = true;

            PlayerSaveData saveData = PlayerSaveData.get(sender);
            saveData.setEntityDataSet(false);
            CompoundTag initial = saveData.getEntityData();
            int initialAge = initial.getInt("Age").orElse(0);
            int initialMood = mca(initial).getInt("Mood").orElse(0);
            float initialInfection = mca(initial).getFloat("InfectionProgress").orElse(0.0F);
            String currentPersonality = mca(initial).getString("Personality").orElse("");
            String nextPersonality = Personality.PLAYFUL.getId().toString().equals(currentPersonality)
                    ? Personality.FRIENDLY.getId().toString()
                    : Personality.PLAYFUL.getId().toString();
            Gender gender = Gender.byId(mca(initial).getInt("Gender").orElse(0));
            String nextHair = pickDifferentHairBase(gender, mca(initial).getString("HairBase").orElse(""));

            ServerInteractionManager.launchDestiny(sender);

            CompoundTag presetPatch = VillagerEditorSyncRequest.createEditorPatch(initial.copy());
            mca(presetPatch).putString("Personality", nextPersonality);
            presetPatch.putInt("Age", -24000);
            mca(presetPatch).putString("HairBase", nextHair);
            mca(presetPatch).putInt("Mood", initialMood + 25);
            mca(presetPatch).putFloat("InfectionProgress", 0.75f);
            presetPatch.putString("FamilyTreeNewSpouseName", "PresetSpouse");

            new VillagerEditorSyncRequest("sync", sender.getUUID(), presetPatch).handleServer(sender);

            CompoundTag updated = saveData.getEntityData();
            helper.assertTrue(saveData.isEntityDataSet(),
                    "Destiny preset sync should mark entityDataSet=true");
            helper.assertTrue(nextPersonality.equals(mca(updated).getString("Personality").orElse("")),
                    "Destiny preset sync should apply Personality");
            helper.assertTrue(nextHair.equals(mca(updated).getString("HairBase").orElse("")),
                    "Destiny preset sync should apply HairBase");
            helper.assertTrue(updated.getInt("Age").orElse(0) == initialAge,
                    "Destiny preset sync must strip Age on ServerPlayer");
            helper.assertTrue(mca(updated).getInt("Mood").orElse(0) == initialMood,
                    "Destiny preset sync must not mutate Mood");
            helper.assertTrue(Float.compare(mca(updated).getFloat("InfectionProgress").orElse(0.0F), initialInfection) == 0,
                    "Destiny preset sync must not mutate InfectionProgress");
            helper.assertTrue(!FamilyTreeNode.isValid(FamilyTree.get(helper.getLevel()).getOrCreate(sender).partner()),
                    "Destiny preset sync must ignore FamilyTreeNewSpouseName");
        } finally {
            ServerInteractionManager.getInstance().clearDestinySession(sender.getUUID());
            Config.getInstance().allowFullPlayerEditor = originalFull;
            Config.getInstance().allowBodyCustomizationInDestiny = originalBody;
            Config.getInstance().allowTraitCustomizationInDestiny = originalTraits;
            helper.getLevel().removePlayerImmediately(sender, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    private static CompoundTag mca(CompoundTag data) {
        return NbtHelper.getOrCreateCompound(data, VillagerEntityMCA.MCA_DATA_KEY);
    }

    private static String pickDifferentHairBase(Gender gender, String current) {
        LayeredHairList list = LayeredHairList.getInstance();
        if (list != null) {
            for (LayeredHair entry : list.hair.values()) {
                if (entry.getCategory() == LayeredHair.Category.BASE
                        && SkinVisualIds.isHairLayer(entry.getIdentifier(), LayeredHair.Category.BASE, gender)
                        && !entry.getIdentifier().equals(current)) {
                    return entry.getIdentifier();
                }
            }
        }
        return "immersive_library:test_hair_base";
    }

    private static String pickDifferentClothes(Gender gender, String current) {
        ClothingList list = ClothingList.getInstance();
        if (list != null) {
            for (Clothing entry : list.clothing.values()) {
                if (SkinVisualIds.isClothing(entry.getIdentifier(), gender)
                        && !entry.getIdentifier().equals(current)) {
                    return entry.getIdentifier();
                }
            }
        }
        return "immersive_library:test_clothes";
    }

    private static String pickBodySkin(Gender gender, String current) {
        BodySkinList list = BodySkinList.getInstance();
        if (list != null) {
            for (BodySkin entry : list.skins.values()) {
                if (SkinVisualIds.isBodySkin(entry.getIdentifier(), gender)
                        && !entry.getIdentifier().equals(current)) {
                    return entry.getIdentifier();
                }
            }
        }
        return "";
    }

    private static ServerPlayer createPlayer(GameTestHelper helper, String name, BlockPos relativePos) {
        return createPlayer(helper, name, relativePos, 0);
    }

    private static ServerPlayer createPlayer(GameTestHelper helper, String name, BlockPos relativePos, int permissionLevel) {
        ServerPlayer player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name)) {
            @Override
            public PermissionSet permissions() {
                return permissionLevel >= 2 ? PermissionSet.ALL_PERMISSIONS : PermissionSet.NO_PERMISSIONS;
            }
        };
        player.setPos(Vec3.atBottomCenterOf(helper.absolutePos(relativePos)));
        return player;
    }

    private static VillagerEntityMCA spawnVillager(GameTestHelper helper, BlockPos relativePos) {
        return VillagerFactory.newVillager(helper.getLevel())
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(relativePos)))
                .spawn(EntitySpawnReason.STRUCTURE);
    }
}
