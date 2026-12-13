package net.conczin.mca.client.render;

import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class DynamicSkinCacheInvalidationTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void appearanceCacheChangesForLocalState() throws ReflectiveOperationException {
        Object matching = keyFromVillager(0xFF6699BE, 0xFF6699BE);
        Object heterochromia = keyFromVillager(0xFF6699BE, 0xFF70975D);
        assertNotEquals(matching, heterochromia);
        assertEquals(0xFF6699BE, eyeColor(heterochromia, "rightNaturalEyeColor"));
        assertEquals(0xFF70975D, eyeColor(heterochromia, "leftNaturalEyeColor"));
    }

    private static Object keyFromVillager(int right, int left) throws ReflectiveOperationException {
        return keyFromVillager(right, left, 0);
    }

    @Test
    void eyeHeightChangesTheFlattenedSkinCacheKey() throws ReflectiveOperationException {
        int color = 0xFF6699BE;
        Object normal = keyFromVillager(color, color, 0);
        Object higher = keyFromVillager(color, color, -1);
        Object lower = keyFromVillager(color, color, 1);
        assertNotEquals(normal, higher);
        assertNotEquals(normal, lower);
        assertNotEquals(higher, lower);
        assertEquals(normal, keyFromVillager(color, color, 0));
    }

    private static Object keyFromVillager(int right, int left, int height) throws ReflectiveOperationException {
        return keyFromVillager(right, left, height, "");
    }

    private static Object keyFromVillager(int right, int left, int height, String hair) throws ReflectiveOperationException {
        return keyFromVillager(right, left, height, hair, 0.0F, 0xFF112233);
    }

    @Test
    void dyedSkinOnlyChangesWhenTheRenderedTintChanges() throws ReflectiveOperationException {
        Object healthy = keyFromVillager(1, 2, 0, "", 0.0F, 0xFF112233);
        assertEquals(healthy, keyFromVillager(1, 2, 0, "", 0.8F, 0xFF112233));
        assertNotEquals(healthy, keyFromVillager(1, 2, 0, "", 0.0F, 0xFF223344));
    }

    private static Object keyFromVillager(int right, int left, int height, String hair, float infection,
                                          int skinDye) throws ReflectiveOperationException {
        Genetics genetics = new Genetics(null) {
            @Override public Gender getGender() { return Gender.MALE; }
            @Override public float getGene(GeneType type) { return 0.0F; }
            @Override public int getNaturalEyeColor(boolean isLeft) { return isLeft ? left : right; }
        };
        Traits traits = new Traits(null) {
            @Override public boolean hasTrait(Trait trait) { return false; }
        };
        VillagerLike<?> villager = (VillagerLike<?>) Proxy.newProxyInstance(
                VillagerLike.class.getClassLoader(), new Class<?>[]{VillagerLike.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getGenetics")) return genetics;
                    if (method.getName().equals("getTraits")) return traits;
                    if (method.getName().equals("getEyeHeightOffset")) return height;
                    if (method.getName().equals("getHair")) return hair;
                    if (method.getName().equals("getSkinDye")) return skinDye;
                    if (method.getName().equals("getInfectionProgress")) return infection;
                    Class<?> type = method.getReturnType();
                    if (type == String.class) return "";
                    if (type == ResourceLocation.class) return ResourceLocation.parse("mca:skins/face/normal/0.png");
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    if (type == float.class) return 0.0F;
                    throw new IllegalStateException("Unexpected cache-key getter: " + method.getName());
                });
        Class<?> keyType = Class.forName("net.conczin.mca.client.render.DynamicSkinCache$SkinKey");
        var from = keyType.getDeclaredMethod("from", Entity.class, VillagerLike.class);
        from.setAccessible(true);
        return from.invoke(null, null, villager);
    }

    private static Object eyeColor(Object key, String field) throws ReflectiveOperationException {
        for (RecordComponent component : key.getClass().getRecordComponents()) {
            if (component.getName().equals(field)) {
                var accessor = component.getAccessor();
                accessor.setAccessible(true);
                return accessor.invoke(key);
            }
        }
        throw new NoSuchFieldException(field);
    }

    @Test
    void replacingLibraryTextureEvictsDependentStitchedSkinsAndFaces() throws ReflectiveOperationException {
        Object key = keyFromVillager(0, 0, 0, "immersive_library:42");
        Object unrelatedKey = keyFromVillager(0, 0, 0, "immersive_library:43");
        Map<Object, DynamicSkinCache.CachedTexture> skins = getField("STITCHED_SKINS");
        Map<Object, DynamicSkinCache.CachedTexture> faces = getField("CROPPED_FACES");
        var derivedSkin = new DynamicSkinCache.CachedTexture(ResourceLocation.parse("test:stitched"), true);
        var derivedFace = new DynamicSkinCache.CachedTexture(ResourceLocation.parse("test:face"), false);
        try {
            skins.put(key, derivedSkin);
            faces.put(key, derivedFace);
            skins.put(unrelatedKey, derivedSkin);
            faces.put(unrelatedKey, derivedFace);

            DynamicSkinCache.invalidateSourceTexture(ResourceLocation.fromNamespaceAndPath("immersive_library", "42"));

            assertFalse(skins.containsKey(key));
            assertFalse(faces.containsKey(key));
            assertEquals(derivedSkin, skins.get(unrelatedKey));
            assertEquals(derivedFace, faces.get(unrelatedKey));
        } finally {
            skins.remove(key);
            faces.remove(key);
            skins.remove(unrelatedKey);
            faces.remove(unrelatedKey);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(String name) throws ReflectiveOperationException {
        Field field = DynamicSkinCache.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(null);
    }
}
