package net.conczin.mca.client.resources;

import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

public final class VillagerAppearance {
    private static final int RAINBOW_COLOR_TICKS = 25;
    private static final int DYE_COLOR_COUNT = DyeColor.values().length;
    static final int RAINBOW_HALF_CYCLE_TICKS = RAINBOW_COLOR_TICKS * DYE_COLOR_COUNT / 2;

    private VillagerAppearance() {
    }

    public static ResourceLocation skinTexture(VillagerLike<?> villager) {
        String identifier = villager.getSkin();
        if (!MCA.isBlankString(identifier)) {
            ResourceLocation skin = ResourceLocation.tryParse(identifier);
            if (skin != null) {
                return skin;
            }
        }
        int skin = (int) Math.min(4, Math.max(0, villager.getGenetics().getGene(Genetics.SKIN) * 5));
        return MCA.locate("skins/skin/" + villager.getGenetics().getGender().getDataName() + "/" + skin + ".png");
    }

    public static @Nullable ResourceLocation clothingTexture(String identifier, String variant) {
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (SkinCache.isLibraryIdentifier(identifier)) {
            return SkinCache.resolveTextureIdentifier(identifier);
        }
        ResourceLocation texture = ResourceLocation.tryParse(identifier);
        if (texture == null) {
            return null;
        }
        ResourceLocation variantTexture = ResourceLocation.fromNamespaceAndPath(
                texture.getNamespace(), texture.getPath().replace("normal", variant));
        return Minecraft.getInstance().getResourceManager().getResource(variantTexture).isPresent() ? variantTexture : texture;
    }

    public static int skinColor(VillagerLike<?> villager) {
        int dye = villager.getSkinDye();
        if (dye != 0xFF000000) {
            return dye;
        }
        float albinism = villager.getTraits().hasTrait(Traits.ALBINISM) ? 0.1f : 1.0f;
        return ColorPalette.SKIN.getColor(
                villager.getGenetics().getGene(Genetics.MELANIN) * albinism,
                villager.getGenetics().getGene(Genetics.HEMOGLOBIN) * albinism,
                villager.getInfectionProgress()
        );
    }

    public static int hairColor(VillagerLike<?> villager, Entity renderedEntity, float tickDelta) {
        if (villager.getTraits().hasTrait(Traits.RAINBOW)) {
            return rainbowColor(renderedEntity, 0, tickDelta);
        }
        return staticHairColor(villager);
    }

    public static int staticHairColor(VillagerLike<?> villager) {
        int dye = villager.getHairDye();
        if (dye != 0xFF000000) {
            return dye;
        }
        float albinism = villager.getTraits().hasTrait(Traits.ALBINISM) ? 0.1f : 1.0f;
        return ColorPalette.HAIR.getColor(
                villager.getGenetics().getGene(Genetics.EUMELANIN) * albinism,
                villager.getGenetics().getGene(Genetics.PHEOMELANIN) * albinism,
                0
        );
    }

    public static void forEachHairLayer(VillagerLike<?> villager, Consumer<String> layer) {
        boolean hasLayers = false;
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            String identifier = villager.getLayeredHair(category);
            if (!MCA.isBlankString(identifier)) {
                hasLayers = true;
                layer.accept(identifier);
            }
        }
        if (!hasLayers) {
            String legacyHair = villager.getHair();
            if (!MCA.isBlankString(legacyHair)) {
                layer.accept(legacyHair);
            }
        }
    }

    public static @Nullable String hairOverlayIdentifier(String identifier) {
        return SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")
                ? null : identifier.replace(".png", "_overlay.png");
    }

    static int rainbowColor(Entity entity, int offset, float tickDelta) {
        int ticks = Math.abs(entity.tickCount) + offset;
        int first = (ticks / RAINBOW_COLOR_TICKS + entity.getId()) % DYE_COLOR_COUNT;
        int next = (first + 1) % DYE_COLOR_COUNT;
        float mix = ((float) (ticks % RAINBOW_COLOR_TICKS) + tickDelta) / RAINBOW_COLOR_TICKS;
        return FastColor.ARGB32.lerp(mix, Sheep.getColor(DyeColor.byId(first)), Sheep.getColor(DyeColor.byId(next)));
    }
}
