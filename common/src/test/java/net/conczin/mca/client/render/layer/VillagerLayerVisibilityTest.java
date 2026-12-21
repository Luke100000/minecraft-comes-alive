package net.conczin.mca.client.render.layer;

import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.layer.VillagerLayer.Visibility;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillagerLayerVisibilityTest {
    @Test
    void faceAndBodyKeepTheirOwnMaterialsButShareInvisibilityAndOutlineRules() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var texture = ResourceLocation.parse("test:skin");
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
        var model = new PlayerModel<LivingEntity>(LayerDefinition.create(mesh, 64, 64).bakeRoot(), false);
        assertSame(model.renderType(texture), Visibility.VISIBLE.renderType(model, texture, false));
        assertSame(RenderType.entityCutout(texture), Visibility.VISIBLE.renderType(model, texture, true));
        for (boolean face : new boolean[]{false, true}) {
            assertSame(RenderType.itemEntityTranslucentCull(texture), Visibility.TRANSLUCENT.renderType(model, texture, face));
            assertSame(RenderType.outline(texture), Visibility.OUTLINE.renderType(model, texture, face));
            assertNull(Visibility.HIDDEN.renderType(model, texture, face));
        }
        assertEquals(0x26123456, Visibility.TRANSLUCENT.tint(0xFF123456));
        assertEquals(0xFF123456, Visibility.VISIBLE.tint(0xFF123456));
    }

    @Test
    void villagerModelsUseCutoutInsteadOfTranslucentWhenOpaque() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var texture = ResourceLocation.parse("test:skin");
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
        var villagerModel = new VillagerPlayerModel<LivingEntity>(LayerDefinition.create(mesh, 64, 64).bakeRoot(), false);
        assertSame(RenderType.entityCutoutNoCull(texture), Visibility.VISIBLE.renderType(villagerModel, texture, false));
        assertSame(RenderType.entityCutout(texture), Visibility.VISIBLE.renderType(villagerModel, texture, true));
    }
}
