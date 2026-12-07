package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.Entity;

/**
 * Applies the current skin color only to draws sampling the MCA skin texture.
 * Keeping the model's own color neutral allows custom model renderers to use
 * their own textures and colors, including geometry drawn in separate batches.
 */
public final class SkinTintBuffers implements MultiBufferSource {
    private final MultiBufferSource delegate;
    private final ResourceLocation wideTexture;
    private final ResourceLocation slimTexture;
    private final int tint;

    private SkinTintBuffers(MultiBufferSource delegate, ResourceLocation wideTexture, ResourceLocation slimTexture, int tint) {
        this.delegate = delegate;
        this.wideTexture = wideTexture;
        this.slimTexture = slimTexture;
        this.tint = tint | 0xFF000000;
    }

    public static MultiBufferSource forEntity(MultiBufferSource buffers, Entity entity) {
        // Nested entity rendering must use the nested entity's own appearance.
        if (buffers instanceof SkinTintBuffers tinted) {
            buffers = tinted.delegate;
        }
        if (entity instanceof AbstractClientPlayer player && DynamicSkinCache.usesBakedPlayerSkin(player)) {
            return buffers;
        }
        VillagerLike<?> villager = entity instanceof VillagerLike<?> data ? data
                : entity instanceof AbstractClientPlayer player
                ? MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null) : null;
        if (villager == null) {
            return buffers;
        }
        ResourceLocation wide = DynamicSkinCache.getSkinTexture(villager, false);
        return wrap(buffers, wide, DynamicSkinCache.getReadySlimTexture(wide), SkinExporter.getSkinColor(villager));
    }

    static MultiBufferSource wrap(MultiBufferSource buffers, ResourceLocation wide, ResourceLocation slim, int tint) {
        return wide == null || (tint | 0xFF000000) == 0xFFFFFFFF
                ? buffers : new SkinTintBuffers(buffers, wide, slim, tint);
    }

    @Override
    public VertexConsumer getBuffer(RenderType renderType) {
        VertexConsumer vertices = delegate.getBuffer(renderType);
        if (!(renderType instanceof RenderType.CompositeRenderType composite) || renderType.isOutline()) {
            return vertices;
        }
        ResourceLocation texture = composite.state().textureState.cutoutTexture().orElse(null);
        return wideTexture.equals(texture) || (slimTexture != null && slimTexture.equals(texture))
                ? new TintedVertices(vertices, tint) : vertices;
    }

    public record TintedVertices(VertexConsumer delegate, int tint) implements VertexConsumer {
        public int tintColor(int color) {
            return FastColor.ARGB32.multiply(color, tint);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return setColor(FastColor.ARGB32.color(alpha, red, green, blue));
        }

        @Override
        public VertexConsumer setColor(int color) {
            delegate.setColor(tintColor(color));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            delegate.setNormal(x, y, z);
            return this;
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float normalX, float normalY, float normalZ) {
            delegate.addVertex(x, y, z, tintColor(color), u, v, overlay, light, normalX, normalY, normalZ);
        }
    }
}
