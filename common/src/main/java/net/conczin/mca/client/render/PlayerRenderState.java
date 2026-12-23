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
    private @Nullable VillagerRenderData data;
    private @Nullable PlayerBodySkin skin;
    private boolean resolved;

    private PlayerRenderState(Holder owner) {
        this.owner = owner;
        owner.mca$setRenderState(this);
    }

    /** Nested lookups share the extraction; a hidden hand pass never needs to resolve a skin. */
    public static @Nullable PlayerRenderState openIfNeeded(@Nullable AbstractClientPlayer player) {
        if (player == null || (!(player instanceof AccountPreview) && renderedClient(player) == null)) return null;
        Holder owner = (Holder) player;
        return owner.mca$getRenderState() == null ? new PlayerRenderState(owner) : null;
    }

    private void resolve(AbstractClientPlayer player) {
        if (resolved) return;
        data = snapshot(player, appearance(player));
        skin = bake(player, data);
        resolved = true;
    }

    public static @Nullable PlayerBodySkin skin(AbstractClientPlayer player) {
        if (player instanceof AccountPreview || renderedClient(player) == null) return null;
        PlayerRenderState scoped = ((Holder) player).mca$getRenderState();
        if (scoped != null) {
            scoped.resolve(player);
            return scoped.skin;
        }

        var appearance = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        return bake(player, snapshot(player, appearance));
    }

    public static @Nullable VillagerRenderData data(Player player) {
        if (player instanceof Holder holder) {
            PlayerRenderState scoped = holder.mca$getRenderState();
            if (scoped != null && player instanceof AbstractClientPlayer clientPlayer) {
                scoped.resolve(clientPlayer);
                return scoped.data;
            }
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
        owner.mca$setRenderState(null);
    }
}
