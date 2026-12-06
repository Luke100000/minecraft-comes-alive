package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.conczin.mca.client.render.GeneratedTextures;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.BiFunction;
import java.util.function.Function;

@Mixin(RenderTypes.class)
public abstract class MixinRenderTypes {
    @WrapOperation(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;memoize(Ljava/util/function/Function;)Ljava/util/function/Function;"))
    private static Function<Identifier, RenderType> mca$memoizeTextureFactory(Function<Identifier, RenderType> factory,
                                                                            Operation<Function<Identifier, RenderType>> original) {
        return GeneratedTextures.memoizeRenderTypes(factory, original.call(factory));
    }

    @WrapOperation(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;memoize(Ljava/util/function/BiFunction;)Ljava/util/function/BiFunction;"))
    private static <T> BiFunction<Identifier, T, RenderType> mca$memoizeTextureVariantFactory(
            BiFunction<Identifier, T, RenderType> factory, Operation<BiFunction<Identifier, T, RenderType>> original) {
        return GeneratedTextures.memoizeRenderTypes(factory, original.call(factory));
    }
}
