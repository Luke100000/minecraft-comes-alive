package net.conczin.mca.client.render;

import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.DynamicSkinCache.PlayerBodySkin;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** Scoped once per native extraction; only the immutable snapshot survives into deferred drawing. */
public final class PlayerRenderState implements AutoCloseable {
    /** The editor always uses the account skin; its draft genetics stay on the detached preview. */
    public interface AccountPreview {
        @Nullable VillagerLike<?> previewAppearance();
    }

    public interface Holder {
        @Nullable PlayerRenderState mca$getRenderState();
        void mca$setRenderState(@Nullable PlayerRenderState state);
    }

    private final Holder owner;
    private final @Nullable PlayerRenderState previous;
    private final @Nullable VillagerRenderData data;
    private final @Nullable PlayerBodySkin skin;

    public PlayerRenderState(AbstractClientPlayer player) {
        this.owner = (Holder) player;
        this.previous = owner.mca$getRenderState();
        if (previous != null) {
            data = previous.data;
            skin = previous.skin;
        } else {
            data = snapshot(player, appearance(player));
            skin = bake(player, data);
        }
        owner.mca$setRenderState(this);
    }

    public static @Nullable PlayerBodySkin skin(AbstractClientPlayer player) {
        if (player instanceof AccountPreview || renderedClient(player) == null) return null;
        PlayerRenderState scoped = ((Holder) player).mca$getRenderState();
        if (scoped != null) return scoped.skin;

        var appearance = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        return bake(player, snapshot(player, appearance));
    }

    public static @Nullable VillagerRenderData data(Player player) {
        if (player instanceof Holder holder) {
            PlayerRenderState scoped = holder.mca$getRenderState();
            if (scoped != null) return scoped.data;
        }
        return snapshot(player, appearance(player));
    }

    private static @Nullable VillagerLike<?> appearance(Player player) {
        if (player instanceof AccountPreview preview) return preview.previewAppearance();
        if (!(player instanceof AbstractClientPlayer clientPlayer) || renderedClient(clientPlayer) == null) return null;
        return MCAClient.getRenderedGeneticsPlayerData(player.getUUID()).orElse(null);
    }

    private static @Nullable VillagerRenderData snapshot(Player player, @Nullable VillagerLike<?> appearance) {
        if (appearance == null) return null;
        var mode = player instanceof AccountPreview ? VillagerLike.PlayerModel.PLAYER : appearance.getPlayerModel();
        if (mode == VillagerLike.PlayerModel.VANILLA) return null;
        // The detached appearance supplies genes but does not tick or sleep with the player.
        return new VillagerRenderData(mode, VillagerVisuals.capture(appearance, player));
    }

    private static @Nullable PlayerBodySkin bake(AbstractClientPlayer player, @Nullable VillagerRenderData data) {
        if (data == null || !data.usesVillagerRenderer()) return null;
        Minecraft client = renderedClient(player);
        return client == null ? null : DynamicSkinCache.getBakedPlayerSkin(client, player, data.visuals());
    }

    public static @Nullable Minecraft renderedClient(AbstractClientPlayer player) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.level == null
                || player.level() != client.level || client.level.getEntity(player.getUUID()) != player) {
            return null;
        }
        return client;
    }

    @Override
    public void close() {
        owner.mca$setRenderState(previous);
    }
}
