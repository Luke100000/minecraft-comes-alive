package net.conczin.mca.client.resources;

import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.render.RainbowColor;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.resources.data.skin.LayeredHair;

import java.util.function.Consumer;

public final class VillagerAppearance {
    private VillagerAppearance() {
    }

    public static void forEachHairLayer(VillagerVisuals visuals, Consumer<String> layer) {
        boolean hasLayers = false;
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            String identifier = visuals.layeredHair(category);
            if (!MCA.isBlankString(identifier)) {
                hasLayers = true;
                layer.accept(identifier);
            }
        }
        if (!hasLayers && !MCA.isBlankString(visuals.hairBase())) {
            layer.accept(visuals.hairBase());
        }
    }

    public static String hairOverlayIdentifier(String identifier) {
        return SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")
                ? null : identifier.replace(".png", "_overlay.png");
    }

    public static int hairColor(VillagerVisuals visuals, float tickDelta) {
        if (visuals.rainbowHair()) {
            return RainbowColor.sheep(visuals.tickCount() + tickDelta);
        }
        return SkinExporter.getHairColor(visuals);
    }
}
