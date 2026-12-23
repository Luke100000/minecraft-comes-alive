package net.conczin.mca.resources;

import net.conczin.mca.MCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.PreparableReloadListener;

import java.util.List;

/** The five datapack catalogs carried by a single vanilla server resource bundle. */
public final class ServerAppearanceCatalog {
    private final ClothingList clothing = new ClothingList();
    private final BodySkinList bodySkins = new BodySkinList();
    private final HairStyleList hairStyles = new HairStyleList();
    private final LayeredHairList layeredHair = new LayeredHairList();
    private final EyeCatalog eyes = new EyeCatalog();

    public static ServerAppearanceCatalog current(MinecraftServer server) {
        return ((Holder) server.resources.managers()).mca$appearanceCatalog();
    }

    public List<PreparableReloadListener> listeners() {
        var platform = MCA.platformHelper;
        return List.of(
                platform.identifyReloadListener(ClothingList.ID, clothing),
                platform.identifyReloadListener(BodySkinList.ID, bodySkins),
                platform.identifyReloadListener(HairStyleList.ID, hairStyles),
                platform.identifyReloadListener(LayeredHairList.ID, layeredHair),
                platform.identifyReloadListener(EyeCatalog.ID, eyes)
        );
    }

    public ClothingList clothing() {
        return clothing;
    }

    public BodySkinList bodySkins() {
        return bodySkins;
    }

    public HairStyleList hairStyles() {
        return hairStyles;
    }

    public LayeredHairList layeredHair() {
        return layeredHair;
    }

    public EyeCatalog eyes() {
        return eyes;
    }

    public interface Holder {
        ServerAppearanceCatalog mca$appearanceCatalog();
    }
}
