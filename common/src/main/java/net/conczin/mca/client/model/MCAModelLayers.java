package net.conczin.mca.client.model;

import net.conczin.mca.MCA;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.ArmorModelSet;

public final class MCAModelLayers {
    public static final ModelLayerLocation VILLAGER_FACE = layer("villager", "face");
    public static final ModelLayerLocation VILLAGER_CLOTHING = layer("villager", "clothing");
    public static final ModelLayerLocation VILLAGER_CLOTHING_SLIM = layer("villager", "clothing_slim");
    public static final ModelLayerLocation VILLAGER_HAIR = layer("villager", "hair");
    public static final ModelLayerLocation VILLAGER_INNER_ARMOR = layer("villager", "inner_armor");
    public static final ModelLayerLocation VILLAGER_OUTER_ARMOR = layer("villager", "outer_armor");

    public static final ModelLayerLocation ZOMBIE_VILLAGER_FACE = layer("zombie_villager", "face");
    public static final ModelLayerLocation ZOMBIE_VILLAGER_CLOTHING = layer("zombie_villager", "clothing");
    public static final ModelLayerLocation ZOMBIE_VILLAGER_CLOTHING_SLIM = layer("zombie_villager", "clothing_slim");
    public static final ModelLayerLocation ZOMBIE_VILLAGER_HAIR = layer("zombie_villager", "hair");

    public static final ModelLayerLocation PLAYER_ATTACHMENTS = layer("player", "mca_attachments");
    public static final ModelLayerLocation PLAYER_INNER_ARMOR = layer("player", "mca_inner_armor");
    public static final ModelLayerLocation PLAYER_OUTER_ARMOR = layer("player", "mca_outer_armor");

    public static final ArmorModelSet<ModelLayerLocation> VILLAGER_ARMOR = armorLayers("villager");
    public static final ArmorModelSet<ModelLayerLocation> PLAYER_ARMOR = armorLayers("player");

    private static ArmorModelSet<ModelLayerLocation> armorLayers(String model) {
        return new ArmorModelSet<>(layer(model, "mca_armor_head"), layer(model, "mca_armor_chest"),
                layer(model, "mca_armor_legs"), layer(model, "mca_armor_feet"));
    }

    private MCAModelLayers() {
    }

    private static ModelLayerLocation layer(String model, String layer) {
        return new ModelLayerLocation(MCA.locate(model), layer);
    }
}
