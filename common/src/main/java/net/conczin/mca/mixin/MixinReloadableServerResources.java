package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

@Mixin(ReloadableServerResources.class)
public abstract class MixinReloadableServerResources implements ServerAppearanceCatalog.Holder {
    @Unique
    private final ServerAppearanceCatalog mca$appearanceCatalog = new ServerAppearanceCatalog();

    @Override
    public ServerAppearanceCatalog mca$appearanceCatalog() {
        return mca$appearanceCatalog;
    }

    @ModifyReturnValue(method = "listeners", at = @At("RETURN"))
    private List<PreparableReloadListener> mca$addAppearanceListeners(List<PreparableReloadListener> vanillaListeners) {
        List<PreparableReloadListener> listeners = new ArrayList<>(vanillaListeners);
        listeners.addAll(mca$appearanceCatalog.listeners());
        return listeners;
    }
}
