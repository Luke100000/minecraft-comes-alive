package net.conczin.mca.mixin.emf;

import com.llamalad7.mixinextras.sugar.Local;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** EMF obtains another buffer inside a model draw while carrying forward the submitted color. */
@Pseudo
@Mixin(targets = "traben.entity_model_features.models.parts.EMFModelPart", remap = false)
abstract class MixinEmfTextureTint {
    @ModifyVariable(method = "renderTextureOverrideWithoutReset", at = @At("HEAD"),
            argsOnly = true, ordinal = 2, remap = false)
    private int mca$useColorForActualTexture(int color, @Local(argsOnly = true) RenderType renderType) {
        return SkinTintBuffers.colorForTextureOverride(renderType, color);
    }
}
