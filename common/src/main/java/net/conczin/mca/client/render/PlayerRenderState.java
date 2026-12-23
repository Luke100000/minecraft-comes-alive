package net.conczin.mca.client.render;

import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.DynamicSkinCache.PlayerBodySkin;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** Client-thread appearance shared by renderer selection and the rest of one player draw. */
public final class PlayerRenderState implements AutoCloseable {
    /** The editor uses the account skin with either the draft genetics or vanilla dimensions. */
    public interface AccountPreview {
        @Nullable VillagerLike<?> previewAppearance();
    }

    public interface Holder {
        @Nullable PlayerRenderState mca$getRenderState();
        void mca$setRenderState(@Nullable PlayerRenderState state);
    }

    private final Holder owner;
    private final @Nullable PlayerRenderState previous;
    private @Nullable Optional<VillagerLike<?>> appearance;
    private @Nullable PlayerBodySkin skin;
    private boolean skinResolved;

    private PlayerRenderState(Holder owner, @Nullable VillagerLike<?> knownAppearance) {
        this.owner = owner;
        this.previous = owner.mca$getRenderState();
        this.appearance = knownAppearance == null ? null : Optional.of(knownAppearance);
        owner.mca$setRenderState(this);
    }

    /** Pushes a draw scope, optionally reusing the appearance the caller already read. */
    public static PlayerRenderState push(Holder owner, @Nullable VillagerLike<?> knownAppearance) {
        return new PlayerRenderState(owner, knownAppearance);
    }

    public static @Nullable PlayerRenderState open(@Nullable AbstractClientPlayer player) {
        if (player == null || player instanceof AccountPreview || clientFor(player) == null) return null;
        return push((Holder) player, null);
    }

    public static @Nullable PlayerRenderState openIfNeeded(AbstractClientPlayer player, VillagerLike<?> appearance) {
        if (player instanceof AccountPreview || clientFor(player) == null) return null;
        Holder owner = (Holder) player;
        return owner.mca$getRenderState() == null ? push(owner, appearance) : null;
    }

    public static @Nullable VillagerLike<?> villagerAppearance(AbstractClientPlayer player) {
        PlayerRenderState state = ((Holder) player).mca$getRenderState();
        if (state == null) return MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        var appearance = state.resolveAppearance(player);
        return appearance != null && appearance.getPlayerModel() == VillagerLike.PlayerModel.VILLAGER ? appearance : null;
    }

    public static @Nullable PlayerBodySkin skin(AbstractClientPlayer player) {
        if (player instanceof AccountPreview) return null;
        Minecraft client = clientFor(player);
        if (client == null) return null;

        PlayerRenderState state = ((Holder) player).mca$getRenderState();
        if (state == null) {
            return resolveSkin(client, player, MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null));
        }
        if (!state.skinResolved) {
            state.skin = resolveSkin(client, player, state.resolveAppearance(player));
            state.skinResolved = true;
        }
        return state.skin;
    }

    private static @Nullable Minecraft clientFor(AbstractClientPlayer player) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.level == null || player.level() != client.level) {
            return null;
        }
        return client;
    }

    private static @Nullable PlayerBodySkin resolveSkin(Minecraft client, AbstractClientPlayer player,
                                                        @Nullable VillagerLike<?> appearance) {
        if (appearance == null || appearance.getPlayerModel() != VillagerLike.PlayerModel.VILLAGER) return null;
        return DynamicSkinCache.getBakedPlayerSkin(client, player, appearance);
    }

    private @Nullable VillagerLike<?> resolveAppearance(Player player) {
        if (appearance == null) {
            appearance = MCAClient.getRenderedGeneticsPlayerData(player.getUUID());
        }
        return appearance.orElse(null);
    }

    public static @Nullable VillagerLike<?> appearance(LivingEntity entity) {
        if (entity instanceof VillagerLike<?> villager) return villager;
        if (entity instanceof AccountPreview preview) return preview.previewAppearance();
        if (!(entity instanceof Player player)) return null;
        if (player instanceof Holder holder) {
            PlayerRenderState state = holder.mca$getRenderState();
            if (state != null) return state.resolveAppearance(player);
        }
        return MCAClient.getRenderedGeneticsPlayerData(player.getUUID()).orElse(null);
    }

    @Override
    public void close() {
        owner.mca$setRenderState(previous);
    }
}
