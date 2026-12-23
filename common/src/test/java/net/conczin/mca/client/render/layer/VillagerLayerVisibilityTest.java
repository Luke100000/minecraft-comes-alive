package net.conczin.mca.client.render.layer;

import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.layer.VillagerLayer.Visibility;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class VillagerLayerVisibilityTest {
    @Test
    void faceAndBodyKeepTheirOwnMaterialsButShareInvisibilityAndOutlineRules() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var texture = Identifier.parse("test:skin");
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
        var model = new PlayerModel(LayerDefinition.create(mesh, 64, 64).bakeRoot(), false);
        assertSame(model.renderType(texture), Visibility.VISIBLE.renderType(model, texture, false));
        assertSame(RenderTypes.entityCutoutCull(texture), Visibility.VISIBLE.renderType(model, texture, true));
        for (boolean face : new boolean[]{false, true}) {
            assertSame(RenderTypes.entityTranslucentCullItemTarget(texture), Visibility.TRANSLUCENT.renderType(model, texture, face));
            assertSame(RenderTypes.outline(texture), Visibility.OUTLINE.renderType(model, texture, face));
            assertNull(Visibility.HIDDEN.renderType(model, texture, face));
        }
        assertEquals(0x26123456, Visibility.TRANSLUCENT.tint(0xFF123456));
        assertEquals(0xFF123456, Visibility.VISIBLE.tint(0xFF123456));
    }

    @Test
    void villagerModelsUseCutoutInsteadOfTranslucentWhenOpaque() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var texture = Identifier.parse("test:skin");
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
        var villagerModel = new VillagerPlayerModel(LayerDefinition.create(mesh, 64, 64).bakeRoot(), false);
        assertSame(RenderTypes.entityCutout(texture), Visibility.VISIBLE.renderType(villagerModel, texture, false));
        assertSame(RenderTypes.entityCutoutCull(texture), Visibility.VISIBLE.renderType(villagerModel, texture, true));
    }
}
