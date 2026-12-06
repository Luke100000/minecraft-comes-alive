package net.conczin.mca.fabric;

import net.conczin.mca.MCA;
import net.conczin.mca.PlatformHelper;
import net.conczin.mca.fabric.resources.FabricReloadListener;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;

import java.nio.file.Path;

public class FabricPlatformHelper extends PlatformHelper {
    @Override
    public boolean allowsConfigCommands() {
        return false;
    }
    @Override
    protected boolean isModLoadedUncached(String namespace) {
        return FabricLoader.getInstance().isModLoaded(namespace);
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public Path getConfigDirectory() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public String getModVersion() {
        return FabricLoader.getInstance().getModContainer(MCA.MOD_ID)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString())
                .orElseGet(super::getModVersion);
    }

    @Override
    public PreparableReloadListener identifyReloadListener(ResourceLocation id, PreparableReloadListener listener) {
        return new FabricReloadListener<>(id, listener);
    }
}
