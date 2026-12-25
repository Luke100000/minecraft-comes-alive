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
    void addonVisibleMaterialDoesNotOverrideInvisibilityOrOutline() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var texture = ResourceLocation.parse("test:overlay");
        var model = new net.conczin.mca.client.model.VillagerOverlayModel<LivingEntity>(LayerDefinition.create(
                net.conczin.mca.client.model.MCAModelGeometry.overlayData(CubeDeformation.NONE, false), 64, 64).bakeRoot(), false);
        var layer = new VillagerLayer<LivingEntity>(null, model) {
            protected RenderType visibleRenderType(ResourceLocation id) {
                return RenderType.entityTranslucent(id);
            }

            @Override
            protected void renderLayer(com.mojang.blaze3d.vertex.PoseStack transform,
                    net.minecraft.client.renderer.MultiBufferSource provider, int light, LivingEntity villager,
                    net.conczin.mca.entity.VillagerLike<?> appearance, float tickDelta, Visibility visibility) {
            }
        };
        // Observe the actual material passed to the renderer; abort before submitting vertex data.
        for (Visibility visibility : Visibility.values()) {
            var actual = new java.util.concurrent.atomic.AtomicReference<RenderType>();
            var captured = new IllegalStateException("material captured");
            net.minecraft.client.renderer.MultiBufferSource buffers = type -> {
                actual.set(type);
                throw captured;
            };
            if (visibility == Visibility.HIDDEN) {
                assertDoesNotThrow(() -> layer.renderModel(null, buffers, 0, -1, texture, 0, visibility));
                assertNull(actual.get());
            } else {
                assertSame(captured, assertThrows(IllegalStateException.class,
                        () -> layer.renderModel(null, buffers, 0, -1, texture, 0, visibility)));
                assertSame(switch (visibility) {
                    case VISIBLE -> RenderType.entityTranslucent(texture);
                    case TRANSLUCENT -> RenderType.itemEntityTranslucentCull(texture);
                    case OUTLINE -> RenderType.outline(texture);
                    case HIDDEN -> throw new AssertionError();
                }, actual.get());
            }
        }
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
