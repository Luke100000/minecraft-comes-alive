package net.conczin.mca.client.render;

import net.conczin.mca.client.resources.EyeTextureLayers;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class DynamicSkinCacheInvalidationTest {
    private static final Identifier EYE = Identifier.parse("mca:skins/face/normal/0.png");
    private static final EyeTextureLayers.Appearance NORMAL =
            new EyeTextureLayers.Appearance(EYE, null, 0, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void effectiveEyeStyleColorsAndHeightChangeTheFlattenedSkinKey() throws ReflectiveOperationException {
        var differentLeft = new EyeTextureLayers.Appearance(EYE, null, 0, 0xFF6699BE, 0xFF70975D, true, false, 0.5F);
        var raised = new EyeTextureLayers.Appearance(EYE, null, -1, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);
        var lowered = new EyeTextureLayers.Appearance(EYE, null, 1, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);
        var alternative = new EyeTextureLayers.Appearance(Identifier.parse("mca:skins/face/normal/1.png"),
                null, 0, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);

        Object normal = skinKey("", NORMAL);
        assertNotEquals(normal, skinKey("", differentLeft));
        assertNotEquals(normal, skinKey("", raised));
        assertNotEquals(normal, skinKey("", lowered));
        assertNotEquals(skinKey("", raised), skinKey("", lowered));
        assertNotEquals(normal, skinKey("", alternative));
        assertEquals(normal, skinKey("", NORMAL));
    }

    @Test
    void dyedSkinOnlyChangesWhenTheRenderedTintChanges() throws ReflectiveOperationException {
        Object healthy = skinKey("", NORMAL, 0.0F, 0xFF112233);
        assertEquals(healthy, skinKey("", NORMAL, 0.8F, 0xFF112233));
        assertNotEquals(healthy, skinKey("", NORMAL, 0.0F, 0xFF223344));
    }

    @Test
    void replacingLibraryTextureEvictsDependentStitchedSkinsAndFaces() throws ReflectiveOperationException {
        Identifier appearance = Identifier.parse("immersive_library:42");
        Identifier generation = Identifier.parse("immersive_library:generated/42/1");
        Object key = skinKey(appearance.toString(), NORMAL);
        Object generationKey = skinKey(generation.toString(), NORMAL);
        Object unrelatedKey = skinKey("immersive_library:43", NORMAL);
        Map<Object, DynamicSkinCache.CachedTexture> skins = getField("STITCHED_SKINS");
        Map<Object, DynamicSkinCache.CachedTexture> faces = getField("CROPPED_FACES");
        var derivedSkin = new DynamicSkinCache.CachedTexture(Identifier.parse("test:stitched"), true);
        var derivedFace = new DynamicSkinCache.CachedTexture(Identifier.parse("test:face"), false);
        try {
            skins.put(key, derivedSkin);
            skins.put(generationKey, derivedSkin);
            skins.put(unrelatedKey, derivedSkin);
            faces.put(key, derivedFace);
            faces.put(generationKey, derivedFace);
            faces.put(unrelatedKey, derivedFace);

            DynamicSkinCache.invalidateSourceTexture(generation, appearance);

            assertFalse(skins.containsKey(key));
            assertFalse(skins.containsKey(generationKey));
            assertFalse(faces.containsKey(key));
            assertFalse(faces.containsKey(generationKey));
            assertEquals(derivedSkin, skins.get(unrelatedKey));
            assertEquals(derivedFace, faces.get(unrelatedKey));
        } finally {
            skins.remove(key);
            skins.remove(generationKey);
            skins.remove(unrelatedKey);
            faces.remove(key);
            faces.remove(generationKey);
            faces.remove(unrelatedKey);
        }
    }

    private static Object skinKey(String hair, EyeTextureLayers.Appearance eyes) throws ReflectiveOperationException {
        return skinKey(hair, eyes, 0.0F, 0xFF112233);
    }

    private static Object skinKey(String hair, EyeTextureLayers.Appearance eyes, float infection, int skinDye)
            throws ReflectiveOperationException {
        var visuals = new VillagerVisuals("male", false, false, 0.0F,
                new VillagerVisuals.Dimensions(1, 1, 0, 1), 1, 1, false, false, false,
                0, 0, 0, 0, 0, eyes, "", hair, "", "", "", "", skinDye, 0xFF223344,
                "", infection, 0, 0, false, false, false, false);
        var type = Class.forName("net.conczin.mca.client.render.DynamicSkinCache$SkinKey");
        var from = type.getDeclaredMethod("from", VillagerVisuals.class);
        from.setAccessible(true);
        return from.invoke(null, visuals);
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(String name) throws ReflectiveOperationException {
        Field field = DynamicSkinCache.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(null);
    }
}
