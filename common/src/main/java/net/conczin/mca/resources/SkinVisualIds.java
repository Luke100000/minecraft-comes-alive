package net.conczin.mca.resources;

import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.BodySkin;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.server.world.data.CustomClothingManager;
import net.conczin.mca.util.ImmersiveLibraryIds;
import net.minecraft.resources.Identifier;

public final class SkinVisualIds {
    private static final String LEGACY_HAIR_NAMESPACE = "mca";
    private static final String LEGACY_HAIR_PATH_PREFIX = "skins/hair/";
    private static final String EYE_TEXTURE_PATH_PREFIX = "skins/face/";

    private SkinVisualIds() {
    }

    public static boolean isBodySkin(String identifier) {
        BodySkinList list = BodySkinList.getInstance();
        return list != null && list.get(identifier) != null;
    }

    public static boolean isBodySkin(String identifier, Gender gender) {
        BodySkinList list = BodySkinList.getInstance();
        BodySkin skin = list == null ? null : list.get(identifier);
        return skin != null && SkinSelection.matchesGender(skin, gender);
    }

    public static boolean isEyeTexture(String identifier) {
        Identifier id = Identifier.tryParse(identifier);
        return isEyeTexturePath(id) && EyeCatalog.getInstance().contains(id);
    }

    public static boolean isEyeTexturePath(Identifier id) {
        return id != null
                && id.getPath().startsWith(EYE_TEXTURE_PATH_PREFIX)
                && id.getPath().endsWith(".png");
    }

    public static boolean isClothing(String identifier) {
        ClothingList list = ClothingList.getInstance();
        return ImmersiveLibraryIds.isValid(identifier)
                || getKnownClothing(identifier, list) != null;
    }

    public static boolean isClothing(String identifier, Gender gender) {
        ClothingList list = ClothingList.getInstance();
        Clothing clothing = getKnownClothing(identifier, list);
        return matchesKnownClothing(identifier, gender, clothing);
    }

    static boolean matchesKnownClothing(String identifier, Gender gender, Clothing clothing) {
        return clothing == null
                ? ImmersiveLibraryIds.isValid(identifier)
                : SkinSelection.matchesGender(clothing, gender);
    }

    public static boolean isHairStyle(String identifier) {
        return ImmersiveLibraryIds.isValid(identifier)
                || getKnownHairStyle(identifier) != null;
    }

    public static boolean isHairStyle(String identifier, Gender gender) {
        HairStyle style = getKnownHairStyle(identifier);
        return ImmersiveLibraryIds.isValid(identifier)
                || style != null && SkinSelection.matchesGender(style, gender);
    }

    public static boolean isHairLayer(String identifier, LayeredHair.Category category) {
        LayeredHairList list = LayeredHairList.getInstance();
        return ImmersiveLibraryIds.isValid(identifier)
                || list != null && isKnownLayeredHair(identifier, category, list)
                || category == LayeredHair.Category.BASE && isLegacyHairTexture(identifier)
                || CustomClothingManager.getHair().getEntries().containsKey(identifier);
    }

    public static boolean isHairLayer(String identifier, LayeredHair.Category category, Gender gender) {
        LayeredHairList list = LayeredHairList.getInstance();
        Hair customHair = CustomClothingManager.getHair().getEntries().get(identifier);
        return ImmersiveLibraryIds.isValid(identifier)
                || list != null && isKnownLayeredHair(identifier, category, gender, list)
                || category == LayeredHair.Category.BASE && isLegacyHairTexture(identifier)
                || category == LayeredHair.Category.BASE && customHair != null && SkinSelection.matchesGender(customHair, gender);
    }

    public static boolean isLegacyHairTexture(String identifier) {
        Identifier parsed = Identifier.tryParse(identifier);
        return parsed != null
                && LEGACY_HAIR_NAMESPACE.equals(parsed.getNamespace())
                && parsed.getPath().startsWith(LEGACY_HAIR_PATH_PREFIX)
                && parsed.getPath().endsWith(".png");
    }

    private static Clothing getKnownClothing(String identifier, ClothingList list) {
        return list == null
                ? CustomClothingManager.getClothing().getEntries().get(identifier)
                : list.getEffective(identifier);
    }

    private static HairStyle getKnownHairStyle(String identifier) {
        HairStyleList list = HairStyleList.getInstance();
        HairStyle explicit = list == null ? null : list.get(identifier);
        if (explicit != null) {
            return explicit;
        }
        return HairStyleList.resolveEffectiveStyle(CustomClothingManager.getHair().getEntries().get(identifier), null);
    }

    private static boolean isKnownLayeredHair(String identifier, LayeredHair.Category category, LayeredHairList list) {
        return list.hair.values().stream()
                .anyMatch(entry -> entry.getIdentifier().equals(identifier) && entry.getCategory() == category);
    }

    private static boolean isKnownLayeredHair(String identifier, LayeredHair.Category category, Gender gender, LayeredHairList list) {
        return list.hair.values().stream()
                .anyMatch(entry -> entry.getIdentifier().equals(identifier)
                        && entry.getCategory() == category
                        && SkinSelection.matchesGender(entry, gender));
    }
}
