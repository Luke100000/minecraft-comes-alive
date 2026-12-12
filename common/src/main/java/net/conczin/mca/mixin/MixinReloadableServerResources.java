package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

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

    // Other mods can replace the entire list in a cancellable RETURN injection.
    @WrapMethod(method = "listeners")
    private List<PreparableReloadListener> mca$addAppearanceListeners(Operation<List<PreparableReloadListener>> original) {
        List<PreparableReloadListener> listeners = new ArrayList<>(original.call());
        listeners.addAll(mca$appearanceCatalog.listeners());
        return listeners;
    }
}
