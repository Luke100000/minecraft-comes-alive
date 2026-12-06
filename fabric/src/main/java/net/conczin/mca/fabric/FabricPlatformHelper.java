package net.conczin.mca.fabric;

import net.conczin.mca.MCA;
import net.conczin.mca.PlatformHelper;
import net.conczin.mca.resources.BodySkinList;
import net.conczin.mca.resources.ClothingList;
import net.conczin.mca.resources.EyeCatalog;
import net.conczin.mca.resources.HairStyleList;
import net.conczin.mca.resources.LayeredHairList;
import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;
import net.fabricmc.fabric.api.resource.v1.DataResourceStore;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.PreparableReloadListener;

import java.util.function.Supplier;

public class FabricPlatformHelper extends PlatformHelper {
    private static final DataResourceStore.Key<ClothingList> CLOTHING = new DataResourceStore.Key<>();
    private static final DataResourceStore.Key<BodySkinList> BODY_SKINS = new DataResourceStore.Key<>();
    private static final DataResourceStore.Key<HairStyleList> HAIR_STYLES = new DataResourceStore.Key<>();
    private static final DataResourceStore.Key<LayeredHairList> LAYERED_HAIR = new DataResourceStore.Key<>();
    private static final DataResourceStore.Key<EyeCatalog> EYES = new DataResourceStore.Key<>();

    @Override
    protected boolean isModLoadedUncached(String namespace) {
        return FabricLoader.getInstance().isModLoaded(namespace);
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public String getModVersion() {
        return FabricLoader.getInstance().getModContainer(MCA.MOD_ID)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString())
                .orElseGet(super::getModVersion);
    }

    public static void registerAppearanceReloadListeners() {
        registerAppearanceReloadListener(ClothingList.ID, CLOTHING, ClothingList::new);
        registerAppearanceReloadListener(BodySkinList.ID, BODY_SKINS, BodySkinList::new);
        registerAppearanceReloadListener(HairStyleList.ID, HAIR_STYLES, HairStyleList::new);
        registerAppearanceReloadListener(LayeredHairList.ID, LAYERED_HAIR, LayeredHairList::new);
        registerAppearanceReloadListener(EyeCatalog.ID, EYES, EyeCatalog::new);
    }

    private static <T extends PreparableReloadListener> void registerAppearanceReloadListener(
            Identifier id, DataResourceStore.Key<T> key, Supplier<T> factory) {
        DataResourceLoader.get().registerReloadListener(id, (state, preparation, barrier, application) -> {
            T listener = factory.get();
            DataResourceStore.Mutable resources = state.get(DataResourceLoader.DATA_RESOURCE_STORE_KEY);
            return listener.reload(state, preparation, barrier, application)
                    .thenRunAsync(() -> resources.put(key, listener), application);
        });
    }

    @Override
    public ServerAppearanceCatalog getServerAppearanceCatalog(MinecraftServer server) {
        DataResourceStore resources = (DataResourceStore) server;
        return new ServerAppearanceCatalog(resources.getOrThrow(CLOTHING), resources.getOrThrow(BODY_SKINS),
                resources.getOrThrow(HAIR_STYLES), resources.getOrThrow(LAYERED_HAIR), resources.getOrThrow(EYES));
    }
}
