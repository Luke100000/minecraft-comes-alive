package net.conczin.mca.client.render;

import net.minecraft.resources.Identifier;
import net.conczin.mca.client.resources.EyeTextureLayers;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicSkinCacheInvalidationTest {
    @Test
    void effectiveEyeStyleColorsAndHeightChangeTheFlattenedSkinKey() throws ReflectiveOperationException {
        Identifier eye = Identifier.parse("mca:skins/face/normal/0.png");
        var normal = new EyeTextureLayers.Appearance(eye, null, 0, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);
        var differentLeft = new EyeTextureLayers.Appearance(eye, null, 0, 0xFF6699BE, 0xFF70975D, true, false, 0.5F);
        var raised = new EyeTextureLayers.Appearance(eye, null, -1, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);
        var alternative = new EyeTextureLayers.Appearance(Identifier.parse("mca:skins/face/normal/1.png"),
                null, 0, 0xFF6699BE, 0xFF6699BE, true, false, 0.5F);

        assertNotEquals(skinKey("", normal), skinKey("", differentLeft));
        assertNotEquals(skinKey("", normal), skinKey("", raised));
        assertNotEquals(skinKey("", normal), skinKey("", alternative));
        assertEquals(skinKey("", normal), skinKey("", normal));
    }

    @Test
    void replacingLibraryTextureEvictsDependentStitchedSkinsAndFaces() throws ReflectiveOperationException {
        Identifier appearance = Identifier.parse("immersive_library:42");
        Identifier generation = Identifier.parse("immersive_library:generated/42/1");
        Object key = skinKeyWithHair(appearance.toString());
        Object generationKey = skinKeyWithHair(generation.toString());
        Object unrelatedKey = skinKeyWithHair("immersive_library:43");
        Map<Object, Identifier> skins = getField("CACHE");
        Set<Object> incompleteSkins = getField("INCOMPLETE_CACHE");
        Map<Object, Identifier> faces = getField("FACE_CACHE");
        Set<Object> incompleteFaces = getField("INCOMPLETE_FACE_CACHE");
        Identifier derivedFace = Identifier.fromNamespaceAndPath("test", "face");
        Identifier derivedSkin = Identifier.fromNamespaceAndPath("test", "stitched");
        try {
            skins.put(key, derivedSkin);
            skins.put(generationKey, derivedSkin);
            skins.put(unrelatedKey, derivedSkin);
            incompleteSkins.add(key);
            incompleteSkins.add(generationKey);
            faces.put(key, derivedFace);
            faces.put(generationKey, derivedFace);
            faces.put(unrelatedKey, derivedFace);
            incompleteFaces.add(key);
            incompleteFaces.add(generationKey);

            DynamicSkinCache.invalidateSourceTexture(generation, appearance);

            assertFalse(skins.containsKey(key));
            assertFalse(skins.containsKey(generationKey));
            assertFalse(incompleteSkins.contains(key));
            assertFalse(incompleteSkins.contains(generationKey));
            assertTrue(skins.containsKey(unrelatedKey));
            assertFalse(faces.containsKey(key));
            assertFalse(faces.containsKey(generationKey));
            assertFalse(incompleteFaces.contains(key));
            assertFalse(incompleteFaces.contains(generationKey));
            assertTrue(faces.containsKey(unrelatedKey));
        } finally {
            skins.remove(key);
            skins.remove(generationKey);
            skins.remove(unrelatedKey);
            incompleteSkins.remove(key);
            incompleteSkins.remove(generationKey);
            faces.remove(key);
            faces.remove(generationKey);
            faces.remove(unrelatedKey);
            incompleteFaces.remove(key);
            incompleteFaces.remove(generationKey);
        }
    }

    private static Object skinKeyWithHair(String hair) throws ReflectiveOperationException {
        return skinKey(hair, new EyeTextureLayers.Appearance(Identifier.parse("mca:skins/face/normal/0.png"),
                null, 0, 0, 0, false, false, 0.5F));
    }

    private static Object skinKey(String hair, EyeTextureLayers.Appearance eyes) throws ReflectiveOperationException {
        Class<?> keyType = Class.forName("net.conczin.mca.client.render.DynamicSkinCache$SkinKey");
        RecordComponent[] components = keyType.getRecordComponents();
        Object[] args = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            Class<?> type = components[i].getType();
            args[i] = type == boolean.class ? false : type == float.class ? 0.0F : type == int.class ? 0 : "";
            if (type == EyeTextureLayers.Appearance.class) {
                args[i] = eyes;
            } else if (components[i].getName().equals("hairBase")) {
                args[i] = hair;
            }
        }
        Constructor<?> constructor = keyType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(String name) throws ReflectiveOperationException {
        Field field = DynamicSkinCache.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(null);
    }
}
