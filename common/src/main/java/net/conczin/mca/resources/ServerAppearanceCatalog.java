package net.conczin.mca.resources;

import net.conczin.mca.MCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.PreparableReloadListener;

import java.util.List;

/** The five datapack catalogs associated with one server resource reload. */
public record ServerAppearanceCatalog(
        ClothingList clothing,
        BodySkinList bodySkins,
        HairStyleList hairStyles,
        LayeredHairList layeredHair,
        EyeCatalog eyes
) {
    public ServerAppearanceCatalog() {
        this(new ClothingList(), new BodySkinList(), new HairStyleList(), new LayeredHairList(), new EyeCatalog());
    }

    public static ServerAppearanceCatalog current(MinecraftServer server) {
        return MCA.platformHelper.getServerAppearanceCatalog(server);
    }

    List<PreparableReloadListener> listeners() {
        return List.of(clothing, bodySkins, hairStyles, layeredHair, eyes);
    }
}
