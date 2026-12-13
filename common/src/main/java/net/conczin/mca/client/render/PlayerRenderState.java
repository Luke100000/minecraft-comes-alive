package net.conczin.mca.client.render;

import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.DynamicSkinCache.PlayerBodySkin;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/** Client-thread appearance shared by the body, armor and overlays of one player draw. */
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
    private final VillagerLike<?> appearance;
    private final @Nullable PlayerBodySkin skin;

    public PlayerRenderState(AbstractClientPlayer player, VillagerLike<?> appearance) {
        this.owner = (Holder) player;
        this.previous = owner.mca$getRenderState();
        this.appearance = appearance;
        this.skin = skin(player, appearance);
        owner.mca$setRenderState(this);
    }

    public static @Nullable PlayerBodySkin skin(AbstractClientPlayer player) {
        return skin(player, null);
    }

    private static @Nullable PlayerBodySkin skin(AbstractClientPlayer player, @Nullable VillagerLike<?> appearance) {
        if (player instanceof AccountPreview) return null;
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.level == null || player.level() != client.level) {
            return null;
        }
        if (appearance == null) {
            PlayerRenderState state = ((Holder) player).mca$getRenderState();
            if (state != null) return state.skin;
            appearance = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        }
        if (appearance == null || appearance.getPlayerModel() != VillagerLike.PlayerModel.VILLAGER) return null;
        return DynamicSkinCache.getBakedPlayerSkin(client, player, appearance);
    }

    public static @Nullable VillagerLike<?> appearance(LivingEntity entity) {
        if (entity instanceof VillagerLike<?> villager) return villager;
        if (entity instanceof AccountPreview preview) return preview.previewAppearance();
        if (!(entity instanceof Player player)) return null;
        if (player instanceof Holder holder) {
            PlayerRenderState state = holder.mca$getRenderState();
            if (state != null) return state.appearance;
        }
        return MCAClient.getRenderedGeneticsPlayerData(player.getUUID()).orElse(null);
    }

    @Override
    public void close() {
        owner.mca$setRenderState(previous);
    }
}
