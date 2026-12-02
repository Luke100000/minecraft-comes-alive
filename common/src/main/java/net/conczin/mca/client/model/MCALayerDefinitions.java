package net.conczin.mca.client.model;

import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

public final class MCALayerDefinitions {
    public static final float VILLAGER_CLOTHING_DILATION = 0.0625F;
    public static final float ZOMBIE_VILLAGER_CLOTHING_DILATION = 0.075F;
    public static final float VILLAGER_HAIR_DILATION = 0.125F;
    public static final float ZOMBIE_VILLAGER_HAIR_DILATION = 0.1F;

    private MCALayerDefinitions() {
    }

    private static void registerArmor(BiConsumer<ModelLayerLocation, Supplier<LayerDefinition>> register,
                                      ArmorModelSet<ModelLayerLocation> locations, float inner, float outer) {
        ArmorModelSet<MeshDefinition> meshes = MCAModelGeometry.armorData(new CubeDeformation(inner), new CubeDeformation(outer));
        register.accept(locations.head(), () -> LayerDefinition.create(meshes.head(), 64, 32));
        register.accept(locations.chest(), () -> LayerDefinition.create(meshes.chest(), 64, 32));
        register.accept(locations.legs(), () -> LayerDefinition.create(meshes.legs(), 64, 32));
        register.accept(locations.feet(), () -> LayerDefinition.create(meshes.feet(), 64, 32));
    }

    public static void register(BiConsumer<ModelLayerLocation, Supplier<LayerDefinition>> register) {
        register.accept(MCAModelLayers.VILLAGER_FACE,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(0.01F), false), 64, 64));
        register.accept(MCAModelLayers.VILLAGER_CLOTHING,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(VILLAGER_CLOTHING_DILATION), false), 64, 64));
        register.accept(MCAModelLayers.VILLAGER_CLOTHING_SLIM,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(VILLAGER_CLOTHING_DILATION), true), 64, 64));
        register.accept(MCAModelLayers.VILLAGER_HAIR,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(VILLAGER_HAIR_DILATION), false), 64, 64));

        register.accept(MCAModelLayers.ZOMBIE_VILLAGER_FACE,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(0.01F), false), 64, 64));
        register.accept(MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(ZOMBIE_VILLAGER_CLOTHING_DILATION), false), 64, 64));
        register.accept(MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING_SLIM,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(ZOMBIE_VILLAGER_CLOTHING_DILATION), true), 64, 64));
        register.accept(MCAModelLayers.ZOMBIE_VILLAGER_HAIR,
                () -> LayerDefinition.create(MCAModelGeometry.overlayData(new CubeDeformation(ZOMBIE_VILLAGER_HAIR_DILATION), false), 64, 64));

        registerArmor(register, MCAModelLayers.VILLAGER_ARMOR, 0.3F, 0.55F);

        register.accept(MCAModelLayers.PLAYER_ATTACHMENTS,
                () -> LayerDefinition.create(MCAModelGeometry.attachmentData(CubeDeformation.NONE), 64, 64));
        registerArmor(register, MCAModelLayers.PLAYER_ARMOR, 0.5F, 1.0F);
    }
}
