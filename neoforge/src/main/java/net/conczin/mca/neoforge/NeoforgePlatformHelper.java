package net.conczin.mca.neoforge;

import net.conczin.mca.MCA;
import net.conczin.mca.PlatformHelper;
import net.conczin.mca.resources.BodySkinList;
import net.conczin.mca.resources.ClothingList;
import net.conczin.mca.resources.EyeCatalog;
import net.conczin.mca.resources.HairStyleList;
import net.conczin.mca.resources.LayeredHairList;
import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;
import net.neoforged.neoforge.resource.ListenerKey;

public class NeoforgePlatformHelper extends PlatformHelper {
    private static final ListenerKey<ClothingList> CLOTHING = ListenerKey.create(MCA.locate("clothing"));
    private static final ListenerKey<BodySkinList> BODY_SKINS = ListenerKey.create(MCA.locate("body_skins"));
    private static final ListenerKey<HairStyleList> HAIR_STYLES = ListenerKey.create(MCA.locate("hair_styles"));
    private static final ListenerKey<LayeredHairList> LAYERED_HAIR = ListenerKey.create(MCA.locate("layered_hair"));
    private static final ListenerKey<EyeCatalog> EYES = ListenerKey.create(EyeCatalog.ID);

    @Override
    protected boolean isModLoadedUncached(String namespace) {
        return ModList.get().isLoaded(namespace);
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return !FMLEnvironment.isProduction();
    }

    @Override
    public String getModVersion() {
        return ModList.get().getModContainerById(MCA.MOD_ID)
                .map(mod -> mod.getModInfo().getVersion().toString())
                .orElseGet(super::getModVersion);
    }

    public static void registerAppearanceReloadListeners(AddServerReloadListenersEvent event) {
        ServerAppearanceCatalog catalog = new ServerAppearanceCatalog();
        event.addRetainedListener(BODY_SKINS, catalog.bodySkins());
        event.addRetainedListener(CLOTHING, catalog.clothing());
        event.addRetainedListener(HAIR_STYLES, catalog.hairStyles());
        event.addRetainedListener(LAYERED_HAIR, catalog.layeredHair());
        event.addRetainedListener(EYES, catalog.eyes());
    }

    @Override
    public ServerAppearanceCatalog getServerAppearanceCatalog(MinecraftServer server) {
        ReloadableServerResources resources = server.getServerResources().managers();
        return new ServerAppearanceCatalog(resources.getListener(CLOTHING), resources.getListener(BODY_SKINS),
                resources.getListener(HAIR_STYLES), resources.getListener(LAYERED_HAIR), resources.getListener(EYES));
    }
}
